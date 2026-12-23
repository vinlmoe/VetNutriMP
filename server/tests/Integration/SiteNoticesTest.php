<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;

/** Annonces du site : publiques pendant leur période, écrites par un administrateur. */
final class SiteNoticesTest extends IntegrationTestCase
{
    public function testAnnoncePubliquePendantSaPeriode(): void
    {
        [$admin] = $this->createAdmin();
        $http = $this->client()->actingAs($admin, true);
        $dans = fn (string $d): string => $this->clock->now()->modify($d)->format(DATE_ATOM);
        $public = fn (): array => array_column($this->client()->get('/notices')->json()['notices'], 'fr');
        self::assertSame([], $public());

        $r = $http->post('/admin/notices', ['kind' => 'info', 'fr' => "  Nouvelle\nversion ", 'en' => '', 'endsAt' => $dans('+2 hours')]);
        self::assertSame([201, 'Nouvelle version', null], [$r->status(), $r->json()['fr'], $r->json()['en']], $r->body());
        $id = $http->post('/admin/notices', [
            'kind' => 'maintenance', 'fr' => 'Maintenance', 'en' => 'Maintenance tonight', 'startsAt' => $dans('+1 hour'), 'endsAt' => $dans('+3 hours'),
        ])->json()['id'];
        self::assertSame(['Nouvelle version'], $public(), 'pas avant son début');
        $this->clock->advance(3660);
        self::assertSame(['Maintenance', 'Nouvelle version'], $public(), 'la maintenance d\'abord');
        $this->clock->advance(3600);
        self::assertSame(['Maintenance'], $public());
        $http = $this->client()->actingAs($admin, true); // la session a expiré avec l'horloge
        self::assertCount(2, $http->get('/admin/notices')->json()['notices']);
        self::assertSame(204, $http->delete("/admin/notices/$id")->status());
        self::assertSame([], $public());
        self::assertSame(404, $http->delete("/admin/notices/$id")->status());
        self::assertSame('notice_delete', $http->get('/admin/log')->json()['entries'][0]['action']);
    }

    public function testSaisiesRefusees(): void
    {
        [$admin] = $this->createAdmin();
        $http = $this->client()->actingAs($admin, true);
        $fin = $this->clock->now()->modify('+1 day')->format(DATE_ATOM);
        foreach ([
            ['kind' => 'autre', 'fr' => 'x', 'endsAt' => $fin],
            ['kind' => 'info', 'fr' => ' ', 'endsAt' => $fin],
            ['kind' => 'info', 'fr' => str_repeat('é', 501), 'endsAt' => $fin],
            ['kind' => 'info', 'fr' => 'x', 'endsAt' => $this->clock->now()->modify('-1 day')->format(DATE_ATOM)],
            ['kind' => 'info', 'fr' => 'x', 'endsAt' => $this->clock->now()->modify('+200 days')->format(DATE_ATOM)],
        ] as $corps) {
            self::assertSame(422, $http->post('/admin/notices', $corps)->status(), (string) json_encode($corps));
        }
        for ($i = 0; $i < 5; $i++) {
            self::assertSame(201, $http->post('/admin/notices', ['kind' => 'info', 'fr' => "n$i", 'endsAt' => $fin])->status());
        }
        self::assertSame(409, $http->post('/admin/notices', ['kind' => 'info', 'fr' => 'n5', 'endsAt' => $fin])->status());
        $membre = $this->client()->actingAs($this->createUser('membre@example.org'));
        self::assertSame(403, $membre->post('/admin/notices', ['kind' => 'info', 'fr' => 'x', 'endsAt' => $fin])->status());
    }
}
