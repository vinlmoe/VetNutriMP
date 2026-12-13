<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Admin\AdminLog;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Mail\MailTemplates;
use VetNutri\Schema\DataSchema;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;
use VetNutri\Sync\RowCodec;
use VetNutri\User\UserRepository;
use VetNutri\Workspace\Revisions;

/**
 * Publication des changements en attente (catalog_pending_changes) : une
 * nouvelle version de la base partagée (POST /admin/catalog/publish).
 *
 *  - un seul publish à la fois, jamais pendant un import : même verrou nommé
 *    MySQL que bin/import-catalog.php (CatalogImporter::lockName()), pris sans
 *    attendre (409 catalog_busy) ;
 *  - UNE transaction (READ COMMITTED, comme l'import) : version créée,
 *    révisions des espaces d'origine des transferts prises en premier (même
 *    ordre de verrous que la synchronisation : révision, puis lignes),
 *    changements appliqués dans l'ordre de leur décision selon la règle des
 *    versions (Fiches), historique (catalog_history, version renseignée),
 *    propositions marquées publiées, changements supprimés ; un changement
 *    devenu impossible (fiche remplacée, supprimée ou modifiée entre-temps)
 *    annule tout (409 pending_change_invalid, avec son numéro : l'annuler ou
 *    le refaire) ;
 *  - instantané écrit APRÈS la validation, hors de la transaction (aucun
 *    verrou de ligne pendant l'écriture du fichier), verrou nommé toujours
 *    tenu : CatalogSnapshots::publishSnapshot ; la version n'est annoncée
 *    (GET /catalog/version) qu'une fois son instantané en place. S'il échoue,
 *    la publication reste faite (sha256 null dans la réponse) et
 *    bin/import-catalog.php --rebuild-snapshot le refait ; les temporaires
 *    abandonnés sont supprimés à l'écriture suivante (plus d'une heure) ;
 *  - catalog_versions.source_sha256 reprend celui de la version précédente :
 *    l'import planifié du même fichier reste sans effet (il s'arrête sur
 *    l'empreinte) et ne défait pas la publication ;
 *  - fiche personnelle acceptée sans retouche : elle change de propriétaire
 *    (workspace_id NULL, workspace_scope '' ; ses lignes enfants suivent),
 *    garde son identifiant (réservé dans catalog_reserved_ids) ; chaque ligne
 *    transférée est notée dans catalog_transfers sous une révision de l'espace
 *    d'origine, que son pull renvoie avec « movedToShared » ;
 *  - courriels aux auteurs des propositions publiées, après validation.
 */
final class CatalogPublisher
{
    public function __construct(
        private readonly Database $db,
        private readonly Fiches $fiches,
        private readonly RowCodec $codec,
        private readonly CatalogSnapshots $snapshots,
        private readonly CatalogImporter $importer,
        private readonly ReservedIds $reservedIds,
        private readonly Revisions $revisions,
        private readonly AdminLog $log,
        private readonly UserRepository $users,
        private readonly MailTemplates $templates,
        private readonly Proposals $proposals,
        private readonly Clock $clock,
    ) {
    }

    /**
     * @return array{version: int, publishedAt: string, sha256: string|null, changes: int, proposals: list<string>}
     * @throws ApiException 409 catalog_busy, nothing_to_publish, pending_change_invalid
     */
    public function publish(string $adminId, string $notes): array
    {
        $verrou = $this->importer->lockName();
        if ((int) $this->db->fetchValue('SELECT GET_LOCK(?, 0)', [$verrou]) !== 1) {
            throw ApiException::conflict('catalog_busy', 'Une publication ou un import de la base partagée est en cours : réessayez dans quelques instants.');
        }
        try {
            $resultat = $this->db->transaction(function () use ($adminId, $notes): array {
                $maintenant = $this->clock->now()->setTimezone(new \DateTimeZone('UTC'));
                $ms = $maintenant->format('Y-m-d H:i:s.v');
                $secondes = Dates::toDb($maintenant);
                $changements = $this->db->fetchAll('SELECT * FROM catalog_pending_changes ORDER BY id FOR UPDATE');
                if ($changements === []) {
                    throw ApiException::conflict('nothing_to_publish', 'Aucun changement en attente : rien à publier.');
                }
                $version = (int) $this->db->fetchValue('SELECT COALESCE(MAX(version), 0) + 1 FROM catalog_versions FOR UPDATE');
                $precedente = $this->db->fetchValue('SELECT source_sha256 FROM catalog_versions ORDER BY version DESC LIMIT 1');
                $this->db->insert('catalog_versions', [
                    'version' => $version,
                    'published_at' => $secondes,
                    'published_by' => $adminId,
                    'notes' => $notes,
                    'snapshot_sha256' => null,
                    'source_sha256' => $precedente,
                ]);

                // Révisions des espaces d'origine des transferts prises d'abord, dans
                // l'ordre des identifiants : la synchronisation et les nouvelles versions
                // prennent la révision de l'espace AVANT les lignes de ses fiches ; les
                // prendre ici après ces lignes ouvrirait un interblocage.
                $revisions = [];
                $sources = [];
                foreach ($changements as $c) {
                    if ($c['action'] === Proposals::ACTION_ACCEPT_PERSONAL && $c['source_workspace_id'] !== null) {
                        $sources[(string) $c['source_workspace_id']] = true;
                    }
                }
                ksort($sources, SORT_STRING);
                foreach (array_keys($sources) as $espace) {
                    $revisions[$espace] = $this->revisions->next((string) $espace);
                }
                $propositions = [];
                $compteurs = [];
                foreach ($changements as $changement) {
                    try {
                        $this->appliquer($changement, $version, $ms, $secondes, $revisions);
                    } catch (ApiException $e) {
                        throw new ApiException(409, 'pending_change_invalid', sprintf(
                            'Changement en attente n° %d (%s %s) impossible à publier : %s Annulez-le ou refaites-le.',
                            (int) $changement['id'],
                            (string) $changement['target_table'],
                            (string) ($changement['target_id'] ?? $changement['new_id']),
                            $e->getMessage()
                        ), ['pendingChangeId' => (int) $changement['id']]);
                    }
                    $compteurs[(string) $changement['action']] = ($compteurs[(string) $changement['action']] ?? 0) + 1;
                    if ($changement['proposal_id'] !== null) {
                        $propositions[] = (string) $changement['proposal_id'];
                        $this->db->execute(
                            "UPDATE catalog_proposals SET status = 'accepted', catalog_version = ?, updated_at = ?, row_version = row_version + 1 WHERE id = ?",
                            [$version, $secondes, (string) $changement['proposal_id']]
                        );
                    }
                }
                $this->db->execute(
                    'DELETE FROM catalog_pending_changes WHERE id IN (' . implode(', ', array_fill(0, count($changements), '?')) . ')',
                    array_map(static fn (array $c): int => (int) $c['id'], $changements)
                );

                $this->log->record($adminId, 'catalog_publish', 'catalog_version', (string) $version, [
                    'source' => 'admin',
                    'changes' => count($changements),
                    'actions' => $compteurs,
                    'proposals' => count($propositions),
                    'transferredWorkspaces' => count($revisions),
                ]);
                return [
                    'version' => $version,
                    'publishedAt' => (string) Dates::dbToIso($secondes),
                    'sha256' => null,
                    'changes' => count($changements),
                    'proposals' => $propositions,
                ];
            }, Database::READ_COMMITTED);
        } catch (\Throwable $e) {
            $this->db->fetchValue('SELECT RELEASE_LOCK(?)', [$verrou]);
            if ($e instanceof \PDOException && (Database::isDeadlock($e) || Database::isLockWaitTimeout($e))) {
                throw new ApiException(503, 'server_busy', 'Le serveur est occupé : relancez la publication dans quelques instants.', [], ['Retry-After' => '5']);
            }
            throw $e;
        }

        // Validée : instantané écrit hors de la transaction, verrou nommé encore tenu
        // (aucune autre publication ni import ne change la base partagée entre-temps).
        try {
            $resultat['sha256'] = $this->snapshots->publishSnapshot($resultat['version'], $resultat['publishedAt'])['sha256'];
        } catch (\Throwable $e) {
            Log::error(sprintf(
                'catalogue : version %d publiée sans instantané (bin/import-catalog.php --rebuild-snapshot) : %s : %s',
                $resultat['version'],
                $e::class,
                $e->getMessage()
            ));
        } finally {
            $this->db->fetchValue('SELECT RELEASE_LOCK(?)', [$verrou]);
        }
        foreach ($resultat['proposals'] as $id) {
            $this->prevenirPublication($id, $resultat['version']);
        }
        return $resultat;
    }

    /**
     * Applique un changement en attente.
     *
     * @param array<string, mixed> $changement
     * @param array<string, int> $revisions révision prise par espace d'origine (transferts)
     * @throws ApiException changement devenu impossible
     */
    private function appliquer(array $changement, int $version, string $ms, string $secondes, array &$revisions): void
    {
        $table = (string) $changement['target_table'];
        $auteur = $changement['created_by'] === null ? null : (string) $changement['created_by'];
        $contenu = $changement['content'] === null ? null : (array) json_decode((string) $changement['content'], true, 512, JSON_THROW_ON_ERROR);
        $cible = $changement['target_id'] === null ? null : (string) $changement['target_id'];
        $nouvelId = $changement['new_id'] === null ? null : (string) $changement['new_id'];
        $proposition = $changement['proposal_id'] === null ? null : (string) $changement['proposal_id'];
        $historique = function (string $action, string $rowId, ?array $avant, ?array $apres) use ($version, $proposition, $table, $auteur, $secondes): void {
            $this->db->insert('catalog_history', [
                'catalog_version' => $version,
                'proposal_id' => $proposition,
                'table_name' => $table,
                'row_id' => $rowId,
                'action' => $action,
                'before_json' => $avant === null ? null : CatalogSnapshots::json($avant),
                'after_json' => $apres === null ? null : CatalogSnapshots::json($apres),
                'changed_by' => $auteur,
                'changed_at' => $secondes,
            ]);
        };

        switch ((string) $changement['action']) {
            case Proposals::ACTION_CREATE:
                /** @var array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>} $contenu */
                $this->fiches->checkReferences($contenu, null);
                $this->verifierIdentifiantLibre($table, (string) $nouvelId);
                $nouvelle = Fiches::rewrite($contenu, (string) $nouvelId, 1);
                $this->fiches->insert($nouvelle, null, 1, $auteur, $version, $ms);
                $historique('create', (string) $nouvelId, null, $nouvelle);
                return;

            case Proposals::ACTION_NEW_VERSION:
                /** @var array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>} $contenu */
                $actuelle = $this->partagee($table, (string) $cible);
                $this->fiches->checkReferences($contenu, null);
                $this->verifierIdentifiantLibre($table, (string) $nouvelId);
                $numero = (int) $actuelle['root']['version'] + 1;
                $nouvelle = Fiches::rewrite($contenu, (string) $nouvelId, $numero);
                $this->fiches->insert($nouvelle, null, $numero, $auteur, $version, $ms);
                $this->fiches->deprecate($table, (string) $cible, '', $nouvelId, $auteur, $version, $ms);
                $historique('new_version', (string) $cible, $actuelle['fiche'], $nouvelle);
                return;

            case Proposals::ACTION_RETIRE:
                $actuelle = $this->partagee($table, (string) $cible);
                $this->fiches->deprecate($table, (string) $cible, '', null, $auteur, $version, $ms);
                $historique('retire', (string) $cible, $actuelle['fiche'], [
                    'deprecated' => true,
                    'remplacePar' => null,
                    'reason' => $contenu['reason'] ?? null,
                ]);
                return;

            case Proposals::ACTION_ACCEPT_PERSONAL:
                $espace = (string) $changement['source_workspace_id'];
                if ($proposition !== null) {
                    $ligne = $this->db->fetchOne('SELECT workspace_id, author_id FROM catalog_proposals WHERE id = ?', [$proposition]);
                    if ($ligne === null || !$this->proposals->auteurToujoursMembre($ligne)) {
                        throw Proposals::auteurPlusMembre();
                    }
                }
                $actuelle = $this->fiches->read($table, (string) $cible, $espace, true);
                if ($actuelle === null || (int) $actuelle['root']['deleted'] === 1 || (int) $actuelle['root']['deprecated'] !== 0) {
                    throw ApiException::conflict('fiche_not_found', 'la fiche personnelle a été supprimée ou remplacée.');
                }
                if (CatalogSnapshots::json($actuelle['fiche']) !== CatalogSnapshots::json($contenu)) {
                    throw ApiException::conflict('personal_fiche_changed', 'la fiche personnelle a été modifiée depuis son acceptation.');
                }
                /** @var array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>} $contenu */
                $this->fiches->checkReferences($contenu, null);
                if ($table === 'CUSTOM_NUTRIENTS' && $this->fiches->labelTaken((string) $cible, '')) {
                    throw ApiException::conflict('id_unavailable', 'cette étiquette existe déjà dans la base partagée.');
                }
                $revisions[$espace] ??= $this->revisions->next($espace);
                $this->transferer($table, (string) $cible, $espace, $version, $revisions[$espace], $auteur, $ms);
                if (ReservedIds::isReservable($table)) {
                    $this->reservedIds->reserve([[$table, (string) $cible]], $secondes);
                }
                $historique('accept_personal', (string) $cible, ['workspaceId' => $espace], $contenu);
                return;
        }
        throw new \LogicException('Action inconnue : ' . (string) $changement['action']);
    }

    /**
     * Fiche personnelle (et toutes ses lignes enfants, supprimées comprises)
     * passée dans la base partagée sous le même identifiant. La portée des
     * lignes enfants suit par la clé étrangère d'appartenance (ON UPDATE
     * CASCADE sur workspace_scope).
     */
    private function transferer(string $table, string $id, string $espace, int $version, int $revision, ?string $auteur, string $ms): void
    {
        $aTransferer = [];
        $cleRacine = $this->codec->serverKey($table, $espace, [Fiches::idColumn($table) => $id]);
        $aTransferer[] = [$table, $cleRacine];
        foreach (Fiches::childTables($table) as $enfant) {
            $lien = $this->lienColonne($enfant, $table);
            $cles = $this->db->fetchAll(
                'SELECT ' . implode(', ', array_map(static fn (string $c): string => '`' . $c . '`', RowCodec::meta($enfant)['serverPrimaryKey']))
                . ' FROM `' . $enfant . '` WHERE `' . $lien . '` = ? AND `workspace_id` = ? FOR UPDATE',
                [$id, $espace]
            );
            foreach ($cles as $cle) {
                $aTransferer[] = [$enfant, $cle];
            }
        }

        $this->db->execute(
            'UPDATE `' . $table . '` SET `workspace_id` = NULL, `workspace_scope` = \'\', `remplacePar` = NULL,'
            . ' `row_version` = `row_version` + 1, `updated_by` = ?, `updated_at` = ?, `server_revision` = ?'
            . ' WHERE ' . implode(' AND ', array_map(static fn (string $c): string => '`' . $c . '` = ?', array_keys($cleRacine))) . ' AND `workspace_id` = ?',
            [$auteur, $ms, $version, ...array_values($cleRacine), $espace]
        );
        foreach (Fiches::childTables($table) as $enfant) {
            $this->db->execute(
                'UPDATE `' . $enfant . '` SET `workspace_id` = NULL, `row_version` = `row_version` + 1, `updated_by` = ?, `updated_at` = ?, `server_revision` = ?'
                . ' WHERE `' . $this->lienColonne($enfant, $table) . '` = ? AND `workspace_id` = ? AND `workspace_scope` = \'\'',
                [$auteur, $ms, $version, $id, $espace]
            );
        }
        foreach ($aTransferer as [$t, $cle]) {
            if (array_key_exists(DataSchema::CATALOG_SCOPE_COLUMN, $cle)) {
                $cle[DataSchema::CATALOG_SCOPE_COLUMN] = '';
            }
            $this->db->insert('catalog_transfers', [
                'workspace_id' => $espace,
                'server_revision' => $revision,
                'catalog_version' => $version,
                'table_name' => $t,
                'key_json' => CatalogSnapshots::json($cle),
                'created_at' => $ms,
            ]);
        }
    }

    /**
     * Fiche partagée vivante et non dépréciée, verrouillée.
     *
     * @return array{root: array<string, mixed>, fiche: array<string, mixed>}
     */
    private function partagee(string $table, string $id): array
    {
        $lue = $this->fiches->read($table, $id, '', true);
        if ($lue === null || (int) $lue['root']['deleted'] === 1) {
            throw ApiException::conflict('fiche_not_found', 'la fiche partagée visée n\'existe plus.');
        }
        if ((int) $lue['root']['deprecated'] !== 0) {
            throw ApiException::conflict('fiche_replaced', 'la fiche partagée visée a été remplacée ou retirée entre-temps.');
        }
        return $lue;
    }

    /**
     * Identifiant de la nouvelle fiche libre : aucune ligne sous cette clé
     * globale ; nutriment personnalisé (clé à portée) : étiquette absente de
     * la base partagée (une base personnelle qui a la même se résout dans
     * l'application, voir Fiches::newId).
     */
    private function verifierIdentifiantLibre(string $table, string $id): void
    {
        $pris = $table === 'CUSTOM_NUTRIENTS'
            ? ($this->fiches->labelTaken($id, '') ? 1 : null)
            : $this->db->fetchValue(
                'SELECT 1 FROM `' . $table . '` WHERE `' . Fiches::idColumn($table) . '` = ? LIMIT 1',
                [$id]
            );
        if ($pris !== null) {
            throw ApiException::conflict('id_unavailable', 'l\'identifiant de la nouvelle fiche est déjà pris.');
        }
    }

    private function lienColonne(string $enfant, string $table): string
    {
        foreach (RowCodec::meta($enfant)['foreignKeys'] as $fk) {
            if ($fk['ownership'] && $fk['table'] === $table) {
                return $fk['columns'][0];
            }
        }
        throw new \LogicException('Lien d\'appartenance absent : ' . $enfant);
    }

    private function prevenirPublication(string $propositionId, int $version): void
    {
        $ligne = $this->db->fetchOne('SELECT author_id, content FROM catalog_proposals WHERE id = ?', [$propositionId]);
        if ($ligne === null || $ligne['author_id'] === null) {
            return;
        }
        $auteur = $this->users->findById((string) $ligne['author_id']);
        if ($auteur === null) {
            return;
        }
        $fiche = (array) json_decode((string) $ligne['content'], true, 512, JSON_THROW_ON_ERROR);
        $this->proposals->send($this->templates->proposalPublished($auteur->email, $auteur->displayName, Fiches::label($fiche), $version));
    }
}
