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
 * Choix : la liste des fiches de groupe est renvoyée ENTIÈRE quand elle a
 * changé, et non par révision : elle mêle des fiches de plusieurs espaces
 * propriétaires (chacun sa suite de révisions), et elle change aussi sans
 * aucune écriture de ligne (partage ajouté ou arrêté, invitation acceptée,
 * départ d'un groupe). Son empreinte (fingerprint()) se calcule sans lire
 * les lignes des fiches, à partir de leurs seuls agrégats (nombre de lignes,
 * révision la plus haute), et sert d'ETag et de paramètre « since » : liste
 * inchangée, rien n'est lu ni renvoyé ; une écriture du propriétaire hors de
 * ses fiches partagées (consultation, pesée) ne la change pas. Liste changée :
 * les lignes sont écrites dans un fichier temporaire pendant la transaction de
 * lecture (mémoire bornée quelle que soit la taille des bases partagées avec
 * l'espace : une école, des dizaines de milliers de lignes), puis envoyées
 * après sa fin : un client lent ne tient ni la vue de lecture ni le curseur.
 */
final class GroupCatalog
{
    /** Identifiants par requête IN (…). */
    private const PAQUET = 500;

    /** Taille des morceaux de la réponse en flux (octets). */
    private const TAILLE_MORCEAU = 65536;

    /** Au-delà, le fichier temporaire de la réponse passe de la mémoire au disque (octets). */
    private const MEMOIRE_TEMPORAIRE = 2097152;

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
     * Empreinte de ce que writeVisible() écrirait, calculée sans lire les lignes
     * des fiches : liste des fiches lisibles (propriétaire, table, accès,
     * groupes), pour chaque table de ces fiches (lignes enfants comprises) et
     * chaque propriétaire le nombre de lignes, de lignes supprimées et la
     * révision la plus haute (toute écriture d'une ligne d'une fiche la fait
     * avancer), nom affiché des propriétaires et des groupes. Elle ne change
     * que si le contenu renvoyé peut changer : une écriture du propriétaire
     * hors de ses fiches visibles (consultation, pesée) ne la touche pas.
     */
    public function fingerprint(Membership $membre): string
    {
        return $this->db->transaction(fn (): string => $this->empreinte($this->visibility->readableFiches($membre->workspaceId)));
    }

    /**
     * Fiches d'autres espaces lisibles par l'espace (voir visibleFile()),
     * envoyées par morceaux à $ecrire une fois la transaction de lecture finie.
     *
     * @param callable(string): void $ecrire
     */
    public function writeVisible(Membership $membre, callable $ecrire): void
    {
        $fichier = $this->visibleFile($membre);
        try {
            self::envoyerFichier($fichier, $ecrire);
        } finally {
            fclose($fichier);
        }
    }

    /**
     * Envoie le contenu de $fichier (depuis le début) par morceaux.
     *
     * @param resource $fichier
     * @param callable(string): void $ecrire
     */
    public static function envoyerFichier($fichier, callable $ecrire): void
    {
        rewind($fichier);
        while (!feof($fichier)) {
            $morceau = fread($fichier, self::TAILLE_MORCEAU);
            if ($morceau === false) {
                throw new \RuntimeException('Lecture du fichier temporaire impossible.');
            }
            if ($morceau !== '') {
                $ecrire($morceau);
            }
        }
    }

    /**
     * Fiches d'autres espaces lisibles par l'espace, au format des lignes de
     * la synchronisation (lecture seule), avec leur propriétaire, écrites dans
     * un fichier temporaire (php://temp : en mémoire jusqu'à 2 Mo, puis sur
     * disque) que l'appelant envoie puis ferme :
     *
     *   {"unchanged": false, "fingerprint": "…", "changes": [ … ],
     *    "fiches": [ … ], "owners": [ … ], "groups": [ … ]}
     *
     * Rien n'est gardé en mémoire que la liste des fiches lisibles : les lignes
     * sont lues table par table dans l'ordre topologique (RoomTables::ORDER :
     * la ligne principale d'une fiche avant ses lignes enfants), par paquets
     * d'identifiants et requête non tamponnée, encodées et écrites aussitôt.
     * Une transaction : toutes les lectures voient le même instantané ; elle se
     * termine avant l'envoi (un client lent ne garde ni la vue de lecture, qui
     * retarde la purge InnoDB, ni le curseur, coupé par net_write_timeout).
     *
     * @param string $empreinte reçoit l'empreinte du contenu écrit (ETag)
     * @return resource
     */
    public function visibleFile(Membership $membre, string &$empreinte = '')
    {
        $fichier = fopen('php://temp/maxmemory:' . self::MEMOIRE_TEMPORAIRE, 'w+b');
        if ($fichier === false) {
            throw new \RuntimeException('Fichier temporaire impossible à créer.');
        }
        try {
            $empreinte = $this->ecrireVisible($membre, static function (string $texte) use ($fichier): void {
                if (fwrite($fichier, $texte) !== strlen($texte)) {
                    throw new \RuntimeException('Écriture du fichier temporaire impossible (disque plein ?).');
                }
            });
        } catch (\Throwable $e) {
            fclose($fichier);
            throw $e;
        }
        return $fichier;
    }

    /**
     * @param callable(string): void $ecrire
     * @return string empreinte du contenu écrit
     */
    private function ecrireVisible(Membership $membre, callable $ecrire): string
    {
        $tampon = '';
        $sortie = static function (string $texte, bool $vider = false) use (&$tampon, $ecrire): void {
            $tampon .= $texte;
            if ($vider || strlen($tampon) >= self::TAILLE_MORCEAU) {
                if ($tampon !== '') {
                    $ecrire($tampon);
                }
                $tampon = '';
            }
        };
        return $this->db->transaction(function () use ($membre, $sortie): string {
            $lisibles = $this->visibility->readableFiches($membre->workspaceId);
            $empreinte = $this->empreinte($lisibles);
            $sortie('{"unchanged": false, "fingerprint": ' . CatalogSnapshots::json($empreinte) . ', "changes": [');

            $parTable = self::parTable($lisibles);

            $proprietaires = [];
            foreach ($lisibles as $f) {
                $proprietaires[$f['owner']] ??= $this->groups->espaceAffiche($f['owner']);
            }
            ksort($proprietaires, SORT_STRING);

            /** @var array<string, bool> $racines « table\0identifiant » => fiche remplacée ou retirée */
            $racines = [];
            $premiere = true;
            foreach (RoomTables::ORDER as $t) {
                foreach ($this->sources($t, array_keys($parTable)) as [$tableFiche, $lien]) {
                    foreach ($parTable[$tableFiche] as $proprietaire => $ids) {
                        $proprietaire = (string) $proprietaire;
                        // Propriétaire « groupe » : fiche personnelle d'un autre espace, en lecture seule.
                        $titulaire = ['kind' => 'group', 'workspaceId' => $proprietaire, 'name' => $proprietaires[$proprietaire]['name']];
                        foreach (array_chunk($ids, self::PAQUET) as $paquet) {
                            foreach ($this->lignes($t, $lien, $proprietaire, $paquet) as $ligne) {
                                $fiche = $tableFiche . "\0" . (string) $ligne[$lien];
                                $change = $this->sync->changeOf($t, $ligne);
                                if ($t === $tableFiche) {
                                    $racines[$fiche] = (bool) ($change['server']['deprecated'] ?? false);
                                }
                                $change += ['owner' => $titulaire, 'access' => $lisibles[$fiche]['access']];
                                $sortie(($premiere ? "\n" : ",\n") . CatalogSnapshots::json($change));
                                $premiere = false;
                            }
                        }
                    }
                }
            }

            $sortie('], "fiches": [');
            $groupes = [];
            $premiere = true;
            foreach ($lisibles as $cle => $f) {
                if (!isset($racines[$cle])) {
                    continue;
                }
                foreach ($f['groups'] as $g) {
                    $groupes[$g] ??= ['id' => $g, 'name' => $this->groups->nom($g)];
                }
                $sortie(($premiere ? "\n" : ",\n") . CatalogSnapshots::json([
                    'table' => $f['table'],
                    'rowId' => $f['id'],
                    'ownerWorkspaceId' => $f['owner'],
                    'access' => $f['access'],
                    'groups' => $f['groups'],
                    // Proposée dans les listes : partagée, à jour (ni remplacée ni retirée).
                    'listed' => $f['access'] === GroupVisibility::ACCESS_SHARED && !$racines[$cle],
                ]));
                $premiere = false;
            }
            ksort($groupes, SORT_STRING);
            $sortie('], "owners": ' . CatalogSnapshots::json(array_values($proprietaires))
                . ', "groups": ' . CatalogSnapshots::json(array_values($groupes)) . "}\n", true);
            return $empreinte;
        });
    }

    /**
     * Identifiants des fiches lisibles par table de fiche et propriétaire, triés.
     *
     * @param array<string, array{table: string, id: string, owner: string, access: string, groups: list<string>}> $lisibles
     * @return array<string, array<string, list<string>>>
     */
    private static function parTable(array $lisibles): array
    {
        $parTable = [];
        foreach ($lisibles as $f) {
            $parTable[$f['table']][$f['owner']][] = $f['id'];
        }
        foreach ($parTable as &$parProprietaire) {
            ksort($parProprietaire, SORT_STRING);
            foreach ($parProprietaire as &$ids) {
                sort($ids, SORT_STRING);
            }
            unset($ids);
        }
        unset($parProprietaire);
        ksort($parTable, SORT_STRING);
        return $parTable;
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
        $etat = ['format' => 2, 'fiches' => array_values($lisibles), 'rows' => [], 'owners' => [], 'groups' => []];
        // Agrégats des lignes des seules fiches visibles (suppressions logiques
        // comprises : une ligne supprimée avance la révision) ; aucune ligne lue.
        foreach (self::parTable($lisibles) as $tableFiche => $parProprietaire) {
            foreach ([$tableFiche, ...Fiches::childTables($tableFiche)] as $t) {
                $lien = $this->sources($t, [$tableFiche])[0][1] ?? null;
                if ($lien === null) {
                    continue;
                }
                foreach ($parProprietaire as $proprietaire => $ids) {
                    foreach (array_chunk($ids, self::PAQUET) as $paquet) {
                        $a = $this->db->fetchOne(
                            'SELECT COUNT(*) AS n, COALESCE(SUM(`deleted`), 0) AS supprimees, COALESCE(MAX(`server_revision`), 0) AS revision FROM '
                            . self::q($t) . ' WHERE `workspace_scope` = ? AND ' . self::q($lien)
                            . ' IN (' . implode(', ', array_fill(0, count($paquet), '?')) . ')',
                            [(string) $proprietaire, ...$paquet]
                        ) ?? ['n' => 0, 'supprimees' => 0, 'revision' => 0];
                        $etat['rows'][] = [$tableFiche, $t, (string) $proprietaire, (int) $a['n'], (int) $a['supprimees'], (int) $a['revision']];
                    }
                }
            }
        }
        foreach (array_keys($proprietaires) as $p) {
            $etat['owners'][] = [$p, $this->groups->espaceAffiche((string) $p)];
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
     * Origines des lignes de la table $table dans les fiches lisibles :
     * [table de la fiche, colonne qui porte l'identifiant de la fiche] ;
     * la table elle-même (ligne principale) et chaque fiche dont elle est une
     * table enfant (clé étrangère d'appartenance).
     *
     * @param list<string> $tablesFiches tables des fiches lisibles
     * @return list<array{0: string, 1: string}>
     */
    private function sources(string $table, array $tablesFiches): array
    {
        $sources = [];
        foreach ($tablesFiches as $tableFiche) {
            if ($tableFiche === $table) {
                $sources[] = [$table, Fiches::idColumn($table)];
                continue;
            }
            if (!in_array($table, Fiches::childTables($tableFiche), true)) {
                continue;
            }
            foreach (RowCodec::meta($table)['foreignKeys'] as $fk) {
                if ($fk['ownership'] && $fk['table'] === $tableFiche) {
                    $sources[] = [$tableFiche, $fk['columns'][0]];
                    break;
                }
            }
        }
        return $sources;
    }

    /**
     * Lignes stockées vivantes d'une table pour un paquet de fiches d'un
     * propriétaire (ligne principale, dépréciée comprise, ou lignes enfants),
     * en flux (requête non tamponnée : rien d'autre ne doit être lu pendant
     * le parcours).
     *
     * @param list<string> $ids
     * @return \Generator<int, array<string, mixed>>
     */
    private function lignes(string $table, string $lien, string $proprietaire, array $ids): \Generator
    {
        $ordre = implode(', ', array_map(self::q(...), [$lien, ...RowCodec::meta($table)['serverPrimaryKey']]));
        yield from $this->db->stream(
            'SELECT * FROM ' . self::q($table) . ' WHERE `workspace_scope` = ? AND `deleted` = 0 AND ' . self::q($lien)
            . ' IN (' . implode(', ', array_fill(0, count($ids), '?')) . ') ORDER BY ' . $ordre,
            [$proprietaire, ...$ids]
        );
    }

    private static function q(string $nom): string
    {
        return '`' . str_replace('`', '``', $nom) . '`';
    }
}
