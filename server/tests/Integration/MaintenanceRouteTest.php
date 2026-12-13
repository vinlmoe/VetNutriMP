<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;

final class MaintenanceRouteTest extends IntegrationTestCase
{
    public function testDesactiveeParDefaut(): void
    {
        $r = $this->client()->post('/maintenance/migrate', null, ['X-Maintenance-Token' => 'peu importe']);
        self::assertSame(404, $r->status());
    }

    public function testJetonExigeEtLimite(): void
    {
        $jeton = bin2hex(random_bytes(32));
        $app = $this->createApp(['maintenance' => ['migrate_token_sha256' => hash('sha256', $jeton)]]);
        $client = $this->client($app);

        $r = $client->post('/maintenance/migrate', null, ['X-Maintenance-Token' => $jeton]);
        self::assertSame(200, $r->status());
        self::assertSame(['applied' => [], 'pending' => []], $r->json());

        for ($i = 0; $i < 5; $i++) {
            self::assertSame(403, $client->post('/maintenance/migrate', null, ['X-Maintenance-Token' => 'faux'])->status());
        }
        self::assertSame(429, $client->post('/maintenance/migrate', null, ['X-Maintenance-Token' => $jeton])->status());
    }

    /**
     * Première installation sans SSH : la base est vide (pas même la table
     * des tentatives). La route doit appliquer toutes les migrations.
     */
    public function testBaseVide(): void
    {
        $jeton = bin2hex(random_bytes(32));
        $app = $this->createApp(['maintenance' => ['migrate_token_sha256' => hash('sha256', $jeton)]]);
        $migrator = $app->migrator();
        $migrator->dropAllTables();
        try {
            $client = $this->client($app);
            $r = $client->post('/maintenance/migrate', null, ['X-Maintenance-Token' => 'faux']);
            self::assertSame(403, $r->status(), 'jeton faux, base vide');
            self::assertFalse($app->db()->tableExists('users'), 'rien appliqué');

            $r = $client->post('/maintenance/migrate', null, ['X-Maintenance-Token' => $jeton]);
            self::assertSame(200, $r->status(), (string) $r->body());
            self::assertSame(array_keys($migrator->available()), $r->json()['applied']);
            self::assertSame([], $r->json()['pending']);
            self::assertTrue($app->db()->tableExists('login_attempts'));
        } finally {
            // Les tests suivants ont besoin du schéma complet.
            $migrator->migrate();
        }
    }
}
