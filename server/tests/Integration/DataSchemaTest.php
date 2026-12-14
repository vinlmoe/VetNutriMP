<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use PDOException;
use VetNutri\App;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomSchemaConverter;
use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\IntegrationTestCase;

/**
 * Tables de données (migration 0003) appliquées sur la base de test.
 */
final class DataSchemaTest extends IntegrationTestCase
{
    private string $espaceA;
    private string $espaceB;
    private string $auteur;

    protected function setUp(): void
    {
        parent::setUp();
        $user = $this->createUser();
        $this->auteur = $user->id;
        $this->espaceA = (string) $this->app->workspaces()->personalWorkspaceId($user->id);
        $this->espaceB = (string) $this->app->workspaces()->create($user->id, 'cabinet', 'Clinique des Tilleuls')['id'];
    }

    /**
     * Le test qui garde la synchronisation possible : toute colonne du plus
     * récent schéma Room doit exister côté serveur (en clair ou en _enc).
     * Un nouveau schéma Room (v44…) le fait échouer tant qu'une migration
     * n'ajoute pas ses colonnes.
     */
    public function testChaqueColonneRoomExisteDansLaBase(): void
    {
        $dossier = RoomSchemaConverter::roomSchemaDir(App::rootDir());
        $version = RoomSchemaConverter::latestRoomVersion($dossier);
        $room = RoomSchemaConverter::fromFile("$dossier/$version.json")->roomColumns();

        $base = [];
        foreach ($this->db()->fetchAll(
            'SELECT TABLE_NAME AS t, COLUMN_NAME AS c FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()'
        ) as $ligne) {
            $base[(string) $ligne['t']][] = (string) $ligne['c'];
        }
        foreach ($room as $table => $colonnes) {
            self::assertArrayHasKey($table, $base, "table Room $table (schéma v$version) absente de la base : ajouter une migration");
            foreach ($colonnes as $colonne) {
                self::assertContains(
                    DataSchema::storedColumn($table, $colonne),
                    $base[$table],
                    "colonne Room $table.$colonne (schéma v$version) absente de la base : ajouter une migration"
                );
            }
            foreach (DataSchema::SYNC_COLUMNS as $colonne) {
                self::assertContains($colonne, $base[$table], "$table.$colonne absente");
            }
        }
    }

    public function testTablesEnInnoDbUtf8mb4(): void
    {
        $tables = array_column($this->db()->fetchAll(
            'SELECT TABLE_NAME AS t, ENGINE AS e, TABLE_COLLATION AS c FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()'
        ), null, 't');
        $attendues = [
            ...DataSchema::tables(),
            'catalog_proposals', 'catalog_history', 'catalog_versions', 'catalog_shares',
            'catalog_pending_changes', 'catalog_transfers', 'catalog_share_grants',
            'catalog_groups', 'catalog_group_members',
            'research_consents', 'research_exports', 'research_export_transmissions', 'research_opt_outs',
        ];
        foreach ($attendues as $table) {
            self::assertArrayHasKey($table, $tables, "table $table absente");
            self::assertSame('InnoDB', $tables[$table]['e']);
            self::assertStringStartsWith('utf8mb4', (string) $tables[$table]['c']);
        }
    }

    /**
     * Chaque clé étrangère vise une clé primaire ou unique existante, avec des
     * colonnes de même type, jeu de caractères et collation ; chaque clé
     * étrangère de Room a son équivalent.
     */
    public function testClesEtrangeresCoherentes(): void
    {
        $fks = [];
        foreach ($this->db()->fetchAll(
            'SELECT CONSTRAINT_NAME AS n, TABLE_NAME AS t, COLUMN_NAME AS c, REFERENCED_TABLE_NAME AS rt, REFERENCED_COLUMN_NAME AS rc
             FROM information_schema.KEY_COLUMN_USAGE
             WHERE TABLE_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME IS NOT NULL
             ORDER BY TABLE_NAME, CONSTRAINT_NAME, ORDINAL_POSITION'
        ) as $l) {
            $cle = $l['t'] . '.' . $l['n'];
            $fks[$cle] ??= ['table' => $l['t'], 'parent' => $l['rt'], 'cols' => [], 'parentCols' => []];
            $fks[$cle]['cols'][] = $l['c'];
            $fks[$cle]['parentCols'][] = $l['rc'];
        }
        self::assertNotEmpty($fks);

        $colonnes = [];
        foreach ($this->db()->fetchAll(
            'SELECT TABLE_NAME AS t, COLUMN_NAME AS c, COLUMN_TYPE AS ty, CHARACTER_SET_NAME AS cs, COLLATION_NAME AS co
             FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()'
        ) as $l) {
            $colonnes[$l['t'] . '.' . $l['c']] = [$l['ty'], $l['cs'], $l['co']];
        }
        $uniques = [];
        foreach ($this->db()->fetchAll(
            'SELECT TABLE_NAME AS t, INDEX_NAME AS i, COLUMN_NAME AS c FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA = DATABASE() AND NON_UNIQUE = 0 ORDER BY TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX'
        ) as $l) {
            $uniques[$l['t']][$l['i']][] = $l['c'];
        }

        foreach ($fks as $nom => $fk) {
            self::assertContains(
                $fk['parentCols'],
                array_values($uniques[$fk['parent']] ?? []),
                "$nom : les colonnes visées ne forment pas une clé primaire ou unique de {$fk['parent']}"
            );
            foreach ($fk['cols'] as $i => $col) {
                self::assertSame(
                    $colonnes[$fk['parent'] . '.' . $fk['parentCols'][$i]],
                    $colonnes[$fk['table'] . '.' . $col],
                    "$nom : type de {$fk['table']}.$col différent de la colonne visée"
                );
            }
        }

        $room = json_decode((string) file_get_contents(
            RoomSchemaConverter::roomSchemaDir(App::rootDir()) . '/' . DataSchema::ROOM_VERSION . '.json'
        ), true);
        foreach ($room['database']['entities'] as $entite) {
            foreach ($entite['foreignKeys'] ?? [] as $fkRoom) {
                $trouvee = false;
                foreach ($fks as $fk) {
                    if ($fk['table'] === $entite['tableName'] && $fk['parent'] === $fkRoom['table']
                        && array_slice($fk['cols'], 0, count($fkRoom['columns'])) === $fkRoom['columns']
                        && array_slice($fk['parentCols'], 0, count($fkRoom['referencedColumns'])) === $fkRoom['referencedColumns']) {
                        $trouvee = true;
                    }
                }
                self::assertTrue($trouvee, "clé étrangère Room {$entite['tableName']}(" . implode(',', $fkRoom['columns']) . ") absente");
            }
        }
    }

    public function testUneLigneEnfantNePeutPasViserUnAutreEspace(): void
    {
        $animal = $this->animal($this->espaceA);
        $this->assertRefuse(fn () => $this->inserer('CONSULTATIONS', [
            'uuid' => Uuid::v4(), 'idAnim' => $animal, 'workspace_id' => $this->espaceB,
        ]));
        $this->inserer('CONSULTATIONS', ['uuid' => Uuid::v4(), 'idAnim' => $animal, 'workspace_id' => $this->espaceA]);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM CONSULTATIONS'));
    }

    public function testTransfertDUnAnimalEntraineSesDonnees(): void
    {
        $food = $this->aliment(null);
        $animal = $this->animal($this->espaceA);
        $consultation = $this->inserer('CONSULTATIONS', ['uuid' => Uuid::v4(), 'idAnim' => $animal, 'workspace_id' => $this->espaceA]);
        $ration = $this->inserer('RATIONS', ['uuid' => Uuid::v4(), 'idConsult' => $consultation, 'workspace_id' => $this->espaceA]);
        $this->inserer('ALIMENTS', ['uuid' => Uuid::v4(), 'refAlimUnif' => $food, 'refRation' => $ration, 'workspace_id' => $this->espaceA]);
        $this->inserer('SUPPLEMENTAL_VARIABLES', ['idConsult' => $consultation, 'variableKind' => 1, 'value' => 2.5, 'workspace_id' => $this->espaceA]);
        $this->inserer('WEIGHT', ['uuid' => Uuid::v4(), 'refAnimal' => $animal, 'date' => '2026-12-01', 'value' => 12.4, 'workspace_id' => $this->espaceA]);

        $this->db()->execute('UPDATE ANIMALS SET workspace_id = ? WHERE uuid = ?', [$this->espaceB, $animal]);

        foreach (['CONSULTATIONS', 'RATIONS', 'ALIMENTS', 'SUPPLEMENTAL_VARIABLES', 'WEIGHT'] as $table) {
            self::assertSame(
                [$this->espaceB],
                array_column($this->db()->fetchAll("SELECT DISTINCT workspace_id FROM `$table`"), 'workspace_id'),
                "$table n'a pas suivi l'animal"
            );
        }
    }

    public function testSuppressionDUnEspaceEtDeSesDonnees(): void
    {
        $foodPersonnel = $this->aliment($this->espaceA);
        $animal = $this->animal($this->espaceA);
        $consultation = $this->inserer('CONSULTATIONS', ['uuid' => Uuid::v4(), 'idAnim' => $animal, 'workspace_id' => $this->espaceA]);
        $ration = $this->inserer('RATIONS', ['uuid' => Uuid::v4(), 'idConsult' => $consultation, 'workspace_id' => $this->espaceA]);
        $this->inserer('ALIMENTS', ['uuid' => Uuid::v4(), 'refAlimUnif' => $foodPersonnel, 'refRation' => $ration, 'workspace_id' => $this->espaceA]);
        $this->animal($this->espaceB);

        $this->db()->execute('DELETE FROM workspaces WHERE id = ?', [$this->espaceA]);

        foreach (['ANIMALS', 'CONSULTATIONS', 'RATIONS', 'ALIMENTS', 'FOOD', 'NUTRIENT_VALUES'] as $table) {
            self::assertSame(0, (int) $this->db()->fetchValue("SELECT COUNT(*) FROM `$table` WHERE workspace_id = ?", [$this->espaceA]), $table);
        }
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS'));
    }

    public function testUneFicheDuCatalogueUtiliseeNeSeSupprimePas(): void
    {
        $food = $this->aliment(null);
        $animal = $this->animal($this->espaceA);
        $consultation = $this->inserer('CONSULTATIONS', ['uuid' => Uuid::v4(), 'idAnim' => $animal, 'workspace_id' => $this->espaceA]);
        $ration = $this->inserer('RATIONS', ['uuid' => Uuid::v4(), 'idConsult' => $consultation, 'workspace_id' => $this->espaceA]);
        $this->inserer('ALIMENTS', ['uuid' => Uuid::v4(), 'refAlimUnif' => $food, 'refRation' => $ration, 'workspace_id' => $this->espaceA]);

        $this->assertRefuse(fn () => $this->db()->execute('DELETE FROM FOOD WHERE uuid = ?', [$food]));
    }

    public function testVersionsDuCatalogue(): void
    {
        $ancienne = $this->aliment(null);
        $nouvelle = $this->aliment(null);
        $this->db()->execute('UPDATE FOOD SET deprecated = 1, remplacePar = ? WHERE uuid = ?', [$nouvelle, $ancienne]);
        $this->assertRefuse(fn () => $this->db()->execute('UPDATE FOOD SET remplacePar = ? WHERE uuid = ?', ['inexistant', $nouvelle]));
        $this->assertRefuse(fn () => $this->db()->execute('DELETE FROM FOOD WHERE uuid = ?', [$nouvelle]));
    }

    public function testEnfantDuCatalogueDansLaPorteeDeSaFiche(): void
    {
        $partage = $this->aliment(null);
        $this->assertRefuse(fn () => $this->inserer('NUTRIENT_VALUES', [
            'refAliment' => $partage, 'nutrientLabel' => 'CAL', 'value' => 1.0,
            'workspace_id' => $this->espaceA, 'workspace_scope' => $this->espaceA,
        ]));
    }

    public function testAcceptationDUneFichePersonnelleDansLaBasePartagee(): void
    {
        $food = $this->aliment($this->espaceA);
        $this->db()->transaction(function () use ($food): void {
            $this->db()->execute("UPDATE FOOD SET workspace_id = NULL, workspace_scope = '' WHERE uuid = ?", [$food]);
            $this->db()->execute('UPDATE NUTRIENT_VALUES SET workspace_id = NULL WHERE refAliment = ?', [$food]);
        });
        self::assertSame(
            ['workspace_id' => null, 'workspace_scope' => ''],
            $this->db()->fetchOne('SELECT workspace_id, workspace_scope FROM NUTRIENT_VALUES WHERE refAliment = ?', [$food])
        );
    }

    public function testClesNaturellesPrefixeesParLEspace(): void
    {
        foreach ([null, $this->espaceA, $this->espaceB] as $espace) {
            $this->inserer('CUSTOM_NUTRIENTS', [
                'label' => 'TAURINE_LIBRE', 'displayName' => 'Taurine libre', 'unite' => 'mg', 'ueCode' => 'MG', 'categoryCode' => 'AA',
                'workspace_id' => $espace, 'workspace_scope' => $espace ?? '',
            ]);
            $this->inserer('CONSULTATION_KEYWORDS', ['uuid' => Uuid::v4(), 'label' => 'Obésité', 'workspace_id' => $espace, 'workspace_scope' => $espace ?? '']);
            $this->inserer('HTML_SECTIONS', ['id' => 'conseil_promenades', 'title' => 'Promenades', 'workspace_id' => $espace, 'workspace_scope' => $espace ?? '']);
        }
        // Comparaison binaire, comme SQLite : la casse distingue deux étiquettes.
        $this->inserer('CUSTOM_NUTRIENTS', ['label' => 'taurine_libre', 'workspace_id' => $this->espaceA, 'workspace_scope' => $this->espaceA]);
        $this->assertRefuse(fn () => $this->inserer('CUSTOM_NUTRIENTS', ['label' => 'TAURINE_LIBRE', 'workspace_id' => $this->espaceA, 'workspace_scope' => $this->espaceA]));
        $this->assertRefuse(fn () => $this->inserer('CONSULTATION_KEYWORDS', ['uuid' => Uuid::v4(), 'label' => 'Obésité', 'workspace_scope' => '']));
        self::assertSame(4, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM CUSTOM_NUTRIENTS'));

        // Même examen, même exercice, même étudiant dans deux écoles.
        $blind = $this->app->blindIndex();
        foreach ([$this->espaceA, $this->espaceB] as $espace) {
            $this->inserer('EXAM_GRADES', [
                'examId' => 'EXAM-2026', 'exerciseId' => 'ex1', 'studentId_enc' => 'x', 'animalName_enc' => 'x',
                'studentId_bidx' => $blind->compute(DataSchema::blindIndexUsage('EXAM_GRADES', 'studentId'), DataSchema::blindIndexInput($espace, 'etu-42')),
                'workspace_id' => $espace,
            ]);
        }
        self::assertSame(2, (int) $this->db()->fetchValue('SELECT COUNT(DISTINCT studentId_bidx) FROM EXAM_GRADES'));
    }

    public function testEspecesDesAlimentsSansIdentifiantAutoIncremente(): void
    {
        $food = $this->aliment(null);
        // Deux appareils ont numéroté leur ligne 1 : sans effet côté serveur.
        $this->inserer('ESPECES_ALIMENTS', ['id' => 1, 'refAliment' => $food, 'espece' => 'CHIEN', 'workspace_scope' => '']);
        $this->inserer('ESPECES_ALIMENTS', ['id' => 1, 'refAliment' => $food, 'espece' => 'CHAT', 'workspace_scope' => '']);
        $this->inserer('ESPECES_ALIMENTS', ['refAliment' => $food, 'espece' => 'FURET', 'workspace_scope' => '']);
        $this->assertRefuse(fn () => $this->inserer('ESPECES_ALIMENTS', ['refAliment' => $food, 'espece' => 'CHIEN', 'workspace_scope' => '']));
        self::assertSame(3, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ESPECES_ALIMENTS'));
    }

    public function testColonnesChiffrees(): void
    {
        $uuid = Uuid::v4();
        $ligne = ['uuid' => $uuid];
        $chiffre = $this->app->cipher()->encrypt($this->espaceA, 'ANIMALS', 'ownerName', DataSchema::cipherRowId('ANIMALS', $ligne), 'Mme Durand');
        $this->inserer('ANIMALS', ['uuid' => $uuid, 'ownerName_enc' => $chiffre, 'workspace_id' => $this->espaceA]);
        $stocke = (string) $this->db()->fetchValue('SELECT ownerName_enc FROM ANIMALS WHERE uuid = ?', [$uuid]);
        self::assertStringNotContainsString('Durand', $stocke);
        self::assertSame('Mme Durand', $this->app->cipher()->decrypt($this->espaceA, 'ANIMALS', 'ownerName', DataSchema::cipherRowId('ANIMALS', $ligne), $stocke));
        // L'opposition à la recherche est dans research_opt_outs (migration 0010), plus sur ANIMALS.
        self::assertSame(0, (int) $this->db()->fetchValue(
            "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ANIMALS' AND COLUMN_NAME = 'research_opt_out'"
        ));
    }

    public function testTablesDesBasesPartageesEtDeLaRecherche(): void
    {
        $groupe = Uuid::v4();
        $maintenant = '2026-12-13 12:00:00';
        $this->db()->insert('catalog_groups', ['id' => $groupe, 'name_enc' => 'x', 'created_by' => $this->auteur, 'created_at' => $maintenant, 'updated_at' => $maintenant]);
        $this->db()->insert('catalog_group_members', ['group_id' => $groupe, 'workspace_id' => $this->espaceB, 'role' => 'responsable', 'status' => 'accepted', 'created_at' => $maintenant, 'updated_at' => $maintenant]);
        $partage = ['owner_workspace_id' => $this->espaceA, 'group_id' => $groupe, 'created_at' => $maintenant];
        $this->db()->insert('catalog_shares', $partage + ['id' => Uuid::v4()]);
        $this->db()->insert('catalog_shares', $partage + ['id' => Uuid::v4(), 'table_name' => 'FOOD', 'row_id' => 'C49']);
        $this->assertRefuse(fn () => $this->db()->insert('catalog_shares', $partage + ['id' => Uuid::v4()]));
        $this->assertRefuse(fn () => $this->db()->insert('catalog_shares', $partage + ['id' => Uuid::v4(), 'table_name' => 'FOOD']));

        $proposition = [
            'id' => Uuid::v4(), 'author_id' => $this->auteur, 'kind' => 'revision', 'target_table' => 'FOOD', 'target_id' => 'C49',
            'content' => '{"uuid":"C49"}', 'justification_enc' => 'v1:1:chiffré', 'created_at' => $maintenant, 'updated_at' => $maintenant,
        ];
        $this->db()->insert('catalog_proposals', $proposition);
        $this->assertRefuse(fn () => $this->db()->insert('catalog_proposals', ['id' => Uuid::v4(), 'content' => 'pas du JSON'] + $proposition));
        $this->assertRefuse(fn () => $this->db()->insert('catalog_proposals', ['id' => Uuid::v4(), 'target_table' => 'ANIMALS'] + $proposition));

        $this->db()->insert('research_consents', ['workspace_id' => $this->espaceA, 'granted' => 1, 'policy_version' => '2026-12', 'decided_by' => $this->auteur, 'decided_at' => $maintenant]);
        $this->db()->insert('research_exports', ['id' => Uuid::v4(), 'created_at' => $maintenant, 'purpose' => 'Étude', 'criteria_json' => '{}', 'policy_version' => '2026-12']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM research_consents'));
    }

    private function animal(string $espace): string
    {
        return $this->inserer('ANIMALS', ['uuid' => Uuid::v4(), 'workspace_id' => $espace]);
    }

    /** Aliment (avec une valeur nutritionnelle) de la base partagée ou d'un espace. */
    private function aliment(?string $espace): string
    {
        $uuid = $this->inserer('FOOD', ['uuid' => Uuid::v4(), 'workspace_id' => $espace, 'workspace_scope' => $espace ?? '']);
        $this->inserer('NUTRIENT_VALUES', [
            'refAliment' => $uuid, 'nutrientLabel' => 'PROTEINE', 'value' => 25.0,
            'workspace_id' => $espace, 'workspace_scope' => $espace ?? '',
        ]);
        return $uuid;
    }

    /**
     * Insère une ligne ; les colonnes obligatoires sans valeur par défaut
     * non fournies reçoivent 0, '' ou la date courante.
     *
     * @param array<string, mixed> $valeurs
     * @return string première valeur fournie (identifiant)
     */
    private function inserer(string $table, array $valeurs): string
    {
        $colonnes = $this->db()->fetchAll(
            "SELECT COLUMN_NAME AS c, DATA_TYPE AS t FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND IS_NULLABLE = 'NO'
               AND (COLUMN_DEFAULT IS NULL OR COLUMN_DEFAULT = 'NULL') AND EXTRA NOT LIKE '%auto_increment%'",
            [$table]
        );
        $valeurs += ['created_by' => $this->auteur, 'updated_by' => $this->auteur];
        foreach ($colonnes as $colonne) {
            $valeurs[$colonne['c']] ??= match ((string) $colonne['t']) {
                'int', 'tinyint', 'bigint', 'smallint', 'double' => 0,
                'datetime' => '2026-12-13 12:00:00.000',
                default => '',
            };
        }
        $this->db()->insert($table, $valeurs);
        return (string) reset($valeurs);
    }

    private function assertRefuse(callable $ecriture): void
    {
        try {
            $ecriture();
        } catch (PDOException $e) {
            // Violation de contrainte : SQLSTATE 23000, sauf une contrainte
            // CHECK sous MySQL 8, signalée en HY000 avec le code 3819.
            $sqlstate = (string) $e->errorInfo[0];
            self::assertTrue(
                $sqlstate === '23000' || ($sqlstate === 'HY000' && ($e->errorInfo[1] ?? null) === 3819),
                $e->getMessage()
            );
            return;
        }
        self::fail('écriture acceptée alors qu\'elle devait être refusée');
    }
}
