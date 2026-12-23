<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\Totp;
use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * Administration du site : organisations (membres, organisation sans responsable), fiche d'un
 * compte et ses sessions, révocation d'une clé, journal, état et maintenance du serveur.
 */
final class OrganisationsAdminTest extends IntegrationTestCase
{
    private User $admin;
    private string $secret;
    private HttpClient $http;
    private User $chef;
    private string $clinique;

    protected function setUp(): void
    {
        parent::setUp();
        [$this->admin, $this->secret] = $this->createAdmin();
        $this->http = $this->client()->actingAs($this->admin, true);
        $this->chef = $this->createUser('chef@example.org', displayName: 'Dr Chef');
        $this->clinique = (string) $this->app->workspaces()->create($this->chef->id, 'cabinet', 'Clinique des Alpes')['id'];
    }

    public function testRoutesReserveesAuxAdministrateursDontLaSessionEstValidee(): void
    {
        $routes = [
            ['GET', '/admin/workspaces'], ['GET', "/admin/workspaces/{$this->clinique}"],
            ['POST', "/admin/workspaces/{$this->clinique}/members"],
            ['PATCH', "/admin/workspaces/{$this->clinique}/members/{$this->chef->id}"],
            ['DELETE', "/admin/workspaces/{$this->clinique}/members/{$this->chef->id}"],
            ['GET', "/admin/accounts/{$this->chef->id}"], ['POST', "/admin/users/{$this->chef->id}/sessions/close"],
            ['POST', "/admin/invitations/{$this->chef->id}/revoke"],
            ['GET', '/admin/server'], ['POST', '/admin/server/purge'], ['POST', '/admin/server/mail-test'], ['POST', '/admin/server/migrate'], ['POST', '/admin/server/restore-test'],
        ];
        $chef = $this->client()->actingAs($this->chef);
        $sansTotp = $this->client()->actingAs($this->admin);
        foreach ($routes as [$methode, $chemin]) {
            $corps = $methode === 'GET' ? null : ['email' => 'x@example.org', 'role' => 'responsable', 'code' => '1'];
            self::assertSame(403, $chef->request($methode, $chemin, $corps)->status(), "$methode $chemin : responsable de clinique");
            self::assertSame(403, $sansTotp->request($methode, $chemin, $corps)->status(), "$methode $chemin : sans double authentification");
        }
        self::assertSame('responsable', $this->app->workspaces()->listForUser($this->chef->id)[1]['role'] ?? null);
    }

    public function testRetablirUneOrganisationSansResponsable(): void
    {
        $collegue = $this->createUser('collegue@example.org', displayName: 'Dr Relève');
        $r = $this->http->get('/admin/workspaces');
        self::assertSame(200, $r->status());
        self::assertSame(['Clinique des Alpes'], array_column($r->json()['workspaces'], 'name'), 'aucun espace personnel');
        self::assertSame(1, $r->json()['workspaces'][0]['activeManagers']);

        $this->app->users()->disable($this->chef->id);
        self::assertSame(0, $this->http->get('/admin/workspaces')->json()['workspaces'][0]['activeManagers']);
        self::assertContains('organisations_without_manager', array_column($this->http->get('/admin/server')->json()['alerts'], 'code'));

        $membres = "/admin/workspaces/{$this->clinique}/members";
        self::assertSame(404, $this->http->post($membres, ['email' => 'inconnu@example.org', 'role' => 'responsable'])->status());
        self::assertSame(422, $this->http->post($membres, ['email' => 'collegue@example.org', 'role' => 'etudiant'])->status());
        $r = $this->http->post($membres, ['email' => 'collegue@example.org', 'role' => 'responsable']);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(1, $r->json()['workspace']['activeManagers']);
        self::assertEqualsCanonicalizing(['Dr Chef', 'Dr Relève'], array_column($r->json()['members'], 'displayName'));
        self::assertCount(1, $this->mailer->sentTo('collegue@example.org'), 'le compte est prévenu');
        self::assertStringContainsString('Clinique des Alpes', $this->mailer->sentTo('collegue@example.org')[0]->body);

        $r = $this->http->patch("$membres/{$this->chef->id}", ['role' => 'lecture']);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('lecture', $r->json()['members'][1]['role']);
        $r = $this->http->delete("$membres/{$this->chef->id}");
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame([$collegue->id], array_column($r->json()['members'], 'userId'));
        // Le dernier responsable ne se retire pas, même par l'administration
        self::assertGreaterThanOrEqual(400, $this->http->delete("$membres/{$collegue->id}")->status());

        // Journal du site : noms relus, filtre par compte ; journal de l'espace : fait « par le site »
        $journal = $this->http->get("/admin/log?target={$this->chef->id}")->json()['entries'];
        self::assertSame(['workspace_member_remove', 'workspace_member_role'], array_column($journal, 'action'));
        self::assertSame('Admin Test', $journal[0]['adminName']);
        self::assertSame('Dr Chef', $journal[0]['targetName']);
        self::assertSame('Clinique des Alpes', $journal[0]['workspaceName']);
        self::assertSame(422, $this->http->get('/admin/log?target=x')->status());

        $entrees = $this->client()->actingAs($collegue)->get("/workspaces/{$this->clinique}/log")->json()['entries'];
        self::assertSame(['member_remove', 'member_role', 'member_join'], array_column($entrees, 'action'));
        self::assertTrue($entrees[0]['bySite']);
        self::assertNull($entrees[0]['actorName'], 'l\'administrateur n\'est pas nommé');
        self::assertSame('Dr Chef', $entrees[0]['targetName']);
    }

    public function testEssaiDeRestaurationNoteEtRappele(): void
    {
        $etat = $this->http->get('/admin/server')->json();
        self::assertSame(['lastAt' => null, 'days' => null, 'due' => true, 'everyDays' => 180], $etat['restoreTest']);
        self::assertContains('restore_test_due', array_column($etat['alerts'], 'code'));
        $r = $this->http->post('/admin/server/restore-test', []);
        self::assertSame(200, $r->status(), $r->body());
        self::assertFalse($r->json()['restoreTest']['due']);
        self::assertNotContains('restore_test_due', array_column($this->http->get('/admin/server')->json()['alerts'], 'code'));
        self::assertSame('server_restore_test', $this->http->get('/admin/log')->json()['entries'][0]['action']);
        $this->clock->advance(181 * 86400);
        self::assertContains(['code' => 'restore_test_due', 'count' => 181], $this->app->serverStatus()->alerts());
    }

    public function testUnAdministrateurNEntrePasLuiMemeNiDansUnEspacePersonnel(): void
    {
        $r = $this->http->post("/admin/workspaces/{$this->clinique}/members", ['email' => 'admin@example.org', 'role' => 'lecture']);
        self::assertSame(403, $r->status());
        self::assertSame('self_membership_forbidden', $r->error());

        $personnel = (string) $this->app->workspaces()->listForUser($this->chef->id)[0]['id'];
        self::assertSame(404, $this->http->get("/admin/workspaces/$personnel")->status());
        self::assertSame(404, $this->http->post("/admin/workspaces/$personnel/members", ['email' => 'chef@example.org', 'role' => 'lecture'])->status());
        self::assertSame(404, $this->http->get('/admin/workspaces/abc')->status());
    }

    public function testFicheDUnCompteEtFermetureDeSesSessions(): void
    {
        $chef = $this->client()->actingAs($this->chef);
        self::assertSame(200, $chef->get('/workspaces')->status());
        $r = $this->http->get("/admin/accounts/{$this->chef->id}");
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('chef@example.org', $r->json()['account']['email']);
        self::assertSame(['Clinique des Alpes'], array_column($r->json()['workspaces'], 'name'));
        self::assertSame('responsable', $r->json()['workspaces'][0]['role']);
        self::assertCount(1, $r->json()['sessions']);
        self::assertSame(['createdAt', 'lastSeenAt', 'persistent'], array_keys($r->json()['sessions'][0]), 'ni jeton ni adresse réseau');

        self::assertSame(1, $this->http->post("/admin/users/{$this->chef->id}/sessions/close")->json()['closed']);
        self::assertSame(401, $chef->get('/workspaces')->status());
        self::assertSame([], $this->http->get("/admin/accounts/{$this->chef->id}")->json()['sessions']);
        // Ses propres sessions : l'administrateur garde celle qu'il utilise
        self::assertSame(200, $this->http->post("/admin/users/{$this->admin->id}/sessions/close")->status());
        self::assertSame(200, $this->http->get('/admin/server')->status());

        self::assertSame(404, $this->http->get('/admin/accounts/00000000-0000-4000-8000-000000000000')->status());
        $this->createUser('attente@example.org', User::STATUS_PENDING_ADMIN);
        $tous = $this->http->get('/admin/accounts?status=all')->json()['accounts'];
        self::assertEqualsCanonicalizing(['admin@example.org', 'chef@example.org', 'attente@example.org'], array_column($tous, 'email'));
    }

    public function testRevoquerUneCle(): void
    {
        $chef = $this->client()->actingAs($this->chef);
        $expire = $this->clock->now()->modify('+10 days')->format(DATE_ATOM);
        $cle = $chef->post("/workspaces/{$this->clinique}/invitations", ['role' => 'assistant', 'expiresAt' => $expire, 'maxUses' => 2])->json();
        self::assertSame(200, $this->http->post("/admin/invitations/{$cle['id']}/revoke")->status());
        self::assertNotNull($chef->get("/workspaces/{$this->clinique}/invitations")->json()['invitations'][0]['revokedAt']);
        $entrant = $this->client()->actingAs($this->createUser('entrant@example.org'));
        self::assertGreaterThanOrEqual(400, $entrant->post('/invitations/redeem', ['key' => $cle['key']])->status());
        self::assertSame(404, $this->http->post('/admin/invitations/00000000-0000-4000-8000-000000000000/revoke')->status());
    }

    public function testEtatDuServeurPurgeEtCourrielDEssai(): void
    {
        $etat = $this->http->get('/admin/server')->json();
        self::assertSame([], $etat['migrations']['pending']);
        self::assertNull($etat['purge']);
        self::assertSame(['cron_never', 'single_admin'], array_slice(array_column($etat['alerts'], 'code'), 0, 2));
        self::assertStringNotContainsString('vetnutri_test', (string) json_encode($etat), 'ni base ni hôte');

        self::assertSame(200, $this->http->post('/admin/server/purge')->status());
        $etat = $this->http->get('/admin/server')->json();
        self::assertSame('admin', $etat['purge']['origin']);
        self::assertContains('cron_never', array_column($etat['alerts'], 'code'), 'une purge à la main ne remplace pas la tâche planifiée');

        $this->app->serverStatus()->purge('cron');
        self::assertNotContains('cron_never', array_column($this->http->get('/admin/server')->json()['alerts'], 'code'));
        $this->clock->advance(49 * 3600);
        $http = $this->client()->actingAs($this->admin, true);
        self::assertSame(['code' => 'cron_late', 'count' => 49], $http->get('/admin/server')->json()['alerts'][0]);

        self::assertTrue($http->post('/admin/server/mail-test')->json()['sent']);
        self::assertCount(1, $this->mailer->sentTo('admin@example.org'));
    }

    public function testMigrationsAvecUnCodeFraisSeulement(): void
    {
        $r = $this->http->post('/admin/server/migrate', ['code' => '000000']);
        self::assertSame(403, $r->status());
        self::assertSame('totp_invalid', $r->error());
        $this->clock->advance(30);
        $code = Totp::code($this->secret, $this->clock->now()->getTimestamp());
        self::assertSame(['applied' => []], $this->http->post('/admin/server/migrate', ['code' => $code])->json());
        self::assertSame(403, $this->http->post('/admin/server/migrate', ['code' => $code])->status(), 'un code ne sert qu\'une fois');
        for ($i = 0; $i < 3; $i++) {
            $this->http->post('/admin/server/migrate', ['code' => '000000']);
        }
        self::assertSame(429, $this->http->post('/admin/server/migrate', ['code' => '000000'])->status());
    }
}
