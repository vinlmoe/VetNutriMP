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

    public function testEspaceDesCasOublieQuandLeCompteQuitteLEspaceOuNYEcritPlus(): void
    {
        $chef = $this->createUser('chef@example.org');
        $membre = $this->createUser('membre@example.org');
        $c = $this->client()->actingAs($chef);
        $m = $this->client()->actingAs($membre);
        $espace = (string) $c->post('/workspaces', ['type' => 'cabinet', 'name' => 'Clinique'])->json()['id'];
        $this->app->workspaces()->addMember($espace, $membre->id, 'veterinaire');
        self::assertSame($espace, $m->put('/cases/settings', ['importWorkspaceId' => $espace])->json()['importWorkspaceId']);
        self::assertSame(200, $c->patch("/workspaces/$espace/members/{$membre->id}", ['role' => 'lecture'])->status());
        self::assertNull($m->get('/cases/settings')->json()['importWorkspaceId']);

        self::assertSame(200, $c->patch("/workspaces/$espace/members/{$membre->id}", ['role' => 'veterinaire'])->status());
        $m->put('/cases/settings', ['importWorkspaceId' => $espace]);
        self::assertSame(204, $m->delete("/workspaces/$espace/members/{$membre->id}")->status());
        self::assertNull($m->get('/cases/settings')->json()['importWorkspaceId']);
    }

    public function testPlaceTotaleDesCasParCompte(): void
    {
        $auteur = $this->createUser('auteur@example.org');
        $a = $this->client()->actingAs($auteur);
        $r = $a->post('/cases', ['title' => 'Un', 'content' => self::CONTENU]);
        $id = (string) $r->json()['case']['id'];
        // Le compte occupe déjà presque toute sa place (taille notée, sans écrire 64 Mo)
        $this->db()->execute('UPDATE shared_cases SET content_bytes = ? WHERE id = ?', [\VetNutri\Cases\SharedCases::MAX_OCTETS_PAR_COMPTE - 10, $id]);
        $refus = $a->post('/cases', ['title' => 'Deux', 'content' => self::CONTENU]);
        self::assertSame(409, $refus->status());
        self::assertSame('shared_cases_storage_full', $refus->json()['error']);
        // Remplacer le contenu du cas lui-même ne le compte pas deux fois
        $autre = '{"version":"1","animals":[{"uuid":"a-1","name":"Médor"}]}';
        self::assertSame(200, $a->post("/cases/$id/content", ['content' => $autre])->status());
    }

    public function testExportDuCompteAvecCasCommentairesBoitesEtDemandes(): void
    {
        $auteur = $this->createUser('auteur@example.org');
        $a = $this->client()->actingAs($auteur);
        $id = (string) $a->post('/cases', ['title' => 'Mon cas', 'message' => 'Merci', 'content' => self::CONTENU])->json()['case']['id'];
        self::assertSame(201, $a->post("/cases/$id/comments", ['body' => 'Ma remarque'])->status());
        self::assertSame(201, $a->post('/case-dropboxes', ['title' => 'Ma boîte'])->status());
        self::assertSame(201, $a->post('/workspace-requests', ['type' => 'cabinet', 'name' => 'Ma clinique'])->status());
        $export = $a->get('/account/export')->json();
        self::assertSame(['Mon cas'], array_column($export['sharedCases'], 'title'));
        self::assertSame('Merci', $export['sharedCases'][0]['message']);
        self::assertArrayNotHasKey('content', $export['sharedCases'][0]);
        self::assertSame(['Ma remarque'], array_column($export['caseComments'], 'body'));
        self::assertSame(['Ma boîte'], array_column($export['caseDropboxes'], 'title'));
        self::assertSame(['Ma clinique'], array_column($export['workspaceRequests'], 'name'));
        self::assertSame(1, $a->get('/account/deletion')->json()['sharedCasesDeleted']);
    }

    public function testDemandesDOrganisationLimiteesParJour(): void
    {
        $a = $this->client()->actingAs($this->createUser('auteur@example.org'));
        for ($i = 0; $i < 10; $i++) {
            $r = $a->post('/workspace-requests', ['type' => 'cabinet', 'name' => "Clinique $i"]);
            self::assertSame(201, $r->status());
            $a->delete('/workspace-requests/' . $r->json()['id']);
        }
        self::assertSame(429, $a->post('/workspace-requests', ['type' => 'cabinet', 'name' => 'Encore'])->status());
    }

    public function testColonneDUnNutrimentRevalideeParSonEtag(): void
    {
        $a = $this->client()->actingAs($this->createUser('auteur@example.org'));
        $r = $a->get('/catalog/nutrient-values?label=Prot%C3%A9ines');
        self::assertSame(200, $r->status());
        $etag = (string) $r->header('ETag');
        self::assertNotSame('', $etag);
        self::assertSame(304, $a->get('/catalog/nutrient-values?label=Prot%C3%A9ines', ['If-None-Match' => $etag])->status());
        self::assertSame(200, $a->get('/catalog/nutrient-values?label=Calcium', ['If-None-Match' => $etag])->status());
    }

    public function testDerniereActiviteDUneSessionNoteeAuPlusUneFoisParMinute(): void
    {
        $a = $this->client()->actingAs($this->createUser('auteur@example.org'));
        self::assertSame(200, $a->get('/auth/me')->status());
        $this->db()->execute('UPDATE sessions SET last_seen_at = last_seen_at - INTERVAL 30 SECOND');
        $avant = $this->db()->fetchValue('SELECT last_seen_at FROM sessions');
        self::assertSame(200, $a->get('/auth/me')->status());
        self::assertSame($avant, $this->db()->fetchValue('SELECT last_seen_at FROM sessions'));
        $this->db()->execute('UPDATE sessions SET last_seen_at = last_seen_at - INTERVAL 90 SECOND');
        $avant = $this->db()->fetchValue('SELECT last_seen_at FROM sessions');
        self::assertSame(200, $a->get('/auth/me')->status());
        self::assertNotSame($avant, $this->db()->fetchValue('SELECT last_seen_at FROM sessions'));
    }

    public function testSynchronisationAVideSansLectureDesTables(): void
    {
        $a = $this->client()->actingAs($this->createUser('auteur@example.org'));
        $espace = (string) $a->get('/workspaces')->json()['workspaces'][0]['id'];
        $r = $a->get("/workspaces/$espace/sync?since=0");
        self::assertSame(200, $r->status());
        $revision = (int) $r->json()['revision'];
        $vide = $a->get("/workspaces/$espace/sync?since=$revision")->json();
        self::assertSame([], $vide['changes']);
        self::assertSame($revision, $vide['revision']);
    }
}
