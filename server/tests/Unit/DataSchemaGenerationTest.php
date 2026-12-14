<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\TestCase;
use VetNutri\App;
use VetNutri\Db\Migrator;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomSchemaConverter;
use VetNutri\Schema\RoomTables;

/**
 * Migration 0003 générée depuis le schéma Room (sans base de données).
 */
final class DataSchemaGenerationTest extends TestCase
{
    private static function dossierRoom(): string
    {
        return RoomSchemaConverter::roomSchemaDir(App::rootDir());
    }

    private static function migration(): string
    {
        return (string) file_get_contents(App::rootDir() . '/migrations/' . DataSchema::MIGRATION . '.sql');
    }

    public function testLaMigrationEstCelleQueProduitLeGenerateur(): void
    {
        $sql = RoomSchemaConverter::fromFile(self::dossierRoom() . '/' . DataSchema::ROOM_VERSION . '.json')->toSql();
        self::assertSame(
            $sql,
            self::migration(),
            'migrations/' . DataSchema::MIGRATION . '.sql modifiée à la main ou règles changées : relancer php bin/generate-data-schema.php'
        );
    }

    public function testRoomTablesEstCeQueProduitLeGenerateur(): void
    {
        $php = RoomSchemaConverter::fromFile(self::dossierRoom() . '/' . DataSchema::ROOM_VERSION . '.json')->toRoomTablesPhp();
        self::assertSame(
            $php,
            (string) file_get_contents(App::rootDir() . '/' . RoomSchemaConverter::ROOM_TABLES_FILE),
            RoomSchemaConverter::ROOM_TABLES_FILE . ' modifié à la main ou règles changées : relancer php bin/generate-data-schema.php'
        );
    }

    /**
     * Métadonnées de synchronisation : toutes les tables, toutes les colonnes
     * Room, parents avant enfants, clés cohérentes avec la migration.
     */
    public function testRoomTablesCoherent(): void
    {
        $convertisseur = RoomSchemaConverter::fromFile(self::dossierRoom() . '/' . DataSchema::ROOM_VERSION . '.json');
        self::assertSame(DataSchema::ROOM_VERSION, RoomTables::ROOM_VERSION);
        $ordre = RoomTables::ORDER;
        self::assertEqualsCanonicalizing(DataSchema::tables(), $ordre);
        self::assertSame($ordre, array_keys(RoomTables::TABLES));
        $sql = self::migration();
        foreach (RoomTables::TABLES as $table => $meta) {
            self::assertSame($convertisseur->roomColumns()[$table], array_keys($meta['columns']));
            self::assertSame(DataSchema::isCatalog($table), $meta['catalog']);
            foreach ($meta['columns'] as $nom => $colonne) {
                self::assertContains($colonne['type'], ['text', 'int', 'bigint', 'double', 'bool'], "$table.$nom");
                self::assertSame(DataSchema::storedColumn($table, $nom), $colonne['stored']);
            }
            foreach ([...$meta['primaryKey'], ...$meta['syncKey']] as $colonne) {
                self::assertArrayHasKey($colonne, $meta['columns']);
                self::assertFalse(DataSchema::isEncrypted($table, $colonne) && !DataSchema::isBlindIndexed($table, $colonne), "clé chiffrée sans index aveugle : $table.$colonne");
            }
            self::assertStringContainsString(
                'PRIMARY KEY (' . implode(', ', array_map(static fn (string $c): string => "`$c`", $meta['serverPrimaryKey'])) . ')',
                (string) preg_replace('/^.*?CREATE TABLE `' . $table . '` \((.*?)\) ENGINE.*$/s', '$1', $sql)
            );
            foreach ($meta['foreignKeys'] as $fk) {
                self::assertLessThan(array_search($table, $ordre, true), array_search($fk['table'], $ordre, true), "$table après {$fk['table']}");
            }
        }
        self::assertSame(['studentId'], array_values(array_filter(
            RoomTables::TABLES['EXAM_GRADES']['primaryKey'],
            static fn (string $c): bool => DataSchema::isEncrypted('EXAM_GRADES', $c)
        )));
        self::assertSame(['refAliment', 'espece'], RoomTables::TABLES['ESPECES_ALIMENTS']['syncKey']);
        self::assertSame(['workspace_id', 'examId', 'exerciseId', 'studentId_bidx'], RoomTables::TABLES['EXAM_GRADES']['serverPrimaryKey']);
    }

    public function testChaqueColonneRoomEstRepriseDansLaMigration(): void
    {
        $convertisseur = RoomSchemaConverter::fromFile(self::dossierRoom() . '/' . DataSchema::ROOM_VERSION . '.json');
        $tables = self::tablesDeLaMigration(self::migration());
        $colonnesRoom = $convertisseur->roomColumns();
        self::assertCount(count(DataSchema::tables()), $colonnesRoom);
        foreach ($colonnesRoom as $table => $colonnes) {
            self::assertArrayHasKey($table, $tables, "table Room $table absente de la migration");
            foreach ($colonnes as $colonne) {
                $stockee = DataSchema::storedColumn($table, $colonne);
                self::assertContains($stockee, $tables[$table], "colonne Room $table.$colonne absente de la migration");
            }
            foreach (DataSchema::SYNC_COLUMNS as $colonne) {
                self::assertContains($colonne, $tables[$table], "colonne de synchronisation $table.$colonne absente");
            }
        }
    }

    /**
     * Le plus récent schéma Room doit être couvert par les règles : une table
     * nouvelle non classée fait échouer la génération.
     */
    public function testLeDernierSchemaRoomEstClasse(): void
    {
        $version = RoomSchemaConverter::latestRoomVersion(self::dossierRoom());
        self::assertGreaterThanOrEqual(DataSchema::ROOM_VERSION, $version);
        $sql = RoomSchemaConverter::fromFile(self::dossierRoom() . "/$version.json")->toSql();
        self::assertStringContainsString('CREATE TABLE `ANIMALS`', $sql);
    }

    public function testColonnesChiffreesEtIndexAveugles(): void
    {
        $tables = self::tablesDeLaMigration(self::migration());
        foreach (DataSchema::ENCRYPTED_COLUMNS as $table => $colonnes) {
            foreach (array_keys($colonnes) as $colonne) {
                self::assertContains($colonne . '_enc', $tables[$table]);
                self::assertNotContains($colonne, $tables[$table], "$table.$colonne ne doit pas exister en clair");
            }
        }
        self::assertContains('studentId_bidx', $tables['EXAM_GRADES']);
        self::assertContains('research_opt_out', $tables['ANIMALS']);
        foreach (DataSchema::VERSIONED_TABLES as $table) {
            self::assertContains('remplacePar', $tables[$table]);
            self::assertContains('version', $tables[$table]);
        }
    }

    public function testDecoupageEnInstructions(): void
    {
        $instructions = Migrator::splitStatements(self::migration());
        $creations = array_filter($instructions, static fn (string $i): bool => str_starts_with($i, 'CREATE TABLE'));
        self::assertCount(count($instructions), $creations, 'la migration ne contient que des CREATE TABLE');
        self::assertCount(count(DataSchema::tables()) + 9, $creations);
    }

    public function testTableNonClasseeRefusee(): void
    {
        $schema = json_decode((string) file_get_contents(self::dossierRoom() . '/' . DataSchema::ROOM_VERSION . '.json'), true);
        $schema['database']['entities'][] = [
            'tableName' => 'NOUVELLE_TABLE',
            'fields' => [['columnName' => 'uuid', 'affinity' => 'TEXT', 'notNull' => true]],
            'primaryKey' => ['autoGenerate' => false, 'columnNames' => ['uuid']],
        ];
        $this->expectException(\RuntimeException::class);
        $this->expectExceptionMessage('NOUVELLE_TABLE');
        (new RoomSchemaConverter($schema))->toSql();
    }

    /**
     * Colonnes de chaque CREATE TABLE (noms entre accents graves).
     *
     * @return array<string, list<string>>
     */
    private static function tablesDeLaMigration(string $sql): array
    {
        $tables = [];
        foreach (Migrator::splitStatements($sql) as $instruction) {
            if (!preg_match('/^CREATE TABLE `?(\w+)`? \((.*)\)[^)]*$/s', $instruction, $m)) {
                continue;
            }
            preg_match_all('/^\s*`?(\w+)`? (?!KEY|\()/m', $m[2], $colonnes);
            $tables[$m[1]] = array_values(array_filter(
                $colonnes[1],
                static fn (string $c): bool => !in_array($c, ['PRIMARY', 'UNIQUE', 'KEY', 'CONSTRAINT'], true)
            ));
        }
        return $tables;
    }
}
