<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Mail\Mailer;
use VetNutri\Mail\Message;
use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/** Invitation d'une promotion : une clé personnelle par adresse, un lot dans la liste des clés. */
final class ClassInvitationsTest extends IntegrationTestCase
{
    private User $prof;
    private HttpClient $http;
    private string $ecole;
    private string $expire;

    protected function setUp(): void
    {
        parent::setUp();
        $this->prof = $this->createUser('prof@example.org', displayName: 'Pr Lemaire', profession: 'enseignant');
        $this->http = $this->client()->actingAs($this->prof);
        $this->ecole = (string) $this->app->workspaces()->create($this->prof->id, 'ecole', 'École du Lac')['id'];
        $this->expire = $this->clock->now()->modify('+30 days')->format(DATE_ATOM);
    }

    private function inviter(array $emails, ?string $lot = null, ?HttpClient $http = null): \VetNutri\Tests\Support\TestResponse
    {
        return ($http ?? $this->http)->post("/workspaces/{$this->ecole}/invitations/batch",
            ['emails' => $emails, 'expiresAt' => $this->expire] + ($lot === null ? [] : ['batchId' => $lot]));
    }

    private function cle(string $adresse): string
    {
        self::assertSame(1, preg_match('/VN-[A-Z2-7-]+/', $this->mailer->sentTo($adresse)[0]->body, $m));
        return $m[0];
    }

    public function testUneClePersonnelleParAdresse(): void
    {
        $lea = $this->createUser('lea@example.org', displayName: 'Léa', profession: 'etudiant');
        $r = $this->inviter(['lea@example.org', ' tom@example.org ', 'LEA@example.org', 'pas une adresse']);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(
            [['lea@example.org', 'sent'], ['tom@example.org', 'sent'], ['pas une adresse', 'invalid']],
            array_map('array_values', $r->json()['results']),
            'ni doublon, ni indice qu\'une adresse a un compte'
        );
        $lot = $r->json()['batchId'];
        self::assertStringNotContainsString('VN-', $r->body(), 'les clés ne vont qu\'aux étudiants');
        self::assertNotSame($this->cle('lea@example.org'), $this->cle('tom@example.org'));

        // Suite de l'envoi : même lot
        self::assertSame($lot, $this->inviter(['zoe@example.org'], $lot)->json()['batchId']);

        // La clé inscrit l'étudiante, sans la faire entrer dans l'espace, et ne sert qu'une fois
        $http = $this->client()->actingAs($lea);
        self::assertSame('etudiant', $http->post('/invitations/redeem', ['key' => $this->cle('lea@example.org')])->json()['workspace']['role']);
        self::assertSame(404, $http->get("/workspaces/{$this->ecole}/members")->status());
        $autre = $this->client()->actingAs($this->createUser('autre@example.org'));
        self::assertSame(422, $autre->post('/invitations/redeem', ['key' => $this->cle('lea@example.org')])->status());

        // Déjà inscrite : rien ne repart
        self::assertSame('enrolled', $this->inviter(['Lea@example.org'])->json()['results'][0]['status']);
        self::assertCount(1, $this->mailer->sentTo('lea@example.org'));

        // Une seule entrée dans la liste, au journal une ligne par envoi, aucune adresse gardée
        $cles = $this->http->get("/workspaces/{$this->ecole}/invitations")->json()['invitations'];
        self::assertCount(1, $cles);
        self::assertSame([$lot, 3, 1, true, true], [$cles[0]['id'], $cles[0]['maxUses'], $cles[0]['uses'], $cles[0]['valid'], $cles[0]['batch']]);
        self::assertSame(1, $this->http->get("/workspaces/{$this->ecole}/overview")->json()['overview']['activeKeys']);
        $journal = array_values(array_filter($this->http->get("/workspaces/{$this->ecole}/log")->json()['entries'], static fn (array $e): bool => $e['action'] === 'class_invite'));
        self::assertSame([1, 2], array_map(static fn (array $e): int => $e['details']['count'], $journal));
        foreach (['workspace_log', 'invitation_keys', 'login_attempts'] as $table) {
            self::assertStringNotContainsString('tom@', (string) json_encode($this->db()->fetchAll("SELECT * FROM $table"), JSON_INVALID_UTF8_SUBSTITUTE));
        }
    }

    public function testRevoquerLEnvoiEntier(): void
    {
        $lot = $this->inviter(['lea@example.org', 'tom@example.org'])->json()['batchId'];
        $seule = $this->http->post("/workspaces/{$this->ecole}/invitations", ['role' => 'assistant', 'expiresAt' => $this->expire, 'maxUses' => 1])->json();
        self::assertFalse($seule['batch']);

        // L'administration voit aussi une seule entrée, et la révoque d'un bloc
        [$admin] = $this->createAdmin();
        $site = $this->client()->actingAs($admin, true);
        self::assertCount(2, $site->get('/admin/invitations')->json()['invitations']);

        self::assertSame(204, $this->http->delete("/workspaces/{$this->ecole}/invitations/$lot")->status());
        $lea = $this->client()->actingAs($this->createUser('lea@example.org'));
        self::assertSame(422, $lea->post('/invitations/redeem', ['key' => $this->cle('lea@example.org')])->status());
        self::assertSame(422, $lea->post('/invitations/redeem', ['key' => $this->cle('tom@example.org')])->status());
        self::assertSame(200, $lea->post('/invitations/redeem', ['key' => $seule['key']])->status(), 'les autres clés restent');
        self::assertSame(404, $this->inviter(['zoe@example.org'], $lot)->status(), 'lot révoqué : fermé');
        self::assertContains('class_revoke', array_column($this->http->get("/workspaces/{$this->ecole}/log")->json()['entries'], 'action'));

        $autre = $this->inviter(['zoe@example.org'])->json()['batchId'];
        self::assertLessThan(300, $site->post("/admin/invitations/$autre/revoke")->status());
        self::assertSame(422, $lea->post('/invitations/redeem', ['key' => $this->cle('zoe@example.org')])->status());
    }

    public function testReserveeAuResponsableDUneEcole(): void
    {
        $enseignant = $this->createUser('ens@example.org');
        $this->app->workspaces()->addMember($this->ecole, $enseignant->id, 'veterinaire');
        self::assertSame(403, $this->inviter(['a@example.org'], null, $this->client()->actingAs($enseignant))->status());
        self::assertSame(404, $this->inviter(['a@example.org'], null, $this->client()->actingAs($this->createUser('tiers@example.org')))->status());
        $clinique = (string) $this->app->workspaces()->create($this->prof->id, 'cabinet', 'Clinique')['id'];
        self::assertSame('not_a_school', $this->http->post("/workspaces/$clinique/invitations/batch", ['emails' => ['a@example.org'], 'expiresAt' => $this->expire])->error());
        // Le lot d'une autre école n'est pas le sien
        $lot = $this->inviter(['a@example.org'])->json()['batchId'];
        $autre = (string) $this->app->workspaces()->create($enseignant->id, 'ecole', 'Autre')['id'];
        self::assertSame(404, $this->client()->actingAs($enseignant)->post("/workspaces/$autre/invitations/batch",
            ['emails' => ['b@example.org'], 'expiresAt' => $this->expire, 'batchId' => $lot])->status());
        self::assertSame(404, $this->client()->actingAs($enseignant)->delete("/workspaces/$autre/invitations/$lot")->status());

        foreach ([[], 'a@example.org', [1], array_fill(0, 21, 'a@example.org')] as $liste) {
            self::assertSame(422, $this->http->post("/workspaces/{$this->ecole}/invitations/batch", ['emails' => $liste, 'expiresAt' => $this->expire])->status());
        }
        $this->expire = $this->clock->now()->modify('-1 day')->format(DATE_ATOM);
        self::assertSame(422, $this->inviter(['a@example.org'])->status());
    }

    public function testPlafondDuJourEtCourrielNonParti(): void
    {
        $app = $this->createApp(['invitations' => ['class_daily_max' => 2]]);
        $http = $this->client($app)->actingAs($this->prof);
        self::assertSame(['sent', 'sent', 'limited'], array_column($this->inviter(['a@example.org', 'b@example.org', 'c@example.org'], null, $http)->json()['results'], 'status'));
        $this->clock->advance(86401);
        self::assertSame('sent', $this->inviter(['c@example.org'], null, $this->client($app)->actingAs($this->prof))->json()['results'][0]['status']);

        $panne = new class () implements Mailer {
            public function send(Message $message): void
            {
                throw new \RuntimeException('panne');
            }
        };
        $avant = (int) $this->db()->fetchValue('SELECT COUNT(*) FROM invitation_keys');
        $r = $this->inviter(['d@example.org'], null, $this->client($this->createApp(services: ['mailer' => $panne]))->actingAs($this->prof))->json();
        self::assertSame([null, 'failed'], [$r['batchId'], $r['results'][0]['status']]);
        self::assertSame($avant, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM invitation_keys'), 'une clé que personne n\'a reçue est retirée');
        $this->http = $this->client()->actingAs($this->prof); // la première session a expiré
        for ($i = 0; $i < 3; $i++) {
            self::assertSame('sent', $this->inviter(['d@example.org'])->json()['results'][0]['status'], 'un échec ne compte pas');
        }
        self::assertSame('limited', $this->inviter(['d@example.org'])->json()['results'][0]['status']);
    }
}
