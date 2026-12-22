<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/** Changement de l'adresse de connexion : rien ne change avant le lien envoyé à la nouvelle. */
final class ChangementAdresseTest extends IntegrationTestCase
{
    private User $compte;
    private HttpClient $http;

    protected function setUp(): void
    {
        parent::setUp();
        $this->compte = $this->createUser('avant@example.org', displayName: 'Dr Avant');
        $this->http = $this->client()->actingAs($this->compte);
    }

    private function demander(string $adresse, string $motDePasse = self::PASSWORD): int
    {
        return $this->http->post('/account/email', ['email' => $adresse, 'password' => $motDePasse])->status();
    }

    private function jeton(string $adresse): string
    {
        $messages = $this->mailer->sentTo($adresse);
        self::assertNotEmpty($messages);
        self::assertSame(1, preg_match('/confirmer-changement#jeton=(\S+)/', end($messages)->body, $m));
        return rawurldecode($m[1]);
    }

    private function connexion(string $adresse): int
    {
        return $this->client()->post('/auth/login', ['email' => $adresse, 'password' => self::PASSWORD])->status();
    }

    public function testLAdresseChangeALOuvertureDuLien(): void
    {
        $ecole = (string) $this->app->workspaces()->create($this->createUser('prof@example.org')->id, 'ecole', 'École')['id'];
        $this->app->schoolStudents()->enroll($ecole, $this->compte->id, null);
        self::assertSame(403, $this->demander('apres@example.org', 'faux'));
        self::assertSame(422, $this->demander('pas une adresse'));
        self::assertSame(422, $this->demander('Avant@Example.org'));
        self::assertSame(202, $this->demander('apres@example.org'));

        self::assertSame('apres@example.org', $this->http->get('/account/profile')->json()['emailChange']['email']);
        self::assertSame(200, $this->connexion('avant@example.org'), 'rien ne change avant le lien');
        self::assertSame(401, $this->connexion('apres@example.org'));
        self::assertStringNotContainsString('Dr Avant', $this->mailer->sentTo('apres@example.org')[0]->body);
        self::assertStringNotContainsString('apres@example.org', $this->mailer->sentTo('avant@example.org')[0]->body);

        // Lien de mot de passe parti à l'ancienne adresse : annulé par le changement
        $this->client()->post('/auth/password/forgot', ['email' => 'avant@example.org']);
        $jeton = $this->jeton('apres@example.org');
        $r = $this->client()->post('/auth/confirm-email-change', ['token' => $jeton]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('email_changed', $r->json()['status']);
        self::assertSame(401, $this->http->get('/auth/me')->status(), 'sessions fermées');
        self::assertSame(401, $this->connexion('avant@example.org'));
        self::assertSame(200, $this->connexion('apres@example.org'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM password_resets'));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM email_changes'));
        self::assertSame('apres@example.org', $this->app->schoolStudents()->identity($ecole, $this->compte->id)['email']);
        self::assertStringContainsString('modifiée', $this->mailer->sentTo('avant@example.org')[2]->subject);
        self::assertSame(400, $this->client()->post('/auth/confirm-email-change', ['token' => $jeton])->status(), 'usage unique');
        self::assertStringNotContainsString('@example', (string) json_encode($this->db()->fetchAll("SELECT details FROM admin_log WHERE action LIKE 'user_email%'")));
    }

    public function testAdresseDejaPriseMemeReponse(): void
    {
        $this->createUser('prise@example.org');
        $libre = $this->http->post('/account/email', ['email' => 'libre@example.org', 'password' => self::PASSWORD]);
        $prise = $this->http->post('/account/email', ['email' => 'prise@example.org', 'password' => self::PASSWORD]);
        self::assertSame([$libre->status(), $libre->body()], [$prise->status(), $prise->body()]);
        self::assertStringNotContainsString('jeton=', $this->mailer->sentTo('prise@example.org')[0]->body);
        self::assertSame(400, $this->client()->post('/auth/confirm-email-change', ['token' => $this->jeton('libre@example.org')])->status(), 'demande remplacée');
    }

    public function testAnnulationMotDePasseOublieEcheanceEtPlafond(): void
    {
        $this->demander('un@example.org');
        self::assertSame(204, $this->http->delete('/account/email')->status());
        self::assertSame(400, $this->client()->post('/auth/confirm-email-change', ['token' => $this->jeton('un@example.org')])->status());

        // Demande faite avec un mot de passe volé : le titulaire la coupe en le réinitialisant
        $this->demander('deux@example.org');
        $this->client()->post('/auth/password/forgot', ['email' => 'avant@example.org']);
        $m = $this->mailer->sentTo('avant@example.org');
        preg_match('/nouveau-mot-de-passe#jeton=(\S+)/', end($m)->body, $t);
        self::assertSame(200, $this->client()->post('/auth/password/reset', ['token' => rawurldecode($t[1]), 'newPassword' => self::PASSWORD])->status());
        self::assertSame(400, $this->client()->post('/auth/confirm-email-change', ['token' => $this->jeton('deux@example.org')])->status());

        $this->http = $this->client()->actingAs($this->compte);
        self::assertSame(202, $this->demander('trois@example.org'));
        $jeton = $this->jeton('trois@example.org');
        $this->clock->advance(24 * 3600 + 1);
        self::assertSame(400, $this->client()->post('/auth/confirm-email-change', ['token' => $jeton])->status());
        self::assertSame(1, $this->app->emailChanges()->purge());

        $this->http = $this->client()->actingAs($this->compte);
        for ($i = 0; $i < 5; $i++) {
            self::assertSame(202, $this->demander("n$i@example.org"));
        }
        self::assertSame(429, $this->demander('n9@example.org'));
    }

    public function testInscriptionJamaisConfirmeeNeRetientPasLAdresse(): void
    {
        $fantome = $this->app->users()->create('moi@example.org', self::PASSWORD, 'Autre', 'veterinaire');
        self::assertSame(202, $this->demander('moi@example.org'));
        self::assertSame(200, $this->client()->post('/auth/confirm-email-change', ['token' => $this->jeton('moi@example.org')])->status());
        self::assertNull($this->app->users()->findById($fantome->id));
        self::assertSame($this->compte->id, $this->app->users()->findByEmail('moi@example.org')?->id);
    }

    public function testDoubleAuthentificationRedemandee(): void
    {
        [$admin] = $this->createAdmin();
        $r = $this->client()->actingAs($admin, true)->post('/account/email', ['email' => 'x@example.org', 'password' => self::PASSWORD]);
        self::assertSame('totp_required', $r->error());
    }
}
