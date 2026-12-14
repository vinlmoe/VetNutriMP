<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\SessionManager;
use VetNutri\Support\Tokens;
use VetNutri\Tests\Support\IntegrationTestCase;

final class SessionManagerTest extends IntegrationTestCase
{
    public function testCreationEtReprise(): void
    {
        $user = $this->createUser();
        $sessions = $this->app->sessions();
        [$session, $jeton] = $sessions->start($user->id);

        self::assertSame(Tokens::hash($jeton), $session->id);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions WHERE id = ?', [$jeton]), 'jeton brut jamais stocké');
        self::assertMatchesRegularExpression('/^[0-9a-f]{64}$/', $session->csrfToken);
        self::assertFalse($session->totpVerified);

        $reprise = $sessions->resume($jeton);
        self::assertNotNull($reprise);
        self::assertSame($user->id, $reprise->userId);
        self::assertNull($sessions->resume('jeton-inconnu'));
        self::assertNull($sessions->resume(null));
    }

    public function testExpirationApresInactivite(): void
    {
        $user = $this->createUser();
        $sessions = $this->app->sessions();
        [, $jeton] = $sessions->start($user->id);

        $this->clock->advance(29 * 60);
        self::assertNotNull($sessions->resume($jeton), 'activité à 29 min : prolongée');
        $this->clock->advance(29 * 60);
        self::assertNotNull($sessions->resume($jeton), '29 min après la dernière activité');
        $this->clock->advance(30 * 60);
        self::assertNull($sessions->resume($jeton), '30 min sans activité');
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions'), 'session expirée supprimée');
    }

    public function testExpirationAbsolueDouzeHeures(): void
    {
        $user = $this->createUser();
        $sessions = $this->app->sessions();
        [, $jeton] = $sessions->start($user->id);
        for ($i = 0; $i < 47; $i++) {
            $this->clock->advance(15 * 60);
            self::assertNotNull($sessions->resume($jeton));
        }
        $this->clock->advance(15 * 60); // 12 h pile
        self::assertNull($sessions->resume($jeton));
    }

    public function testRegenerationALaConnexion(): void
    {
        $user = $this->createUser();
        $sessions = $this->app->sessions();
        [, $ancien] = $sessions->start($user->id);
        [$nouvelle, $jeton] = $sessions->start($user->id, false, $ancien);
        self::assertNull($sessions->resume($ancien));
        self::assertNotNull($sessions->resume($jeton));
        self::assertNotSame(Tokens::hash($ancien), $nouvelle->id);
    }

    public function testCsrfEtTotp(): void
    {
        $user = $this->createUser();
        $sessions = $this->app->sessions();
        [$session, $jeton] = $sessions->start($user->id);
        self::assertTrue($sessions->verifyCsrf($session, $session->csrfToken));
        self::assertFalse($sessions->verifyCsrf($session, null));
        self::assertFalse($sessions->verifyCsrf($session, ''));
        self::assertFalse($sessions->verifyCsrf($session, str_repeat('0', 64)));

        self::assertTrue($sessions->markTotpVerified($session)->totpVerified);
        self::assertTrue($sessions->resume($jeton)?->totpVerified);
    }

    public function testInvalidationDeToutesLesSessions(): void
    {
        $a = $this->createUser('a@example.org');
        $b = $this->createUser('b@example.org');
        $sessions = $this->app->sessions();
        [$courante, $j1] = $sessions->start($a->id);
        [, $j2] = $sessions->start($a->id);
        [, $j3] = $sessions->start($b->id);

        self::assertSame(1, $sessions->destroyAllForUser($a->id, $courante->id));
        self::assertNotNull($sessions->resume($j1));
        self::assertNull($sessions->resume($j2));
        self::assertSame(1, $sessions->destroyAllForUser($a->id));
        self::assertNull($sessions->resume($j1));
        self::assertNotNull($sessions->resume($j3), 'les sessions des autres comptes restent');
    }

    public function testCookie(): void
    {
        $cookie = $this->app->sessions()->cookieHeader('abc');
        self::assertStringStartsWith(SessionManager::COOKIE_NAME . '=abc; Path=/;', $cookie);
        foreach (['Secure', 'HttpOnly', 'SameSite=Strict'] as $attribut) {
            self::assertStringContainsString($attribut, $cookie);
        }
        self::assertStringNotContainsString('Domain', $cookie, 'préfixe __Host- : pas de Domain');
        self::assertStringContainsString('Max-Age=0', $this->app->sessions()->clearCookieHeader());
    }

    public function testPurge(): void
    {
        $user = $this->createUser();
        $sessions = $this->app->sessions();
        $sessions->start($user->id);
        $this->clock->advance(3600);
        [, $jeton] = $sessions->start($user->id);
        self::assertSame(1, $sessions->purgeExpired());
        self::assertNotNull($sessions->resume($jeton));
    }

    public function testSessionDurableDUneApplicationInstallee(): void
    {
        $user = $this->createUser();
        $sessions = $this->app->sessions();
        [$session, $jeton] = $sessions->start($user->id, true, null, true);
        self::assertTrue($session->persistent);
        self::assertStringContainsString('Max-Age=7776000', $sessions->cookieHeader($jeton, true));

        // 29 jours sans usage : toujours ouverte ; la purge planifiée la garde.
        $this->clock->advance(29 * 86400);
        self::assertSame(0, $sessions->purgeExpired());
        $reprise = $sessions->resume($jeton);
        self::assertNotNull($reprise);
        self::assertTrue($reprise->persistent);
        // La double authentification ne vaut que la durée d'une session ordinaire (12 h).
        self::assertFalse($reprise->totpVerified, 'second facteur périmé après 12 h');

        // 30 jours sans usage : fermée.
        $this->clock->advance(30 * 86400);
        self::assertNull($sessions->resume($jeton));

        // 90 jours au plus, même utilisée chaque semaine.
        [, $jeton] = $sessions->start($user->id, false, null, true);
        for ($i = 0; $i < 12; $i++) {
            $this->clock->advance(7 * 86400);
            self::assertNotNull($sessions->resume($jeton), 'semaine ' . ($i + 1));
        }
        $this->clock->advance(7 * 86400);
        self::assertNull($sessions->resume($jeton), '91 jours après la création');
    }

    public function testDoubleAuthentificationDUneSessionDurableValableDouzeHeures(): void
    {
        $user = $this->createUser();
        $sessions = $this->app->sessions();
        [, $jeton] = $sessions->start($user->id, true, null, true);
        $this->clock->advance(11 * 3600);
        self::assertTrue($sessions->resume($jeton)?->totpVerified);
        $this->clock->advance(3600);
        self::assertFalse($sessions->resume($jeton)?->totpVerified);

        // Session ordinaire : inchangée, purgée après 30 min sans usage.
        [, $ordinaire] = $sessions->start($user->id);
        $this->clock->advance(31 * 60);
        self::assertSame(1, $sessions->purgeExpired());
        self::assertNull($sessions->resume($ordinaire));
        self::assertNotNull($sessions->resume($jeton));
    }
}
