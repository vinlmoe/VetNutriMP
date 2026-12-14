<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\Totp;
use VetNutri\Legal\Terms;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\AccountService;
use VetNutri\User\User;
use VetNutri\Workspace\Role;

/**
 * Droits RGPD (export et suppression du compte) et conditions d'utilisation.
 */
final class CompteRgpdTest extends IntegrationTestCase
{
    // --- Conditions d'utilisation ---------------------------------------------------------

    public function testInscriptionExigeLesConditionsEtNoteLaVersion(): void
    {
        $corps = [
            'email' => 'cgu@example.org', 'password' => 'Un mot de passe solide 2026',
            'displayName' => 'Dr Cgu', 'profession' => 'veterinaire',
        ];
        $r = $this->client()->post('/auth/register', $corps);
        self::assertSame(422, $r->status());
        self::assertSame('terms_not_accepted', $r->error());
        self::assertSame('acceptTerms', $r->json()['field']);
        self::assertNull($this->app->users()->findByEmail('cgu@example.org'), 'aucun compte sans acceptation');

        $r = $this->client()->post('/auth/register', $corps + ['acceptTerms' => true, 'termsVersion' => '2020-01-01']);
        self::assertSame(409, $r->status());
        self::assertSame('terms_outdated', $r->error());
        self::assertSame(Terms::VERSION, $r->json()['currentVersion']);

        $r = $this->client()->post('/auth/register', $corps + ['acceptTerms' => true, 'termsVersion' => Terms::VERSION]);
        self::assertSame(201, $r->status(), $r->body());
        $user = $this->app->users()->findByEmail('cgu@example.org');
        self::assertNotNull($user);
        self::assertSame(Terms::VERSION, $user->termsVersion);
        self::assertSame('2026-12-13 12:00:00', $user->termsAcceptedAt);
    }

    public function testCompteAnterieurAccepteLaNouvelleVersion(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);
        $terms = $client->get('/auth/me')->json()['terms'];
        self::assertNull($terms['acceptedVersion']);
        self::assertFalse($terms['upToDate']);
        self::assertSame(Terms::VERSION, $terms['currentVersion']);

        self::assertSame(409, $client->post('/account/terms', ['termsVersion' => '2001-01-01'])->status());
        $r = $client->post('/account/terms', ['termsVersion' => Terms::VERSION]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertTrue($r->json()['upToDate']);
        self::assertTrue($client->get('/auth/me')->json()['terms']['upToDate']);

        $legal = $this->client()->get('/legal');
        self::assertSame(200, $legal->status(), 'page publique');
        self::assertSame(Terms::VERSION, $legal->json()['termsVersion']);
        self::assertSame('/cgu.html', $legal->json()['pages']['fr']['terms']);
    }

    public function testPagesPublieesPortentLaVersionEtLaMentionDeRelecture(): void
    {
        $racine = dirname(__DIR__, 2) . '/public';
        foreach (['cgu.html', 'confidentialite.html', 'terms.html', 'privacy.html'] as $page) {
            $html = (string) file_get_contents($racine . '/' . $page);
            self::assertStringContainsString(Terms::VERSION, $html, $page);
            self::assertMatchesRegularExpression('/<!--[^>]*juriste/sui', $html, "$page : mention de relecture en commentaire");
            self::assertStringNotContainsString('<script', $html, "$page : aucun script (CSP du site)");
        }
    }

    // --- Export ---------------------------------------------------------------------------

    public function testExportContientToutesLesDonneesDuCompteDechiffrees(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);
        $ws = $this->personnel($user);
        $animal = $this->animal($client, $ws, 'Médor', 'Mme Propriétaire');
        $client->put("/workspaces/$ws/research/consent", ['granted' => true, 'policyVersion' => \VetNutri\Research\ResearchConsents::POLICY_VERSION]);

        // Un cabinet partagé : appartenance listée, données non exportées (elles sont au cabinet).
        $autre = $this->createUser('autre@example.org');
        $cabinet = $this->app->workspaces()->create($autre->id, 'cabinet', 'Clinique des Lilas')['id'];
        $this->app->workspaces()->addMember($cabinet, $user->id, Role::VETERINAIRE);
        $this->animal($this->client()->actingAs($autre), $cabinet, 'Félix', 'M. Client du cabinet');

        $r = $client->get('/account/export');
        self::assertSame(200, $r->status(), $r->body());
        self::assertStringContainsString('attachment; filename="vetnutri-export-2026-12-13.json"', (string) $r->header('Content-Disposition'));
        self::assertSame('no-store', $r->header('Cache-Control'));
        $export = $r->json();
        self::assertSame(AccountService::EXPORT_FORMAT, $export['format']);
        self::assertSame('veto@example.org', $export['profile']['email']);
        self::assertSame('12345', $export['profile']['ordinalNumber']);
        self::assertArrayNotHasKey('passwordHash', $export['profile']);
        self::assertSame([$ws, $cabinet], array_column($export['memberships'], 'workspaceId'));
        self::assertSame([true, false], array_column($export['memberships'], 'exportedBelow'));
        self::assertCount(1, $export['workspaces'], 'seul l\'espace détenu est exporté avec ses lignes');
        $lignes = $export['workspaces'][0]['rows'];
        self::assertSame($animal, $lignes['ANIMALS'][0]['uuid']);
        self::assertSame('Mme Propriétaire', $lignes['ANIMALS'][0]['ownerName'], 'déchiffré');
        self::assertArrayHasKey('CONSULTATIONS', $lignes);
        self::assertStringNotContainsString('M. Client du cabinet', $r->body());
        self::assertSame([true], array_column($export['researchDecisions']['consents'], 'granted'));
        self::assertNotEmpty($export['security']['sessions']);
        self::assertStringNotContainsString('csrf', strtolower($r->body()), 'aucun secret de session');
    }

    public function testExportSansSessionRefuse(): void
    {
        self::assertSame(401, $this->client()->get('/account/export')->status());
        self::assertSame(401, $this->client()->post('/account/delete', ['password' => self::PASSWORD])->status());
    }

    // --- Suppression ----------------------------------------------------------------------

    public function testSuppressionEffaceLEspacePersonnelEtAnonymiseLesEspacesPartages(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);
        $ws = $this->personnel($user);
        $this->animal($client, $ws, 'Médor', 'Mme Propriétaire');

        $autre = $this->createUser('autre@example.org');
        $cabinet = $this->app->workspaces()->create($autre->id, 'cabinet', 'Clinique des Lilas')['id'];
        $this->app->workspaces()->addMember($cabinet, $user->id, Role::VETERINAIRE);
        $animalCabinet = $this->animal($client, $cabinet, 'Félix', 'M. Client');
        $seul = $this->app->workspaces()->create($user->id, 'cabinet', 'Mon cabinet sans membre')['id'];

        $impact = $client->get('/account/deletion')->json();
        self::assertTrue($impact['canDelete']);
        self::assertSame([$ws, $seul], array_column($impact['workspacesDeleted'], 'id'));
        self::assertSame([$cabinet], array_column($impact['workspacesLeft'], 'id'));
        self::assertFalse($impact['totpRequired']);

        $r = $client->post('/account/delete', ['password' => 'faux mot de passe']);
        self::assertSame(403, $r->status());
        self::assertSame('invalid_password', $r->error());
        self::assertNotNull($this->app->users()->findById($user->id));

        // Entrées antérieures du journal qui visent le compte.
        $this->app->adminLog()->record(null, 'account_validate', 'user', $user->id, ['to' => 'active']);
        $this->app->adminLog()->record(null, 'user_totp_reset', 'user', $user->id);

        $r = $client->post('/account/delete', ['password' => self::PASSWORD]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM admin_log WHERE target_id = ?', [$user->id]));
        self::assertSame(1, (int) $this->db()->fetchValue("SELECT COUNT(*) FROM admin_log WHERE action = 'user_totp_reset' AND target_id IS NULL"));
        self::assertSame(2, $r->json()['workspacesDeleted']);
        self::assertSame(1, $r->json()['workspacesLeft']);
        self::assertStringContainsString('Max-Age=0', implode(';', $r->response->cookies()));

        self::assertNull($this->app->users()->findById($user->id));
        self::assertNull($this->app->users()->findByEmail('veto@example.org'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM workspaces WHERE id IN (?, ?)', [$ws, $seul]));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM ANIMALS WHERE workspace_id = ?', [$ws]));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions WHERE user_id = ?', [$user->id]));
        // Données du cabinet gardées, sans trace de l'auteur.
        $ligne = $this->db()->fetchOne('SELECT created_by, updated_by FROM ANIMALS WHERE uuid = ? AND workspace_id = ?', [$animalCabinet, $cabinet]);
        self::assertSame(['created_by' => null, 'updated_by' => null], $ligne);
        foreach (RoomTables::ORDER as $table) {
            self::assertSame(0, (int) $this->db()->fetchValue(
                "SELECT COUNT(*) FROM `$table` WHERE created_by = ? OR updated_by = ?", [$user->id, $user->id]
            ), $table);
        }
        // Journal sans donnée personnelle.
        $journal = $this->db()->fetchOne("SELECT * FROM admin_log WHERE action = 'account_deleted'");
        self::assertNotNull($journal);
        self::assertNull($journal['admin_id']);
        self::assertNull($journal['target_id']);
        self::assertStringNotContainsString($user->id, (string) $journal['details']);
        self::assertStringNotContainsString('veto@', (string) $journal['details']);
        // Courriel de confirmation à l'ancienne adresse.
        self::assertStringContainsString('supprimé', (string) $this->mailer->last()?->subject);
        // La session est fermée.
        self::assertSame(401, $client->get('/auth/me')->status());
    }

    public function testSeulResponsableDUnCabinetAvecMembresDoitTransmettre(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);
        $cabinet = $this->app->workspaces()->create($user->id, 'cabinet', 'Clinique du Port')['id'];
        $membre = $this->createUser('membre@example.org');
        $this->app->workspaces()->addMember($cabinet, $membre->id, Role::ASSISTANT);

        $impact = $client->get('/account/deletion')->json();
        self::assertFalse($impact['canDelete']);
        self::assertSame([$cabinet], array_column($impact['blockers'], 'id'));
        self::assertSame(1, $impact['blockers'][0]['otherMembers']);

        $r = $client->post('/account/delete', ['password' => self::PASSWORD]);
        self::assertSame(409, $r->status());
        self::assertSame('sole_responsible', $r->error());
        self::assertSame($cabinet, $r->json()['workspaces'][0]['id']);
        self::assertNotNull($this->app->users()->findById($user->id), 'rien n\'est supprimé');

        // Responsabilité transmise : la suppression passe, le cabinet reste au membre.
        $this->app->workspaces()->changeRole($cabinet, $membre->id, Role::RESPONSABLE);
        $r = $client->post('/account/delete', ['password' => self::PASSWORD]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertNotNull($this->app->workspaces()->find($cabinet));
        self::assertSame([$membre->id], array_column($this->app->workspaces()->members($cabinet), 'userId'));
    }

    public function testDoubleAuthentificationExigeeEtDernierAdministrateurRefuse(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $client = $this->client()->actingAs($admin, true);
        $r = $client->post('/account/delete', ['password' => self::PASSWORD]);
        self::assertSame(401, $r->status());
        self::assertSame('totp_required', $r->error());
        $r = $client->post('/account/delete', ['password' => self::PASSWORD, 'totp' => '000000']);
        self::assertSame('invalid_totp', $r->error());

        $this->clock->advance(30);
        $r = $client->post('/account/delete', ['password' => self::PASSWORD, 'totp' => Totp::code($secret, $this->clock->now()->getTimestamp())]);
        self::assertSame(409, $r->status());
        self::assertSame('last_admin', $r->error());
        self::assertTrue($client->get('/account/deletion')->json()['lastAdmin']);

        // Un second administrateur : le premier peut partir.
        [$second] = $this->createAdmin('admin2@example.org');
        self::assertSame(User::ROLE_ADMIN, $second->role);
        $this->clock->advance(30);
        $r = $client->post('/account/delete', ['password' => self::PASSWORD, 'totp' => Totp::code($secret, $this->clock->now()->getTimestamp())]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertNull($this->app->users()->findById($admin->id));
    }

    public function testCompteEnAttentePeutRetirerSonInscription(): void
    {
        $user = $this->createUser('attente@example.org', User::STATUS_PENDING_ADMIN);
        $client = $this->client()->actingAs($user);
        self::assertSame(200, $client->get('/account/export')->status());
        $r = $client->post('/account/delete', ['password' => self::PASSWORD]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(0, $r->json()['workspacesDeleted']);
        self::assertNull($this->app->users()->findById($user->id));
    }

    // --- Outils ---------------------------------------------------------------------------

    private function personnel(User $user): string
    {
        return (string) $this->app->workspaces()->personalWorkspaceId($user->id);
    }

    /** Animal et consultation envoyés par la synchronisation ; renvoie l'uuid de l'animal. */
    private function animal(HttpClient $client, string $ws, string $nom, string $proprietaire): string
    {
        $a = $this->ligne('ANIMALS', ['uuid' => Uuid::v4(), 'nom' => $nom, 'ownerName' => $proprietaire, 'specieId' => 'DOG']);
        $c = $this->ligne('CONSULTATIONS', [
            'uuid' => Uuid::v4(), 'idAnim' => $a['uuid'], 'date' => '2026-12-01', 'cRendu' => 'Compte rendu',
            'weight' => 12.5, 'typeConsultation' => 'STANDARD', 'coefficientAjustement' => 1.0,
        ]);
        $r = $client->post("/workspaces/$ws/sync", ['changes' => [
            ['table' => 'ANIMALS', 'row' => $a, 'baseRowVersion' => null],
            ['table' => 'CONSULTATIONS', 'row' => $c, 'baseRowVersion' => null],
        ]]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(['applied', 'applied'], array_column($r->json()['results'], 'status'), $r->body());
        return (string) $a['uuid'];
    }

    /**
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
