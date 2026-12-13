<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Tests\Support\TestResponse;
use VetNutri\User\User;
use VetNutri\Workspace\InvitationService;
use VetNutri\Workspace\Role;

/**
 * Clés d'invitation par l'API : création (clé renvoyée une seule fois),
 * liste, révocation, expiration, épuisement, utilisation par un compte
 * existant et à l'inscription.
 */
final class InvitationRoutesTest extends IntegrationTestCase
{
    private User $responsable;
    private string $espaceId;
    private HttpClient $client;

    protected function setUp(): void
    {
        parent::setUp();
        $this->responsable = $this->createUser('responsable@example.org');
        $this->espaceId = (string) $this->app->workspaces()->create($this->responsable->id, 'ecole', 'École vétérinaire')['id'];
        $this->client = $this->client()->actingAs($this->responsable);
    }

    public function testCleRenvoyeeUneSeuleFoisEtJamaisStockee(): void
    {
        $r = $this->creerCle('lecture', '+30 days', 50);
        self::assertSame(201, $r->status());
        $cle = (string) $r->json()['key'];
        self::assertMatchesRegularExpression('/^VN(-[A-Z2-7]{4}){8}$/', $cle, '160 bits en base32 lisible');
        self::assertSame('lecture', $r->json()['role']);
        self::assertSame(50, $r->json()['maxUses']);
        self::assertSame(0, $r->json()['uses']);
        self::assertSame('2027-01-12T12:00:00Z', $r->json()['expiresAt']);
        self::assertTrue($r->json()['valid']);
        $id = (string) $r->json()['id'];

        $r = $this->client->get("/workspaces/{$this->espaceId}/invitations");
        self::assertSame(200, $r->status());
        self::assertSame([$id], array_column($r->json()['invitations'], 'id'));
        self::assertArrayNotHasKey('key', $r->json()['invitations'][0]);
        self::assertStringNotContainsString(substr($cle, 3), $r->body());

        $ligne = $this->db()->fetchOne('SELECT * FROM invitation_keys WHERE id = ?', [$id]);
        self::assertNotNull($ligne);
        $brut = implode('|', array_map(static fn ($v): string => (string) $v, $ligne));
        self::assertStringNotContainsString(substr($cle, 3, 9), $brut);
        self::assertStringNotContainsString(str_replace('-', '', substr($cle, 3)), $brut);
        self::assertSame(InvitationService::hash($cle), $ligne['key_hash']);
    }

    public function testCreationInvalide(): void
    {
        $chemin = "/workspaces/{$this->espaceId}/invitations";
        $futur = $this->clock->now()->modify('+1 day')->format('Y-m-d\TH:i:s\Z');
        $cas = [
            'role' => ['role' => 'chef', 'expiresAt' => $futur, 'maxUses' => 1],
            'expiresAt' => ['role' => 'lecture', 'expiresAt' => '2026-12-01T00:00:00Z', 'maxUses' => 1],
            'maxUses' => ['role' => 'lecture', 'expiresAt' => $futur, 'maxUses' => 0],
        ];
        foreach ($cas as $champ => $corps) {
            $r = $this->client->post($chemin, $corps);
            self::assertSame(422, $r->status(), $champ);
            self::assertSame($champ, $r->json()['field']);
        }
        $r = $this->client->post($chemin, ['role' => 'lecture', 'expiresAt' => 'demain', 'maxUses' => 1]);
        self::assertSame('expiresAt', $r->json()['field']);
        $r = $this->client->post($chemin, ['role' => 'lecture', 'expiresAt' => $futur, 'maxUses' => '3']);
        self::assertSame('maxUses', $r->json()['field']);

        // Pas de clé pour l'espace personnel.
        $personnel = (string) $this->app->workspaces()->personalWorkspaceId($this->responsable->id);
        $r = $this->client->post("/workspaces/$personnel/invitations", ['role' => 'lecture', 'expiresAt' => $futur, 'maxUses' => 1]);
        self::assertSame(403, $r->status());
        self::assertSame('personal_workspace', $r->error());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM invitation_keys'));
    }

    public function testUtilisationParUnCompteExistant(): void
    {
        $cle = (string) $this->creerCle('assistant', '+7 days', 5)->json()['key'];
        $etudiant = $this->createUser('etudiant@example.org', User::STATUS_ACTIVE, 'Léa Petit', 'etudiant');
        $client = $this->client()->actingAs($etudiant);

        // Saisie tolérante : minuscules, espaces au lieu des tirets.
        $r = $client->post('/invitations/redeem', ['key' => strtolower(str_replace('-', ' ', $cle))]);
        self::assertSame(200, $r->status());
        self::assertSame($this->espaceId, $r->json()['workspace']['id']);
        self::assertSame('École vétérinaire', $r->json()['workspace']['name']);
        self::assertSame(Role::ASSISTANT, $r->json()['workspace']['role']);
        self::assertSame(200, $client->get("/workspaces/{$this->espaceId}")->status());

        $r = $client->post('/invitations/redeem', ['key' => $cle]);
        self::assertSame(409, $r->status());
        self::assertSame('already_member', $r->error());

        $liste = $this->client->get("/workspaces/{$this->espaceId}/invitations")->json()['invitations'];
        self::assertSame(1, $liste[0]['uses'], 'déjà membre : la clé n\'est pas décomptée');

        // Compte en attente : pas d'utilisation de clé par cette route.
        $enAttente = $this->createUser('p@example.org', User::STATUS_PENDING_ADMIN);
        $r = $this->client()->actingAs($enAttente)->post('/invitations/redeem', ['key' => $cle]);
        self::assertSame(403, $r->status());
        self::assertSame('account_pending', $r->error());
    }

    public function testCleExpireeRevoqueeOuEpuiseeRefuseeSansDireLaRaison(): void
    {
        $expiree = (string) $this->creerCle('lecture', '+1 day', 10)->json()['key'];
        $reponseRevoquee = $this->creerCle('lecture', '+30 days', 10);
        $revoquee = (string) $reponseRevoquee->json()['key'];
        $epuisee = (string) $this->creerCle('lecture', '+30 days', 1)->json()['key'];

        $premier = $this->createUser('premier@example.org');
        self::assertSame(200, $this->client()->actingAs($premier)->post('/invitations/redeem', ['key' => $epuisee])->status());

        $r = $this->client->delete("/workspaces/{$this->espaceId}/invitations/{$reponseRevoquee->json()['id']}");
        self::assertSame(204, $r->status());
        $this->clock->advance(2 * 86400);

        $autre = $this->createUser('autre@example.org');
        $client = $this->client()->actingAs($autre);
        $reponses = [];
        foreach ([$expiree, $revoquee, $epuisee, 'VN-AAAA-BBBB-CCCC-DDDD-EEEE-FFFF-GGGG-HHHH', 'n\'importe quoi'] as $cle) {
            $r = $client->post('/invitations/redeem', ['key' => $cle]);
            self::assertSame(422, $r->status());
            $reponses[] = $r->body();
        }
        self::assertCount(1, array_unique($reponses), 'même réponse quelle que soit la raison');
        self::assertSame('invalid_invitation', json_decode($reponses[0], true)['error']);
        self::assertSame(404, $client->get("/workspaces/{$this->espaceId}")->status());

        // La session du responsable a expiré pendant les deux jours : nouvelle session.
        $this->client->actingAs($this->responsable);
        $valides = array_column($this->client->get("/workspaces/{$this->espaceId}/invitations")->json()['invitations'], 'valid');
        self::assertSame([false, false, false], $valides);
    }

    public function testRevocationLimiteeASonEspace(): void
    {
        $id = (string) $this->creerCle('lecture', '+7 days', 3)->json()['id'];

        // Responsable d'un autre espace : la clé n'y existe pas.
        $autre = $this->createUser('autre@example.org');
        $autreEspace = (string) $this->app->workspaces()->create($autre->id, 'cabinet', 'Autre clinique')['id'];
        $client = $this->client()->actingAs($autre);
        $r = $client->delete("/workspaces/$autreEspace/invitations/$id");
        self::assertSame(404, $r->status());
        self::assertSame('invitation_not_found', $r->error());
        self::assertSame(404, $client->delete("/workspaces/{$this->espaceId}/invitations/$id")->status(), 'non-membre');
        self::assertNull($this->db()->fetchValue('SELECT revoked_at FROM invitation_keys WHERE id = ?', [$id]));

        self::assertSame(204, $this->client->delete("/workspaces/{$this->espaceId}/invitations/$id")->status());
        self::assertSame(204, $this->client->delete("/workspaces/{$this->espaceId}/invitations/$id")->status(), 'idempotent');
        self::assertSame(404, $this->client->delete("/workspaces/{$this->espaceId}/invitations/pas-un-id")->status());
    }

    public function testInscriptionAvecCleValideeDOffice(): void
    {
        $cle = (string) $this->creerCle('lecture', '+7 days', 2)->json()['key'];
        $valide = $this->app->invitations()->findValid($cle);
        self::assertNotNull($valide);

        $compte = $this->app->users()->create('nouveau@example.org', self::PASSWORD, 'Noé Leroy', 'etudiant', null, $valide['id']);
        $compte = $this->app->users()->confirmEmail($compte->id);
        self::assertSame(User::STATUS_ACTIVE, $compte->status);

        $r = $this->client()->actingAs($compte)->get('/workspaces');
        self::assertSame(200, $r->status());
        $espaces = $r->json()['workspaces'];
        self::assertSame(['personal', 'ecole'], array_column($espaces, 'type'));
        self::assertSame(Role::LECTURE, $espaces[1]['role']);
        self::assertSame(1, $this->client->get("/workspaces/{$this->espaceId}/invitations")->json()['invitations'][0]['uses']);
    }

    public function testEssaisAuHasardLimites(): void
    {
        $cle = (string) $this->creerCle('lecture', '+7 days', 2)->json()['key'];
        $client = $this->client()->actingAs($this->createUser('curieux@example.org'));
        for ($i = 0; $i < 10; $i++) {
            self::assertSame(422, $client->post('/invitations/redeem', ['key' => 'VN-' . str_repeat('B', 31) . chr(65 + $i)])->status());
        }
        $r = $client->post('/invitations/redeem', ['key' => $cle]);
        self::assertSame(429, $r->status());
        self::assertNotNull($r->header('Retry-After'));

        $this->clock->advance(901);
        self::assertSame(200, $client->post('/invitations/redeem', ['key' => $cle])->status());
    }

    private function creerCle(string $role, string $delai, int $maxUses): TestResponse
    {
        return $this->client->post("/workspaces/{$this->espaceId}/invitations", [
            'role' => $role,
            'expiresAt' => $this->clock->now()->modify($delai)->format('Y-m-d\TH:i:s\Z'),
            'maxUses' => $maxUses,
        ]);
    }
}
