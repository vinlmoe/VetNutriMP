<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\RateLimiter;
use VetNutri\Http\ApiException;
use VetNutri\Tests\Support\IntegrationTestCase;

final class RateLimiterTest extends IntegrationTestCase
{
    public function testCinqEchecsParCoupleAdresseIpEnQuinzeMinutes(): void
    {
        $limiteur = $this->app->rateLimiter();
        for ($i = 0; $i < 4; $i++) {
            $limiteur->recordLoginFailure('Veto@Example.org', '198.51.100.1');
        }
        $limiteur->assertLoginAllowed('veto@example.org', '198.51.100.1');
        $limiteur->recordLoginFailure('veto@example.org ', '198.51.100.1');
        try {
            $limiteur->assertLoginAllowed('VETO@example.org', '198.51.100.1');
            self::fail('429 attendu');
        } catch (ApiException $e) {
            self::assertSame(429, $e->status());
            self::assertSame('too_many_requests', $e->errorCode());
            self::assertArrayHasKey('Retry-After', $e->headers());
        }
        // Même adresse depuis une autre IP : pas de blocage (pas de déni de service).
        $limiteur->assertLoginAllowed('veto@example.org', '198.51.100.99');
        self::assertFalse($limiteur->isAccountUnderAttack('veto@example.org'));

        $this->clock->advance(15 * 60 + 1);
        $limiteur->assertLoginAllowed('veto@example.org', '198.51.100.1');
    }

    public function testPlafondGlobalParCompte(): void
    {
        $limiteur = $this->app->rateLimiter();
        for ($i = 0; $i < 49; $i++) {
            $limiteur->recordLoginFailure('veto@example.org', '198.51.100.' . $i);
        }
        self::assertFalse($limiteur->isAccountUnderAttack('veto@example.org'));
        $limiteur->recordLoginFailure('veto@example.org', '198.51.100.200');
        self::assertTrue($limiteur->isAccountUnderAttack('VETO@example.org'));
        self::assertFalse($limiteur->isAccountUnderAttack('autre@example.org'));
        self::assertTrue($limiteur->hasRecentFailures('198.51.100.3'));
        self::assertFalse($limiteur->hasRecentFailures('198.51.100.250'));
        $limiteur->resetAccount('veto@example.org');
        self::assertFalse($limiteur->isAccountUnderAttack('veto@example.org'));
    }

    public function testTrenteEchecsParIp(): void
    {
        $limiteur = $this->app->rateLimiter();
        for ($i = 0; $i < 29; $i++) {
            $limiteur->recordLoginFailure("compte$i@example.org", '198.51.100.7');
        }
        // Une adresse partagée (école, cabinet) : quelques échecs ne la ferment pas.
        $limiteur->assertLoginAllowed('nouveau@example.org', '198.51.100.7');
        $limiteur->recordLoginFailure('compte29@example.org', '198.51.100.7');
        $this->expectException(ApiException::class);
        $limiteur->assertLoginAllowed('nouveau@example.org', '198.51.100.7');
    }

    public function testIpv6CompteeParReseau64(): void
    {
        self::assertSame('2001:db8:1:2::/64', RateLimiter::reseau('2001:db8:1:2:aaaa:bbbb:cccc:dddd'));
        self::assertSame('192.0.2.7', RateLimiter::reseau('192.0.2.7'));
        self::assertSame('192.0.2.7', RateLimiter::reseau('::ffff:192.0.2.7'));
        self::assertSame('veto@example.org', RateLimiter::reseau('veto@example.org'));

        // Une machine qui change d'adresse dans son /64 reste comptée comme une seule.
        $limiteur = $this->app->rateLimiter();
        for ($i = 0; $i < 5; $i++) {
            $limiteur->recordLoginFailure('veto@example.org', '2001:db8:1:2::' . dechex($i + 1));
        }
        self::assertSame(5, $limiteur->count('login_ip', '2001:db8:1:2:ffff::1'));
        self::assertSame(0, $limiteur->count('login_ip', '2001:db8:1:3::1'), 'autre réseau');
        $this->expectException(ApiException::class);
        $limiteur->assertLoginAllowed('veto@example.org', '2001:db8:1:2:1234::9');
    }

    public function testSuccesRemetLeCompteAZeroEtSujetsHaches(): void
    {
        $limiteur = $this->app->rateLimiter();
        for ($i = 0; $i < 4; $i++) {
            $limiteur->recordLoginFailure('veto@example.org', '198.51.100.1');
        }
        $limiteur->recordLoginSuccess('veto@example.org', '198.51.100.1', 'id-du-compte');
        $limiteur->recordLoginFailure('veto@example.org', '198.51.100.1');
        // Le couple (adresse, IP) repart de zéro ; le compteur de l'IP, lui, continue.
        self::assertSame(1, $limiteur->count('login_account_ip', "veto@example.org\n198.51.100.1"));
        self::assertSame(5, $limiteur->count('login_ip', '198.51.100.1'));

        $sujets = array_column($this->db()->fetchAll('SELECT subject_hash FROM login_attempts'), 'subject_hash');
        foreach ($sujets as $sujet) {
            self::assertMatchesRegularExpression('/^[0-9a-f]{64}$/', $sujet, 'ni adresse ni IP en clair');
        }
    }

    public function testPurge(): void
    {
        $limiteur = $this->app->rateLimiter();
        $limiteur->hit('test', 'x');
        $this->clock->advance(2 * 86400);
        $limiteur->hit('test', 'x');
        self::assertSame(1, $limiteur->purge());
        self::assertSame(1, $limiteur->count('test', 'x'));
    }
}
