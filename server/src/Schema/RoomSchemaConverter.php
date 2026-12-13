<?php

declare(strict_types=1);

namespace VetNutri\Schema;

use RuntimeException;

/**
 * Génère le DDL MySQL/MariaDB des tables de données à partir du schéma Room
 * exporté (composeApp/schemas/…/<version>.json), selon les règles de DataSchema.
 *
 * Sortie déterministe (aucune date) : bin/generate-data-schema.php l'écrit dans
 * migrations/0003_donnees.sql et un test vérifie que le fichier est à jour.
 * Décisions : docs/schema-donnees.md.
 */
final class RoomSchemaConverter
{
    private const KEY_TEXT = 'VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin';
    private const SEARCH_TEXT = 'VARCHAR(255)';
    private const WORKSPACE_ID = 'CHAR(36) CHARACTER SET ascii';
    private const USER_ID = 'CHAR(36) CHARACTER SET ascii';
    private const SCOPE = 'VARCHAR(36) CHARACTER SET ascii';
    private const TABLE_OPTIONS = 'ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci';
    private const MAX_IDENTIFIER = 64;

    /** Fichier des métadonnées générées (relatif à la racine du serveur). */
    public const ROOM_TABLES_FILE = 'src/Schema/RoomTables.php';

    /** @var array<string, array<string, mixed>> entités Room par nom de table, dans l'ordre du fichier */
    private array $entites = [];

    /**
     * @param array<string, mixed> $schema contenu décodé du JSON exporté par Room
     */
    public function __construct(private readonly array $schema)
    {
        $base = $schema['database'] ?? null;
        if (!is_array($base) || !isset($base['entities']) || !is_array($base['entities'])) {
            throw new RuntimeException('Schéma Room invalide : « database.entities » absent.');
        }
        foreach ($base['entities'] as $entite) {
            // Tables locales de l'application (suivi de la synchronisation) : jamais sur le serveur.
            if (DataSchema::isLocalOnly((string) $entite['tableName'])) {
                continue;
            }
            $this->entites[(string) $entite['tableName']] = $entite;
        }
    }

    public static function fromFile(string $chemin): self
    {
        $json = @file_get_contents($chemin);
        if ($json === false) {
            throw new RuntimeException('Schéma Room illisible : ' . $chemin);
        }
        return new self(json_decode($json, true, 512, JSON_THROW_ON_ERROR));
    }

    /**
     * Dossier des schémas Room exportés (dans le dépôt, à côté de server/).
     */
    public static function roomSchemaDir(string $racineServeur): string
    {
        return dirname($racineServeur) . '/composeApp/schemas/fr.vetbrain.vetnutri_mp.DataBase.AppDatabase';
    }

    /**
     * Plus récente version du schéma Room exporté (numéro du fichier N.json).
     */
    public static function latestRoomVersion(string $dossier): int
    {
        $versions = array_map(
            static fn (string $f): int => (int) basename($f, '.json'),
            glob(rtrim($dossier, '/') . '/*.json') ?: []
        );
        if ($versions === []) {
            throw new RuntimeException('Aucun schéma Room dans ' . $dossier);
        }
        return max($versions);
    }

    public function version(): int
    {
        return (int) ($this->schema['database']['version'] ?? 0);
    }

    /**
     * Colonnes Room par table, dans l'ordre du schéma.
     *
     * @return array<string, list<string>>
     */
    public function roomColumns(): array
    {
        $resultat = [];
        foreach ($this->entites as $table => $entite) {
            $resultat[$table] = array_map(static fn (array $c): string => (string) $c['columnName'], $entite['fields']);
        }
        return $resultat;
    }

    /**
     * Script SQL complet de la migration (tables Room puis tables annexes).
     */
    public function toSql(): string
    {
        $this->verifierClassement();

        $parentsComposes = $this->parentsDAppartenance();
        $sql = $this->entete();
        foreach ($this->ordreDeCreation() as $table) {
            $sql .= "\n" . $this->creerTable($table, in_array($table, $parentsComposes, true));
        }
        return $sql . "\n" . self::tablesAnnexes();
    }

    /**
     * Métadonnées des tables synchronisées, pour l'API de synchronisation
     * (le serveur déployé n'a pas le schéma Room) : colonnes Room avec leur
     * type logique, clés, clés étrangères et ordre topologique.
     *
     * @return array{order: list<string>, tables: array<string, array<string, mixed>>}
     */
    public function syncMetadata(): array
    {
        $this->verifierClassement();
        $tables = [];
        $ordre = array_values(array_filter($this->ordreDeCreation(), DataSchema::isKnown(...)));
        foreach ($ordre as $table) {
            $entite = $this->entites[$table];
            $pkRoom = array_map('strval', $entite['primaryKey']['columnNames']);
            $colonnes = [];
            foreach ($this->colonnesRoom($table) as $nom => $colonne) {
                $colonnes[$nom] = [
                    'type' => $this->typeLogique($table, $nom, $colonne['affinity']),
                    'nullable' => $colonne['nullable'],
                    'sql' => preg_replace('/ CHARACTER SET .*$/', '', $colonne['sql']),
                    'stored' => $colonne['stored'],
                ];
            }
            $etrangeres = [];
            foreach ($entite['foreignKeys'] ?? [] as $fk) {
                $etrangeres[] = [
                    'columns' => array_map('strval', $fk['columns']),
                    'table' => (string) $fk['table'],
                    'referencedColumns' => array_map('strval', $fk['referencedColumns']),
                    'onDelete' => strtoupper((string) $fk['onDelete']),
                    'ownership' => $this->estAppartenance($table, $fk),
                ];
            }
            $uniques = [];
            foreach ($entite['indices'] ?? [] as $index) {
                $cols = array_map('strval', $index['columnNames']);
                if ($index['unique'] && $cols !== $pkRoom) {
                    $uniques[] = $cols;
                }
            }
            $tables[$table] = [
                'catalog' => DataSchema::isCatalog($table),
                'columns' => $colonnes,
                'primaryKey' => $pkRoom,
                'syncKey' => DataSchema::NATURAL_PRIMARY_KEYS[$table] ?? $pkRoom,
                'serverPrimaryKey' => $this->clePrimaireServeur($table),
                'foreignKeys' => $etrangeres,
                'uniqueIndices' => $uniques,
            ];
        }
        return ['order' => $ordre, 'tables' => $tables];
    }

    /**
     * Fichier PHP src/Schema/RoomTables.php (déterministe) : syncMetadata()
     * sous forme de constantes, lu par l'API sans le schéma Room.
     */
    public function toRoomTablesPhp(): string
    {
        $meta = $this->syncMetadata();
        $version = $this->version();
        $hash = (string) ($this->schema['database']['identityHash'] ?? '');
        return "<?php\n\ndeclare(strict_types=1);\n\nnamespace VetNutri\\Schema;\n\n"
            . "/**\n"
            . " * FICHIER GÉNÉRÉ par bin/generate-data-schema.php depuis le schéma Room v$version\n"
            . " * (identityHash $hash). Ne pas le modifier à la main.\n"
            . " *\n"
            . " * Tables synchronisées (DataSchema::tables()) : colonnes Room dans l'ordre du\n"
            . " * schéma (type logique text, int, bigint, double ou bool ; nullabilité ; type SQL\n"
            . " * et nom de la colonne serveur), clé primaire Room, clé d'identité de la\n"
            . " * synchronisation (syncKey), clé primaire serveur, clés étrangères Room\n"
            . " * (ownership : lien d'appartenance) et index uniques Room hors clé primaire.\n"
            . " * ORDER : ordre topologique (parents avant enfants). Voir docs/schema-donnees.md.\n"
            . " */\n"
            . "final class RoomTables\n{\n"
            . "    public const ROOM_VERSION = $version;\n\n"
            . '    public const ORDER = ' . self::exporter($meta['order'], 1) . ";\n\n"
            . '    public const TABLES = ' . self::exporter($meta['tables'], 1) . ";\n"
            . "}\n";
    }

    private function verifierClassement(): void
    {
        foreach (array_keys($this->entites) as $table) {
            if (!DataSchema::isKnown($table)) {
                throw new RuntimeException("Table Room non classée dans DataSchema (catalogue ou données d'un espace) : $table");
            }
        }
        foreach (DataSchema::tables() as $table) {
            if (!isset($this->entites[$table])) {
                throw new RuntimeException("Table de DataSchema absente du schéma Room : $table");
            }
        }
    }

    private function typeLogique(string $table, string $colonne, string $affinite): string
    {
        return match ($affinite) {
            'TEXT' => 'text',
            'INTEGER' => match (true) {
                in_array($colonne, DataSchema::BOOLEAN_COLUMNS[$table] ?? [], true) => 'bool',
                in_array($colonne, DataSchema::BIGINT_COLUMNS[$table] ?? [], true) => 'bigint',
                default => 'int',
            },
            'REAL' => 'double',
            default => throw new RuntimeException("Affinité Room non synchronisable pour $table.$colonne : $affinite"),
        };
    }

    /**
     * Tableau PHP en syntaxe courte, indenté de 4 espaces : une liste de
     * valeurs simples tient sur une ligne, le reste sur plusieurs.
     */
    private static function exporter(mixed $valeur, int $niveau): string
    {
        if (!is_array($valeur)) {
            return var_export($valeur, true);
        }
        if ($valeur === []) {
            return '[]';
        }
        $liste = array_is_list($valeur);
        $simple = array_reduce($valeur, static fn (bool $acc, mixed $v): bool => $acc && !is_array($v), true);
        $elements = [];
        foreach ($valeur as $cle => $v) {
            $elements[] = ($liste ? '' : var_export($cle, true) . ' => ') . self::exporter($v, $niveau + 1);
        }
        if ($simple && ($liste || count($valeur) <= 5)) {
            return '[' . implode(', ', $elements) . ']';
        }
        $retrait = str_repeat('    ', $niveau + 1);
        return "[\n" . $retrait . implode(",\n" . $retrait, $elements) . ",\n" . str_repeat('    ', $niveau) . ']';
    }

    private function entete(): string
    {
        $hash = (string) ($this->schema['database']['identityHash'] ?? '');
        $version = $this->version();
        return <<<SQL
            -- 0003 : tables de données de l'application (schéma Room v$version).
            --
            -- FICHIER GÉNÉRÉ par bin/generate-data-schema.php depuis
            -- composeApp/schemas/fr.vetbrain.vetnutri_mp.DataBase.AppDatabase/$version.json
            -- (identityHash $hash).
            -- Ne pas le modifier à la main : changer les règles
            -- (src/Schema/DataSchema.php) puis relancer le script.
            -- Décisions : docs/schema-donnees.md.
            --
            -- Noms des tables et des colonnes Room conservés. Ajouts serveur :
            -- colonnes de synchronisation (workspace_id, created_by, updated_by,
            -- created_at, updated_at, row_version, deleted, server_revision),
            -- workspace_scope (catalogue), colonnes chiffrées *_enc, index aveugles
            -- *_bidx, versions du catalogue (version, deprecated, remplacePar) et
            -- research_opt_out (ANIMALS).

            SQL;
    }

    /**
     * Tables référencées par un lien d'appartenance (clé étrangère composée
     * avec la portée) : elles portent une clé unique (clé primaire, portée).
     *
     * @return list<string>
     */
    private function parentsDAppartenance(): array
    {
        $parents = [];
        foreach ($this->entites as $table => $entite) {
            foreach ($entite['foreignKeys'] ?? [] as $fk) {
                if ($this->estAppartenance($table, $fk)) {
                    $parents[] = (string) $fk['table'];
                }
            }
        }
        return array_values(array_unique($parents));
    }

    /** @param array<string, mixed> $fk */
    private function estAppartenance(string $table, array $fk): bool
    {
        if (strtoupper((string) $fk['onDelete']) !== 'CASCADE') {
            return false;
        }
        foreach ($fk['columns'] as $colonne) {
            if (in_array($table . '.' . $colonne, DataSchema::REFERENCE_FOREIGN_KEYS, true)) {
                return false;
            }
        }
        $parent = (string) $fk['table'];
        if (DataSchema::isCatalog($parent) !== DataSchema::isCatalog($table)) {
            throw new RuntimeException(
                "Lien d'appartenance (CASCADE) entre le catalogue et les données d'un espace : $table → $parent. "
                . 'Le déclarer dans DataSchema::REFERENCE_FOREIGN_KEYS ou revoir la classification.'
            );
        }
        return true;
    }

    /**
     * Ordre de création : un parent avant ses enfants, sinon l'ordre de Room.
     *
     * @return list<string>
     */
    private function ordreDeCreation(): array
    {
        $dependances = [];
        foreach ($this->entites as $table => $entite) {
            $dependances[$table] = [];
            foreach ($entite['foreignKeys'] ?? [] as $fk) {
                if ($fk['table'] !== $table) {
                    $dependances[$table][] = (string) $fk['table'];
                }
            }
        }
        $ordre = [];
        while (count($ordre) < count($dependances)) {
            $avance = false;
            foreach ($dependances as $table => $parents) {
                if (in_array($table, $ordre, true)) {
                    continue;
                }
                if (array_diff($parents, $ordre) === []) {
                    $ordre[] = $table;
                    $avance = true;
                    break;
                }
            }
            if (!$avance) {
                throw new RuntimeException('Cycle de clés étrangères entre tables Room : ' . implode(', ', array_diff(array_keys($dependances), $ordre)));
            }
        }
        return $ordre;
    }

    private function creerTable(string $table, bool $estParent): string
    {
        $entite = $this->entites[$table];
        $catalogue = DataSchema::isCatalog($table);
        $portee = DataSchema::scopeColumn($table);
        $pkRoom = array_map('strval', $entite['primaryKey']['columnNames']);
        $champs = [];
        foreach ($entite['fields'] as $champ) {
            $champs[(string) $champ['columnName']] = $champ;
        }
        $naturelle = DataSchema::NATURAL_PRIMARY_KEYS[$table] ?? null;

        /** @var list<array{0: string, 1: string}> $colonnes nom, définition */
        $colonnes = [];
        $types = [];
        foreach ($this->colonnesRoom($table) as $nom => $colonne) {
            $colonnes[] = [$colonne['stored'], $colonne['sql'] . ($colonne['nullable'] ? ' NULL' : ' NOT NULL')];
            $types[$colonne['stored']] = $colonne['sql'];
            if (DataSchema::isBlindIndexed($table, $nom)) {
                $bidx = $nom . DataSchema::BLIND_INDEX_SUFFIX;
                $colonnes[] = [$bidx, 'CHAR(64) CHARACTER SET ascii' . ($colonne['nullable'] ? ' NULL' : ' NOT NULL')];
                $types[$bidx] = 'CHAR(64)';
            }
        }

        // Colonnes ajoutées par le serveur.
        if (in_array($table, DataSchema::VERSIONED_TABLES, true)) {
            if (!isset($champs['version'])) {
                $colonnes[] = ['version', 'INT NOT NULL DEFAULT 1'];
            }
            if (!isset($champs['deprecated'])) {
                $colonnes[] = ['deprecated', 'INT NOT NULL DEFAULT 0'];
            }
            $colonnes[] = ['remplacePar', self::KEY_TEXT . ' NULL'];
        }
        if ($table === 'ANIMALS') {
            $colonnes[] = [DataSchema::RESEARCH_OPT_OUT_COLUMN, 'TINYINT(1) NOT NULL DEFAULT 0'];
        }
        $colonnes[] = ['workspace_id', self::WORKSPACE_ID . ($catalogue ? ' NULL' : ' NOT NULL')];
        if ($catalogue) {
            $colonnes[] = [DataSchema::CATALOG_SCOPE_COLUMN, self::SCOPE . " NOT NULL DEFAULT ''"];
        }
        $colonnes[] = ['created_by', self::USER_ID . ' NULL'];
        $colonnes[] = ['updated_by', self::USER_ID . ' NULL'];
        $colonnes[] = ['created_at', 'DATETIME(3) NOT NULL'];
        $colonnes[] = ['updated_at', 'DATETIME(3) NOT NULL'];
        $colonnes[] = ['row_version', 'INT UNSIGNED NOT NULL DEFAULT 1'];
        $colonnes[] = ['deleted', 'TINYINT(1) NOT NULL DEFAULT 0'];
        $colonnes[] = ['server_revision', 'BIGINT UNSIGNED NOT NULL DEFAULT 0'];

        // Clé primaire.
        $versCle = static fn (string $c): string => DataSchema::isBlindIndexed($table, $c) ? $c . DataSchema::BLIND_INDEX_SUFFIX : $c;
        $pk = $this->clePrimaireServeur($table);

        /** @var array<string, array{unique: bool, cols: list<string>}> $index */
        $index = [];
        $omis = [];
        foreach ($entite['indices'] ?? [] as $i) {
            $cols = array_map($versCle, array_map('strval', $i['columnNames']));
            if ($i['unique'] && $cols === $pkRoom) {
                continue; // doublon de la clé primaire
            }
            $nonIndexables = array_filter($cols, static fn (string $c): bool => str_contains($types[$c] ?? '', 'TEXT'));
            if ($nonIndexables !== []) {
                $omis[] = $i['name'] . ' (' . implode(', ', $nonIndexables) . ' : texte long)';
                continue;
            }
            if ($i['unique']) {
                $cols[] = $portee; // unique par espace
            }
            $index[(string) $i['name']] = ['unique' => (bool) $i['unique'], 'cols' => $cols];
        }
        if ($estParent) {
            $index['uq_' . $table . '_scope'] = ['unique' => true, 'cols' => [...$pk, $portee]];
        }

        // Clés étrangères.
        $contraintes = [];
        foreach ($entite['foreignKeys'] ?? [] as $fk) {
            $enfant = array_map('strval', $fk['columns']);
            $parentCols = array_map('strval', $fk['referencedColumns']);
            $parent = (string) $fk['table'];
            $nom = self::identifiant('fk_' . $table . '_' . implode('_', $enfant));
            if ($this->estAppartenance($table, $fk)) {
                $colsEnfant = [...$enfant, $portee];
                $colsParent = [...$parentCols, DataSchema::scopeColumn($parent)];
                $this->assurerIndex($index, $table, $colsEnfant, $pk);
                $contraintes[] = sprintf(
                    'CONSTRAINT %s FOREIGN KEY (%s) REFERENCES %s (%s) ON DELETE CASCADE ON UPDATE CASCADE',
                    self::q($nom), self::liste($colsEnfant), self::q($parent), self::liste($colsParent)
                );
                continue;
            }
            $tousNullables = array_reduce($enfant, static fn (bool $acc, string $c): bool => $acc && !($champs[$c]['notNull'] ?? false), true);
            $surSuppression = match (strtoupper((string) $fk['onDelete'])) {
                'CASCADE' => 'CASCADE',
                // SET NULL sur une colonne NOT NULL échoue aussi dans SQLite : c'est un refus.
                'SET NULL' => $tousNullables ? 'SET NULL' : 'RESTRICT',
                'NO ACTION', 'RESTRICT' => 'RESTRICT',
                default => throw new RuntimeException("Action ON DELETE non prise en charge : $table → $parent"),
            };
            $this->assurerIndex($index, $table, $enfant, $pk);
            $contraintes[] = sprintf(
                'CONSTRAINT %s FOREIGN KEY (%s) REFERENCES %s (%s) ON DELETE %s ON UPDATE RESTRICT',
                self::q($nom), self::liste($enfant), self::q($parent), self::liste($parentCols), $surSuppression
            );
        }
        if (in_array($table, DataSchema::VERSIONED_TABLES, true) && count($pkRoom) === 1 && !in_array($table, DataSchema::SCOPED_PRIMARY_KEYS, true)) {
            $this->assurerIndex($index, $table, ['remplacePar'], $pk);
            $contraintes[] = sprintf(
                'CONSTRAINT %s FOREIGN KEY (`remplacePar`) REFERENCES %s (%s) ON DELETE RESTRICT ON UPDATE RESTRICT',
                self::q(self::identifiant('fk_' . $table . '_remplacePar')), self::q($table), self::liste($pkRoom)
            );
        }
        $index['idx_' . $table . '_sync'] = ['unique' => false, 'cols' => ['workspace_id', 'server_revision']];
        $contraintes[] = sprintf(
            'CONSTRAINT %s FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE',
            self::q(self::identifiant('fk_' . $table . '_workspace'))
        );
        foreach (['created_by', 'updated_by'] as $auteur) {
            $this->assurerIndex($index, $table, [$auteur], $pk);
            $contraintes[] = sprintf(
                'CONSTRAINT %s FOREIGN KEY (`%s`) REFERENCES `users` (`id`) ON DELETE SET NULL',
                self::q(self::identifiant('fk_' . $table . '_' . $auteur)), $auteur
            );
        }

        $index = self::sansIndexRedondant($index, $pk);

        $lignes = [];
        foreach ($colonnes as [$nom, $definition]) {
            $lignes[] = self::q($nom) . ' ' . $definition;
        }
        $lignes[] = 'PRIMARY KEY (' . self::liste($pk) . ')';
        foreach ($index as $nom => $i) {
            $lignes[] = ($i['unique'] ? 'UNIQUE KEY ' : 'KEY ') . self::q(self::identifiant($nom)) . ' (' . self::liste($i['cols']) . ')';
        }
        array_push($lignes, ...$contraintes);

        $role = $catalogue
            ? 'catalogue (workspace_id NULL = base partagée)'
            : "données d'un espace";
        $commentaire = "-- $table : $role.";
        if ($omis !== []) {
            $commentaire .= "\n-- Index Room non repris : " . implode(', ', $omis) . '.';
        }
        return $commentaire . "\nCREATE TABLE " . self::q($table) . " (\n    "
            . implode(",\n    ", $lignes) . "\n) " . self::TABLE_OPTIONS . ";\n";
    }

    /**
     * Clé primaire serveur : clé Room (ou clé naturelle), index aveugle à la
     * place d'une colonne chiffrée, précédée de la portée pour SCOPED_PRIMARY_KEYS.
     *
     * @return list<string>
     */
    private function clePrimaireServeur(string $table): array
    {
        $pkRoom = array_map('strval', $this->entites[$table]['primaryKey']['columnNames']);
        $pk = array_map(
            static fn (string $c): string => DataSchema::isBlindIndexed($table, $c) ? $c . DataSchema::BLIND_INDEX_SUFFIX : $c,
            DataSchema::NATURAL_PRIMARY_KEYS[$table] ?? $pkRoom
        );
        if (in_array($table, DataSchema::SCOPED_PRIMARY_KEYS, true)) {
            array_unshift($pk, DataSchema::scopeColumn($table));
        }
        return $pk;
    }

    /**
     * Colonnes Room d'une table telles que le serveur les stocke : nom de la
     * colonne serveur (suffixe _enc si chiffrée), type SQL (sans NULL) et
     * nullabilité, dans l'ordre du schéma Room.
     *
     * @return array<string, array{stored: string, sql: string, nullable: bool, affinity: string}>
     */
    private function colonnesRoom(string $table): array
    {
        $entite = $this->entites[$table];
        $pkRoom = array_map('strval', $entite['primaryKey']['columnNames']);

        // Colonnes Room qui servent de clé : type texte court, comparaison binaire (comme SQLite).
        $cles = $pkRoom;
        foreach ($entite['foreignKeys'] ?? [] as $fk) {
            array_push($cles, ...$fk['columns']);
        }
        $indexRecherche = [];
        foreach ($entite['indices'] ?? [] as $index) {
            if ($index['unique']) {
                array_push($cles, ...$index['columnNames']);
            } else {
                array_push($indexRecherche, ...$index['columnNames']);
            }
        }
        $naturelle = DataSchema::NATURAL_PRIMARY_KEYS[$table] ?? null;
        if ($naturelle !== null) {
            array_push($cles, ...$naturelle);
        }

        $resultat = [];
        foreach ($entite['fields'] as $champ) {
            $nom = (string) $champ['columnName'];
            $nullable = !($champ['notNull'] ?? false);
            if ($naturelle !== null && in_array($nom, $pkRoom, true) && !in_array($nom, $naturelle, true)) {
                // Ancienne clé auto-incrémentée : gardée, sans rôle côté serveur.
                $nullable = true;
            }
            $affinite = strtoupper((string) $champ['affinity']);
            $type = DataSchema::isEncrypted($table, $nom)
                ? DataSchema::ENCRYPTED_COLUMNS[$table][$nom]
                : $this->typeSql($table, $nom, $affinite, in_array($nom, $cles, true), in_array($nom, $indexRecherche, true));
            $resultat[$nom] = [
                'stored' => DataSchema::storedColumn($table, $nom),
                'sql' => $type,
                'nullable' => $nullable,
                'affinity' => $affinite,
            ];
        }
        return $resultat;
    }

    private function typeSql(string $table, string $colonne, string $affinite, bool $cle, bool $recherche): string
    {
        return match (strtoupper($affinite)) {
            'TEXT' => match (true) {
                $cle => self::KEY_TEXT,
                str_ends_with($colonne, 'Json') => 'MEDIUMTEXT',
                $recherche => self::SEARCH_TEXT,
                default => 'TEXT',
            },
            'INTEGER' => match (true) {
                in_array($colonne, DataSchema::BOOLEAN_COLUMNS[$table] ?? [], true) => 'TINYINT(1)',
                in_array($colonne, DataSchema::BIGINT_COLUMNS[$table] ?? [], true) => 'BIGINT',
                default => 'INT',
            },
            'REAL' => 'DOUBLE',
            'BLOB' => 'LONGBLOB',
            default => throw new RuntimeException("Affinité Room inconnue pour $table.$colonne : $affinite"),
        };
    }

    /**
     * Ajoute l'index exigé par une clé étrangère (colonnes en tête d'un index)
     * s'il n'existe pas déjà ; un index Room sur les seules colonnes enfant est
     * étendu plutôt que doublé.
     *
     * @param array<string, array{unique: bool, cols: list<string>}> $index
     * @param list<string> $colonnes
     * @param list<string> $pk
     */
    private function assurerIndex(array &$index, string $table, array $colonnes, array $pk): void
    {
        $candidats = [$pk, ...array_column($index, 'cols')];
        foreach ($candidats as $cols) {
            if (array_slice($cols, 0, count($colonnes)) === $colonnes) {
                return;
            }
        }
        foreach ($index as $nom => $i) {
            if (!$i['unique'] && array_slice($colonnes, 0, count($i['cols'])) === $i['cols']) {
                $index[$nom]['cols'] = $colonnes;
                return;
            }
        }
        $index[self::identifiant('idx_' . $table . '_' . implode('_', $colonnes))] = ['unique' => false, 'cols' => $colonnes];
    }

    /**
     * Retire un index non unique dont les colonnes sont le début d'un autre index.
     *
     * @param array<string, array{unique: bool, cols: list<string>}> $index
     * @param list<string> $pk
     * @return array<string, array{unique: bool, cols: list<string>}>
     */
    private static function sansIndexRedondant(array $index, array $pk): array
    {
        foreach ($index as $nom => $i) {
            if ($i['unique']) {
                continue;
            }
            $n = count($i['cols']);
            $couvrants = [['unique' => true, 'cols' => $pk]];
            foreach ($index as $autre => $j) {
                if ($autre !== $nom) {
                    $couvrants[] = $j;
                }
            }
            foreach ($couvrants as $j) {
                // Couvert par un index plus long qui commence pareil, ou par un index unique identique.
                $couvre = array_slice($j['cols'], 0, $n) === $i['cols'] && (count($j['cols']) > $n || $j['unique']);
                if ($couvre) {
                    unset($index[$nom]);
                    break;
                }
            }
        }
        return $index;
    }

    private static function identifiant(string $nom): string
    {
        if (strlen($nom) > self::MAX_IDENTIFIER) {
            throw new RuntimeException("Identifiant SQL trop long (> 64) : $nom");
        }
        return $nom;
    }

    private static function q(string $nom): string
    {
        return '`' . str_replace('`', '``', $nom) . '`';
    }

    /** @param list<string> $colonnes */
    private static function liste(array $colonnes): string
    {
        return implode(', ', array_map(self::q(...), $colonnes));
    }

    /**
     * Tables du serveur sans équivalent Room : bases partagées (propositions,
     * historique, versions publiées, groupes et partages) et recherche
     * (accords, extractions, transmissions).
     */
    private static function tablesAnnexes(): string
    {
        return <<<'SQL'
            -- ---------------------------------------------------------------------
            -- Bases partagées : versions publiées, propositions, historique.
            -- ---------------------------------------------------------------------

            -- Chaque publication de la base partagée. Une ligne partagée du catalogue
            -- (workspace_id NULL) porte dans server_revision le numéro de la version
            -- qui l'a modifiée en dernier ; l'instantané téléchargé porte ce numéro.
            CREATE TABLE catalog_versions (
                version INT UNSIGNED NOT NULL AUTO_INCREMENT,
                published_at DATETIME NOT NULL,
                published_by CHAR(36) CHARACTER SET ascii NULL,
                notes TEXT NULL,
                -- Empreinte SHA-256 de l'instantané publié (contrôle de téléchargement).
                snapshot_sha256 CHAR(64) CHARACTER SET ascii NULL,
                PRIMARY KEY (version),
                KEY idx_catalog_versions_published_by (published_by),
                CONSTRAINT fk_catalog_versions_published_by FOREIGN KEY (published_by) REFERENCES users (id) ON DELETE SET NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            -- Propositions de création ou de révision d'une fiche de la base partagée.
            -- content : fiche complète proposée, au format JSON de l'export de
            -- l'application. target_id : fiche partagée visée (révision) ou fiche
            -- personnelle proposée (création à partir d'une fiche personnelle).
            CREATE TABLE catalog_proposals (
                id CHAR(36) CHARACTER SET ascii NOT NULL,
                author_id CHAR(36) CHARACTER SET ascii NULL,
                -- Espace d'origine de la fiche proposée (base personnelle).
                workspace_id CHAR(36) CHARACTER SET ascii NULL,
                kind ENUM('creation', 'revision') NOT NULL,
                target_table VARCHAR(64) CHARACTER SET ascii NOT NULL,
                target_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
                content LONGTEXT NOT NULL,
                justification TEXT NOT NULL,
                source TEXT NULL,
                status ENUM('pending', 'needs_info', 'accepted', 'refused', 'withdrawn') NOT NULL DEFAULT 'pending',
                response TEXT NULL,
                decided_by CHAR(36) CHARACTER SET ascii NULL,
                decided_at DATETIME NULL,
                -- Version de la base partagée qui a publié la proposition acceptée.
                catalog_version INT UNSIGNED NULL,
                created_at DATETIME NOT NULL,
                updated_at DATETIME NOT NULL,
                row_version INT UNSIGNED NOT NULL DEFAULT 1,
                PRIMARY KEY (id),
                KEY idx_catalog_proposals_status (status, created_at),
                KEY idx_catalog_proposals_author (author_id, created_at),
                KEY idx_catalog_proposals_target (target_table, target_id),
                KEY idx_catalog_proposals_workspace (workspace_id),
                KEY idx_catalog_proposals_decided_by (decided_by),
                KEY idx_catalog_proposals_version (catalog_version),
                CONSTRAINT chk_catalog_proposals_content CHECK (JSON_VALID(content)),
                CONSTRAINT chk_catalog_proposals_table CHECK (target_table IN ('FOOD', 'REFERENCE_EV', 'EQUATIONS', 'BIBLIO_REFS', 'CUSTOM_NUTRIENTS')),
                CONSTRAINT fk_catalog_proposals_author FOREIGN KEY (author_id) REFERENCES users (id) ON DELETE SET NULL,
                CONSTRAINT fk_catalog_proposals_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE SET NULL,
                CONSTRAINT fk_catalog_proposals_decided_by FOREIGN KEY (decided_by) REFERENCES users (id) ON DELETE SET NULL,
                CONSTRAINT fk_catalog_proposals_version FOREIGN KEY (catalog_version) REFERENCES catalog_versions (version) ON DELETE RESTRICT
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            -- Chaque modification de la base partagée (valeurs avant et après, en
            -- JSON au format de l'export) : traçabilité scientifique et retour arrière.
            CREATE TABLE catalog_history (
                id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                -- NULL tant que la modification n'est pas publiée.
                catalog_version INT UNSIGNED NULL,
                proposal_id CHAR(36) CHARACTER SET ascii NULL,
                table_name VARCHAR(64) CHARACTER SET ascii NOT NULL,
                row_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
                action ENUM('create', 'update', 'new_version', 'deprecate', 'accept_personal', 'import') NOT NULL,
                before_json LONGTEXT NULL,
                after_json LONGTEXT NULL,
                changed_by CHAR(36) CHARACTER SET ascii NULL,
                changed_at DATETIME NOT NULL,
                PRIMARY KEY (id),
                KEY idx_catalog_history_row (table_name, row_id, changed_at),
                KEY idx_catalog_history_version (catalog_version),
                KEY idx_catalog_history_proposal (proposal_id),
                KEY idx_catalog_history_changed_by (changed_by),
                CONSTRAINT chk_catalog_history_before CHECK (before_json IS NULL OR JSON_VALID(before_json)),
                CONSTRAINT chk_catalog_history_after CHECK (after_json IS NULL OR JSON_VALID(after_json)),
                CONSTRAINT fk_catalog_history_version FOREIGN KEY (catalog_version) REFERENCES catalog_versions (version) ON DELETE RESTRICT,
                CONSTRAINT fk_catalog_history_proposal FOREIGN KEY (proposal_id) REFERENCES catalog_proposals (id) ON DELETE SET NULL,
                CONSTRAINT fk_catalog_history_changed_by FOREIGN KEY (changed_by) REFERENCES users (id) ON DELETE SET NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            -- ---------------------------------------------------------------------
            -- Partage des bases personnelles avec des groupes.
            -- (« groups » est un mot réservé de MySQL 8 : tables catalog_groups.)
            -- ---------------------------------------------------------------------

            -- Nom chiffré avec la clé système (un groupe réunit plusieurs espaces).
            CREATE TABLE catalog_groups (
                id CHAR(36) CHARACTER SET ascii NOT NULL,
                name_enc TEXT NOT NULL,
                created_by CHAR(36) CHARACTER SET ascii NULL,
                created_at DATETIME NOT NULL,
                updated_at DATETIME NOT NULL,
                PRIMARY KEY (id),
                KEY idx_catalog_groups_created_by (created_by),
                CONSTRAINT fk_catalog_groups_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            -- Un membre est un espace : l'espace personnel d'un compte invité par son
            -- adresse, ou un cabinet / une école (tous ses membres voient alors le partage).
            CREATE TABLE catalog_group_members (
                group_id CHAR(36) CHARACTER SET ascii NOT NULL,
                workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
                role ENUM('responsable', 'membre') NOT NULL DEFAULT 'membre',
                status ENUM('invited', 'accepted', 'declined') NOT NULL DEFAULT 'invited',
                invited_by CHAR(36) CHARACTER SET ascii NULL,
                created_at DATETIME NOT NULL,
                updated_at DATETIME NOT NULL,
                PRIMARY KEY (group_id, workspace_id),
                KEY idx_catalog_group_members_workspace (workspace_id, status),
                KEY idx_catalog_group_members_invited_by (invited_by),
                CONSTRAINT fk_catalog_group_members_group FOREIGN KEY (group_id) REFERENCES catalog_groups (id) ON DELETE CASCADE,
                CONSTRAINT fk_catalog_group_members_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
                CONSTRAINT fk_catalog_group_members_invited_by FOREIGN KEY (invited_by) REFERENCES users (id) ON DELETE SET NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            -- Ce qu'un espace partage avec un groupe : une fiche (table_name + row_id)
            -- ou toute sa base (table_name et row_id vides). Chaînes vides plutôt que
            -- NULL pour que la clé unique s'applique.
            CREATE TABLE catalog_shares (
                id CHAR(36) CHARACTER SET ascii NOT NULL,
                owner_workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
                group_id CHAR(36) CHARACTER SET ascii NOT NULL,
                table_name VARCHAR(64) CHARACTER SET ascii NOT NULL DEFAULT '',
                row_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '',
                created_by CHAR(36) CHARACTER SET ascii NULL,
                created_at DATETIME NOT NULL,
                PRIMARY KEY (id),
                UNIQUE KEY uq_catalog_shares_entry (owner_workspace_id, group_id, table_name, row_id),
                KEY idx_catalog_shares_group (group_id, table_name, row_id),
                KEY idx_catalog_shares_created_by (created_by),
                CONSTRAINT chk_catalog_shares_entry CHECK ((table_name = '') = (row_id = '')),
                CONSTRAINT fk_catalog_shares_owner FOREIGN KEY (owner_workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
                CONSTRAINT fk_catalog_shares_group FOREIGN KEY (group_id) REFERENCES catalog_groups (id) ON DELETE CASCADE,
                CONSTRAINT fk_catalog_shares_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            -- ---------------------------------------------------------------------
            -- Recherche sur données anonymisées.
            -- ---------------------------------------------------------------------

            -- Journal des accords (et retraits) d'un espace : l'accord en vigueur est
            -- la dernière ligne. Rien n'est effacé : c'est la preuve de l'accord.
            CREATE TABLE research_consents (
                id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
                granted TINYINT(1) NOT NULL,
                -- Version de la règle de confidentialité acceptée.
                policy_version VARCHAR(32) CHARACTER SET ascii NOT NULL,
                decided_by CHAR(36) CHARACTER SET ascii NULL,
                decided_at DATETIME NOT NULL,
                PRIMARY KEY (id),
                KEY idx_research_consents_workspace (workspace_id, decided_at),
                KEY idx_research_consents_decided_by (decided_by),
                CONSTRAINT fk_research_consents_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
                CONSTRAINT fk_research_consents_decided_by FOREIGN KEY (decided_by) REFERENCES users (id) ON DELETE SET NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            -- Journal des extractions (administrateur uniquement) : finalité, critères,
            -- seuil k, rapport (nombres d'animaux et d'exclusions). Aucun identifiant
            -- d'animal ni d'espace extrait n'y figure.
            CREATE TABLE research_exports (
                id CHAR(36) CHARACTER SET ascii NOT NULL,
                created_by CHAR(36) CHARACTER SET ascii NULL,
                created_at DATETIME NOT NULL,
                purpose TEXT NOT NULL,
                criteria_json LONGTEXT NOT NULL,
                policy_version VARCHAR(32) CHARACTER SET ascii NOT NULL,
                k_threshold SMALLINT UNSIGNED NOT NULL DEFAULT 5,
                animal_count INT UNSIGNED NOT NULL DEFAULT 0,
                excluded_count INT UNSIGNED NOT NULL DEFAULT 0,
                report_json LONGTEXT NULL,
                -- Empreinte du fichier produit (le fichier n'est pas stocké en base).
                file_sha256 CHAR(64) CHARACTER SET ascii NULL,
                PRIMARY KEY (id),
                KEY idx_research_exports_date (created_at),
                KEY idx_research_exports_created_by (created_by),
                CONSTRAINT chk_research_exports_criteria CHECK (JSON_VALID(criteria_json)),
                CONSTRAINT chk_research_exports_report CHECK (report_json IS NULL OR JSON_VALID(report_json)),
                CONSTRAINT fk_research_exports_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            -- Transmissions d'un jeu de données à un chercheur (destinataire chiffré
            -- avec la clé système, référence de l'engagement signé).
            CREATE TABLE research_export_transmissions (
                id CHAR(36) CHARACTER SET ascii NOT NULL,
                export_id CHAR(36) CHARACTER SET ascii NOT NULL,
                recipient_enc TEXT NOT NULL,
                commitment_ref VARCHAR(255) NOT NULL,
                commitment_signed_at DATETIME NOT NULL,
                transmitted_by CHAR(36) CHARACTER SET ascii NULL,
                transmitted_at DATETIME NOT NULL,
                PRIMARY KEY (id),
                KEY idx_research_export_transmissions_export (export_id),
                KEY idx_research_export_transmissions_by (transmitted_by),
                CONSTRAINT fk_research_export_transmissions_export FOREIGN KEY (export_id) REFERENCES research_exports (id) ON DELETE RESTRICT,
                CONSTRAINT fk_research_export_transmissions_by FOREIGN KEY (transmitted_by) REFERENCES users (id) ON DELETE SET NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

            SQL;
    }
}
