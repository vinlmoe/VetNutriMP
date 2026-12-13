<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Clock;
use VetNutri\Support\Uuid;
use VetNutri\Sync\RowCodec;
use VetNutri\Sync\SyncService;
use VetNutri\Workspace\Membership;
use VetNutri\Workspace\Revisions;

/**
 * Fiches de groupe vues par un espace (GET /workspaces/{id}/catalog/visible)
 * et « Dupliquer dans ma base » (POST /workspaces/{id}/catalog/duplicate).
 *
 * Choix : la liste des fiches de groupe est renvoyée ENTIÈRE à chaque fois,
 * avec une empreinte (sha256 du contenu), et non par révision : elle mêle
 * des fiches de plusieurs espaces propriétaires (chacun sa suite de
 * révisions), et elle change aussi sans aucune écriture de ligne (partage
 * ajouté ou arrêté, invitation acceptée, départ d'un groupe). L'empreinte
 * sert d'ETag et de paramètre « since » : contenu inchangé, rien n'est
 * renvoyé. Les bases personnelles sont petites devant la base partagée.
 */
final class GroupCatalog
{
    /** Identifiants par requête IN (…). */
    private const PAQUET = 500;

    public function __construct(
        private readonly Database $db,
        private readonly GroupVisibility $visibility,
        private readonly Fiches $fiches,
        private readonly SyncService $sync,
        private readonly CatalogGroups $groups,
        private readonly Revisions $revisions,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Empreinte de ce que visible() renverrait, calculée sans lire les lignes
     * des fiches : liste des fiches lisibles (propriétaire, table, accès,
     * groupes), révision courante de chaque propriétaire (toute écriture de
     * ses fiches la fait avancer), nom affiché des propriétaires et des
     * groupes. Elle change dès que le contenu change (parfois sans qu'il
     * change : écriture d'une autre donnée du propriétaire).
     */
    public function fingerprint(Membership $membre): string
    {
        return $this->db->transaction(fn (): string => $this->empreinte($this->visibility->readableFiches($membre->workspaceId)));
    }

    /**
     * Fiches d'autres espaces lisibles par l'espace, au format des lignes de
     * la synchronisation (lecture seule), avec leur propriétaire.
     *
     * @return array{fingerprint: string, owners: list<array<string, mixed>>, groups: list<array<string, mixed>>, fiches: list<array<string, mixed>>, changes: list<array<string, mixed>>}
     */
    public function visible(Membership $membre): array
    {
        // Une transaction : toutes les lectures voient le même instantané.
        return $this->db->transaction(function () use ($membre): array {
            $lisibles = $this->visibility->readableFiches($membre->workspaceId);
            $empreinte = $this->empreinte($lisibles);

            /** @var array<string, array<string, list<string>>> $parProprietaire propriétaire => table => identifiants */
            $parProprietaire = [];
            foreach ($lisibles as $f) {
                $parProprietaire[$f['owner']][$f['table']][] = $f['id'];
            }
            ksort($parProprietaire);

            $rangs = array_flip(RoomTables::ORDER);
            $proprietaires = [];
            $changements = [];
            $racines = [];
            foreach ($parProprietaire as $proprietaire => $parTable) {
                $proprietaire = (string) $proprietaire;
                $proprietaires[$proprietaire] = $this->groups->espaceAffiche($proprietaire);
                // Propriétaire « groupe » : fiche personnelle d'un autre espace, en lecture seule.
                $titulaire = [
                    'kind' => 'group',
                    'workspaceId' => $proprietaire,
                    'name' => $proprietaires[$proprietaire]['name'],
                ];
                foreach ($parTable as $table => $ids) {
                    foreach (array_chunk($ids, self::PAQUET) as $paquet) {
                        foreach ($this->lignesDe($table, $proprietaire, $paquet) as [$t, $ligne, $fiche]) {
                            $change = $this->sync->changeOf($t, $ligne);
                            $acces = $lisibles[$table . "\0" . $fiche]['access'];
                            if ($t === $table) {
                                $racines[$table . "\0" . $fiche] = $change;
                            }
                            $changements[] = [
                                'tri' => [$rangs[$t], self::cle($t, $change['row'])],
                                'change' => $change + ['owner' => $titulaire, 'access' => $acces],
                            ];
                        }
                    }
                }
            }
            usort($changements, static fn (array $a, array $b): int => $a['tri'] <=> $b['tri']);

            $groupes = [];
            $liste = [];
            foreach ($lisibles as $cle => $f) {
                $racine = $racines[$cle] ?? null;
                if ($racine === null) {
                    continue;
                }
                foreach ($f['groups'] as $g) {
                    $groupes[$g] ??= ['id' => $g, 'name' => $this->groups->nom($g)];
                }
                $liste[] = [
                    'table' => $f['table'],
                    'rowId' => $f['id'],
                    'ownerWorkspaceId' => $f['owner'],
                    'access' => $f['access'],
                    'groups' => $f['groups'],
                    // Proposée dans les listes : partagée, à jour (ni remplacée ni retirée).
                    'listed' => $f['access'] === GroupVisibility::ACCESS_SHARED && !($racine['server']['deprecated'] ?? false),
                ];
            }
            ksort($groupes);
            $resultat = [
                'owners' => array_values($proprietaires),
                'groups' => array_values($groupes),
                'fiches' => $liste,
                'changes' => array_column($changements, 'change'),
            ];
            return ['fingerprint' => $empreinte] + $resultat;
        });
    }

    /** @param array<string, array{table: string, id: string, owner: string, access: string, groups: list<string>}> $lisibles */
    private function empreinte(array $lisibles): string
    {
        $proprietaires = [];
        $groupes = [];
        foreach ($lisibles as $f) {
            $proprietaires[$f['owner']] = true;
            foreach ($f['groups'] as $g) {
                $groupes[$g] = true;
            }
        }
        ksort($proprietaires, SORT_STRING);
        ksort($groupes, SORT_STRING);
        $etat = ['format' => 1, 'fiches' => array_values($lisibles), 'owners' => [], 'groups' => []];
        foreach (array_keys($proprietaires) as $p) {
            $etat['owners'][] = [$p, $this->revisions->current((string) $p), $this->groups->espaceAffiche((string) $p)];
        }
        foreach (array_keys($groupes) as $g) {
            $etat['groups'][] = [$g, $this->groups->nom((string) $g)];
        }
        return hash('sha256', CatalogSnapshots::json($etat));
    }

    /**
     * Copie personnelle d'une fiche partagée ou d'une fiche de groupe lisible
     * par l'espace : nouvel identifiant, version 1, lignes enfants copiées,
     * dans une révision de l'espace (elle arrive par la synchronisation).
     *
     * @return array{id: string, table: string, source: string, revision: int}
     */
    public function duplicate(Membership $membre, string $table, string $rowId): array
    {
        $espace = $membre->workspaceId;
        try {
            return $this->db->transactionWithRetry(function () use ($membre, $espace, $table, $rowId): array {
                $fiche = $this->source($espace, $table, $rowId);
                $revision = $this->revisions->next($espace);
                $nouvelId = $this->nouvelId($espace, $table, $rowId);
                $copie = Fiches::rewrite($fiche, $nouvelId, 1);
                $this->fiches->checkReferences($copie, $espace);
                $maintenant = $this->clock->now()->setTimezone(new \DateTimeZone('UTC'))->format('Y-m-d H:i:s.v');
                $this->fiches->insert($copie, $espace, 1, $membre->userId, $revision, $maintenant);
                foreach ($copie['rows'] as $t => $lignes) {
                    foreach ($lignes as $room) {
                        $this->visibility->grantCitations($espace, $t, $room);
                    }
                }
                return ['id' => $nouvelId, 'table' => $table, 'source' => $rowId, 'revision' => $revision];
            }, Database::READ_COMMITTED);
        } catch (\PDOException $e) {
            if (Database::isDeadlock($e) || Database::isLockWaitTimeout($e)) {
                throw new ApiException(503, 'server_busy', 'Le serveur est occupé : réessayez dans quelques instants.', [], ['Retry-After' => '5']);
            }
            throw $e;
        }
    }

    /**
     * Fiche à dupliquer : partagée (base partagée) ou de groupe lisible par
     * l'espace, racine vivante. 404 sinon (sans dire si elle existe ailleurs).
     *
     * @return array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>}
     */
    private function source(string $espace, string $table, string $rowId): array
    {
        $partagee = $this->fiches->read($table, $rowId, '');
        if ($partagee !== null && $partagee['root']['workspace_id'] === null && (int) $partagee['root']['deleted'] === 0) {
            return $partagee['fiche'];
        }
        $lisible = $this->visibility->readableFiches($espace)[$table . "\0" . $rowId] ?? null;
        if ($lisible !== null) {
            $lue = $this->fiches->read($table, $rowId, $lisible['owner']);
            if ($lue !== null && (int) $lue['root']['deleted'] === 0) {
                return $lue['fiche'];
            }
        }
        throw ApiException::notFound('fiche_not_found', 'Fiche introuvable dans la base partagée ou vos groupes.');
    }

    /**
     * uuid v4 ; nutriment personnalisé : son étiquette si elle est libre pour
     * l'espace (Fiches::labelAvailable), sinon « <ÉTIQUETTE>_V<n> ».
     */
    private function nouvelId(string $espace, string $table, string $rowId): string
    {
        if ($table !== 'CUSTOM_NUTRIENTS') {
            return Uuid::v4();
        }
        return $this->fiches->labelAvailable($rowId, $espace) ? $rowId : $this->fiches->newId($table, $rowId, 2, $espace);
    }

    /**
     * Lignes stockées d'un paquet de fiches d'un propriétaire : ligne
     * principale (dépréciée comprise) et lignes enfants vivantes.
     *
     * @param list<string> $ids
     * @return list<array{0: string, 1: array<string, mixed>, 2: string}> [table, ligne, identifiant de la fiche]
     */
    private function lignesDe(string $table, string $proprietaire, array $ids): array
    {
        $resultat = [];
        $marques = implode(', ', array_fill(0, count($ids), '?'));
        $colonne = Fiches::idColumn($table);
        foreach ($this->db->fetchAll(
            'SELECT * FROM ' . self::q($table) . ' WHERE `workspace_scope` = ? AND `deleted` = 0 AND ' . self::q($colonne) . ' IN (' . $marques . ')',
            [$proprietaire, ...$ids]
        ) as $ligne) {
            $resultat[] = [$table, $ligne, (string) $ligne[$colonne]];
        }
        foreach (Fiches::childTables($table) as $enfant) {
            $lien = null;
            foreach (RowCodec::meta($enfant)['foreignKeys'] as $fk) {
                if ($fk['ownership'] && $fk['table'] === $table) {
                    $lien = $fk['columns'][0];
                }
            }
            if ($lien === null) {
                continue;
            }
            foreach ($this->db->fetchAll(
                'SELECT * FROM ' . self::q($enfant) . ' WHERE `workspace_scope` = ? AND `deleted` = 0 AND ' . self::q($lien) . ' IN (' . $marques . ')',
                [$proprietaire, ...$ids]
            ) as $ligne) {
                $resultat[] = [$enfant, $ligne, (string) $ligne[$lien]];
            }
        }
        return $resultat;
    }

    /** @param array<string, mixed> $room */
    private static function cle(string $table, array $room): string
    {
        return CatalogSnapshots::json(array_map(static fn (string $c): mixed => $room[$c] ?? null, RowCodec::meta($table)['syncKey']));
    }

    private static function q(string $nom): string
    {
        return '`' . str_replace('`', '``', $nom) . '`';
    }
}
