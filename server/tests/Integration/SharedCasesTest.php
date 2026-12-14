<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;

/**
 * Cas envoyés pour avis ou correction : envoi d'une copie figée, ouverture par lien avec un
 * compte, commentaires accrochés, retrait du lien, cloisonnement entre comptes.
 */
final class SharedCasesTest extends IntegrationTestCase
{
    private const CONTENU = '{"version":"1","animals":[{"uuid":"a-1","name":"Rex"}]}';

    public function testEnvoiOuvertureEtCommentaires(): void
    {
        $auteur = $this->createUser('auteur@example.org');
        $confrere = $this->createUser('confrere@example.org', displayName: 'Dr Confrère');
        $tiers = $this->createUser('tiers@example.org');
        $a = $this->client()->actingAs($auteur);
        $c = $this->client()->actingAs($confrere);
        $t = $this->client()->actingAs($tiers);

        $r = $a->post('/cases', ['title' => ' Chien insuffisant rénal ', 'content' => self::CONTENU, 'message' => 'Votre avis ?']);
        self::assertSame(201, $r->status());
        $cas = $r->json()['case'];
        $jeton = (string) $r->json()['token'];
        $id = (string) $cas['id'];
        self::assertSame('Chien insuffisant rénal', $cas['title']);
        self::assertTrue($cas['mine']);
        self::assertTrue($cas['anonymized']);
        self::assertSame(0, $cas['readers']);

        // Contenu et titre chiffrés, jeton jamais gardé en clair.
        $ligne = $this->db()->fetchOne('SELECT title_enc, content_enc, token_hash FROM shared_cases WHERE id = ?', [$id]);
        self::assertNotNull($ligne);
        self::assertStringNotContainsString('Rex', (string) $ligne['content_enc']);
        self::assertStringNotContainsString('rénal', (string) $ligne['title_enc']);
        self::assertNotSame($jeton, $ligne['token_hash']);

        // Sans le lien : introuvable, même en connaissant l'identifiant.
        self::assertSame(404, $c->get('/cases/' . $id)->status());
        self::assertSame(404, $c->post('/cases/' . $id . '/comments', ['body' => 'intrus'])->status());
        self::assertSame(404, $c->post('/cases/open', ['token' => 'mauvais'])->status());

        // Ouverture par le lien complet collé.
        $r = $c->post('/cases/open', ['token' => 'https://vetnutri.fr/#cas=' . $jeton]);
        self::assertSame(200, $r->status());
        self::assertFalse($r->json()['case']['mine']);
        self::assertSame(self::CONTENU, $c->get('/cases/' . $id)->json()['case']['content']);
        self::assertSame([$id], array_column($c->get('/cases')->json()['received'], 'id'));
        self::assertSame([$id], array_column($a->get('/cases')->json()['sent'], 'id'));
        self::assertSame(1, $a->get('/cases')->json()['sent'][0]['readers']);

        // Commentaire sur une ligne de ration, réponse de l'auteur, traité.
        $r = $c->post('/cases/' . $id . '/comments', ['anchorType' => 'ration_line', 'anchorId' => 'l-1', 'kind' => 'error', 'body' => 'Quantité trop élevée']);
        self::assertSame(201, $r->status());
        $commentaire = $r->json();
        self::assertSame('Dr Confrère', $commentaire['author']['displayName']);
        self::assertTrue($commentaire['mine']);
        $r = $a->post('/cases/' . $id . '/comments', ['body' => 'Corrigé', 'parentId' => $commentaire['id']]);
        self::assertSame(201, $r->status());
        self::assertSame('ration_line', $r->json()['anchorType'], 'une réponse garde l\'accroche du commentaire d\'origine');
        self::assertSame('l-1', $r->json()['anchorId']);
        self::assertSame(422, $c->post('/cases/' . $id . '/comments', ['anchorType' => 'ration', 'body' => 'sans élément'])->status());

        $r = $a->post('/cases/' . $id . '/comments/' . $commentaire['id'] . '/resolve', ['resolved' => true]);
        self::assertSame(200, $r->status());
        self::assertTrue($r->json()['resolved']);
        self::assertCount(2, $a->get('/cases/' . $id . '/comments')->json()['comments']);
        self::assertSame(0, $a->get('/cases/' . $id)->json()['case']['openComments']);

        // On ne supprime que ses propres commentaires.
        self::assertSame(404, $a->delete('/cases/' . $id . '/comments/' . $commentaire['id'])->status());

        // Un tiers ne voit rien.
        self::assertSame(404, $t->get('/cases/' . $id . '/comments')->status());
        self::assertSame([], $t->get('/cases')->json()['received']);

        // Lien retiré : le confrère ne lit plus, l'auteur garde le cas.
        self::assertSame(204, $a->post('/cases/' . $id . '/revoke', [])->status());
        self::assertSame(404, $c->get('/cases/' . $id)->status());
        self::assertSame([], $c->get('/cases')->json()['received']);
        self::assertSame(404, $t->post('/cases/open', ['token' => $jeton])->status());
        self::assertTrue($a->get('/cases/' . $id)->json()['case']['revoked']);

        // Seul l'auteur supprime ; les commentaires partent avec le cas.
        self::assertSame(404, $t->delete('/cases/' . $id)->status());
        self::assertSame(204, $a->delete('/cases/' . $id)->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM shared_case_comments'));
    }

    public function testContenuInvalideEtCompteNonValide(): void
    {
        $auteur = $this->createUser('auteur2@example.org');
        $a = $this->client()->actingAs($auteur);
        self::assertSame(422, $a->post('/cases', ['title' => 'Cas', 'content' => 'pas du json'])->status());
        self::assertSame(422, $a->post('/cases', ['title' => '', 'content' => self::CONTENU])->status());
        self::assertSame(422, $a->post('/cases', ['title' => 'Cas', 'content' => self::CONTENU, 'expiresInDays' => 0])->status());
        $r = $a->post('/cases', ['title' => 'Cas', 'content' => self::CONTENU, 'anonymized' => false, 'expiresInDays' => 7]);
        self::assertSame(201, $r->status());
        self::assertFalse($r->json()['case']['anonymized']);
        self::assertNotNull($r->json()['case']['expiresAt']);
    }
}
