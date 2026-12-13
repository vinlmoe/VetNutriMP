<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\TestCase;
use VetNutri\Db\Migrator;

final class MigrationSplitTest extends TestCase
{
    public function testDecoupageIgnoreCommentairesEtChaines(): void
    {
        $sql = <<<'SQL'
            -- commentaire ; avec point-virgule
            CREATE TABLE a (x VARCHAR(10) DEFAULT 'a;b'); # autre ; commentaire
            /* bloc ; */ INSERT INTO a VALUES ('l''apostrophe ; ici');
            INSERT INTO a VALUES ("double \" ; guillemet")
            SQL;
        $instructions = Migrator::splitStatements($sql);
        self::assertCount(3, $instructions);
        self::assertStringContainsString("DEFAULT 'a;b'", $instructions[0]);
        self::assertStringContainsString("'l''apostrophe ; ici'", $instructions[1]);
        self::assertStringContainsString('"double \" ; guillemet"', $instructions[2]);
    }

    public function testMigrationsDuProjetBienNommees(): void
    {
        $fichiers = glob(dirname(__DIR__, 2) . '/migrations/*.sql') ?: [];
        self::assertNotEmpty($fichiers);
        foreach ($fichiers as $fichier) {
            self::assertMatchesRegularExpression('/^\d{4}_[a-z0-9_]+\.sql$/', basename($fichier));
            self::assertNotEmpty(Migrator::splitStatements((string) file_get_contents($fichier)));
        }
    }
}
