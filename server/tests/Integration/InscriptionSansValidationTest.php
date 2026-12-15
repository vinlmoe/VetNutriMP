<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Legal\Terms;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * accounts.require_validation à faux : un compte est actif dès la
 * confirmation de son adresse, sans administrateur. Par défaut (vrai), il
 * attend la validation.
 */
final class InscriptionSansValidationTest extends IntegrationTestCase
{
    public function testCompteActifDesLaConfirmationDeLAdresse(): void
    {
        $app = $this->createApp(['accounts' => ['require_validation' => false]]);
        $client = $this->client($app);
        $r = $client->post('/auth/register', [
            'email' => 'nouvelle@example.org',
            'password' => 'un mot de passe solide',
            'displayName' => 'Dr Alice Durand',
            'profession' => 'veterinaire',
            'acceptTerms' => true,
            'termsVersion' => Terms::VERSION,
        ]);
        self::assertSame(201, $r->status());
        self::assertSame('pending_email', $r->json()['status'], 'l\'adresse reste à confirmer');

        $courriel = $this->mailer->last();
        self::assertNotNull($courriel);
        self::assertSame(1, preg_match('/#jeton=([A-Za-z0-9_%-]+)/', $courriel->body, $m));
        $r = $client->post('/auth/verify-email', ['token' => rawurldecode($m[1])]);
        self::assertSame(200, $r->status());
        self::assertSame(User::STATUS_ACTIVE, $r->json()['status']);

        $user = $app->users()->findByEmail('nouvelle@example.org');
        self::assertNotNull($user);
        self::assertTrue($user->isActive());
        self::assertFalse($user->invitedOnly);
        self::assertSame([], $app->users()->listByStatus(User::STATUS_PENDING_ADMIN), 'rien à valider');

        // Le compte se connecte et trouve son espace personnel.
        $r = $client->post('/auth/login', ['email' => 'nouvelle@example.org', 'password' => 'un mot de passe solide']);
        self::assertSame(200, $r->status());
        self::assertSame('active', $r->json()['status']);
        self::assertCount(1, $r->json()['workspaces']);
    }

    public function testValidationGardeeQuandElleEstDemandee(): void
    {
        // Réglage par défaut : accounts.require_validation à vrai.
        $users = $this->app->users();
        $user = $this->createUser('attente@example.org', User::STATUS_PENDING_EMAIL);
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($user->id)->status);
    }
}
