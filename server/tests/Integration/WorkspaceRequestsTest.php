<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Workspace\WorkspaceRequests;

/**
 * Demandes de création d'une organisation : dépôt, liste, retrait, décision par un
 * administrateur, et création directe réservée aux administrateurs quand la validation est
 * exigée (configuration par défaut du serveur).
 */
final class WorkspaceRequestsTest extends IntegrationTestCase
{
    public function testCreationDirecteRefuseeQuandLaValidationEstExigee(): void
    {
        $app = $this->createApp(['workspaces' => ['require_validation' => true]]);
        $user = $this->createUser();
        $r = $this->client($app)->actingAs($user)->post('/workspaces', ['type' => 'cabinet', 'name' => 'Clinique directe']);
        self::assertSame(403, $r->status());
        self::assertSame('workspace_validation_required', $r->error());
        self::assertSame(['personal'], array_column($app->workspaces()->listForUser($user->id), 'type'));

        // Un administrateur du site crée directement.
        [$admin] = $this->createAdmin();
        $r = $this->client($app)->actingAs($admin, true)->post('/workspaces', ['type' => 'ecole', 'name' => 'École créée par un admin']);
        self::assertSame(201, $r->status());
        self::assertSame('ecole', $r->json()['type']);
    }

    public function testDemandeAccepteeCreeLOrganisation(): void
    {
        $user = $this->createUser('demandeur@example.org');
        $client = $this->client()->actingAs($user);

        $r = $client->post('/workspace-requests', ['type' => 'ecole', 'name' => '  École de Lyon  ', 'message' => 'Service de nutrition']);
        self::assertSame(201, $r->status());
        $demande = $r->json();
        self::assertSame('pending', $demande['status']);
        self::assertSame('École de Lyon', $demande['name']);
        self::assertSame('Service de nutrition', $demande['message']);
        self::assertNull($demande['workspaceId']);
        $id = (string) $demande['id'];

        // Nom et message chiffrés en base.
        $ligne = $this->db()->fetchOne('SELECT name_enc, message_enc FROM workspace_requests WHERE id = ?', [$id]);
        self::assertNotNull($ligne);
        self::assertStringNotContainsString('Lyon', (string) $ligne['name_enc']);
        self::assertStringNotContainsString('nutrition', (string) $ligne['message_enc']);

        self::assertSame([$id], array_column($client->get('/workspace-requests')->json()['requests'], 'id'));
        self::assertSame(['personal'], array_column($client->get('/workspaces')->json()['workspaces'], 'type'), 'rien n\'est créé avant la décision');

        // L'administration : réservée aux administrateurs avec session validée.
        self::assertSame(403, $client->get('/admin/workspace-requests')->status());
        [$admin] = $this->createAdmin();
        $adminClient = $this->client()->actingAs($admin, true);
        $r = $adminClient->get('/admin/workspace-requests');
        self::assertSame(200, $r->status());
        $liste = $r->json()['requests'];
        self::assertCount(1, $liste);
        self::assertSame('demandeur@example.org', $liste[0]['requester']['email']);
        self::assertSame('École de Lyon', $liste[0]['name']);

        $r = $adminClient->post("/admin/workspace-requests/$id/accept");
        self::assertSame(200, $r->status());
        $acceptee = $r->json()['request'];
        self::assertSame('accepted', $acceptee['status']);
        self::assertNotNull($acceptee['workspaceId']);

        $espaces = $client->get('/workspaces')->json()['workspaces'];
        $ecole = array_values(array_filter($espaces, static fn (array $e): bool => $e['type'] === 'ecole'));
        self::assertCount(1, $ecole);
        self::assertSame('École de Lyon', $ecole[0]['name']);
        self::assertSame('responsable', $ecole[0]['role']);
        self::assertSame($acceptee['workspaceId'], $ecole[0]['id']);

        $courriels = $this->mailer->sentTo('demandeur@example.org');
        self::assertCount(1, $courriels);
        self::assertStringContainsString('École de Lyon', $courriels[0]->body);

        $entree = $this->app->adminLog()->list()[0];
        self::assertSame('workspace_request_accept', $entree['action']);
        self::assertSame($id, $entree['targetId']);

        // Une demande décidée ne se décide ni ne se retire plus.
        $r = $adminClient->post("/admin/workspace-requests/$id/accept");
        self::assertSame(409, $r->status());
        self::assertSame('workspace_request_decided', $r->error());
        self::assertSame(409, $adminClient->post("/admin/workspace-requests/$id/refuse", ['reason' => 'Trop tard'])->status());
        self::assertSame(409, $client->delete("/workspace-requests/$id")->status());
        self::assertSame([], $adminClient->get('/admin/workspace-requests')->json()['requests']);
        self::assertCount(1, $adminClient->get('/admin/workspace-requests?status=accepted')->json()['requests']);
    }

    public function testDemandeRefuseeAvecMotif(): void
    {
        $user = $this->createUser('demandeur@example.org');
        $client = $this->client()->actingAs($user);
        $id = (string) $client->post('/workspace-requests', ['type' => 'cabinet', 'name' => 'Clinique des Lilas'])->json()['id'];
        [$admin] = $this->createAdmin();
        $adminClient = $this->client()->actingAs($admin, true);

        self::assertSame(422, $adminClient->post("/admin/workspace-requests/$id/refuse", ['reason' => '   '])->status());
        $r = $adminClient->post("/admin/workspace-requests/$id/refuse", ['reason' => 'Clinique déjà inscrite']);
        self::assertSame(200, $r->status());
        self::assertSame('refused', $r->json()['request']['status']);

        $mienne = $client->get('/workspace-requests')->json()['requests'][0];
        self::assertSame('refused', $mienne['status']);
        self::assertSame('Clinique déjà inscrite', $mienne['reason']);
        self::assertSame(['personal'], array_column($client->get('/workspaces')->json()['workspaces'], 'type'));

        $courriels = $this->mailer->sentTo('demandeur@example.org');
        self::assertCount(1, $courriels);
        self::assertStringContainsString('Clinique déjà inscrite', $courriels[0]->body);

        // Le motif n'est pas journalisé.
        $entree = $this->app->adminLog()->list()[0];
        self::assertSame('workspace_request_refuse', $entree['action']);
        self::assertStringNotContainsString('inscrite', json_encode($entree, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR));
    }

    public function testValidationRetraitEtPlafond(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);
        self::assertSame(401, $this->client()->get('/workspace-requests')->status());
        self::assertSame(422, $client->post('/workspace-requests', ['type' => 'personal', 'name' => 'X'])->status());
        self::assertSame(422, $client->post('/workspace-requests', ['type' => 'cabinet'])->status());
        self::assertSame(422, $client->post('/workspace-requests', ['type' => 'cabinet', 'name' => str_repeat('a', 201)])->status());

        // Retrait par le demandeur seulement.
        $id = (string) $client->post('/workspace-requests', ['type' => 'cabinet', 'name' => 'À retirer'])->json()['id'];
        $autre = $this->client()->actingAs($this->createUser('autre@example.org'));
        self::assertSame(404, $autre->delete("/workspace-requests/$id")->status());
        self::assertSame([], $autre->get('/workspace-requests')->json()['requests']);
        self::assertSame(204, $client->delete("/workspace-requests/$id")->status());
        self::assertSame('cancelled', $client->get('/workspace-requests')->json()['requests'][0]['status']);
        self::assertSame(404, $client->delete('/workspace-requests/pas-un-identifiant')->status());

        // Plafond de demandes en attente.
        for ($i = 0; $i < WorkspaceRequests::MAX_EN_ATTENTE; $i++) {
            self::assertSame(201, $client->post('/workspace-requests', ['type' => 'cabinet', 'name' => "Clinique $i"])->status());
        }
        $r = $client->post('/workspace-requests', ['type' => 'cabinet', 'name' => 'En trop']);
        self::assertSame(409, $r->status());
        self::assertSame('too_many_workspace_requests', $r->error());
    }

    public function testCompteEntreParUneCleNePeutPasDemander(): void
    {
        $user = $this->createUser();
        $this->db()->execute('UPDATE users SET invited_only = 1 WHERE id = ?', [$user->id]);
        $r = $this->client()->actingAs($user)->post('/workspace-requests', ['type' => 'ecole', 'name' => 'École']);
        self::assertSame(403, $r->status());
        self::assertSame('account_not_validated', $r->error());
    }
}
