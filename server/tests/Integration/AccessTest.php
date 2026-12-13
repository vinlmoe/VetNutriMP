<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Router;
use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Workspace\Role;

/**
 * Cloisonnement : un utilisateur ne voit jamais un espace dont il n'est pas
 * membre, quel que soit l'identifiant qu'il envoie.
 */
final class AccessTest extends IntegrationTestCase
{
    public function testMembreRoleEtNonMembre(): void
    {
        $responsable = $this->createUser('r@example.org');
        $assistant = $this->createUser('a@example.org');
        $etranger = $this->createUser('e@example.org');
        $id = $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique')['id'];
        $this->app->workspaces()->addMember($id, $assistant->id, Role::ASSISTANT);
        $acces = $this->app->access();

        self::assertSame(Role::RESPONSABLE, $acces->require($responsable->id, $id, Role::MANAGERS)->role);
        self::assertSame(Role::ASSISTANT, $acces->require($assistant->id, $id)->role);
        self::assertTrue($acces->can($assistant->id, $id, Role::EDITORS));
        self::assertFalse($acces->can($assistant->id, $id, Role::VETERINARIANS));

        $this->assertStatut(403, fn () => $acces->require($assistant->id, $id, Role::MANAGERS));
        $this->assertStatut(404, fn () => $acces->require($etranger->id, $id));
        $this->assertStatut(404, fn () => $acces->require($etranger->id, Uuid::v4()), 'inexistant : même réponse');
        $this->assertStatut(404, fn () => $acces->require($etranger->id, "' OR 1=1 --"));
        $this->assertStatut(404, fn () => $acces->require($etranger->id, (string) $this->app->workspaces()->personalWorkspaceId($responsable->id)));
    }

    public function testRouteDEspaceUtiliseLaSessionPasLeClient(): void
    {
        $responsable = $this->createUser('r@example.org');
        $etranger = $this->createUser('e@example.org');
        $id = $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique')['id'];

        // Route d'exemple, telle qu'un module l'écrirait.
        $this->app->router()->get('/test/workspaces/{id}', static function (Request $req, App $app): array {
            $app->access()->requireForRequest($req, $req->param('id'));
            return $app->workspaces()->get($req->param('id'));
        });

        $client = $this->client()->actingAs($etranger);
        // Même en se faisant passer pour le responsable dans la requête :
        $r = $client->get("/test/workspaces/$id?userId={$responsable->id}", ['X-User-Id' => $responsable->id]);
        self::assertSame(404, $r->status());
        self::assertSame('workspace_not_found', $r->error());

        $r = $this->client()->actingAs($responsable)->get("/test/workspaces/$id");
        self::assertSame(200, $r->status());
        self::assertSame('Clinique', $r->json()['name']);
        self::assertSame(Router::AUTH_ACTIVE, $this->app->router()->match('GET', "/test/workspaces/$id")[0]->auth);
    }

    private function assertStatut(int $statut, callable $action, string $message = ''): void
    {
        try {
            $action();
            self::fail("statut $statut attendu $message");
        } catch (ApiException $e) {
            self::assertSame($statut, $e->status(), $message);
        }
    }
}
