<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use DomainException;
use VetNutri\Admin\AdminBootstrap;
use VetNutri\Auth\Totp;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * Premier administrateur d'une installation neuve (bin/make-admin.php) :
 * sans lui, personne ne peut valider les inscriptions.
 */
final class AdminBootstrapTest extends IntegrationTestCase
{
    private const MDP = 'mot de passe du premier admin';

    public function testPremierAdministrateurDepuisUneBaseVide(): void
    {
        self::assertSame(0, $this->app->users()->countActiveAdmins());
        $client = $this->client();
        self::assertSame(201, $client->post('/auth/register', [
            'email' => 'premier@example.org',
            'password' => self::MDP,
            'displayName' => 'Dr Premier',
            'profession' => 'veterinaire',
            'acceptTerms' => true,
        ])->status());

        $outil = $this->app->adminBootstrap();
        try {
            $outil->promote('premier@example.org');
            self::fail('adresse non confirmée : refus attendu');
        } catch (DomainException $e) {
            self::assertStringContainsString('non confirmée', $e->getMessage());
        }
        preg_match('/#jeton=([A-Za-z0-9_%-]+)/', (string) $this->mailer->last()?->body, $m);
        self::assertSame('pending_admin', $client->post('/auth/verify-email', ['token' => rawurldecode($m[1])])->json()['status']);

        // Premier passage : activé, double authentification à activer.
        $r = $outil->promote('premier@example.org');
        self::assertSame(AdminBootstrap::TOTP_REQUIRED, $r['result']);
        self::assertTrue($r['activated']);
        self::assertSame(User::STATUS_ACTIVE, $r['user']->status);
        self::assertSame(User::ROLE_USER, $r['user']->role);
        self::assertNotNull($this->app->workspaces()->personalWorkspaceId($r['user']->id));
        self::assertSame(AdminBootstrap::TOTP_REQUIRED, $outil->promote('premier@example.org')['result'], 'relancé trop tôt');

        // La personne se connecte et active la double authentification.
        self::assertSame(200, $client->post('/auth/login', ['email' => 'premier@example.org', 'password' => self::MDP])->status());
        $secret = $client->post('/auth/totp/setup', ['password' => self::MDP])->json()['secret'];
        self::assertSame(200, $client->post('/auth/totp/confirm', ['code' => Totp::code($secret, $this->clock->now()->getTimestamp())])->status());

        // Second passage : administrateur.
        $r = $outil->promote('PREMIER@example.org');
        self::assertSame(AdminBootstrap::PROMOTED, $r['result']);
        self::assertFalse($r['activated']);
        self::assertSame(User::ROLE_ADMIN, $r['user']->role);
        self::assertSame(1, $this->app->users()->countActiveAdmins());
        self::assertSame(AdminBootstrap::ALREADY_ADMIN, $outil->promote('premier@example.org')['result']);

        $journal = $this->app->adminLog()->list();
        self::assertSame(['user_role', 'account_validate'], array_column($journal, 'action'));
        self::assertNull($journal[0]['adminId']);
        self::assertSame(['from' => 'user', 'to' => 'admin', 'source' => 'cli'], $journal[0]['details']);

        // Il peut administrer (connexion avec code).
        $this->clock->advance(30);
        $admin = $this->client();
        $r = $admin->post('/auth/login', ['email' => 'premier@example.org', 'password' => self::MDP, 'totp' => Totp::code($secret, $this->clock->now()->getTimestamp())]);
        self::assertSame(200, $r->status());
        self::assertSame(200, $admin->get('/admin/accounts')->status());
    }

    public function testComptesQuiNePeuventPasDevenirAdministrateurs(): void
    {
        $this->createUser('refuse@example.org', User::STATUS_REFUSED);
        $this->createUser('desactive@example.org', User::STATUS_DISABLED);
        foreach (['inconnu@example.org' => 'Aucun compte', 'refuse@example.org' => 'refusé', 'desactive@example.org' => 'désactivé'] as $email => $motif) {
            try {
                $this->app->adminBootstrap()->promote($email);
                self::fail($email);
            } catch (DomainException $e) {
                self::assertStringContainsString($motif, $e->getMessage());
            }
        }
        self::assertSame([], $this->app->adminLog()->list());
    }

    public function testScriptEnLigneDeCommande(): void
    {
        $sortie = [];
        exec(escapeshellarg(PHP_BINARY) . ' ' . escapeshellarg(dirname(__DIR__, 2) . '/bin/make-admin.php') . ' 2>&1', $sortie, $code);
        self::assertSame(1, $code);
        self::assertStringContainsString('Usage', implode("\n", $sortie));
    }
}
