<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;

final class MigrationsTest extends IntegrationTestCase
{
    public function testToutesLesTablesExistentEnInnoDbUtf8mb4(): void
    {
        $tables = $this->db()->fetchAll(
            'SELECT TABLE_NAME AS t, ENGINE AS e, TABLE_COLLATION AS c FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()'
        );
        $parNom = array_column($tables, null, 't');
        foreach ([
            'schema_migrations', 'users', 'sessions', 'email_verifications', 'password_resets',
            'login_attempts', 'recovery_codes', 'admin_log', 'data_keys',
            'workspaces', 'workspace_members', 'invitation_keys', 'invitation_key_uses', 'workspace_revisions',
        ] as $table) {
            self::assertArrayHasKey($table, $parNom, "table $table absente");
            self::assertSame('InnoDB', $parNom[$table]['e']);
            self::assertStringStartsWith('utf8mb4', (string) $parNom[$table]['c']);
        }
    }

    public function testMigrationsNoteesEtRelanceSansEffet(): void
    {
        $migrator = $this->app->migrator();
        // Toutes les migrations du dossier (d'autres modules en ajoutent).
        self::assertSame(['0001_comptes', '0002_espaces'], array_slice($migrator->applied(), 0, 2));
        self::assertSame(array_keys($migrator->available()), $migrator->applied());
        self::assertSame([], $migrator->pending());
        self::assertSame([], $migrator->migrate());
    }
}
