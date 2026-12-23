<?php

declare(strict_types=1);

namespace VetNutri\Sync;

use VetNutri\Catalog\CatalogSnapshots;
use VetNutri\Catalog\Citations;
use VetNutri\Catalog\Fiches;
use VetNutri\Catalog\GroupVisibility;
use VetNutri\Catalog\ReservedIds;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Clock;
use VetNutri\Workspace\Membership;
use VetNutri\Workspace\Revisions;
use VetNutri\Workspace\Role;

/**
 * Synchronisation des données d'un espace avec les applications installées
 * (étude, section « Synchronisation ») : réception des lignes modifiées
 * depuis une révision (pull) et envoi d'un lot de modifications (push).
 *
 * Périmètre : toutes les tables de données de l'espace (WORKSPACE_TABLES) et
 * les lignes PERSONNELLES de l'espace dans le catalogue (workspace_id =
 * espace). Les lignes partagées (workspace_id NULL) n'y passent jamais.
 *
 * L'appelant a vérifié l'appartenance (Access::require) ; ce service applique
 * les règles par table (rôles), le verrou optimiste, les clés étrangères Room
 * et la suppression logique en cascade. Règles et choix : server/README.md
 * (« API : synchronisation »).
 */
final class SyncService
{
    public const MAX_CHANGES = 500;
    public const DEFAULT_LIMIT = 500;
    public const MAX_LIMIT = 2000;

    public const STATUS_APPLIED = 'applied';
    public const STATUS_CONFLICT = 'conflict';
    /** Envoi tout ou rien refusé ailleurs : cette modification, valable, a été annulée avec le lot. */
    public const STATUS_NOT_APPLIED = 'not_applied';

    /**
     * Refus qu'une autre modification du même lot peut lever (suppression
     * d'une ligne qui gênait, cascade qui libère une référence) : rejoués
     * tant que le lot progresse. Ils sont levés avant toute écriture.
     */
    private const REFUS_A_REJOUER = ['still_referenced', 'unique_violation', 'versioned_row_in_use'];

    /** Tables de saisie : tout rôle d'édition (assistant compris). Les autres : vétérinaires. */
    private const TABLES_SAISIE = ['ANIMALS', 'WEIGHT', 'CONSULTATIONS', 'SUPPLEMENTAL_VARIABLES', 'WEIGHT_FORECAST_LOGS'];

    /** @var array<string, list<array{table: string, fk: array<string, mixed>}>>|null clés étrangères entrantes par table parente */
    private static ?array $enfants = null;

    public function __construct(
        private readonly Database $db,
        private readonly RowCodec $codec,
        private readonly Revisions $revisions,
        private readonly Clock $clock,
        private readonly ReservedIds $reservedIds,
        private readonly Citations $citations,
        private readonly GroupVisibility $visibility,
    ) {
    }

    /** Rôles qui peuvent écrire dans une table synchronisée. */
    public static function rolesFor(string $table): array
    {
        return in_array($table, self::TABLES_SAISIE, true) ? Role::EDITORS : Role::VETERINARIANS;
    }

    /**
     * Colonnes de CONSULTATIONS réservées aux vétérinaires (compte rendu et
     * prescription) : un assistant ne peut ni les remplir ni les changer.
     *
     * @return list<string>
     */
    public static function protectedColumns(string $table): array
    {
        if ($table !== 'CONSULTATIONS') {
            return [];
        }
        return array_values(array_filter(
            array_keys(RoomTables::TABLES[$table]['columns']),
            static fn (string $c): bool => $c === 'cRendu' || str_starts_with($c, 'prescription')
        ));
    }

    // --- Réception (pull) -----------------------------------------------------

    /**
     * Lignes de l'espace modifiées après la révision $since, toutes tables
     * confondues, triées par (révision, ordre topologique, clé). Une révision
     * n'est jamais coupée : la page s'arrête avant la révision qui ferait
     * dépasser $limit, sauf si c'est la première (renvoyée entière).
     *
     * @return array{revision: int, changes: list<array<string, mixed>>, hasMore: bool, nextSince: int}
     * @throws ApiException 409 sync_reset_required si $since dépasse la révision de l'espace
     */
    public function pull(string $workspaceId, int $since, int $limit): array
    {
        // Une transaction : toutes les lectures voient le même instantané (REPEATABLE READ).
        return $this->db->transaction(function () use ($workspaceId, $since, $limit): array {
            $courante = $this->revisions->current($workspaceId);
            if ($since > $courante) {
                throw ApiException::conflict(
                    'sync_reset_required',
                    'Révision inconnue du serveur : la copie locale doit être réinitialisée.'
                );
            }

            /** @var array<int, int> $parRevision nombre de lignes par révision */
            $parRevision = [];
            /** @var array<string, int> $premiere plus petite révision à lire, par table qui en a */
            $premiere = [];
            // Rien de neuf (le cas de presque tous les passages) : aucune table n'est interrogée.
            $tables = $since === $courante ? [] : RoomTables::ORDER;
            foreach ($tables as $table) {
                $comptes = $this->db->fetchAll(
                    'SELECT server_revision AS r, COUNT(*) AS n FROM ' . self::q($table)
                    . ' WHERE workspace_id = ? AND server_revision > ? AND server_revision <= ?'
                    . ' GROUP BY server_revision ORDER BY server_revision LIMIT ' . ($limit + 1),
                    [$workspaceId, $since, $courante]
                );
                foreach ($comptes as $c) {
                    $parRevision[(int) $c['r']] = ($parRevision[(int) $c['r']] ?? 0) + (int) $c['n'];
                }
                if ($comptes !== []) {
                    $premiere[$table] = (int) $comptes[0]['r'];
                }
            }
            // Lignes passées dans la base partagée (fiche personnelle acceptée) :
            // une entrée par ligne, datée d'une révision de l'espace.
            $comptes = $since === $courante ? [] : $this->db->fetchAll(
                'SELECT server_revision AS r, COUNT(*) AS n FROM catalog_transfers'
                . ' WHERE workspace_id = ? AND server_revision > ? AND server_revision <= ?'
                . ' GROUP BY server_revision ORDER BY server_revision LIMIT ' . ($limit + 1),
                [$workspaceId, $since, $courante]
            );
            $transfertsALire = $comptes !== [];
            foreach ($comptes as $c) {
                $parRevision[(int) $c['r']] = ($parRevision[(int) $c['r']] ?? 0) + (int) $c['n'];
            }
            ksort($parRevision);

            $total = 0;
            $fin = $courante;
            $plus = false;
            $derniere = $since;
            foreach ($parRevision as $revision => $nombre) {
                if ($total > 0 && $total + $nombre > $limit) {
                    $plus = true;
                    $fin = $derniere;
                    break;
                }
                $total += $nombre;
                $derniere = $revision;
            }

            $changements = [];
            if ($total > 0) {
                $rangs = array_flip(RoomTables::ORDER);
                foreach (RoomTables::ORDER as $table) {
                    // Seules les tables qui ont des lignes dans la tranche rendue sont lues.
                    if (!isset($premiere[$table]) || $premiere[$table] > $fin) {
                        continue;
                    }
                    $lignes = $this->db->fetchAll(
                        'SELECT * FROM ' . self::q($table)
                        . ' WHERE workspace_id = ? AND server_revision > ? AND server_revision <= ?',
                        [$workspaceId, $since, $fin]
                    );
                    foreach ($lignes as $ligne) {
                        $changements[] = [
                            'tri' => [(int) $ligne['server_revision'], $rangs[$table], self::cleTexte($table, $ligne)],
                            'change' => $this->changeOf($table, $ligne),
                        ];
                    }
                }
                $transferts = !$transfertsALire ? [] : $this->db->fetchAll(
                    'SELECT * FROM catalog_transfers WHERE workspace_id = ? AND server_revision > ? AND server_revision <= ? ORDER BY id',
                    [$workspaceId, $since, $fin]
                );
                foreach ($transferts as $transfert) {
                    $table = (string) $transfert['table_name'];
                    $cle = (array) json_decode((string) $transfert['key_json'], true, 8, JSON_THROW_ON_ERROR);
                    $ligne = $this->db->fetchOne(
                        'SELECT * FROM ' . self::q($table) . ' WHERE ' . self::condition(array_keys($cle)),
                        array_values($cle)
                    );
                    if ($ligne === null) {
                        continue;
                    }
                    $change = $this->changeOf($table, $ligne);
                    $change['revision'] = (int) $transfert['server_revision'];
                    $change['movedToShared'] = (int) $transfert['catalog_version'];
                    $changements[] = [
                        'tri' => [(int) $transfert['server_revision'], $rangs[$table], self::cleTexte($table, $ligne)],
                        'change' => $change,
                    ];
                }
                usort($changements, static fn (array $a, array $b): int => $a['tri'] <=> $b['tri']);
            }

            return [
                'revision' => $courante,
                'changes' => array_column($changements, 'change'),
                'hasMore' => $plus,
                'nextSince' => $fin,
            ];
        });
    }

    // --- Envoi (push) ---------------------------------------------------------

    /**
     * Applique un lot de modifications. Un envoi = une transaction = une
     * révision (prise en premier : elle verrouille le compteur de l'espace et
     * sérialise les envois). Un lot sans aucune écriture est annulé et ne
     * consomme pas de révision.
     *
     * Transaction en READ COMMITTED : la recherche d'une clé absente (création)
     * ne pose pas de verrou d'intervalle, deux envois d'espaces différents ne
     * s'interbloquent donc pas sur leurs créations ; un interblocage restant
     * relance le lot entier (Database::transactionWithRetry).
     *
     * Envoi tout ou rien ($atomique, version web) : si une modification n'est
     * pas appliquée (conflit, refus), tout le lot est annulé ; les autres
     * reviennent « not_applied » (code batch_rolled_back). Une saisie n'est
     * ainsi jamais enregistrée à moitié.
     *
     * @param mixed $changes valeur « changes » du corps JSON
     * @return array{revision: int, results: list<array<string, mixed>>}
     */
    public function push(Membership $membre, mixed $changes, bool $atomique = false): array
    {
        if (!is_array($changes) || !array_is_list($changes)) {
            throw ApiException::validation('« changes » doit être une liste de modifications.', 'changes');
        }
        if (count($changes) > self::MAX_CHANGES) {
            throw new ApiException(413, 'too_many_changes', sprintf('Au plus %d modifications par envoi.', self::MAX_CHANGES));
        }

        /** @var array<int, array<string, mixed>> $refus résultats connus avant la transaction, par position */
        $refus = [];
        $entrees = [];
        foreach ($changes as $index => $change) {
            try {
                $entrees[] = self::lireChange($change) + ['index' => $index];
            } catch (ChangeRejected $e) {
                $refus[$index] = self::resultatRefus($index, $e);
            }
        }

        // Une même ligne deux fois dans le lot : l'ordre d'application changerait
        // l'état final. Le client fusionne ses modifications d'une ligne jusqu'à
        // son dernier état ; ici, toutes les modifications de cette ligne sont refusées.
        $parLigne = [];
        foreach ($entrees as $position => $entree) {
            $ligne = $this->identiteDansLeLot($entree);
            if ($ligne !== null) {
                $parLigne[$ligne][] = $position;
            }
        }
        foreach ($parLigne as $positions) {
            if (count($positions) < 2) {
                continue;
            }
            foreach ($positions as $position) {
                $index = $entrees[$position]['index'];
                $refus[$index] = self::resultatRefus($index, ChangeRejected::rejected(
                    'duplicate_change',
                    'Plusieurs modifications de la même ligne dans un envoi : n\'envoyez que son dernier état.'
                ));
                unset($entrees[$position]);
            }
        }

        $aEcrire = [];
        $aSupprimer = [];
        foreach ($entrees as $entree) {
            if ($entree['deleted']) {
                $aSupprimer[] = $entree;
            } else {
                $aEcrire[] = $entree;
            }
        }
        // Créations et mises à jour : parents d'abord ; suppressions : enfants d'abord.
        $rangs = array_flip(RoomTables::ORDER);
        usort($aEcrire, static fn (array $a, array $b): int => [$rangs[$a['table']], $a['index']] <=> [$rangs[$b['table']], $b['index']]);
        usort($aSupprimer, static fn (array $a, array $b): int => [-$rangs[$a['table']], $a['index']] <=> [-$rangs[$b['table']], $b['index']]);

        try {
            return $this->db->transactionWithRetry(function () use ($membre, $aEcrire, $aSupprimer, $refus, $atomique): array {
                $contexte = new SyncContext(
                    $membre->workspaceId,
                    $membre->userId,
                    $membre->role,
                    $this->revisions->next($membre->workspaceId),
                    $this->clock->now()->format('Y-m-d H:i:s.v'),
                );
                $resultats = $refus;
                $lignes = [];
                $enAttente = [];
                foreach ([...$aEcrire, ...$aSupprimer] as $entree) {
                    $this->appliquer($contexte, $entree, $resultats, $lignes, $enAttente);
                }
                // Refus levés par une autre modification du lot (ligne qui gênait
                // l'index unique supprimée ensuite, référence retirée par une
                // cascade traitée après) : rejoués tant que le lot progresse.
                while ($enAttente !== []) {
                    $restantes = $enAttente;
                    $enAttente = [];
                    foreach ($restantes as $entree) {
                        $this->appliquer($contexte, $entree, $resultats, $lignes, $enAttente);
                    }
                    if (count($enAttente) === count($restantes)) {
                        break;
                    }
                }
                if ($contexte->writes > 0) {
                    // Fiches de groupe que l'espace ne cite plus : leur accès noté s'éteint.
                    $this->visibility->releaseGrants($contexte->workspaceId, $contexte->releasedCitations);
                    $this->etatFinal($resultats, $lignes);
                }
                ksort($resultats);
                if ($atomique && self::refusDansLeLot($resultats)) {
                    throw new NothingWritten(self::annulerLot($resultats));
                }
                if ($contexte->writes === 0) {
                    throw new NothingWritten(array_values($resultats));
                }
                return ['revision' => $contexte->revision, 'results' => array_values($resultats)];
            }, Database::READ_COMMITTED);
        } catch (NothingWritten $e) {
            return ['revision' => $this->revisions->current($membre->workspaceId), 'results' => $e->results];
        } catch (\PDOException $e) {
            if (Database::isDeadlock($e) || Database::isLockWaitTimeout($e)) {
                // Rien n'est écrit : le client renvoie le même lot.
                throw new ApiException(503, 'server_busy', 'Le serveur est occupé : renvoyez ces modifications dans quelques instants.', [], ['Retry-After' => '5']);
            }
            throw $e;
        }
    }

    /**
     * Traite une modification et range son résultat ; un refus que le reste
     * du lot peut lever est mis en attente.
     *
     * @param array<string, mixed> $entree
     * @param array<int, array<string, mixed>> $resultats
     * @param array<int, array{0: string, 1: array<string, mixed>, 2: bool}> $lignes ligne visée (table, clé serveur, suppression), par position
     * @param list<array<string, mixed>> $enAttente
     */
    private function appliquer(SyncContext $ctx, array $entree, array &$resultats, array &$lignes, array &$enAttente): void
    {
        $index = $entree['index'];
        try {
            $resultat = $this->traiter($ctx, $entree);
            if (isset($resultat['_ligne'])) {
                $lignes[$index] = $resultat['_ligne'];
                unset($resultat['_ligne']);
            }
            $resultats[$index] = ['index' => $index] + $resultat;
        } catch (ChangeRejected $e) {
            $resultats[$index] = self::resultatRefus($index, $e);
            if (in_array($e->errorCode, self::REFUS_A_REJOUER, true)) {
                $enAttente[] = $entree;
            }
        }
    }

    /**
     * Version et état de chaque ligne annoncée « applied » à la fin du lot :
     * une modification traitée avant une suppression du même lot peut avoir
     * été rattrapée par sa cascade (ligne supprimée) ou par une mise à NULL.
     *
     * @param array<int, array<string, mixed>> $resultats
     * @param array<int, array{0: string, 1: array<string, mixed>, 2: bool}> $lignes
     */
    private function etatFinal(array &$resultats, array $lignes): void
    {
        foreach ($lignes as $index => [$table, $cle, $suppression]) {
            if (($resultats[$index]['status'] ?? null) !== self::STATUS_APPLIED) {
                continue;
            }
            $etat = $this->db->fetchOne(
                'SELECT `row_version`, `deleted` FROM ' . self::q($table) . ' WHERE ' . self::condition(array_keys($cle)),
                array_values($cle)
            );
            if ($etat === null) {
                continue;
            }
            $resultats[$index]['rowVersion'] = (int) $etat['row_version'];
            if ((int) $etat['deleted'] === 1 && !$suppression) {
                $resultats[$index]['deleted'] = true;
            }
        }
    }

    /**
     * Identité d'une modification dans le lot (table et clé d'identité), ou
     * null si la ligne est invalide (refusée plus loin).
     *
     * @param array<string, mixed> $entree
     */
    private function identiteDansLeLot(array $entree): ?string
    {
        try {
            $room = $this->codec->validate($entree['table'], $entree['row'], $entree['deleted']);
        } catch (ChangeRejected) {
            return null;
        }
        $valeurs = array_map(static fn (string $c): mixed => $room[$c], RowCodec::meta($entree['table'])['syncKey']);
        return $entree['table'] . "\0" . json_encode($valeurs, JSON_THROW_ON_ERROR | JSON_UNESCAPED_UNICODE | JSON_PRESERVE_ZERO_FRACTION);
    }

    /**
     * Forme d'une modification reçue.
     *
     * @return array{table: string, row: mixed, baseRowVersion: int|null, deleted: bool}
     * @throws ChangeRejected
     */
    private static function lireChange(mixed $change): array
    {
        if (!is_array($change) || ($change !== [] && array_is_list($change))) {
            throw ChangeRejected::rejected('invalid_change', 'Une modification doit être un objet JSON.');
        }
        foreach (array_keys($change) as $cle) {
            if (!in_array($cle, ['table', 'row', 'baseRowVersion', 'deleted'], true)) {
                throw ChangeRejected::rejected('invalid_change', 'Champ inconnu dans une modification.');
            }
        }
        $table = $change['table'] ?? null;
        if (!is_string($table) || !RowCodec::isSyncTable($table)) {
            throw ChangeRejected::rejected('unknown_table', 'Table inconnue ou non synchronisée.');
        }
        if (!array_key_exists('row', $change)) {
            throw ChangeRejected::rejected('invalid_change', 'La ligne (« row ») est obligatoire.');
        }
        $base = $change['baseRowVersion'] ?? null;
        if ($base !== null && (!is_int($base) || $base < 1)) {
            throw ChangeRejected::rejected('invalid_change', '« baseRowVersion » doit être un entier positif ou null.');
        }
        $supprime = $change['deleted'] ?? false;
        if (!is_bool($supprime)) {
            throw ChangeRejected::rejected('invalid_change', '« deleted » doit être un booléen.');
        }
        return ['table' => $table, 'row' => $change['row'], 'baseRowVersion' => $base, 'deleted' => $supprime];
    }

    /**
     * @param array{table: string, row: mixed, baseRowVersion: int|null, deleted: bool, index: int} $entree
     * @return array<string, mixed> résultat (sans index)
     * @throws ChangeRejected
     */
    private function traiter(SyncContext $ctx, array $entree): array
    {
        $table = $entree['table'];
        if (!in_array($ctx->role, self::rolesFor($table), true)) {
            throw ChangeRejected::forbidden('insufficient_role', 'Votre rôle ne permet pas de modifier cette table.');
        }
        $supprimer = $entree['deleted'];
        $room = $this->codec->validate($table, $entree['row'], $supprimer);
        // Chaque fiche citée coûte des requêtes (droits, comptages) : liste bornée.
        if (!$supprimer && count(Citations::citedBy($table, $room)) > Citations::MAX_PAR_LIGNE) {
            throw ChangeRejected::rejected('too_many_citations', sprintf('Une ligne cite au plus %d fiches.', Citations::MAX_PAR_LIGNE));
        }

        // Clé composée autour d'un parent (variables d'une consultation, valeurs
        // d'un aliment…) : le parent doit être de cet espace (ou partagé) AVANT
        // de chercher la ligne, sinon la réponse dirait quelles lignes existent
        // sous une fiche d'un autre espace.
        $parentAbsent = $this->parentDeCleHorsEspace($ctx, $table, $room);
        if ($parentAbsent !== null) {
            if ($supprimer) {
                return ['status' => self::STATUS_APPLIED, 'unchanged' => true];
            }
            throw ChangeRejected::rejected('parent_missing', sprintf('Ligne parente absente ou supprimée (%s).', $parentAbsent));
        }

        $cle = $this->codec->serverKey($table, $ctx->workspaceId, $room);
        $existante = $this->db->fetchOne(
            'SELECT * FROM ' . self::q($table) . ' WHERE ' . self::condition(array_keys($cle)) . ' FOR UPDATE',
            array_values($cle)
        );

        if ($existante !== null && $existante['workspace_id'] === null) {
            throw ChangeRejected::readOnly();
        }
        if ($existante === null && $this->passeeDansLaBasePartagee($ctx, $table, $cle)) {
            // Clé à portée (nutriment personnalisé) : la fiche acceptée sans retouche
            // a quitté la portée de l'espace pour celle de la base partagée.
            throw ChangeRejected::readOnly();
        }
        if ($existante !== null && $existante['workspace_id'] !== $ctx->workspaceId) {
            // Clé globale prise par un autre espace : ne rien en dire.
            throw self::identifiantIndisponible();
        }
        $base = $entree['baseRowVersion'];
        $ligne = ['_ligne' => [$table, $cle, $supprimer]];

        if ($existante === null) {
            if ($supprimer) {
                return ['status' => self::STATUS_APPLIED, 'unchanged' => true];
            }
            if ($base !== null) {
                throw ChangeRejected::rejected('row_missing', 'Ligne absente du serveur : renvoyez-la comme une création (baseRowVersion null).');
            }
            $reserve = ReservedIds::rowId($table, $room);
            if ($reserve !== null && $this->reservedIds->isReserved($table, $reserve)) {
                throw ChangeRejected::rejected(
                    'id_unavailable',
                    'Cet identifiant est réservé à la base partagée : créez la fiche sous un nouvel identifiant.'
                );
            }
            $this->verifierFicheVersionnee($ctx, $table, $room, null, false);
            return $this->creer($ctx, $table, $room) + $ligne;
        }

        $versionCourante = (int) $existante['row_version'];
        $dejaSupprimee = (int) $existante['deleted'] === 1;
        if ($supprimer && $dejaSupprimee) {
            return ['status' => self::STATUS_APPLIED, 'rowVersion' => $versionCourante, 'unchanged' => true] + $ligne;
        }
        if (!$supprimer && !$dejaSupprimee && $this->codec->fromStored($table, $existante) === $room) {
            // Déjà dans cet état (renvoi après une réponse perdue) : rien à écrire.
            return ['status' => self::STATUS_APPLIED, 'rowVersion' => $versionCourante, 'unchanged' => true] + $ligne;
        }
        if ($base !== $versionCourante) {
            return [
                'status' => self::STATUS_CONFLICT,
                'error' => ['code' => 'row_version_mismatch', 'message' => 'La ligne a été modifiée sur le serveur depuis votre dernière synchronisation.'],
                'rowVersion' => $versionCourante,
                'serverRow' => $this->changeOf($table, $existante),
            ];
        }
        $this->verifierFicheVersionnee($ctx, $table, $room, $existante, $supprimer);
        return ($supprimer
            ? $this->supprimer($ctx, $table, $existante)
            : $this->mettreAJour($ctx, $table, $room, $existante)) + $ligne;
    }

    /**
     * Ligne d'une table à clé à portée (CUSTOM_NUTRIENTS…) que l'espace a vue
     * passer dans la base partagée (catalog_transfers) et qui y est encore.
     *
     * @param array<string, mixed> $cle clé serveur dans la portée de l'espace
     */
    private function passeeDansLaBasePartagee(SyncContext $ctx, string $table, array $cle): bool
    {
        if (!DataSchema::isCatalog($table) || ($cle[DataSchema::CATALOG_SCOPE_COLUMN] ?? null) !== $ctx->workspaceId) {
            return false;
        }
        $cle[DataSchema::CATALOG_SCOPE_COLUMN] = '';
        if ($this->db->fetchValue(
            'SELECT 1 FROM ' . self::q($table) . ' WHERE ' . self::condition(array_keys($cle)) . ' AND `workspace_id` IS NULL',
            array_values($cle)
        ) === null) {
            return false;
        }
        return $this->db->fetchValue(
            'SELECT 1 FROM catalog_transfers WHERE workspace_id = ? AND table_name = ? AND key_json = ? LIMIT 1',
            [$ctx->workspaceId, $table, CatalogSnapshots::json($cle)]
        ) !== null;
    }

    /**
     * Parent d'un lien d'appartenance qui fait partie de la clé d'identité
     * (SUPPLEMENTAL_VARIABLES.idConsult, NUTRIENT_VALUES.refAliment…) et qui
     * n'est ni de cet espace ni partagé (supprimé compris) : nom de la table
     * parente, sinon null.
     *
     * @param array<string, mixed> $room
     */
    private function parentDeCleHorsEspace(SyncContext $ctx, string $table, array $room): ?string
    {
        $meta = RowCodec::meta($table);
        foreach ($meta['foreignKeys'] as $fk) {
            if (!$fk['ownership'] || array_diff($fk['columns'], $meta['syncKey']) !== []) {
                continue;
            }
            $parent = $fk['table'];
            $params = array_map(static fn (string $c): mixed => $room[$c], $fk['columns']);
            $portee = self::q(DataSchema::scopeColumn($parent));
            $params[] = $ctx->workspaceId;
            $trouve = $this->db->fetchValue(
                'SELECT 1 FROM ' . self::q($parent) . ' WHERE ' . self::condition($fk['referencedColumns'])
                . ' AND ' . (DataSchema::isCatalog($parent) ? $portee . ' IN (?, \'\')' : $portee . ' = ?') . ' LIMIT 1',
                $params
            );
            if ($trouve === null) {
                return $parent;
            }
        }
        return null;
    }

    /**
     * Règle des versions sur le catalogue personnel (fiche versionnée et ses
     * lignes enfants) :
     *  - fiche dont l'acceptation dans la base partagée attend la publication
     *    (catalog_pending_changes, accept_personal) : aucune écriture
     *    (rejected / pending_publication) ;
     *  - fiche déjà citée (Citations : ration, recette, consultation, autre
     *    fiche) avant cet envoi : ni mise à jour ni restauration de la fiche,
     *    ni écriture d'une de ses lignes enfants (rejected /
     *    versioned_row_in_use) : en créer une nouvelle version
     *    (POST /workspaces/{id}/catalog/{table}/{rowId}/new-version).
     *  - fiche remplacée par une nouvelle version (remplacePar renseigné) :
     *    ni mise à jour ni restauration, ni écriture d'une ligne enfant
     *    (rejected / fiche_replaced) ; seule sa suppression reste permise.
     * Restent permises : la création d'une fiche, sa suppression (logique),
     * l'écriture d'une fiche créée dans le même envoi ou dont la fiche est
     * supprimée. Les citations créées par ce même envoi ne comptent pas ; les
     * citations d'un autre espace ne comptent que s'il a pu lire la fiche
     * (catalog_share_grants, Citations::count). Un comptage par fiche et par
     * envoi (SyncContext::citedBefore).
     * Exception : une fiche citée par une ligne d'un AUTRE espace (fiche de
     * groupe dans la ration d'un membre) ne se supprime pas (still_referenced).
     * La ligne principale de la fiche est verrouillée avant ces comptages (une
     * citation concurrente d'un membre, qui la lit avec un verrou partagé, est
     * ainsi validée avant, ou attend).
     *
     * @param array<string, mixed> $room
     * @param array<string, mixed>|null $existante
     * @throws ChangeRejected
     */
    private function verifierFicheVersionnee(SyncContext $ctx, string $table, array $room, ?array $existante, bool $supprimer): void
    {
        if (!DataSchema::isCatalog($table)) {
            return;
        }
        $fiches = [];
        foreach ([$existante === null ? null : $this->codec->fromStored($table, $existante), $supprimer ? null : $room] as $valeurs) {
            $fiche = $valeurs === null ? null : Fiches::ficheOf($table, $valeurs);
            if ($fiche !== null) {
                $fiches[$fiche[0] . "\0" . $fiche[1]] = $fiche;
            }
        }
        foreach ($fiches as $cle => [$racine, $id]) {
            $estRacine = $racine === $table;
            if ($estRacine && $existante === null) {
                $ctx->createdFiches[$cle] = true; // nouvelle fiche : rien ne la cite encore
                continue;
            }
            $attente = $this->db->fetchValue(
                "SELECT 1 FROM catalog_pending_changes WHERE action = 'accept_personal' AND source_workspace_id = ? AND target_table = ? AND target_id = ? LIMIT 1",
                [$ctx->workspaceId, $racine, $id]
            );
            if ($attente !== null) {
                throw ChangeRejected::rejected(
                    'pending_publication',
                    'Cette fiche a été acceptée dans la base partagée et attend sa publication : elle ne se modifie plus.'
                );
            }
            if ($estRacine && $supprimer && $this->citations->countOutside($racine, $id, $ctx->workspaceId) > 0) {
                // Fiche de groupe citée par un autre espace (ration d'un membre) : la
                // supprimer rendrait ses analyses impossibles. Arrêter le partage suffit.
                throw ChangeRejected::rejected('still_referenced', 'Cette fiche est encore utilisée par d\'autres données : elle ne se supprime pas.');
            }
            if (($estRacine && $supprimer) || isset($ctx->createdFiches[$cle])) {
                continue;
            }
            if ($estRacine) {
                $etatRacine = $existante;
            } else {
                // Ligne principale verrouillée (FOR UPDATE) : voir plus haut.
                $cleRacine = $this->codec->serverKey($racine, $ctx->workspaceId, [Fiches::idColumn($racine) => $id]);
                $etatRacine = $this->db->fetchOne(
                    'SELECT `deleted`, `remplacePar` FROM ' . self::q($racine) . ' WHERE ' . self::condition(array_keys($cleRacine)) . ' AND `workspace_id` = ? FOR UPDATE',
                    [...array_values($cleRacine), $ctx->workspaceId]
                );
                if ($etatRacine === null || (int) $etatRacine['deleted'] === 1) {
                    continue;
                }
            }
            if (($etatRacine['remplacePar'] ?? null) !== null) {
                throw ChangeRejected::rejected(
                    'fiche_replaced',
                    'Cette fiche a été remplacée par une nouvelle version : elle ne se modifie plus (seule sa suppression reste possible).'
                );
            }
            $ctx->citedBefore[$cle] ??= $this->citations->count($racine, $id, $ctx->workspaceId, $ctx->createdCitations[$cle] ?? 0)
                > ($ctx->createdCitations[$cle] ?? 0);
            if ($ctx->citedBefore[$cle]) {
                throw ChangeRejected::rejected(
                    'versioned_row_in_use',
                    'Cette fiche est déjà utilisée (ration, consultation ou autre fiche) : elle ne se modifie plus en place, créez-en une nouvelle version.'
                );
            }
        }
    }

    /**
     * Citations d'une ligne modifiée ou supprimée par l'envoi : le comptage
     * mémorisé des fiches citées est oublié ; $retiree (valeurs d'avant) :
     * la fiche est notée pour releaseGrants. Les colonnes qui citent ne sont
     * pas chiffrées : la ligne stockée convient.
     *
     * @param array<string, mixed> $ligne ligne Room ou stockée
     */
    private static function noterCitationsTouchees(SyncContext $ctx, string $table, array $ligne, bool $retiree): void
    {
        foreach (Citations::citedBy($table, $ligne) as $fiche) {
            unset($ctx->citedBefore[$fiche[0] . "\0" . $fiche[1]]);
            if ($retiree) {
                $ctx->releasedCitations[] = $fiche;
            }
        }
    }

    private static function identifiantIndisponible(): ChangeRejected
    {
        return ChangeRejected::rejected('id_unavailable', 'Cet identifiant n\'est pas disponible : créez la ligne sous un nouvel identifiant.');
    }

    /**
     * @param array<string, mixed> $room
     * @return array<string, mixed>
     */
    private function creer(SyncContext $ctx, string $table, array $room): array
    {
        $this->verifierColonnesProtegees($ctx, $table, $room, null);
        $this->verifierCles($ctx, $table, $room, null);
        $this->verifierCleLibreDansLaBasePartagee($table, $room);
        $valeurs = $this->codec->toStored($table, $ctx->workspaceId, $room);
        $valeurs['workspace_id'] = $ctx->workspaceId;
        if (DataSchema::isCatalog($table)) {
            $valeurs[DataSchema::CATALOG_SCOPE_COLUMN] = $ctx->workspaceId;
        }
        $valeurs += [
            'created_by' => $ctx->userId,
            'updated_by' => $ctx->userId,
            'created_at' => $ctx->now,
            'updated_at' => $ctx->now,
            'row_version' => 1,
            'deleted' => 0,
            'server_revision' => $ctx->revision,
        ];
        try {
            $this->db->insert($table, $valeurs);
        } catch (\PDOException $e) {
            // Même clé créée au même moment par un autre espace (validé entre la
            // recherche et l'INSERT) : InnoDB n'annule que cette instruction.
            if (Database::isDuplicateKey($e)) {
                throw self::identifiantIndisponible();
            }
            throw $e;
        }
        $ctx->writes++;
        $this->visibility->grantCitations($ctx->workspaceId, $table, $room);
        // Citations créées par cet envoi : elles ne figent pas la fiche citée.
        foreach (Citations::citedBy($table, $room) as [$citee, $id]) {
            $cle = $citee . "\0" . $id;
            $ctx->createdCitations[$cle] = ($ctx->createdCitations[$cle] ?? 0) + 1;
        }
        return ['status' => self::STATUS_APPLIED, 'rowVersion' => 1];
    }

    /**
     * Mise à jour, ou restauration d'une ligne supprimée (deleted = false).
     *
     * @param array<string, mixed> $room
     * @param array<string, mixed> $existante
     * @return array<string, mixed>
     */
    private function mettreAJour(SyncContext $ctx, string $table, array $room, array $existante): array
    {
        $this->verifierColonnesProtegees($ctx, $table, $room, $existante);
        $this->verifierCles($ctx, $table, $room, $existante);
        $valeurs = $this->codec->toStored($table, $ctx->workspaceId, $room);
        $cle = self::cleServeur($table, $existante);
        foreach (array_keys($cle) as $colonne) {
            unset($valeurs[$colonne]); // la clé ne change pas
        }
        self::noterCitationsTouchees($ctx, $table, $existante, true);
        self::noterCitationsTouchees($ctx, $table, $room, false);
        $valeurs += ['deleted' => 0, 'updated_by' => $ctx->userId, 'updated_at' => $ctx->now, 'server_revision' => $ctx->revision];
        $affectations = array_map(static fn (string $c): string => self::q($c) . ' = ?', array_keys($valeurs));
        $affectations[] = '`row_version` = `row_version` + 1';
        $this->db->execute(
            'UPDATE ' . self::q($table) . ' SET ' . implode(', ', $affectations) . ' WHERE ' . self::condition(array_keys($cle)),
            [...array_values($valeurs), ...array_values($cle)]
        );
        $ctx->writes++;
        $this->visibility->grantCitations($ctx->workspaceId, $table, $room);
        return ['status' => self::STATUS_APPLIED, 'rowVersion' => (int) $existante['row_version'] + 1];
    }

    /**
     * Suppression logique, avec cascade sur les liens d'appartenance Room
     * (lignes enfants de l'espace marquées supprimées dans la même révision),
     * SET NULL des références nullables et refus si une référence RESTRICT
     * vivante existe encore.
     *
     * @param array<string, mixed> $existante
     * @return array<string, mixed>
     */
    private function supprimer(SyncContext $ctx, string $table, array $existante): array
    {
        $this->verifierSuppressionProtegee($ctx, $table, $existante, false);

        /** @var array<string, array{table: string, row: array<string, mixed>}> $ensemble lignes supprimées (racine comprise) */
        $racine = self::identifiant($table, $existante);
        $ensemble = [$racine => ['table' => $table, 'row' => $existante]];
        $this->collecterCascade($ctx, $table, $existante, $ensemble);

        $misesANull = [];
        foreach ($ensemble as $id => $element) {
            if ($id !== $racine) {
                if (!in_array($ctx->role, self::rolesFor($element['table']), true)) {
                    throw ChangeRejected::forbidden('cascade_forbidden', 'La suppression entraînerait celle de lignes que votre rôle ne permet pas de modifier.');
                }
                $this->verifierSuppressionProtegee($ctx, $element['table'], $element['row'], true);
            }
            foreach (self::enfants()[$element['table']] ?? [] as ['table' => $enfant, 'fk' => $fk]) {
                if ($fk['ownership']) {
                    continue;
                }
                $action = self::actionSuppression($enfant, $fk);
                if ($action === 'CASCADE') {
                    continue; // lien de référence en CASCADE : lignes déjà dans $ensemble (collecterCascade)
                }
                [$condition, $params] = $this->conditionEnfants($ctx, $enfant, $fk, $element['row']);
                $vivants = $this->db->fetchAll('SELECT * FROM ' . self::q($enfant) . ' WHERE ' . $condition, $params);
                $vivants = array_filter($vivants, static fn (array $l): bool => !isset($ensemble[self::identifiant($enfant, $l)]));
                if ($vivants === []) {
                    continue;
                }
                if ($action === 'RESTRICT') {
                    throw ChangeRejected::rejected('still_referenced', 'Cette ligne est encore utilisée par d\'autres données de l\'espace.');
                }
                if (!in_array($ctx->role, self::rolesFor($enfant), true)) {
                    throw ChangeRejected::forbidden('cascade_forbidden', 'La suppression modifierait des lignes que votre rôle ne permet pas de modifier.');
                }
                $misesANull[] = [$enfant, $fk, $condition, $params];
            }
        }

        foreach ($ensemble as $element) {
            self::noterCitationsTouchees($ctx, $element['table'], $element['row'], true);
            $cle = self::cleServeur($element['table'], $element['row']);
            // Le contenu part avec la ligne : seule la marque de suppression reste (clé et liens).
            $vide = (new DeletedRowScrubber($this->db, $this->codec))->contenuVide($element['table'], $ctx->workspaceId, $element['row']);
            $affectations = implode('', array_map(static fn (string $c): string => self::q($c) . ' = ?, ', array_keys($vide)));
            $this->db->execute(
                'UPDATE ' . self::q($element['table'])
                . ' SET ' . $affectations . '`deleted` = 1, `row_version` = `row_version` + 1, `updated_by` = ?, `updated_at` = ?, `server_revision` = ?'
                . ' WHERE ' . self::condition(array_keys($cle)),
                [...array_values($vide), $ctx->userId, $ctx->now, $ctx->revision, ...array_values($cle)]
            );
        }
        foreach ($misesANull as [$enfant, $fk, $condition, $params]) {
            $nulles = implode(', ', array_map(static fn (string $c): string => self::q($c) . ' = NULL', $fk['columns']));
            $this->db->execute(
                'UPDATE ' . self::q($enfant) . ' SET ' . $nulles
                . ', `row_version` = `row_version` + 1, `updated_by` = ?, `updated_at` = ?, `server_revision` = ?'
                . ' WHERE ' . $condition,
                [$ctx->userId, $ctx->now, $ctx->revision, ...$params]
            );
        }
        $ctx->writes++;
        return ['status' => self::STATUS_APPLIED, 'rowVersion' => (int) $existante['row_version'] + 1];
    }

    /**
     * Ajoute à $ensemble, récursivement, les lignes vivantes de l'espace que
     * Room supprimerait avec $ligne : clés étrangères Room en CASCADE, liens
     * d'appartenance et liens de référence (REFERENCE_FOREIGN_KEYS) compris.
     * La ligne supprimée par la synchronisation est toujours une ligne de
     * l'espace : les lignes de l'espace qui la citent partent avec elle, comme
     * dans Room (un lien vers une équation personnelle supprimée).
     *
     * @param array<string, mixed> $ligne
     * @param array<string, array{table: string, row: array<string, mixed>}> $ensemble
     */
    private function collecterCascade(SyncContext $ctx, string $table, array $ligne, array &$ensemble): void
    {
        foreach (self::enfants()[$table] ?? [] as ['table' => $enfant, 'fk' => $fk]) {
            if (!$fk['ownership'] && self::actionSuppression($enfant, $fk) !== 'CASCADE') {
                continue;
            }
            [$condition, $params] = $this->conditionEnfants($ctx, $enfant, $fk, $ligne);
            foreach ($this->db->fetchAll('SELECT * FROM ' . self::q($enfant) . ' WHERE ' . $condition . ' FOR UPDATE', $params) as $fille) {
                $id = self::identifiant($enfant, $fille);
                if (!isset($ensemble[$id])) {
                    $ensemble[$id] = ['table' => $enfant, 'row' => $fille];
                    $this->collecterCascade($ctx, $enfant, $fille, $ensemble);
                }
            }
        }
    }

    /**
     * Lignes vivantes de l'espace dans $enfant qui citent $parent par $fk.
     *
     * @param array<string, mixed> $fk
     * @param array<string, mixed> $parent ligne serveur
     * @return array{0: string, 1: list<mixed>}
     */
    private function conditionEnfants(SyncContext $ctx, string $enfant, array $fk, array $parent): array
    {
        $colonnes = [DataSchema::scopeColumn($enfant), 'deleted', ...$fk['columns']];
        $params = [$ctx->workspaceId, 0];
        foreach ($fk['referencedColumns'] as $colonne) {
            $params[] = $parent[$colonne];
        }
        return [self::condition($colonnes), $params];
    }

    /**
     * Clés étrangères Room de la ligne (parents vivants) et index uniques Room.
     *
     * @param array<string, mixed> $room
     * @param array<string, mixed>|null $existante null pour une création
     * @throws ChangeRejected
     */
    private function verifierCles(SyncContext $ctx, string $table, array $room, ?array $existante): void
    {
        $meta = RowCodec::meta($table);
        foreach ($meta['foreignKeys'] as $fk) {
            $valeurs = array_map(static fn (string $c): mixed => $room[$c], $fk['columns']);
            if (in_array(null, $valeurs, true)) {
                continue; // comme SQL : une clé étrangère partiellement nulle n'est pas vérifiée
            }
            $parent = $fk['table'];
            $conditions = [self::condition($fk['referencedColumns']), '`deleted` = 0'];
            $params = $valeurs;
            $verrou = ' LOCK IN SHARE MODE';
            if ($fk['ownership'] || !DataSchema::isCatalog($parent)) {
                $conditions[] = self::q(DataSchema::scopeColumn($parent)) . ' = ?';
            } else {
                // Fiche citée du catalogue : partagée ou personnelle de CET espace.
                // Lecture sans verrou : une fiche partagée ne change que par
                // l'import, qui ne la supprime jamais physiquement (la clé
                // étrangère de la base garde la ligne) ; une fiche personnelle
                // de l'espace ne change que par un envoi de l'espace, déjà
                // sérialisé par le compteur de révision. Un verrou partagé
                // attendrait ici la fin d'un import qui l'a relue. Une fiche de
                // groupe (personnelle d'un AUTRE espace, autre compteur) est,
                // elle, lue avec un verrou partagé par isCitable().
                $conditions[] = '(`workspace_id` IS NULL OR `workspace_id` = ?)';
                $verrou = '';
            }
            $params[] = $ctx->workspaceId;
            $trouve = $this->db->fetchValue(
                'SELECT 1 FROM ' . self::q($parent) . ' WHERE ' . implode(' AND ', $conditions) . ' LIMIT 1' . $verrou,
                $params
            );
            if ($trouve === null && !$fk['ownership'] && DataSchema::isCatalog($parent) && count($valeurs) === 1
                && $this->visibility->isCitable($ctx->workspaceId, $parent, (string) $valeurs[0])) {
                // Fiche personnelle d'un autre espace, lisible par celui-ci à travers
                // un groupe (partagée, ou retirée mais encore citée par l'espace).
                $trouve = 1;
            }
            if ($trouve === null && $fk['ownership'] && DataSchema::isCatalog($parent) && $this->db->fetchValue(
                'SELECT 1 FROM ' . self::q($parent) . ' WHERE ' . self::condition($fk['referencedColumns']) . ' AND `workspace_id` IS NULL LIMIT 1',
                $valeurs
            ) !== null) {
                // Ligne enfant d'une fiche de la base partagée (fiche personnelle
                // acceptée qui a changé de propriétaire, par exemple) : lecture seule.
                throw ChangeRejected::readOnly();
            }
            if ($trouve === null) {
                throw $fk['ownership']
                    ? ChangeRejected::rejected('parent_missing', sprintf('Ligne parente absente ou supprimée (%s).', $parent))
                    : ChangeRejected::rejected('reference_missing', sprintf('Fiche citée introuvable dans cet espace ou la base partagée (%s).', $parent));
            }
        }
        foreach ($meta['uniqueIndices'] as $colonnes) {
            $valeurs = array_map(static fn (string $c): mixed => $room[$c], $colonnes);
            if (in_array(null, $valeurs, true)) {
                continue;
            }
            // Lignes vivantes seulement (Room supprime physiquement) ; pour le
            // catalogue, les lignes partagées comptent aussi : dans la base Room
            // du client, partagé et personnel partagent la même contrainte.
            $portee = self::q(DataSchema::scopeColumn($table));
            $sql = 'SELECT 1 FROM ' . self::q($table) . ' WHERE '
                . (DataSchema::isCatalog($table) ? $portee . ' IN (?, \'\')' : $portee . ' = ?')
                . ' AND `deleted` = 0 AND ' . self::condition($colonnes);
            $params = [$ctx->workspaceId, ...$valeurs];
            if ($existante !== null) {
                $cle = self::cleServeur($table, $existante);
                $sql .= ' AND NOT (' . self::condition(array_keys($cle)) . ')';
                array_push($params, ...array_values($cle));
            }
            if ($this->db->fetchValue($sql . ' LIMIT 1', $params) !== null) {
                throw ChangeRejected::rejected(
                    'unique_violation',
                    sprintf('Une autre ligne de l\'espace ou de la base partagée a déjà ces valeurs (%s : %s).', $table, implode(', ', $colonnes))
                );
            }
        }
    }

    /**
     * Clé à portée du catalogue (CUSTOM_NUTRIENTS.label, HTML_SECTIONS.id…) :
     * une création personnelle ne reprend pas la clé d'une ligne partagée
     * vivante (une seule clé primaire dans la base Room du client).
     *
     * @param array<string, mixed> $room
     * @throws ChangeRejected
     */
    private function verifierCleLibreDansLaBasePartagee(string $table, array $room): void
    {
        $meta = RowCodec::meta($table);
        if (!DataSchema::isCatalog($table) || !in_array(DataSchema::CATALOG_SCOPE_COLUMN, $meta['serverPrimaryKey'], true)) {
            return;
        }
        $colonnes = array_values(array_diff($meta['serverPrimaryKey'], [DataSchema::CATALOG_SCOPE_COLUMN]));
        $partagee = $this->db->fetchValue(
            'SELECT 1 FROM ' . self::q($table) . ' WHERE `workspace_scope` = \'\' AND `deleted` = 0 AND ' . self::condition($colonnes) . ' LIMIT 1',
            array_map(static fn (string $c): mixed => $room[$c], $colonnes)
        );
        if ($partagee !== null) {
            throw ChangeRejected::rejected(
                'id_unavailable',
                'Cet identifiant est celui d\'une fiche de la base partagée : créez la fiche sous un autre identifiant.'
            );
        }
    }

    /**
     * Un assistant ne remplit ni ne change le compte rendu et la prescription
     * (une valeur vide peut prendre une autre écriture du vide : null, '', '[]').
     *
     * @param array<string, mixed> $room
     * @param array<string, mixed>|null $existante
     * @throws ChangeRejected
     */
    private function verifierColonnesProtegees(SyncContext $ctx, string $table, array $room, ?array $existante): void
    {
        $protegees = self::protectedColumns($table);
        if ($protegees === [] || $ctx->role !== Role::ASSISTANT) {
            return;
        }
        $serveur = $existante === null ? null : $this->codec->fromStored($table, $existante);
        // Rattacher à un autre animal une consultation rédigée, ou qui porte une ration,
        // déplacerait le compte rendu et la prescription du vétérinaire : refusé aussi.
        if ($serveur !== null && $room['idAnim'] !== $serveur['idAnim']) {
            $redigee = false;
            foreach ($protegees as $colonne) {
                $redigee = $redigee || !self::protegeeVide($serveur[$colonne]);
            }
            $redigee = $redigee || $this->db->fetchValue(
                'SELECT 1 FROM `RATIONS` WHERE `idConsult` = ? AND `workspace_id` = ? AND `deleted` = 0 LIMIT 1',
                [(string) $serveur['uuid'], $ctx->workspaceId]
            ) !== null;
            if ($redigee) {
                throw ChangeRejected::forbidden(
                    'protected_column',
                    'Seul un vétérinaire rattache à un autre animal une consultation rédigée ou qui porte une ration.'
                );
            }
        }
        foreach ($protegees as $colonne) {
            $permise = $serveur === null
                ? self::protegeeVide($room[$colonne])
                : $room[$colonne] === $serveur[$colonne]
                    || (self::protegeeVide($room[$colonne]) && self::protegeeVide($serveur[$colonne]));
            if (!$permise) {
                throw ChangeRejected::forbidden(
                    'protected_column',
                    'Le compte rendu et la prescription sont réservés aux vétérinaires.'
                );
            }
        }
    }

    /**
     * Colonne protégée sans contenu : null, texte vide, ou liste JSON vide
     * (« [] » : les applications écrivent ainsi les listes de la prescription).
     */
    private static function protegeeVide(mixed $valeur): bool
    {
        return $valeur === null || (is_string($valeur) && in_array(trim($valeur), ['', '[]'], true));
    }

    /**
     * Un assistant ne supprime pas une consultation qui a un compte rendu ou
     * une prescription (directement ou par cascade).
     *
     * @param array<string, mixed> $ligne
     * @throws ChangeRejected
     */
    private function verifierSuppressionProtegee(SyncContext $ctx, string $table, array $ligne, bool $cascade): void
    {
        $protegees = self::protectedColumns($table);
        if ($protegees === [] || $ctx->role !== Role::ASSISTANT) {
            return;
        }
        $serveur = $this->codec->fromStored($table, $ligne);
        foreach ($protegees as $colonne) {
            if (!self::protegeeVide($serveur[$colonne])) {
                throw ChangeRejected::forbidden(
                    $cascade ? 'cascade_forbidden' : 'protected_column',
                    'Le compte rendu et la prescription sont réservés aux vétérinaires : suppression refusée.'
                );
            }
        }
    }

    /**
     * Action effective d'une clé étrangère Room à la suppression du parent :
     * CASCADE (appartenance ou référence), SET NULL (colonnes nullables) ou
     * RESTRICT (SET NULL sur une colonne NOT NULL, RESTRICT, NO ACTION).
     *
     * @param array<string, mixed> $fk
     */
    private static function actionSuppression(string $enfant, array $fk): string
    {
        $action = $fk['onDelete'];
        if ($action === 'CASCADE') {
            return 'CASCADE';
        }
        if ($action === 'SET NULL') {
            foreach ($fk['columns'] as $colonne) {
                if (!RoomTables::TABLES[$enfant]['columns'][$colonne]['nullable']) {
                    return 'RESTRICT';
                }
            }
            return 'SET NULL';
        }
        return 'RESTRICT';
    }

    /**
     * Ligne serveur au format d'échange (pull, serverRow d'un conflit, fiches
     * de groupe de GET …/catalog/visible).
     *
     * @param array<string, mixed> $ligne
     * @return array<string, mixed>
     */
    public function changeOf(string $table, array $ligne): array
    {
        $change = [
            'table' => $table,
            'row' => $this->codec->fromStored($table, $ligne),
            'deleted' => (int) $ligne['deleted'] === 1,
            'rowVersion' => (int) $ligne['row_version'],
            'revision' => (int) $ligne['server_revision'],
            'updatedAt' => self::iso((string) $ligne['updated_at']),
        ];
        if (Fiches::isVersioned($table)) {
            // Colonnes serveur de la fiche versionnée, HORS de « row » (qui garde
            // exactement les colonnes Room) : version, dépréciation, remplaçante.
            $change['server'] = [
                'version' => (int) $ligne['version'],
                'deprecated' => (int) $ligne['deprecated'] !== 0,
                'remplacePar' => $ligne['remplacePar'] === null ? null : (string) $ligne['remplacePar'],
            ];
        }
        return $change;
    }

    /** @param array<int, array<string, mixed>> $resultats */
    private static function refusDansLeLot(array $resultats): bool
    {
        foreach ($resultats as $r) {
            if (($r['status'] ?? null) !== self::STATUS_APPLIED) {
                return true;
            }
        }
        return false;
    }

    /**
     * Résultats d'un lot tout ou rien annulé : les refus et conflits restent,
     * les modifications appliquées deviennent « not_applied ».
     *
     * @param array<int, array<string, mixed>> $resultats
     * @return list<array<string, mixed>>
     */
    private static function annulerLot(array $resultats): array
    {
        $annules = [];
        foreach ($resultats as $index => $r) {
            $annules[] = ($r['status'] ?? null) === self::STATUS_APPLIED
                ? [
                    'index' => $index,
                    'status' => self::STATUS_NOT_APPLIED,
                    'error' => ['code' => 'batch_rolled_back', 'message' => 'Envoi tout ou rien : modification annulée avec le lot.'],
                ]
                : $r;
        }
        return $annules;
    }

    /** @return array<string, mixed> */
    private static function resultatRefus(int $index, ChangeRejected $e): array
    {
        return [
            'index' => $index,
            'status' => $e->status,
            'error' => ['code' => $e->errorCode, 'message' => $e->getMessage()],
        ];
    }

    /**
     * Clés étrangères Room entrantes, par table parente.
     *
     * @return array<string, list<array{table: string, fk: array<string, mixed>}>>
     */
    private static function enfants(): array
    {
        if (self::$enfants === null) {
            $enfants = [];
            foreach (RoomTables::ORDER as $table) {
                foreach (RoomTables::TABLES[$table]['foreignKeys'] as $fk) {
                    $enfants[$fk['table']][] = ['table' => $table, 'fk' => $fk];
                }
            }
            self::$enfants = $enfants;
        }
        return self::$enfants;
    }

    /**
     * Valeurs de la clé primaire serveur d'une ligne lue en base.
     *
     * @param array<string, mixed> $ligne
     * @return array<string, mixed>
     */
    private static function cleServeur(string $table, array $ligne): array
    {
        $cle = [];
        foreach (RoomTables::TABLES[$table]['serverPrimaryKey'] as $colonne) {
            $cle[$colonne] = $ligne[$colonne];
        }
        return $cle;
    }

    /** @param array<string, mixed> $ligne */
    private static function identifiant(string $table, array $ligne): string
    {
        return $table . "\0" . self::cleTexte($table, $ligne);
    }

    /** @param array<string, mixed> $ligne */
    private static function cleTexte(string $table, array $ligne): string
    {
        return implode("\0", array_map('strval', self::cleServeur($table, $ligne)));
    }

    /** @param list<string> $colonnes */
    private static function condition(array $colonnes): string
    {
        return implode(' AND ', array_map(static fn (string $c): string => self::q($c) . ' = ?', $colonnes));
    }

    private static function q(string $nom): string
    {
        return '`' . str_replace('`', '``', $nom) . '`';
    }

    /** DATETIME(3) de la base → ISO 8601 UTC à la milliseconde. */
    private static function iso(string $valeur): string
    {
        return (new \DateTimeImmutable($valeur, new \DateTimeZone('UTC')))->format('Y-m-d\TH:i:s.v\Z');
    }
}
