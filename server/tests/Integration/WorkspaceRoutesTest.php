<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;
use VetNutri\Workspace\Role;
use VetNutri\Workspace\WorkspaceService;

/**
 * Routes /workspaces/* : création, lecture, modification, membres,
 * cloisonnement (404 pour un non-membre) et rôles.
 */
final class WorkspaceRoutesTest extends IntegrationTestCase
{
    public function testCreationListeEtDonneesChiffreesEnBase(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);

        $r = $client->post('/workspaces', [
            'type' => 'cabinet',
            'name' => 'Clinique des Hortensias',
            'coordonnees' => ['adresse' => '12 avenue des Tilleuls', 'telephone' => '0611223344'],
        ]);
        self::assertSame(201, $r->status());
        $espace = $r->json();
        self::assertTrue(Uuid::isValid($espace['id']));
        self::assertSame('cabinet', $espace['type']);
        self::assertSame(Role::RESPONSABLE, $espace['role']);
        self::assertSame('12 avenue des Tilleuls', $espace['coordonnees']['adresse']);
        self::assertMatchesRegularExpression('/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$/', $espace['createdAt']);

        // En SQL brut : ni le nom ni les coordonnées n'apparaissent en clair, nulle part dans la ligne.
        $ligne = $this->db()->fetchOne('SELECT * FROM workspaces WHERE id = ?', [$espace['id']]);
        self::assertNotNull($ligne);
        $brut = implode('|', array_map(static fn ($v): string => (string) $v, $ligne));
        foreach (['Hortensias', 'Tilleuls', '0611223344', 'adresse'] as $clair) {
            self::assertStringNotContainsString($clair, $brut);
        }
        self::assertStringStartsWith('v1:', (string) $ligne['name_enc']);
        self::assertStringStartsWith('v1:', (string) $ligne['coordonnees_enc']);

        $r = $client->get('/workspaces');
        self::assertSame(200, $r->status());
        self::assertSame(['personal', 'cabinet'], array_column($r->json()['workspaces'], 'type'));
        self::assertSame(['responsable', 'responsable'], array_column($r->json()['workspaces'], 'role'));

        $r = $client->get("/workspaces/{$espace['id']}");
        self::assertSame(200, $r->status());
        self::assertSame('Clinique des Hortensias', $r->json()['name']);

        $r = $client->post('/workspaces', ['type' => 'ecole', 'name' => 'École de Nantes']);
        self::assertSame(201, $r->status());
        self::assertNull($r->json()['coordonnees']);
    }

    public function testCreationInvalide(): void
    {
        $client = $this->client()->actingAs($this->createUser());
        $r = $client->post('/workspaces', ['type' => 'personal', 'name' => 'Deuxième personnel']);
        self::assertSame(422, $r->status());
        self::assertSame('type', $r->json()['field']);
        self::assertSame(422, $client->post('/workspaces', ['type' => 'cabinet'])->status());
        self::assertSame(422, $client->post('/workspaces', ['type' => 'cabinet', 'name' => str_repeat('a', 201)])->status());
        $r = $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'X', 'coordonnees' => ['a', 'b']]);
        self::assertSame(422, $r->status());
        self::assertSame('coordonnees', $r->json()['field']);
        $r = $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'X', 'coordonnees' => 'texte']);
        self::assertSame(422, $r->status());
    }

    public function testNombreDEspacesCreesParCompteBorne(): void
    {
        $user = $this->createUser();
        for ($i = 0; $i < WorkspaceService::MAX_ESPACES_PAR_COMPTE; $i++) {
            $this->app->workspaces()->create($user->id, 'cabinet', "Cabinet $i");
        }
        $r = $this->client()->actingAs($user)->post('/workspaces', ['type' => 'ecole', 'name' => 'En trop']);
        self::assertSame(409, $r->status(), $r->body());
        self::assertSame('too_many_workspaces', $r->error());
    }

    public function testCompteEnAttenteNAccedePasAuxEspaces(): void
    {
        $client = $this->client()->actingAs($this->createUser('p@example.org', User::STATUS_PENDING_ADMIN));
        $r = $client->get('/workspaces');
        self::assertSame(403, $r->status());
        self::assertSame('account_pending', $r->error());
        self::assertSame(403, $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'X'])->status());
        self::assertSame(401, $this->client()->get('/workspaces')->status());
    }

    public function testModificationParLeResponsable(): void
    {
        $responsable = $this->createUser('r@example.org');
        $client = $this->client()->actingAs($responsable);
        $id = $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'Clinique A'])->json()['id'];

        $r = $client->patch("/workspaces/$id", ['name' => 'Clinique des Mimosas', 'coordonnees' => ['ville' => 'Valence']]);
        self::assertSame(200, $r->status());
        self::assertSame('Clinique des Mimosas', $r->json()['name']);
        self::assertSame('Valence', $r->json()['coordonnees']['ville']);
        $ligne = $this->db()->fetchOne('SELECT name_enc, coordonnees_enc FROM workspaces WHERE id = ?', [$id]);
        self::assertNotNull($ligne);
        self::assertStringNotContainsString('Mimosas', (string) $ligne['name_enc']);
        self::assertStringNotContainsString('Valence', (string) $ligne['coordonnees_enc']);

        $r = $client->patch("/workspaces/$id", ['coordonnees' => ['ville' => 'Lyon']]);
        self::assertSame('Clinique des Mimosas', $r->json()['name'], 'nom inchangé');
        self::assertSame(422, $client->patch("/workspaces/$id", [])->status());

        // Le titulaire peut renommer son espace personnel.
        $personnel = (string) $this->app->workspaces()->personalWorkspaceId($responsable->id);
        $r = $client->patch("/workspaces/$personnel", ['name' => 'Mon cabinet à domicile']);
        self::assertSame(200, $r->status());
        self::assertSame('personal', $r->json()['type']);
    }

    public function testNonMembreRecoit404PartoutMemeAvecUnIdentifiantForge(): void
    {
        $responsable = $this->createUser('r@example.org');
        $etranger = $this->createUser('e@example.org');
        $id = $this->creerCabinet($responsable);
        $personnel = (string) $this->app->workspaces()->personalWorkspaceId($responsable->id);
        $client = $this->client()->actingAs($etranger);

        foreach ([$id, $personnel, Uuid::v4(), 'pas-un-uuid'] as $cible) {
            $requetes = [
                ['GET', "/workspaces/$cible", null],
                ['PATCH', "/workspaces/$cible", ['name' => 'Piraté']],
                ['GET', "/workspaces/$cible/members", null],
                ['PATCH', "/workspaces/$cible/members/{$responsable->id}", ['role' => 'lecture']],
                ['DELETE', "/workspaces/$cible/members/{$responsable->id}", null],
                ['DELETE', "/workspaces/$cible/members/{$etranger->id}", null],
                ['GET', "/workspaces/$cible/invitations", null],
                ['POST', "/workspaces/$cible/invitations", ['role' => 'responsable', 'expiresAt' => '2027-01-01T00:00:00Z', 'maxUses' => 1]],
            ];
            foreach ($requetes as [$methode, $chemin, $corps]) {
                $r = $client->request($methode, $chemin, $corps, ['X-User-Id' => $responsable->id]);
                self::assertSame(404, $r->status(), "$methode $chemin");
                self::assertSame('workspace_not_found', $r->error(), "$methode $chemin");
            }
        }
        self::assertSame('Clinique', $this->app->workspaces()->get($id)['name']);
        self::assertCount(1, $this->app->workspaces()->members($id));
        self::assertSame(['personal'], array_column($client->get('/workspaces')->json()['workspaces'], 'type'));
    }

    public function testLogoDeLEspace(): void
    {
        $responsable = $this->createUser('r@example.org');
        $veto = $this->createUser('v@example.org');
        $id = $this->creerCabinet($responsable);
        $this->app->workspaces()->addMember($id, $veto->id, Role::VETERINAIRE);
        $r = $this->client()->actingAs($responsable);
        $v = $this->client()->actingAs($veto);
        $png = base64_encode("\x89PNG\r\n\x1a\n" . str_repeat('x', 100));

        self::assertNull($v->get("/workspaces/$id/logo")->json()['logo']);
        // Seul un responsable pose le logo ; PNG ou JPEG reconnus à leurs octets, jamais SVG
        self::assertSame(403, $v->put("/workspaces/$id/logo", ['data' => $png])->status());
        self::assertSame(422, $r->put("/workspaces/$id/logo", ['data' => base64_encode('<svg onload="x()"/>')])->status());
        self::assertSame(422, $r->put("/workspaces/$id/logo", ['data' => 'pas du base64 !'])->status());
        self::assertSame(422, $r->put("/workspaces/$id/logo", ['data' => base64_encode("\xFF\xD8\xFF" . str_repeat('x', 300_001))])->status());
        $pose = $r->put("/workspaces/$id/logo", ['data' => $png])->json()['logo'];
        self::assertSame('image/png', $pose['mime']);
        // Tout membre le lit ; il est chiffré en base
        self::assertSame($png, $v->get("/workspaces/$id/logo")->json()['logo']['data']);
        $ligne = (string) $this->db()->fetchValue('SELECT data_enc FROM workspace_logos WHERE workspace_id = ?', [$id]);
        self::assertStringNotContainsString($png, $ligne);
        self::assertSame(403, $v->delete("/workspaces/$id/logo")->status());
        self::assertSame(204, $r->delete("/workspaces/$id/logo")->status());
        self::assertNull($v->get("/workspaces/$id/logo")->json()['logo']);
        // Un tiers : 404, comme pour un espace inconnu
        $tiers = $this->client()->actingAs($this->createUser('t@example.org'));
        self::assertSame(404, $tiers->get("/workspaces/$id/logo")->status());
    }

    public function testRolesInsuffisants(): void
    {
        $responsable = $this->createUser('r@example.org');
        $veto = $this->createUser('v@example.org');
        $lecteur = $this->createUser('l@example.org');
        $id = $this->creerCabinet($responsable);
        $this->app->workspaces()->addMember($id, $veto->id, Role::VETERINAIRE);
        $this->app->workspaces()->addMember($id, $lecteur->id, Role::LECTURE);

        foreach ([$veto, $lecteur] as $membre) {
            $client = $this->client()->actingAs($membre);
            self::assertSame(200, $client->get("/workspaces/$id")->status());
            $r = $client->get("/workspaces/$id/members");
            self::assertSame(200, $r->status());
            self::assertCount(3, $r->json()['members']);
            self::assertSame('Dr Camille Martin', $r->json()['members'][0]['displayName']);
            self::assertArrayNotHasKey('email', $r->json()['members'][0]);

            $refusees = [
                ['PATCH', "/workspaces/$id", ['name' => 'Autre nom']],
                ['PATCH', "/workspaces/$id/members/{$lecteur->id}", ['role' => 'responsable']],
                ['PATCH', "/workspaces/$id/members/{$membre->id}", ['role' => 'responsable']],
                ['DELETE', "/workspaces/$id/members/{$responsable->id}", null],
                ['GET', "/workspaces/$id/invitations", null],
                ['POST', "/workspaces/$id/invitations", ['role' => 'lecture', 'expiresAt' => '2027-01-01T00:00:00Z', 'maxUses' => 1]],
            ];
            foreach ($refusees as [$methode, $chemin, $corps]) {
                $r = $client->request($methode, $chemin, $corps);
                self::assertSame(403, $r->status(), "$methode $chemin");
                self::assertSame('insufficient_role', $r->error());
            }
        }
        self::assertSame('Clinique', $this->app->workspaces()->get($id)['name']);
        self::assertSame(Role::LECTURE, $this->app->workspaces()->membership($id, $lecteur->id)?->role);
    }

    public function testJamaisZeroResponsable(): void
    {
        $responsable = $this->createUser('r@example.org');
        $veto = $this->createUser('v@example.org');
        $id = $this->creerCabinet($responsable);
        $this->app->workspaces()->addMember($id, $veto->id, Role::VETERINAIRE);
        $client = $this->client()->actingAs($responsable);

        $r = $client->patch("/workspaces/$id/members/{$responsable->id}", ['role' => 'veterinaire']);
        self::assertSame(409, $r->status());
        self::assertSame('last_responsable', $r->error());
        $r = $client->delete("/workspaces/$id/members/{$responsable->id}");
        self::assertSame(409, $r->status());
        self::assertSame('last_responsable', $r->error());

        // Un second responsable, puis le premier peut changer de rôle.
        $r = $client->patch("/workspaces/$id/members/{$veto->id}", ['role' => 'responsable']);
        self::assertSame(200, $r->status());
        self::assertSame(['userId' => $veto->id, 'role' => 'responsable'], $r->json());
        self::assertSame(200, $client->patch("/workspaces/$id/members/{$responsable->id}", ['role' => 'assistant'])->status());

        // Le nouveau responsable unique ne peut pas partir non plus.
        $r = $this->client()->actingAs($veto)->delete("/workspaces/$id/members/{$veto->id}");
        self::assertSame(409, $r->status());
        $roles = array_count_values(array_column($this->app->workspaces()->members($id), 'role'));
        self::assertSame(1, $roles['responsable']);

        $nouveau = $this->client()->actingAs($veto);
        self::assertSame(422, $nouveau->patch("/workspaces/$id/members/{$responsable->id}", ['role' => 'chef'])->status());
        $r = $nouveau->patch("/workspaces/$id/members/" . Uuid::v4(), ['role' => 'lecture']);
        self::assertSame(404, $r->status());
        self::assertSame('member_not_found', $r->error());
    }

    public function testQuitterEtRetirer(): void
    {
        $responsable = $this->createUser('r@example.org');
        $assistant = $this->createUser('a@example.org');
        $lecteur = $this->createUser('l@example.org');
        $id = $this->creerCabinet($responsable);
        $this->app->workspaces()->addMember($id, $assistant->id, Role::ASSISTANT);
        $this->app->workspaces()->addMember($id, $lecteur->id, Role::LECTURE);

        // Départ volontaire.
        $sonClient = $this->client()->actingAs($assistant);
        $r = $sonClient->delete("/workspaces/$id/members/{$assistant->id}");
        self::assertSame(204, $r->status());
        self::assertSame('', $r->body());
        self::assertSame(404, $sonClient->get("/workspaces/$id")->status(), 'plus d\'accès après le départ');
        self::assertSame(['personal'], array_column($sonClient->get('/workspaces')->json()['workspaces'], 'type'));

        // Retrait par le responsable.
        $client = $this->client()->actingAs($responsable);
        self::assertSame(204, $client->delete("/workspaces/$id/members/{$lecteur->id}")->status());
        self::assertSame(404, $this->client()->actingAs($lecteur)->get("/workspaces/$id")->status());
        self::assertSame(404, $client->delete("/workspaces/$id/members/{$lecteur->id}")->status(), 'déjà retiré');
        self::assertSame([$responsable->id], array_column($this->app->workspaces()->members($id), 'userId'));

        // L'espace personnel ne se quitte pas.
        $personnel = (string) $this->app->workspaces()->personalWorkspaceId($responsable->id);
        $r = $client->delete("/workspaces/$personnel/members/{$responsable->id}");
        self::assertSame(403, $r->status());
        self::assertSame('personal_workspace', $r->error());
        $r = $client->patch("/workspaces/$personnel/members/{$responsable->id}", ['role' => 'lecture']);
        self::assertSame(403, $r->status());
    }

    public function testCsrfExigePourLesEcritures(): void
    {
        $client = $this->client()->actingAs($this->createUser())->setCsrfToken('faux');
        $r = $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'X']);
        self::assertSame(403, $r->status());
        self::assertSame('csrf_invalid', $r->error());
    }

    private function creerCabinet(User $responsable): string
    {
        return (string) $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique')['id'];
    }
}
