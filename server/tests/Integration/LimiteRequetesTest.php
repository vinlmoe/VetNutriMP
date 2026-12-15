<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;

/**
 * Plafond du nombre de requêtes (RequestThrottle) : par compte avec une
 * session, par adresse réseau sans session ; 429 rate_limited et Retry-After.
 */
final class LimiteRequetesTest extends IntegrationTestCase
{
    public function testPlafondParCompteTousAppareilsConfondus(): void
    {
        $app = $this->createApp(['http' => ['rate_window' => 60, 'rate_account_max' => 5, 'rate_ip_max' => 3]]);
        $user = $this->createUser('a@example.org');
        $autre = $this->createUser('b@example.org');
        $appareil1 = $this->client($app)->actingAs($user);
        $appareil2 = $this->client($app)->actingAs($user);
        $appareil2->ip = '198.51.100.77';

        for ($i = 0; $i < 3; $i++) {
            self::assertSame(200, $appareil1->get('/auth/me')->status());
        }
        self::assertSame(200, $appareil2->get('/auth/me')->status());
        self::assertSame(200, $appareil2->get('/auth/me')->status());
        $r = $appareil1->get('/auth/me');
        self::assertSame(429, $r->status());
        self::assertSame('rate_limited', $r->error());
        $attente = (int) $r->header('Retry-After');
        self::assertGreaterThanOrEqual(1, $attente);
        self::assertLessThanOrEqual(60, $attente);
        self::assertSame(429, $appareil2->get('/auth/me')->status(), 'même compte, autre appareil');

        // Un autre compte de la même adresse réseau n'est pas gêné.
        self::assertSame(200, $this->client($app)->actingAs($autre)->get('/auth/me')->status());

        // Fenêtre suivante : le compte reprend.
        $this->clock->advance($attente);
        self::assertSame(200, $appareil1->get('/auth/me')->status());
    }

    public function testPlafondParReseauSansSession(): void
    {
        $app = $this->createApp(['http' => ['rate_window' => 60, 'rate_account_max' => 5, 'rate_ip_max' => 3]]);
        $client = $this->client($app);
        for ($i = 0; $i < 3; $i++) {
            self::assertSame(401, $client->get('/auth/me')->status());
        }
        $r = $client->post('/auth/login', ['email' => 'x@example.org', 'password' => 'faux']);
        self::assertSame(429, $r->status());
        self::assertSame('rate_limited', $r->error());

        // Même réseau IPv6 /64 : compté ensemble ; autre réseau : libre.
        $v6a = $this->client($app);
        $v6a->ip = '2001:db8:1:2::1';
        $v6b = $this->client($app);
        $v6b->ip = '2001:db8:1:2:ffff::9';
        for ($i = 0; $i < 3; $i++) {
            self::assertSame(401, $v6a->get('/auth/me')->status());
        }
        self::assertSame(429, $v6b->get('/auth/me')->status());
        $v6c = $this->client($app);
        $v6c->ip = '2001:db8:1:3::1';
        self::assertSame(401, $v6c->get('/auth/me')->status());
    }

    public function testSansPlafondEtPurge(): void
    {
        // Configuration des tests : 0 = pas de plafond, rien n'est compté.
        $client = $this->client();
        for ($i = 0; $i < 10; $i++) {
            self::assertSame(401, $client->get('/auth/me')->status());
        }
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM request_counters'));

        $app = $this->createApp(['http' => ['rate_ip_max' => 100]]);
        $this->client($app)->get('/auth/me');
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT hits FROM request_counters'));
        $this->clock->advance(2 * 3600);
        self::assertSame(1, $app->purger()->run()['requestCounters']);
    }
}
