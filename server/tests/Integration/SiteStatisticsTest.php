<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Schema\RoomTables;
use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * GET /admin/stats : files d'attente de l'administration et statistiques
 * d'usage, en nombres seulement.
 */
final class SiteStatisticsTest extends IntegrationTestCase
{
    public function testFilesDAttenteEtComptes(): void
    {
        [$admin] = $this->createAdmin();
        $veto = $this->createUser('veto@example.org');
        $this->createUser('etu@example.org', User::STATUS_ACTIVE, 'Léa Étudiante', 'etudiant');
        $this->createUser('p1@example.org', User::STATUS_PENDING_ADMIN);
        $this->clock->advance(3600);
        $this->createUser('p2@example.org', User::STATUS_PENDING_ADMIN);
        $this->createUser('r@example.org', User::STATUS_REFUSED);
        $this->app->workspaces()->create($veto->id, 'cabinet', 'Clinique des Lilas');
        $this->app->workspaceRequests()->create($veto->id, 'ecole', 'École de Lyon', null);

        // Une connexion compte comme une activité récente.
        self::assertSame(200, $this->client()->post('/auth/login', ['email' => 'veto@example.org', 'password' => self::PASSWORD])->status());

        $r = $this->client()->actingAs($admin, totpVerified: true)->get('/admin/stats');
        self::assertSame(200, $r->status(), $r->body());
        $s = $r->json();

        self::assertSame(12, $s['months']);
        self::assertSame(2, $s['pending']['accounts']['count']);
        self::assertSame('2026-12-13T12:00:00Z', $s['pending']['accounts']['oldestAt'], 'la plus ancienne inscription en attente');
        self::assertSame(1, $s['pending']['workspaceRequests']['count']);
        self::assertSame(['count' => 0, 'oldestAt' => null], $s['pending']['proposals']);
        self::assertSame(['count' => 0, 'oldestAt' => null], $s['pending']['catalogChanges']);

        self::assertSame(6, $s['accounts']['total']);
        self::assertSame(
            ['pending_email' => 0, 'pending_admin' => 2, 'active' => 3, 'refused' => 1, 'disabled' => 0],
            $s['accounts']['byStatus']
        );
        self::assertSame(['veterinaire' => 1, 'etudiant' => 1, 'enseignant' => 0, 'autre' => 1], $s['accounts']['byProfession']);
        self::assertSame(1, $s['accounts']['admins']);
        self::assertSame(1, $s['accounts']['totp']);
        self::assertGreaterThanOrEqual(1, $s['accounts']['active7']);
        self::assertLessThanOrEqual($s['accounts']['active30'], $s['accounts']['active7']);
        self::assertLessThanOrEqual(3, $s['accounts']['active90']);

        self::assertSame(['personal' => 3, 'cabinet' => 1, 'ecole' => 0], $s['workspaces']['byType']);
        self::assertSame(1, $s['workspaces']['organisationMembers']);
        self::assertGreaterThanOrEqual(1, $s['sessions']['open']);

        // Des nombres seulement : aucune adresse, aucun nom, aucun identifiant.
        $corps = $r->body();
        foreach (['example.org', 'Lilas', 'Lyon', 'Étudiante', $veto->id, $admin->id] as $interdit) {
            self::assertStringNotContainsString($interdit, $corps);
        }
    }

    public function testDonneesEtEvolutionParMois(): void
    {
        [$admin] = $this->createAdmin();
        $veto = $this->createUser('veto@example.org');
        $ws = (string) $this->app->workspaces()->personalWorkspaceId($veto->id);
        $client = $this->client()->actingAs($veto);

        $animal = $this->ligne('ANIMALS', ['uuid' => Uuid::v4(), 'nom' => 'Rex', 'sexId' => 1, 'specieId' => 'CHIEN']);
        $supprime = $this->ligne('ANIMALS', ['uuid' => Uuid::v4(), 'nom' => 'Mina', 'sexId' => 2, 'specieId' => 'CHAT']);
        $consultation = $this->ligne('CONSULTATIONS', [
            'uuid' => Uuid::v4(), 'idAnim' => $animal['uuid'], 'date' => '2026-12-13', 'weight' => 12.5,
            'typeConsultation' => 'STANDARD', 'coefficientAjustement' => 1.0,
        ]);
        $r = $client->post("/workspaces/$ws/sync", ['changes' => [
            ['table' => 'ANIMALS', 'row' => $animal, 'baseRowVersion' => null],
            ['table' => 'ANIMALS', 'row' => $supprime, 'baseRowVersion' => null],
            ['table' => 'CONSULTATIONS', 'row' => $consultation, 'baseRowVersion' => null],
        ]]);
        self::assertSame(200, $r->status(), $r->body());
        $this->db()->execute('UPDATE `ANIMALS` SET deleted = 1 WHERE uuid = ?', [$supprime['uuid']]);
        // Un animal créé il y a deux mois, et un il y a plus de trois mois (hors de la période demandée).
        foreach (['2026-10-05 09:00:00.000', '2026-08-20 09:00:00.000'] as $date) {
            $ancien = $this->ligne('ANIMALS', ['uuid' => Uuid::v4(), 'nom' => 'Ancien', 'sexId' => 1, 'specieId' => 'CHIEN']);
            $r = $client->post("/workspaces/$ws/sync", ['changes' => [['table' => 'ANIMALS', 'row' => $ancien, 'baseRowVersion' => null]]]);
            self::assertSame(200, $r->status(), $r->body());
            $this->db()->execute('UPDATE `ANIMALS` SET created_at = ?, updated_at = ? WHERE uuid = ?', [$date, $date, $ancien['uuid']]);
        }

        $adminClient = $this->client()->actingAs($admin, totpVerified: true);
        $s = $adminClient->get('/admin/stats?months=3')->json();

        self::assertSame(3, $s['data']['animals'], 'les fiches supprimées ne comptent pas');
        self::assertSame(0, $s['data']['herds']);
        self::assertSame(1, $s['data']['consultations']);
        self::assertSame(1, $s['workspaces']['active30'], 'un seul espace a écrit depuis 30 jours');

        self::assertSame(['2026-10', '2026-11', '2026-12'], array_column($s['series'], 'month'));
        self::assertSame([1, 0, 1], array_column($s['series'], 'animals'));
        self::assertSame([0, 0, 1], array_column($s['series'], 'consultations'));
        self::assertSame([0, 0, 2], array_column($s['series'], 'signups'));

        // Période bornée, paramètre invalide refusé.
        self::assertCount(36, $adminClient->get('/admin/stats?months=500')->json()['series']);
        self::assertSame(422, $adminClient->get('/admin/stats?months=douze')->status());
    }

    public function testReserveAuxAdministrateursValidesParTotp(): void
    {
        [$admin] = $this->createAdmin();
        $utilisateur = $this->createUser('u@example.org');

        $r = $this->client()->actingAs($admin, totpVerified: false)->get('/admin/stats');
        self::assertSame(403, $r->status());
        self::assertSame('admin_totp_required', $r->error());
        $r = $this->client()->actingAs($utilisateur, totpVerified: true)->get('/admin/stats');
        self::assertSame(403, $r->status());
        self::assertSame('admin_required', $r->error());
        self::assertSame(401, $this->client()->get('/admin/stats')->status());
        self::assertSame([], $this->app->adminLog()->list(), 'une lecture n\'est pas journalisée');
    }

    /**
     * Ligne Room complète : valeurs par défaut selon le type, puis $valeurs.
     *
     * @param array<string, mixed> $valeurs
     * @return array<string, mixed>
     */
    private function ligne(string $table, array $valeurs): array
    {
        $ligne = [];
        foreach (RoomTables::TABLES[$table]['columns'] as $nom => $colonne) {
            $ligne[$nom] = array_key_exists($nom, $valeurs) ? $valeurs[$nom] : ($colonne['nullable'] ? null : match ($colonne['type']) {
                'bool' => false,
                'int', 'bigint' => 0,
                'double' => 0.0,
                default => '',
            });
        }
        return $ligne;
    }
}
