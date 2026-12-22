<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Uuid;
use VetNutri\Sync\ChangeRejected;
use VetNutri\Sync\RowCodec;

/**
 * Fiches versionnées du catalogue (DataSchema::VERSIONED_TABLES) : format
 * d'échange, lecture, comparaison et règle des versions.
 *
 * Une FICHE est la ligne principale d'une table versionnée et ses lignes
 * enfants (tables du catalogue liées par un lien d'appartenance Room :
 * FOOD → NUTRIENT_VALUES, ENERGY_PER_SPECIES, ESPECES_ALIMENTS,
 * INDICATIONS_ALIMENTS, ALIMENT_BIBLIO_REFS ; REFERENCE_EV →
 * REFERENCE_EV_EQUATIONS, _COEFFICIENTS, _NUTRIENTS), au format des lignes Room
 * de la synchronisation (validées par RowCodec) :
 *
 *   {"table": "FOOD", "rowId": "…", "rows": {"FOOD": [{…}], "NUTRIENT_VALUES": [ … ], …}}
 *
 * Forme normalisée : toutes les tables de la famille présentes (liste vide
 * comprise), dans l'ordre RoomTables::ORDER, lignes triées par clé d'identité ;
 * deux fiches égales ont le même JSON (CatalogSnapshots::json).
 *
 * Règle des versions (étude, « Une modification s'applique au futur ») : une
 * fiche existante n'est jamais modifiée en place ; la modifier crée une
 * nouvelle fiche (nouvel identifiant, version + 1, lignes enfants copiées sous
 * le nouvel identifiant, avec de nouveaux identifiants quand leur clé est
 * propre) et l'ancienne reçoit deprecated = 1 et remplacePar.
 */
final class Fiches
{
    /** Nombre maximal de lignes d'une fiche (toutes tables). */
    public const MAX_ROWS = 5000;

    /** @var array<string, list<string>> */
    private static array $enfants = [];

    public function __construct(
        private readonly Database $db,
        private readonly RowCodec $codec,
        private readonly ?GroupVisibility $visibility = null,
    ) {
    }

    public static function isVersioned(string $table): bool
    {
        return in_array($table, DataSchema::VERSIONED_TABLES, true);
    }

    /** Colonne d'identifiant de la fiche (uuid ; label pour CUSTOM_NUTRIENTS). */
    public static function idColumn(string $table): string
    {
        return RowCodec::meta($table)['syncKey'][0];
    }

    /**
     * Tables enfants d'une table versionnée (catalogue, lien d'appartenance),
     * dans l'ordre topologique.
     *
     * @return list<string>
     */
    public static function childTables(string $table): array
    {
        if (!isset(self::$enfants[$table])) {
            $liste = [];
            foreach (RoomTables::ORDER as $t) {
                if (DataSchema::isCatalog($t) && self::lien($t, $table) !== null) {
                    $liste[] = $t;
                }
            }
            self::$enfants[$table] = $liste;
        }
        return self::$enfants[$table];
    }

    /**
     * Fiche à laquelle appartient une ligne d'une table du catalogue :
     * [table versionnée, identifiant], ou null (ligne hors fiche versionnée).
     *
     * @param array<string, mixed> $room
     * @return array{0: string, 1: string}|null
     */
    public static function ficheOf(string $table, array $room): ?array
    {
        if (self::isVersioned($table)) {
            $valeur = $room[self::idColumn($table)] ?? null;
            return $valeur === null ? null : [$table, (string) $valeur];
        }
        foreach (RowCodec::meta($table)['foreignKeys'] as $fk) {
            if ($fk['ownership'] && self::isVersioned($fk['table']) && count($fk['columns']) === 1) {
                $valeur = $room[$fk['columns'][0]] ?? null;
                return $valeur === null ? null : [$fk['table'], (string) $valeur];
            }
        }
        return null;
    }

    // --- Format ---------------------------------------------------------------

    /**
     * Valide une fiche reçue et la renvoie normalisée.
     *
     * @param string|null $attendu identifiant que la fiche doit garder (révision, nouvelle version)
     * @return array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>}
     * @throws ApiException 422 validation_error (champ content)
     */
    public function parse(string $table, mixed $contenu, ?string $attendu = null): array
    {
        if (!self::isVersioned($table)) {
            throw self::invalide('Table de fiche inconnue.');
        }
        if (!is_array($contenu) || ($contenu !== [] && array_is_list($contenu))) {
            throw self::invalide('La fiche (« content ») doit être un objet JSON {table, rowId, rows}.');
        }
        foreach (array_keys($contenu) as $cle) {
            if (!in_array($cle, ['table', 'rowId', 'rows'], true)) {
                throw self::invalide('Champ inconnu dans la fiche : « ' . self::extrait((string) $cle) . ' ».');
            }
        }
        if (($contenu['table'] ?? null) !== $table) {
            throw self::invalide(sprintf('La fiche doit être de la table %s.', $table));
        }
        $rowId = $contenu['rowId'] ?? null;
        if (!is_string($rowId) || $rowId === '' || mb_strlen($rowId) > 191) {
            throw self::invalide('Identifiant de fiche (« rowId ») invalide.');
        }
        if ($attendu !== null && $rowId !== $attendu) {
            throw self::invalide('La fiche proposée doit garder l\'identifiant de la fiche visée.');
        }
        $lignes = $contenu['rows'] ?? null;
        if (!is_array($lignes) || ($lignes !== [] && array_is_list($lignes))) {
            throw self::invalide('« rows » doit être un objet { table: [lignes] }.');
        }
        $famille = [$table, ...self::childTables($table)];
        $total = 0;
        foreach ($lignes as $t => $liste) {
            if (!in_array($t, $famille, true)) {
                throw self::invalide(sprintf('La table %s ne fait pas partie d\'une fiche %s.', self::extrait((string) $t), $table));
            }
            if (!is_array($liste) || !array_is_list($liste)) {
                throw self::invalide(sprintf('Les lignes de %s doivent être une liste.', $t));
            }
            $total += count($liste);
        }
        if ($total > self::MAX_ROWS) {
            throw self::invalide(sprintf('Fiche trop grande : %d lignes au plus.', self::MAX_ROWS));
        }
        if (count($lignes[$table] ?? []) !== 1) {
            throw self::invalide(sprintf('La fiche doit contenir exactement une ligne %s.', $table));
        }

        $resultat = [];
        foreach ($famille as $t) {
            $vues = [];
            $resultat[$t] = [];
            foreach ($lignes[$t] ?? [] as $i => $ligne) {
                try {
                    $room = $this->codec->validate($t, $ligne);
                } catch (ChangeRejected $e) {
                    throw self::invalide(sprintf('%s, ligne %d : %s', $t, $i + 1, $e->getMessage()));
                }
                if ($t === $table) {
                    if ((string) $room[self::idColumn($table)] !== $rowId) {
                        throw self::invalide(sprintf('La ligne %s doit avoir l\'identifiant « rowId ».', $table));
                    }
                } else {
                    $lien = self::lien($t, $table);
                    if ((string) $room[$lien['columns'][0]] !== $rowId) {
                        throw self::invalide(sprintf('%s, ligne %d : la ligne doit appartenir à la fiche « rowId ».', $t, $i + 1));
                    }
                }
                $cle = self::cleTexte($t, $room);
                if (isset($vues[$cle])) {
                    throw self::invalide(sprintf('%s, ligne %d : clé en double.', $t, $i + 1));
                }
                $vues[$cle] = true;
                $resultat[$t][] = $room;
            }
        }
        return self::normaliser($table, $rowId, $resultat);
    }

    /**
     * Fiche telle qu'elle est en base, dans une portée ('' : base partagée ;
     * identifiant d'espace : base personnelle). root : ligne principale
     * stockée (supprimée comprise) ; fiche : lignes vivantes. null si absente.
     *
     * @return array{root: array<string, mixed>, fiche: array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>}}|null
     */
    public function read(string $table, string $id, string $portee, bool $verrou = false): ?array
    {
        $cle = $this->codec->serverKey($table, $portee, [self::idColumn($table) => $id]);
        $suffixe = $verrou ? ' FOR UPDATE' : '';
        $racine = $this->db->fetchOne(
            'SELECT * FROM ' . self::q($table) . ' WHERE ' . self::condition(array_keys($cle)) . ' AND `workspace_scope` = ?' . $suffixe,
            [...array_values($cle), $portee]
        );
        if ($racine === null) {
            return null;
        }
        $lignes = [$table => [$this->codec->fromStored($table, $racine)]];
        foreach (self::childTables($table) as $enfant) {
            $lien = self::lien($enfant, $table);
            $ordre = implode(', ', array_map(self::q(...), RoomTables::TABLES[$enfant]['serverPrimaryKey']));
            $lignes[$enfant] = array_map(
                fn (array $l): array => $this->codec->fromStored($enfant, $l),
                $this->db->fetchAll(
                    'SELECT * FROM ' . self::q($enfant) . ' WHERE ' . self::q($lien['columns'][0]) . ' = ? AND `workspace_scope` = ? AND `deleted` = 0 ORDER BY ' . $ordre . $suffixe,
                    [$id, $portee]
                )
            );
        }
        return ['root' => $racine, 'fiche' => self::normaliser($table, $id, $lignes)];
    }

    /**
     * Fiches citées par la fiche (clés étrangères Room qui ne sont pas un lien
     * d'appartenance) : elles doivent exister, ne pas être supprimées et être
     * partagées, ou (base personnelle $espace) de cet espace ou lisibles par
     * lui à travers un groupe (GroupVisibility::isCitable).
     *
     * @param array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>} $fiche
     * @throws ApiException 422 reference_not_shared / reference_missing
     */
    public function checkReferences(array $fiche, ?string $espace): void
    {
        foreach ($fiche['rows'] as $table => $lignes) {
            foreach (RowCodec::meta($table)['foreignKeys'] as $fk) {
                if ($fk['ownership']) {
                    continue;
                }
                $parent = $fk['table'];
                foreach ($lignes as $room) {
                    $valeurs = array_map(static fn (string $c): mixed => $room[$c], $fk['columns']);
                    if (in_array(null, $valeurs, true)) {
                        continue;
                    }
                    $libelle = $parent . ' ' . implode(', ', array_map('strval', $valeurs));
                    if (!DataSchema::isCatalog($parent) && $espace === null) {
                        throw new ApiException(422, 'reference_not_shared', sprintf(
                            'Une fiche de la base partagée ne peut pas citer une donnée d\'espace (%s.%s).',
                            $table,
                            implode(', ', $fk['columns'])
                        ), ['field' => 'content']);
                    }
                    $portee = DataSchema::isCatalog($parent)
                        ? ($espace === null ? '`workspace_id` IS NULL' : '(`workspace_id` IS NULL OR `workspace_id` = ?)')
                        : '`workspace_id` = ?';
                    $params = $valeurs;
                    if ($espace !== null) {
                        $params[] = $espace;
                    }
                    $trouve = $this->db->fetchValue(
                        'SELECT 1 FROM ' . self::q($parent) . ' WHERE ' . self::condition($fk['referencedColumns'])
                        . ' AND `deleted` = 0 AND ' . $portee . ' LIMIT 1',
                        $params
                    );
                    if ($trouve === null && $espace !== null && DataSchema::isCatalog($parent) && count($valeurs) === 1
                        && $this->visibility?->isCitable($espace, $parent, (string) $valeurs[0]) === true) {
                        $trouve = 1; // fiche d'un autre espace lisible à travers un groupe
                    }
                    if ($trouve === null) {
                        throw $espace === null
                            ? new ApiException(422, 'reference_not_shared', sprintf(
                                'La fiche citée (%s) n\'est pas dans la base partagée : proposez-la d\'abord.',
                                self::extrait($libelle)
                            ), ['field' => 'content'])
                            : new ApiException(422, 'reference_missing', sprintf(
                                'Fiche citée introuvable dans cet espace ou la base partagée (%s).',
                                self::extrait($libelle)
                            ), ['field' => 'content']);
                    }
                }
            }
        }
    }

    /**
     * Identifiant d'une nouvelle fiche : uuid v4, ou pour CUSTOM_NUTRIENTS
     * (clé = étiquette normalisée [A-Z0-9_]) « <ÉTIQUETTE>_V<n> », libre là où
     * la fiche sera vue (labelAvailable) : base partagée et, pour une fiche de
     * l'espace $espace, sa portée et les nutriments de groupe qu'il lit (dans
     * la base Room d'un client, partagé et personnel ont une seule clé
     * primaire). Les portées des autres espaces ne sont pas consultées : la
     * réponse ne doit rien dire de leur contenu ; une étiquette déjà prise
     * dans une base personnelle qui la reçoit plus tard (nutriment partagé
     * publié ensuite, partage de groupe) se résout dans l'application.
     */
    public function newId(string $table, string $ancien, int $version, ?string $espace = null): string
    {
        if ($table !== 'CUSTOM_NUTRIENTS') {
            return Uuid::v4();
        }
        $visibles = $this->nutrimentsVisibles($espace);
        $base = (string) preg_replace('/_V\d+$/', '', $ancien);
        for ($n = max(2, $version); ; $n++) {
            $suffixe = '_V' . $n;
            $candidat = mb_substr($base, 0, 191 - strlen($suffixe)) . $suffixe;
            if ($this->etiquetteLibre($candidat, $espace, $visibles)) {
                return $candidat;
            }
        }
    }

    /**
     * Étiquette de nutriment libre pour une nouvelle fiche de la base partagée
     * ($espace null) ou de l'espace $espace : absente (supprimée comprise) de
     * la base partagée, des créations en attente de publication et, pour un
     * espace, de sa portée et des nutriments de groupe qu'il lit.
     */
    public function labelAvailable(string $label, ?string $espace): bool
    {
        return $this->etiquetteLibre($label, $espace, $this->nutrimentsVisibles($espace));
    }

    /** @param array<string, true> $visibles */
    private function etiquetteLibre(string $label, ?string $espace, array $visibles): bool
    {
        if ($this->labelTaken($label, '') || ($espace !== null && $this->labelTaken($label, $espace)) || isset($visibles[$label])) {
            return false;
        }
        return $this->db->fetchValue(
            "SELECT 1 FROM catalog_pending_changes WHERE target_table = 'CUSTOM_NUTRIENTS' AND new_id = ? LIMIT 1",
            [$label]
        ) === null;
    }

    /** @return array<string, true> étiquettes des nutriments d'autres espaces lisibles par $espace */
    private function nutrimentsVisibles(?string $espace): array
    {
        $visibles = [];
        if ($espace !== null && $this->visibility !== null) {
            foreach ($this->visibility->readableFiches($espace) as $fiche) {
                if ($fiche['table'] === 'CUSTOM_NUTRIENTS') {
                    $visibles[$fiche['id']] = true;
                }
            }
        }
        return $visibles;
    }

    /** Étiquette de nutriment déjà prise dans la portée $portee (supprimée comprise). */
    public function labelTaken(string $label, string $portee): bool
    {
        return $this->db->fetchValue(
            'SELECT 1 FROM `CUSTOM_NUTRIENTS` WHERE `label` = ? AND `workspace_scope` = ? LIMIT 1',
            [$label, $portee]
        ) !== null;
    }

    /**
     * Fiche réécrite sous un nouvel identifiant : clé de la ligne principale,
     * lien d'appartenance des lignes enfants, et nouvel uuid pour une ligne
     * enfant dont la clé est propre (besoins, coefficients d'un référentiel).
     * FOOD : colonnes Room version et deprecated mises à $version et 0.
     *
     * @param array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>} $fiche
     * @return array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>}
     */
    public static function rewrite(array $fiche, string $nouvelId, int $version): array
    {
        $table = $fiche['table'];
        $lignes = [];
        foreach ($fiche['rows'] as $t => $liste) {
            $lignes[$t] = [];
            foreach ($liste as $room) {
                if ($t === $table) {
                    $room[self::idColumn($table)] = $nouvelId;
                    if (isset(RowCodec::meta($t)['columns']['version'])) {
                        $room['version'] = $version;
                    }
                    if (isset(RowCodec::meta($t)['columns']['deprecated'])) {
                        $room['deprecated'] = 0;
                    }
                } else {
                    $lien = self::lien($t, $table);
                    $room[$lien['columns'][0]] = $nouvelId;
                    $cle = RowCodec::meta($t)['syncKey'];
                    if (count($cle) === 1 && !in_array($cle[0], $lien['columns'], true)) {
                        $room[$cle[0]] = Uuid::v4();
                    }
                }
                $lignes[$t][] = $room;
            }
        }
        return self::normaliser($table, $nouvelId, $lignes);
    }

    /**
     * Insère une fiche (déjà réécrite sous son identifiant définitif) dans une
     * portée : base partagée ($espace null) ou base personnelle d'un espace.
     * Ligne principale : version = $version, deprecated = 0, remplacePar NULL.
     *
     * @param array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>} $fiche
     */
    public function insert(array $fiche, ?string $espace, int $version, ?string $auteur, int $revision, string $maintenant): void
    {
        $portee = $espace ?? '';
        foreach ($fiche['rows'] as $t => $liste) {
            foreach ($liste as $room) {
                $valeurs = $this->codec->toStored($t, $portee, $room);
                if ($t === $fiche['table']) {
                    $valeurs['version'] = $version;
                    $valeurs['deprecated'] = 0;
                    $valeurs['remplacePar'] = null;
                }
                $this->db->insert($t, $valeurs + [
                    'workspace_id' => $espace,
                    DataSchema::CATALOG_SCOPE_COLUMN => $portee,
                    'created_by' => $auteur,
                    'updated_by' => $auteur,
                    'created_at' => $maintenant,
                    'updated_at' => $maintenant,
                    'row_version' => 1,
                    'deleted' => 0,
                    'server_revision' => $revision,
                ]);
            }
        }
    }

    /**
     * Marque une fiche dépréciée (remplacée par $remplacePar, ou retirée sans
     * remplaçant). Seule la ligne principale change ; ses lignes enfants
     * restent pour les anciennes rations.
     */
    public function deprecate(string $table, string $id, string $portee, ?string $remplacePar, ?string $auteur, int $revision, string $maintenant): void
    {
        $cle = $this->codec->serverKey($table, $portee, [self::idColumn($table) => $id]);
        $this->db->execute(
            'UPDATE ' . self::q($table) . ' SET `deprecated` = 1, `remplacePar` = ?, `row_version` = `row_version` + 1,'
            . ' `updated_by` = ?, `updated_at` = ?, `server_revision` = ? WHERE ' . self::condition(array_keys($cle)) . ' AND `workspace_scope` = ?',
            [$remplacePar, $auteur, $maintenant, $revision, ...array_values($cle), $portee]
        );
    }

    // --- Comparaison ----------------------------------------------------------

    /**
     * Comparaison valeur par valeur de deux fiches de même table ($avant null :
     * tout est ajouté). Lignes appariées par leur clé propre dans la fiche (clé
     * d'identité sans le lien d'appartenance : « Calcium », « CHIEN », uuid
     * d'un besoin…). Pour chaque ligne modifiée : colonnes changées, avant,
     * après et écart relatif en % pour deux nombres (null si avant vaut 0).
     *
     * @param array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>}|null $avant
     * @param array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>} $apres
     * @return array<string, mixed>
     */
    public static function diff(?array $avant, array $apres): array
    {
        $table = $apres['table'];
        $tables = [];
        $total = ['added' => 0, 'removed' => 0, 'changed' => 0, 'unchanged' => 0];
        foreach ([$table, ...self::childTables($table)] as $t) {
            $indexer = static function (array $lignes) use ($t, $table): array {
                $index = [];
                foreach ($lignes as $room) {
                    $index[$t === $table ? '' : self::clePropre($t, $table, $room)] = $room;
                }
                return $index;
            };
            $a = $indexer($avant['rows'][$t] ?? []);
            $b = $indexer($apres['rows'][$t] ?? []);
            $lignes = [];
            $inchangees = 0;
            foreach ($b as $cle => $room) {
                if (!isset($a[$cle])) {
                    $lignes[] = ['key' => self::cleAffichee($t, $table, $room), 'status' => 'added', 'row' => $room];
                    continue;
                }
                $colonnes = [];
                foreach ($room as $colonne => $valeur) {
                    $ancienne = $a[$cle][$colonne] ?? null;
                    if ($ancienne === $valeur || ($t === $table && $colonne === self::idColumn($table))) {
                        continue;
                    }
                    $ecart = null;
                    if ((is_int($ancienne) || is_float($ancienne)) && (is_int($valeur) || is_float($valeur)) && (float) $ancienne !== 0.0) {
                        $ecart = round(((float) $valeur - (float) $ancienne) / abs((float) $ancienne) * 100, 2);
                    }
                    $colonnes[] = ['column' => $colonne, 'before' => $ancienne, 'after' => $valeur, 'deltaPercent' => $ecart];
                }
                if ($colonnes === []) {
                    $inchangees++;
                    continue;
                }
                $lignes[] = ['key' => self::cleAffichee($t, $table, $room), 'status' => 'changed', 'columns' => $colonnes];
            }
            foreach ($a as $cle => $room) {
                if (!isset($b[$cle])) {
                    $lignes[] = ['key' => self::cleAffichee($t, $table, $room), 'status' => 'removed', 'row' => $room];
                }
            }
            foreach ($lignes as $l) {
                $total[$l['status']]++;
            }
            $total['unchanged'] += $inchangees;
            if ($lignes !== []) {
                $tables[] = ['table' => $t, 'rows' => $lignes, 'unchanged' => $inchangees];
            }
        }
        return ['tables' => $tables, 'summary' => $total];
    }

    /** Colonnes lues par la recherche : la première non vide nomme la fiche. */
    private const COLONNES_RECHERCHE = [
        'FOOD' => ['nameDef', 'name', 'brand', 'gamme'],
        'REFERENCE_EV' => ['nom'],
        'EQUATIONS' => ['name', 'description'],
        'BIBLIO_REFS' => ['completeRef', 'firstAuthor'],
        'CUSTOM_NUTRIENTS' => ['displayName', 'label'],
    ];

    /**
     * Fiches en vigueur de la base partagée dont le nom (ou la marque, l'auteur…) contient chaque
     * mot cherché, sans tenir compte de la casse ni des accents. $texte vide : les premières.
     *
     * @return array{fiches: list<array<string, mixed>>, more: bool}
     */
    public function searchShared(string $table, string $texte, int $limite): array
    {
        $colonnes = self::COLONNES_RECHERCHE[$table];
        $id = self::q(self::idColumn($table));
        $champ = "CONVERT(CONCAT_WS(' ', " . implode(', ', array_map(self::q(...), $colonnes)) . ') USING utf8mb4) COLLATE utf8mb4_unicode_ci';
        $conditions = ["f.`workspace_scope` = ''", 'f.`deleted` = 0', 'f.`deprecated` = 0'];
        $parametres = [];
        foreach (array_slice(preg_split('/\s+/u', trim($texte), -1, PREG_SPLIT_NO_EMPTY) ?: [], 0, 8) as $mot) {
            $conditions[] = $champ . ' LIKE ?';
            $parametres[] = '%' . addcslashes(mb_substr($mot, 0, 100), '\\%_') . '%';
        }
        $lignes = $this->db->fetchAll(
            'SELECT f.*, (SELECT COUNT(*) FROM catalog_pending_changes p WHERE p.target_table = ? AND p.fiche_key = f.' . $id . ') AS en_attente
             FROM ' . self::q($table) . ' f WHERE ' . implode(' AND ', $conditions)
            . ' ORDER BY ' . self::q($colonnes[0]) . ', ' . $id . ' LIMIT ' . ($limite + 1),
            [$table, ...$parametres]
        );
        $fiches = array_map(static function (array $l) use ($table, $colonnes): array {
            $textes = array_values(array_unique(array_filter(
                array_map(static fn (string $c): string => trim((string) ($l[$c] ?? '')), $colonnes),
                static fn (string $t): bool => $t !== ''
            )));
            $rowId = (string) $l[self::idColumn($table)];
            return [
                'table' => $table,
                'rowId' => $rowId,
                'label' => self::extrait($textes[0] ?? $rowId),
                'detail' => count($textes) < 2 ? null : self::extrait(implode(' · ', array_slice($textes, 1))),
                'version' => (int) $l['version'],
                'pending' => (int) $l['en_attente'] > 0,
            ];
        }, array_slice($lignes, 0, $limite));
        return ['fiches' => $fiches, 'more' => count($lignes) > $limite];
    }

    // --- Outils ---------------------------------------------------------------

    /**
     * Libellé lisible d'une fiche (courriels, journal) : nom de l'aliment, du
     * référentiel, de l'équation…
     *
     * @param array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>} $fiche
     */
    public static function label(array $fiche): string
    {
        $racine = $fiche['rows'][$fiche['table']][0] ?? [];
        $nom = match ($fiche['table']) {
            'FOOD' => $racine['nameDef'] ?? $racine['name'] ?? null,
            'REFERENCE_EV' => $racine['nom'] ?? null,
            'EQUATIONS' => $racine['name'] ?? null,
            'BIBLIO_REFS' => $racine['completeRef'] ?? $racine['firstAuthor'] ?? null,
            'CUSTOM_NUTRIENTS' => $racine['displayName'] ?? null,
            default => null,
        };
        $nature = match ($fiche['table']) {
            'FOOD' => 'aliment',
            'REFERENCE_EV' => 'référentiel',
            'EQUATIONS' => 'équation',
            'BIBLIO_REFS' => 'référence bibliographique',
            'CUSTOM_NUTRIENTS' => 'nutriment personnalisé',
            default => 'fiche',
        };
        $nom = is_string($nom) && trim($nom) !== '' ? trim($nom) : $fiche['rowId'];
        return $nature . ' « ' . self::extrait($nom) . ' »';
    }

    /**
     * @param array<string, list<array<string, mixed>>> $lignes
     * @return array{table: string, rowId: string, rows: array<string, list<array<string, mixed>>>}
     */
    private static function normaliser(string $table, string $rowId, array $lignes): array
    {
        $rows = [];
        foreach ([$table, ...self::childTables($table)] as $t) {
            $liste = array_values($lignes[$t] ?? []);
            usort($liste, static fn (array $a, array $b): int => strcmp(self::cleTexte($t, $a), self::cleTexte($t, $b)));
            $rows[$t] = $liste;
        }
        return ['table' => $table, 'rowId' => $rowId, 'rows' => $rows];
    }

    /** @return array<string, mixed>|null clé étrangère d'appartenance de $enfant vers $parent */
    private static function lien(string $enfant, string $parent): ?array
    {
        foreach (RowCodec::meta($enfant)['foreignKeys'] as $fk) {
            if ($fk['ownership'] && $fk['table'] === $parent) {
                return $fk;
            }
        }
        return null;
    }

    /** @param array<string, mixed> $room */
    private static function cleTexte(string $table, array $room): string
    {
        return CatalogSnapshots::json(array_map(static fn (string $c): mixed => $room[$c] ?? null, RowCodec::meta($table)['syncKey']));
    }

    /** @param array<string, mixed> $room */
    private static function clePropre(string $t, string $table, array $room): string
    {
        $lien = self::lien($t, $table)['columns'] ?? [];
        $propres = array_values(array_diff(RowCodec::meta($t)['syncKey'], $lien));
        return CatalogSnapshots::json(array_map(static fn (string $c): mixed => $room[$c] ?? null, $propres));
    }

    /**
     * @param array<string, mixed> $room
     * @return array<string, mixed>
     */
    private static function cleAffichee(string $t, string $table, array $room): array
    {
        $lien = $t === $table ? [] : (self::lien($t, $table)['columns'] ?? []);
        $cle = [];
        foreach (RowCodec::meta($t)['syncKey'] as $c) {
            if (!in_array($c, $lien, true)) {
                $cle[$c] = $room[$c] ?? null;
            }
        }
        return $cle;
    }

    private static function invalide(string $message): ApiException
    {
        return ApiException::validation($message, 'content');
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

    private static function extrait(string $texte): string
    {
        $texte = preg_replace('/[\x00-\x1F\x7F]/u', '?', $texte) ?? '?';
        return mb_strlen($texte) > 80 ? mb_substr($texte, 0, 80) . '…' : $texte;
    }
}
