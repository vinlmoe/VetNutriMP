<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/** Fermeture, export et double authentification exigée d'une clinique ou d'une école. */
final class WorkspaceClosureTest extends IntegrationTestCase
{
    private User $chef;
    private User $membre;
    private HttpClient $http;
    private string $ecole;

    protected function setUp(): void
    {
        parent::setUp();
        $this->chef = $this->createUser('chef@example.org', displayName: 'Pr Lemaire', profession: 'enseignant');
        $this->membre = $this->createUser('membre@example.org', displayName: 'Dr Alix');
        $this->http = $this->client()->actingAs($this->chef);
        $this->ecole = (string) $this->app->workspaces()->create($this->chef->id, 'ecole', 'École du Lac')['id'];
        $this->app->workspaces()->addMember($this->ecole, $this->membre->id, 'veterinaire');
    }

    private function url(string $suite): string
    {
        return "/workspaces/{$this->ecole}$suite";
    }

    private function espaces(User $u): array
    {
        return array_column($this->client()->actingAs($u)->get('/workspaces')->json()['workspaces'], null, 'name');
    }

    public function testFermetureAnnulableRappeleePuisEffacee(): void
    {
        $lea = $this->createUser('lea@example.org', displayName: 'Léa', profession: 'etudiant');
        $this->app->schoolStudents()->enroll($this->ecole, $lea->id, null);

        self::assertSame(422, $this->http->post($this->url('/closure'), [])->status());
        self::assertSame(403, $this->http->post($this->url('/closure'), ['password' => 'faux'])->status());
        self::assertSame(403, $this->client()->actingAs($this->membre)->post($this->url('/closure'), ['password' => self::PASSWORD])->status());

        $r = $this->http->post($this->url('/closure'), ['password' => self::PASSWORD]);
        self::assertSame(200, $r->status(), $r->body());
        $date = $r->json()['workspace']['closingAt'];
        self::assertNotNull($date);
        self::assertCount(1, $this->mailer->sentTo('membre@example.org'), 'chaque membre est prévenu');
        self::assertSame($date, $this->espaces($this->membre)['École du Lac']['closingAt']);
        self::assertSame($date, $this->client()->actingAs($lea)->get('/student/schools')->json()['schools'][0]['closingAt']);
        // Déjà demandée : même date, pas de second courriel
        self::assertSame($date, $this->http->post($this->url('/closure'), ['password' => self::PASSWORD])->json()['workspace']['closingAt']);
        self::assertCount(1, $this->mailer->sentTo('membre@example.org'));

        self::assertNull($this->http->delete($this->url('/closure'))->json()['workspace']['closingAt']);
        $this->clock->advance(40 * 86400);
        self::assertSame(0, $this->app->workspaceClosure()->run(), 'annulée : rien n\'est effacé');

        $this->http = $this->client()->actingAs($this->chef);
        $this->http->post($this->url('/closure'), ['password' => self::PASSWORD]);
        $avant = count($this->mailer->sentTo('chef@example.org'));
        $this->clock->advance(24 * 86400);
        self::assertSame(0, $this->app->workspaceClosure()->run());
        $this->app->workspaceClosure()->run();
        self::assertCount($avant + 1, $this->mailer->sentTo('chef@example.org'), 'un seul rappel');
        $this->clock->advance(7 * 86400);
        self::assertSame(1, $this->app->purger()->run()['closedWorkspaces']);

        self::assertArrayNotHasKey('École du Lac', $this->espaces($this->chef));
        self::assertNotEmpty($this->espaces($this->chef), 'l\'espace personnel reste');
        foreach (['workspace_members', 'school_students', 'data_keys', 'workspace_log'] as $table) {
            self::assertSame(0, (int) $this->db()->fetchValue("SELECT COUNT(*) FROM $table WHERE workspace_id = ?", [$this->ecole]), $table);
        }
    }

    public function testObstacleApparuPendantLeDelai(): void
    {
        $this->http->post($this->url('/closure'), ['password' => self::PASSWORD]);
        // L'école devient seule responsable d'un groupe de partage qui a un autre membre
        $groupe = (string) $this->http->post('/catalog/groups', ['name' => 'Partage', 'workspaceId' => $this->ecole])->json()['group']['id'];
        self::assertNotSame('', $groupe);
        $autre = (string) $this->app->workspaces()->create($this->membre->id, 'cabinet', 'Clinique')['id'];
        $this->db()->execute(
            "INSERT INTO catalog_group_members (group_id, workspace_id, role, status, created_at, updated_at) SELECT group_id, ?, 'membre', status, created_at, updated_at FROM catalog_group_members WHERE group_id = ?",
            [$autre, $groupe]
        );
        $this->clock->advance(32 * 86400);
        self::assertSame(0, $this->app->workspaceClosure()->run());
        self::assertNotNull($this->app->workspaces()->find($this->ecole), 'gardée');
        $recus = count($this->mailer->sentTo('chef@example.org'));
        $this->app->workspaceClosure()->run();
        self::assertCount($recus, $this->mailer->sentTo('chef@example.org'), 'obstacle signalé une seule fois');
        self::assertContains('closure_blocked', array_column($this->app->serverStatus()->alerts(), 'code'));
        $r = $this->client()->actingAs($this->chef);
        $r->delete($this->url('/closure'));
        $r = $r->post($this->url('/closure'), ['password' => self::PASSWORD]);
        self::assertSame([409, 'sole_group_responsible'], [$r->status(), $r->error()]);
    }

    public function testOrganisationVideeNePartPasAvecLeCompte(): void
    {
        $this->app->workspaces()->changeRole($this->ecole, $this->membre->id, 'responsable');
        self::assertSame(204, $this->http->delete($this->url("/members/{$this->membre->id}"))->status());
        self::assertCount(1, $this->mailer->sentTo('membre@example.org'), 'un responsable retiré l\'apprend');

        $corps = ['password' => self::PASSWORD];
        $apercu = $this->http->get('/account/deletion')->json();
        self::assertSame([false, true], [$apercu['canDelete'], $apercu['blockers'][0]['mustClose']]);
        $r = $this->http->post('/account/delete', $corps);
        self::assertSame([409, 'organisation_to_close'], [$r->status(), $r->error()], $r->body());

        // La fermeture prévient aussi le responsable retiré ; le site la voit
        self::assertSame(200, $this->http->post($this->url('/closure'), ['password' => self::PASSWORD])->status());
        self::assertCount(2, $this->mailer->sentTo('membre@example.org'));
        self::assertContains('closure_requested', array_column($this->app->serverStatus()->alerts(), 'code'));
        self::assertNotNull($this->app->workspaces()->find($this->ecole));

        // Retrait ancien : plus d'obstacle
        $this->http->delete($this->url('/closure'));
        $this->clock->advance(31 * 86400);
        $r = $this->client()->actingAs($this->chef)->post('/account/delete', $corps);
        self::assertContains($r->status(), [200, 204], $r->body());
        self::assertNull($this->app->workspaces()->find($this->ecole));
    }

    public function testJamaisEffaceSansRappel(): void
    {
        $this->http->post($this->url('/closure'), ['password' => self::PASSWORD]);
        $avant = count($this->mailer->sentTo('chef@example.org'));
        $this->clock->advance(45 * 86400); // tâche planifiée arrêtée tout ce temps
        self::assertSame(0, $this->app->workspaceClosure()->run(), 'rappel d\'abord');
        self::assertCount($avant + 1, $this->mailer->sentTo('chef@example.org'));
        $this->clock->advance(5 * 86400);
        self::assertSame(0, $this->app->workspaceClosure()->run());
        $this->clock->advance(86400 + 60);
        self::assertSame(1, $this->app->workspaceClosure()->run());
    }

    public function testDemandesDeFermeturePlafonnees(): void
    {
        for ($i = 0; $i < 5; $i++) {
            self::assertSame(200, $this->http->post($this->url('/closure'), ['password' => self::PASSWORD])->status());
            $this->http->delete($this->url('/closure'));
        }
        self::assertSame(429, $this->http->post($this->url('/closure'), ['password' => self::PASSWORD])->status());
    }

    public function testNomSansLienNiRetourALaLigne(): void
    {
        foreach (["École\n\nVotre compte est suspendu", 'École https://exemple.test', 'www.exemple.test'] as $nom) {
            self::assertSame(422, $this->http->patch($this->url(''), ['name' => $nom])->status(), $nom);
        }
        self::assertSame(200, $this->http->patch($this->url(''), ['name' => 'École d\'Alfort – site n° 2'])->status());
        self::assertSame('nom@ecole.fr', \VetNutri\Workspace\ClassInvitations::boite('nom+essai+2@ecole.fr'));
    }

    public function testTransmettreLOrganisation(): void
    {
        $transmettre = fn (array $corps) => $this->http->post($this->url('/transfer'), $corps + ['password' => self::PASSWORD]);
        $autre = $this->createUser('autre@example.org', displayName: 'Dr Autre');
        self::assertSame(422, $transmettre(['userId' => $this->chef->id, 'myRole' => 'leave'])->status());
        self::assertSame(404, $transmettre(['userId' => $autre->id, 'myRole' => 'leave'])->status());
        self::assertSame(422, $transmettre(['userId' => $this->membre->id, 'myRole' => 'responsable'])->status());
        self::assertSame(403, $this->http->post($this->url('/transfer'), ['userId' => $this->membre->id, 'myRole' => 'leave', 'password' => 'faux'])->status());
        $membre = $this->client()->actingAs($this->membre);
        self::assertSame(403, $membre->post($this->url('/transfer'), ['userId' => $this->chef->id, 'myRole' => 'leave', 'password' => self::PASSWORD])->status());

        // Double authentification exigée par l'école : le successeur doit l'avoir
        $this->db()->execute('UPDATE workspaces SET totp_required_from = ? WHERE id = ?', [$this->clock->now()->modify('+7 days')->format('Y-m-d H:i:s'), $this->ecole]);
        self::assertSame('transfer_totp_missing', $transmettre(['userId' => $this->membre->id, 'myRole' => 'leave'])->error());
        $this->db()->execute('UPDATE workspaces SET totp_required_from = NULL WHERE id = ?', [$this->ecole]);
        self::assertSame('responsable', $this->espaces($this->chef)['École du Lac']['role'], 'rien n\'a changé');

        $r = $transmettre(['userId' => $this->membre->id, 'myRole' => 'lecture']);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('lecture', $r->json()['workspace']['role']);
        self::assertSame('responsable', $this->espaces($this->membre)['École du Lac']['role']);
        self::assertStringContainsString('École du Lac', $this->mailer->sentTo('membre@example.org')[0]->body);

        // Retour au premier responsable, en quittant l'espace
        $r = $membre->post($this->url('/transfer'), ['userId' => $this->chef->id, 'myRole' => 'leave', 'password' => self::PASSWORD]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertNull($r->json()['workspace']);
        self::assertArrayNotHasKey('École du Lac', $this->espaces($this->membre));
        $actions = array_column($this->client()->actingAs($this->chef)->get($this->url('/log'))->json()['entries'], 'action');
        self::assertSame(['workspace_transfer', 'member_leave', 'member_role'], array_slice($actions, 0, 3));

        $personnel = $this->app->workspaces()->personalWorkspaceId($this->chef->id);
        self::assertSame(403, $this->http->post("/workspaces/$personnel/transfer", ['userId' => $this->membre->id, 'myRole' => 'leave', 'password' => self::PASSWORD])->status());
    }

    public function testEspacePersonnelJamaisFerme(): void
    {
        $personnel = (string) $this->app->workspaces()->personalWorkspaceId($this->chef->id);
        foreach (['/closure', '/export'] as $route) {
            self::assertSame(403, $this->http->post("/workspaces/$personnel$route", ['password' => self::PASSWORD])->status());
        }
        self::assertSame(403, $this->http->put("/workspaces/$personnel/security", ['requireTotp' => true])->status());
    }

    public function testExportDeLOrganisation(): void
    {
        $lea = $this->createUser('lea@example.org', displayName: 'Léa', profession: 'etudiant');
        $this->app->schoolStudents()->enroll($this->ecole, $lea->id, null);
        $this->app->studentGroups()->create($this->ecole, 'A3');
        self::assertSame(403, $this->client()->actingAs($this->membre)->post($this->url('/export'), ['password' => self::PASSWORD])->status());
        $r = $this->http->post($this->url('/export'), ['password' => self::PASSWORD]);
        self::assertSame(200, $r->status(), $r->body());
        $e = $r->json();
        self::assertSame(['vetnutri-workspace-export', 'École du Lac', 2], [$e['format'], $e['workspace']['name'], count($e['members'])]);
        self::assertSame(['Léa', 'A3'], [$e['students'][0]['displayName'], $e['studentGroups'][0]['name']]);
        self::assertSame('workspace_export', $e['log'][0]['action'], 'l\'export est au journal');
    }

    public function testDoubleAuthentificationExigee(): void
    {
        $r = $this->http->put($this->url('/security'), ['requireTotp' => true]);
        self::assertSame([409, 'totp_own_required'], [$r->status(), $r->error()]);
        $this->db()->execute('UPDATE users SET totp_enabled = 1 WHERE id = ?', [$this->chef->id]);
        $membre = $this->client()->actingAs($this->membre);
        self::assertSame(403, $membre->put($this->url('/security'), ['requireTotp' => true])->status());

        $r = $this->http->put($this->url('/security'), ['requireTotp' => true]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertNotNull($r->json()['workspace']['totpRequiredFrom']);
        self::assertSame([1, 7], array_values(array_intersect_key($this->http->get($this->url('/overview'))->json()['overview'], ['withoutTotp' => 1, 'totpGraceDays' => 1])));
        $etats = array_column($this->http->get($this->url('/members'))->json()['members'], 'totpEnabled', 'displayName');
        self::assertSame(['Pr Lemaire' => true, 'Dr Alix' => false], $etats);
        self::assertArrayNotHasKey('totpEnabled', $membre->get($this->url('/members'))->json()['members'][0], 'réservé aux responsables');

        $this->http->post('/catalog/groups', ['name' => 'Partage', 'workspaceId' => $this->ecole]);
        self::assertCount(1, $membre->get('/catalog/groups')->json()['groups']);
        // Délai laissé, puis accès refusé jusqu'à l'activation ; partir reste possible
        self::assertSame(200, $membre->get($this->url('/sync'))->status());
        $this->clock->advance(8 * 86400);
        $membre = $this->client()->actingAs($this->membre);
        foreach (['/sync', '/members', '/exams'] as $chemin) {
            $r = $membre->get($this->url($chemin));
            self::assertSame([403, 'workspace_totp_required'], [$r->status(), $r->error()], $chemin);
        }
        self::assertSame([], $membre->get('/catalog/groups')->json()['groups'], 'ni par ses groupes de partage');
        self::assertSame([], $membre->get('/cases/contacts')->json()['colleagues'], 'ni par les contacts des cas');
        self::assertSame(422, $membre->put('/cases/settings', ['importWorkspaceId' => $this->ecole])->status());
        self::assertArrayHasKey('École du Lac', $this->espaces($this->membre), 'l\'espace reste dans sa liste');
        $this->db()->execute('UPDATE users SET totp_enabled = 1 WHERE id = ?', [$this->membre->id]);
        self::assertSame(200, $membre->get($this->url('/sync'))->status());
        $this->db()->execute('UPDATE users SET totp_enabled = 0 WHERE id = ?', [$this->membre->id]);
        self::assertSame(204, $membre->delete($this->url("/members/{$this->membre->id}"))->status());

        // La retirer demande l'identité
        $http = $this->client()->actingAs($this->chef);
        self::assertSame(422, $http->put($this->url('/security'), ['requireTotp' => false])->status());
        self::assertSame(401, $http->put($this->url('/security'), ['requireTotp' => false, 'password' => self::PASSWORD])->status());
    }
}
