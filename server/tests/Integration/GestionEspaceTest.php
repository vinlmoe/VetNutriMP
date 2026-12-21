<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;

/** Administration d'une clinique ou d'une école par son responsable : vue d'ensemble, journal, invitation par courriel. */
final class GestionEspaceTest extends IntegrationTestCase
{
    public function testVueDEnsembleEtJournalPourLesResponsablesSeulement(): void
    {
        $chef = $this->createUser('chef@example.org', displayName: 'Dr Chef');
        $veto = $this->createUser('veto@example.org', displayName: 'Dr Véto');
        $espace = (string) $this->app->workspaces()->create($chef->id, 'cabinet', 'Clinique')['id'];
        $c = $this->client()->actingAs($chef);
        $expire = $this->clock->now()->modify('+10 days')->format(DATE_ATOM);
        $cle = $c->post("/workspaces/$espace/invitations", ['role' => 'veterinaire', 'expiresAt' => $expire, 'maxUses' => 2])->json();
        $v = $this->client()->actingAs($veto);
        self::assertLessThan(300, $v->post('/invitations/redeem', ['key' => $cle['key']])->status());

        $r = $c->get("/workspaces/$espace/overview");
        self::assertSame(200, $r->status(), $r->body());
        $vue = $r->json()['overview'];
        self::assertSame(['responsable' => 1, 'veterinaire' => 1, 'assistant' => 0, 'lecture' => 0], $vue['membersByRole']);
        self::assertSame(1, $vue['activeManagers']);
        self::assertSame(1, $vue['activeKeys']);
        self::assertSame(0, $vue['consultations']);

        self::assertSame(200, $c->patch("/workspaces/$espace", ['name' => 'Clinique du Lac'])->status());
        self::assertSame(200, $c->patch("/workspaces/$espace/members/{$veto->id}", ['role' => 'lecture'])->status());
        $entrees = $c->get("/workspaces/$espace/log")->json()['entries'];
        self::assertSame(['member_role', 'workspace_update', 'member_join', 'key_create'], array_slice(array_column($entrees, 'action'), 0, 4));
        self::assertSame('Dr Chef', $entrees[0]['actorName']);
        self::assertSame('Dr Véto', $entrees[0]['targetName']);
        self::assertSame('lecture', $entrees[0]['details']['to']);
        self::assertFalse($entrees[0]['bySite']);
        self::assertStringNotContainsString('Lac', (string) json_encode($entrees), 'le nom n\'est pas recopié au journal');
        $page = $c->get("/workspaces/$espace/log?before={$entrees[0]['id']}")->json()['entries'];
        self::assertSame($entrees[1]['id'], $page[0]['id']);

        // Droit d'accès : l'export d'un compte rend ses lignes du journal, sans nommer l'autre personne.
        $export = $this->app->accounts()->export($veto)['workspaceLog'];
        self::assertSame(['member_join', 'member_role'], array_column($export, 'action'));
        self::assertSame([false, true], [$export[1]['isAuthor'], $export[1]['isTarget']]);
        self::assertStringNotContainsString($chef->id, (string) json_encode($export));

        foreach (['overview', 'log'] as $route) {
            self::assertSame(403, $v->get("/workspaces/$espace/$route")->status(), $route);
            $tiers = $this->client()->actingAs($this->app->users()->findByEmail("tiers-$route@example.org") ?? $this->createUser("tiers-$route@example.org"));
            self::assertContains($tiers->get("/workspaces/$espace/$route")->status(), [403, 404], $route);
        }
    }

    public function testInvitationParCourriel(): void
    {
        $chef = $this->createUser('chef@example.org');
        $espace = (string) $this->app->workspaces()->create($chef->id, 'cabinet', 'Clinique')['id'];
        $c = $this->client()->actingAs($chef);
        $corps = ['role' => 'assistant', 'expiresAt' => $this->clock->now()->modify('+10 days')->format(DATE_ATOM), 'maxUses' => 50];
        self::assertSame(422, $c->post("/workspaces/$espace/invitations", $corps + ['email' => 'pas une adresse'])->status());
        $r = $c->post("/workspaces/$espace/invitations", $corps + ['email' => 'Nouvelle@example.org']);
        self::assertSame(201, $r->status(), $r->body());
        self::assertSame(1, $r->json()['maxUses'], 'personnelle');
        self::assertTrue($r->json()['emailed']);
        $courriels = $this->mailer->sentTo('Nouvelle@example.org');
        self::assertCount(1, $courriels);
        self::assertStringContainsString($r->json()['key'], $courriels[0]->body);
        self::assertStringNotContainsStringIgnoringCase('nouvelle@', (string) json_encode($this->db()->fetchAll('SELECT * FROM workspace_log')), 'adresse non conservée');
        $c->post("/workspaces/$espace/invitations", $corps + ['email' => 'nouvelle@example.org']);
        $c->post("/workspaces/$espace/invitations", $corps + ['email' => 'nouvelle@example.org']);
        self::assertSame(429, $c->post("/workspaces/$espace/invitations", $corps + ['email' => 'nouvelle@example.org'])->status());
        self::assertSame(201, $c->post("/workspaces/$espace/invitations", $corps)->status(), 'une clé sans courriel reste possible');
    }
}
