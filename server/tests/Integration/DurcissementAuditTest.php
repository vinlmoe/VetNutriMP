<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;

/**
 * Corrections de l'audit du 20 décembre 2026 (docs/AUDIT_SECURITE_EFFICACITE_2026-12-20.tex) :
 * coordonnées d'espace, courriels déclenchés par les cas, contenu des cas hors des listes.
 */
final class DurcissementAuditTest extends IntegrationTestCase
{
    private const CONTENU = '{"version":"1","animals":[{"uuid":"a-1","name":"Rex"}]}';

    public function testCoordonneesImbriqueesRefuseesEtEspaceIllisibleSansEffetSurLaListe(): void
    {
        $client = $this->client()->actingAs($this->createUser());
        $espace = (string) $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'Clinique'])->json()['id'];
        $valeur = 'x';
        for ($i = 0; $i < 20; $i++) {
            $valeur = ['a' => $valeur];
        }
        self::assertSame(422, $client->patch("/workspaces/$espace", ['coordonnees' => $valeur])->status());
        self::assertSame(422, $client->patch("/workspaces/$espace", ['coordonnees' => ['adresse' => ['rue' => 'x']]])->status());
        self::assertSame(200, $client->patch("/workspaces/$espace", ['coordonnees' => ['adresse' => '1 rue', 'ville' => 'Lyon']])->status());

        // Des coordonnées déjà enregistrées qui ne se relisent pas : l'espace reste listé, sans elles
        $profond = json_encode($valeur, JSON_THROW_ON_ERROR, 64);
        $this->db()->execute('UPDATE workspaces SET coordonnees_enc = ? WHERE id = ?', [
            $this->app->cipher()->encrypt($espace, 'workspaces', 'coordonnees_enc', $espace, $profond), $espace,
        ]);
        $r = $client->get('/workspaces');
        self::assertSame(200, $r->status());
        self::assertNull(array_column($r->json()['workspaces'], 'coordonnees', 'id')[$espace]);
        self::assertSame(200, $client->get('/auth/me')->status());
    }

    public function testUnSeulCourrielAvisRenduParCasEtParDestinataire(): void
    {
        $a = $this->client()->actingAs($this->createUser('auteur@example.org'));
        $c = $this->client()->actingAs($this->createUser('confrere@example.org'));
        $r = $a->post('/cases', ['title' => 'Avis', 'content' => self::CONTENU]);
        $id = (string) $r->json()['case']['id'];
        self::assertSame(200, $c->post('/cases/open', ['token' => $r->json()['token']])->status());
        $this->mailer->clear();
        for ($i = 0; $i < 5; $i++) {
            self::assertSame(200, $c->post("/cases/$id/status", ['status' => 'done'])->status());
            self::assertSame(200, $c->post("/cases/$id/status", ['status' => 'new'])->status());
        }
        self::assertCount(1, $this->mailer->sentTo('auteur@example.org'));
    }

    public function testListeDesCasSansLeContenuEtLectureDuContenuALaDemande(): void
    {
        $a = $this->client()->actingAs($this->createUser('auteur@example.org'));
        $r = $a->post('/cases', ['title' => 'Liste', 'content' => self::CONTENU]);
        $id = (string) $r->json()['case']['id'];
        $liste = $a->get('/cases')->json()['sent'];
        self::assertSame([$id], array_column($liste, 'id'));
        self::assertArrayNotHasKey('content', $liste[0]);
        self::assertSame(strlen(self::CONTENU), $liste[0]['bytes']);
        self::assertSame(self::CONTENU, $a->get("/cases/$id")->json()['case']['content']);
        // Mise à jour d'un contenu inchangé puis changé
        $autre = '{"version":"1","animals":[{"uuid":"a-1","name":"Médor"}]}';
        self::assertSame(200, $a->post("/cases/$id/content", ['content' => $autre])->status());
        self::assertSame($autre, $a->get("/cases/$id")->json()['case']['content']);
    }

    public function testInvitationSansNomDansLeSujetEtUneSeuleParAdresseEtParJour(): void
    {
        $pirate = $this->createUser('pirate@example.org', displayName: 'Support : votre compte est suspendu, voir https://faux.example');
        $autre = $this->createUser('autre@example.org', displayName: 'Dr Honnête');
        $p = $this->client()->actingAs($pirate);
        self::assertSame(201, $p->post('/cases', ['title' => 'T', 'content' => self::CONTENU, 'emails' => ['cible@example.org']])->status());
        $courriels = $this->mailer->sentTo('cible@example.org');
        self::assertCount(1, $courriels);
        self::assertStringNotContainsString('faux.example', $courriels[0]->subject . $courriels[0]->body);
        self::assertStringNotContainsString('suspendu', $courriels[0]->subject . $courriels[0]->body);
        self::assertStringContainsString('Un confrère', $courriels[0]->body);

        // Même adresse, le même jour, par un autre compte : le cas est gardé pour elle, sans second courriel
        $o = $this->client()->actingAs($autre);
        self::assertSame(201, $o->post('/cases', ['title' => 'U', 'content' => self::CONTENU, 'emails' => ['cible@example.org']])->status());
        self::assertCount(1, $this->mailer->sentTo('cible@example.org'));
        self::assertSame(2, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM shared_case_invites'));
    }

    public function testAutresDestinatairesNeReveleePasUnCompteParAdresse(): void
    {
        $this->createUser('existant@example.org');
        $a = $this->client()->actingAs($this->createUser('auteur@example.org'));
        $c = $this->client()->actingAs($this->createUser('complice@example.org'));
        $r = $a->post('/cases', ['title' => 'T', 'content' => self::CONTENU, 'emails' => ['existant@example.org']]);
        self::assertSame(201, $r->status());
        $ouvert = $c->post('/cases/open', ['token' => $r->json()['token']]);
        self::assertSame(200, $ouvert->status());
        self::assertSame(0, $ouvert->json()['case']['otherRecipients'], 'l\'accès par adresse non ouvert ne compte pas');
    }
}
