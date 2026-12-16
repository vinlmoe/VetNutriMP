<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;

/**
 * Cas envoyés pour avis ou correction : envoi d'une copie figée, ouverture par lien avec un
 * compte, commentaires accrochés, retrait du lien, cloisonnement entre comptes ; cas vivant
 * (contenu renvoyé par l'auteur) ; boîte de dépôt (lien permanent d'un enseignant).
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
        // Le cas clos reste dans sa liste, marqué fermé (il ne disparaît pas sans explication)
        $clos = $c->get('/cases')->json()['received'];
        self::assertSame([$id], array_column($clos, 'id'));
        self::assertFalse($clos[0]['open']);
        self::assertTrue($clos[0]['revoked']);
        self::assertArrayNotHasKey('content', $clos[0]);
        self::assertSame(404, $t->post('/cases/open', ['token' => $jeton])->status());
        self::assertTrue($a->get('/cases/' . $id)->json()['case']['revoked']);

        // Seul l'auteur supprime ; les commentaires partent avec le cas.
        self::assertSame(404, $t->delete('/cases/' . $id)->status());
        self::assertSame(204, $a->delete('/cases/' . $id)->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM shared_case_comments'));
    }

    public function testCasVivantSeMetAJourParSonAuteurSeulement(): void
    {
        $auteur = $this->createUser('vivant@example.org');
        $confrere = $this->createUser('lecteur@example.org');
        $a = $this->client()->actingAs($auteur);
        $c = $this->client()->actingAs($confrere);
        $suite = '{"version":"1","animals":[{"uuid":"a-1","name":"Rex","consultations":[{"uuid":"c-2"}]}]}';

        $r = $a->post('/cases', ['title' => 'Suivi', 'content' => self::CONTENU, 'live' => true, 'animalId' => 'a-1']);
        self::assertSame(201, $r->status());
        $id = (string) $r->json()['case']['id'];
        self::assertTrue($r->json()['case']['live']);
        self::assertSame('a-1', $r->json()['case']['animalId']);
        self::assertNull($r->json()['case']['expiresAt'], 'sans durée demandée, le lien ne périme pas');
        self::assertNull($r->json()['case']['updatedAt']);
        self::assertSame(200, $c->post('/cases/open', ['token' => $r->json()['token']])->status());
        // L'animal d'origine n'est donné qu'à l'auteur.
        self::assertNull($c->get('/cases/' . $id)->json()['case']['animalId']);

        // Un commentaire reste accroché quand la fiche change.
        self::assertSame(201, $c->post('/cases/' . $id . '/comments', ['anchorType' => 'consultation', 'anchorId' => 'c-1', 'body' => 'À revoir'])->status());

        // Renvoi identique : rien ne change ; fiche modifiée : le lecteur lit la nouvelle.
        $r = $a->post('/cases/' . $id . '/content', ['content' => self::CONTENU]);
        self::assertSame(200, $r->status());
        self::assertNull($r->json()['case']['updatedAt']);
        $r = $a->post('/cases/' . $id . '/content', ['content' => $suite]);
        self::assertSame(200, $r->status());
        self::assertNotNull($r->json()['case']['updatedAt']);
        self::assertSame($suite, $c->get('/cases/' . $id)->json()['case']['content']);
        self::assertCount(1, $c->get('/cases/' . $id . '/comments')->json()['comments']);
        $ligne = $this->db()->fetchOne('SELECT content_enc, content_bytes FROM shared_cases WHERE id = ?', [$id]);
        self::assertNotNull($ligne);
        self::assertStringNotContainsString('Rex', (string) $ligne['content_enc']);
        self::assertSame(strlen($suite), (int) $ligne['content_bytes']);

        // Seul l'auteur renvoie ; contenu invalide refusé.
        self::assertSame(404, $c->post('/cases/' . $id . '/content', ['content' => self::CONTENU])->status());
        self::assertSame(422, $a->post('/cases/' . $id . '/content', ['content' => 'pas du json'])->status());
        self::assertSame($suite, $a->get('/cases/' . $id)->json()['case']['content']);

        // Un cas figé se met à jour à la demande de son auteur, dans le même fil ; un cas clos, non.
        $fige = (string) $a->post('/cases', ['title' => 'Figé', 'content' => self::CONTENU])->json()['case']['id'];
        self::assertFalse($a->get('/cases/' . $fige)->json()['case']['live']);
        self::assertSame(200, $a->post('/cases/' . $fige . '/content', ['content' => $suite])->status());
        self::assertSame($suite, $a->get('/cases/' . $fige)->json()['case']['content']);
        self::assertFalse($a->get('/cases/' . $fige)->json()['case']['live'], 'il reste figé');
        self::assertSame(204, $a->post('/cases/' . $fige . '/revoke')->status());
        self::assertSame(409, $a->post('/cases/' . $fige . '/content', ['content' => self::CONTENU])->status());
    }

    public function testCoAuteursEtEspaceDesCasRecus(): void
    {
        $durand = $this->createUser('durand@example.org', displayName: 'Dr Durand');
        $petit = $this->createUser('petit@example.org', displayName: 'Dr Petit');
        $etranger = $this->createUser('etranger@example.org', displayName: 'Dr Étranger');
        $clinique = $this->app->workspaces()->create($durand->id, 'cabinet', 'Clinique des Tilleuls')['id'];
        $this->app->workspaces()->addMember($clinique, $petit->id, 'veterinaire');
        $d = $this->client()->actingAs($durand);
        $p = $this->client()->actingAs($petit);
        $x = $this->client()->actingAs($etranger);

        // Co-auteurs : le collègue garde l'accès (et retrouve la fiche d'origine) ; un inconnu est ignoré
        $r = $d->post('/cases', [
            'title' => 'Rex', 'content' => self::CONTENU, 'animalId' => 'a-1',
            'coAuthors' => [$petit->id, $etranger->id, $durand->id, 'pas-un-uuid'],
        ]);
        self::assertSame(201, $r->status());
        $id = (string) $r->json()['case']['id'];
        $recu = $p->get('/cases')->json()['received'];
        self::assertSame([$id], array_column($recu, 'id'));
        self::assertTrue($recu[0]['coauthor']);
        self::assertSame('a-1', $recu[0]['animalId']);
        self::assertSame([], $x->get('/cases')->json()['received']);
        self::assertSame(404, $x->get('/cases/' . $id)->status());
        self::assertSame(self::CONTENU, $p->get('/cases/' . $id)->json()['case']['content']);
        self::assertSame(201, $p->post('/cases/' . $id . '/comments', ['body' => 'J\'ai vu le chien le 2/11.'])->status());
        $suivi = $d->get('/cases/' . $id)->json()['case']['recipients'];
        self::assertTrue($suivi[0]['coauthor']);
        // Un co-auteur apparu après l'envoi s'ajoute à la mise à jour
        $roux = $this->createUser('roux@example.org', displayName: 'Dr Roux');
        $this->app->workspaces()->addMember($clinique, $roux->id, 'assistant');
        $d->post('/cases/' . $id . '/content', ['content' => str_replace('Rex', 'Rex 2', self::CONTENU), 'coAuthors' => [$roux->id]]);
        self::assertTrue($this->client()->actingAs($roux)->get('/cases')->json()['received'][0]['coauthor']);

        // Espace des cas reçus : un espace du compte avec droit d'écriture, ou aucun
        self::assertNull($p->get('/cases/settings')->json()['importWorkspaceId']);
        self::assertSame($clinique, $p->put('/cases/settings', ['importWorkspaceId' => $clinique])->json()['importWorkspaceId']);
        self::assertSame($clinique, $p->get('/cases/settings')->json()['importWorkspaceId']);
        self::assertSame(422, $x->put('/cases/settings', ['importWorkspaceId' => $clinique])->status());
        self::assertNull($p->put('/cases/settings', ['importWorkspaceId' => null])->json()['importWorkspaceId']);
    }

    public function testBoiteDeDepotRecoitLesCasSansEchangeDeLien(): void
    {
        $enseignant = $this->createUser('enseignant@example.org', displayName: 'Pr Martin');
        $etudiant = $this->createUser('etudiant@example.org');
        $autre = $this->createUser('autre-etudiant@example.org');
        $e = $this->client()->actingAs($enseignant);
        $s = $this->client()->actingAs($etudiant);
        $o = $this->client()->actingAs($autre);

        self::assertSame(422, $e->post('/case-dropboxes', ['title' => ' '])->status());
        $r = $e->post('/case-dropboxes', ['title' => 'TD nutrition A3']);
        self::assertSame(201, $r->status());
        $boite = $r->json()['dropbox'];
        $jeton = (string) $boite['token'];
        self::assertSame('TD nutrition A3', $boite['title']);
        self::assertSame(0, $boite['cases']);

        // Lien gardé chiffré, relisible par son propriétaire seulement.
        $ligne = $this->db()->fetchOne('SELECT token_enc, title_enc FROM shared_case_dropboxes WHERE id = ?', [(string) $boite['id']]);
        self::assertNotNull($ligne);
        self::assertStringNotContainsString($jeton, (string) $ligne['token_enc']);
        self::assertStringNotContainsString('nutrition', (string) $ligne['title_enc']);
        self::assertSame($jeton, $e->get('/case-dropboxes')->json()['dropboxes'][0]['token']);
        self::assertSame([], $s->get('/case-dropboxes')->json()['dropboxes']);

        // Avant de déposer : nom de la boîte et de l'enseignant ; un lien faux ne dit rien.
        $r = $s->post('/case-dropboxes/check', ['token' => 'https://vetnutri.fr/#depot=' . $jeton]);
        self::assertSame(200, $r->status());
        self::assertSame('TD nutrition A3', $r->json()['title']);
        self::assertSame('Pr Martin', $r->json()['owner']['displayName']);
        self::assertSame(404, $s->post('/case-dropboxes/check', ['token' => 'faux'])->status());

        // Dépôt : l'enseignant reçoit le cas sans ouvrir de lien, et le commente.
        $r = $s->post('/cases', ['title' => 'Chat obèse', 'content' => self::CONTENU, 'dropbox' => 'https://vetnutri.fr/#depot=' . $jeton]);
        self::assertSame(201, $r->status());
        $id = (string) $r->json()['case']['id'];
        self::assertSame('TD nutrition A3', $r->json()['case']['dropbox']);
        self::assertSame([$id], array_column($e->get('/cases')->json()['received'], 'id'));
        self::assertSame(self::CONTENU, $e->get('/cases/' . $id)->json()['case']['content']);
        self::assertSame(201, $e->post('/cases/' . $id . '/comments', ['body' => 'Bon début'])->status());
        self::assertSame(1, $e->get('/case-dropboxes')->json()['dropboxes'][0]['cases']);

        // Le lien de dépôt ne donne accès à rien : ni comme lien de cas, ni aux autres déposants.
        self::assertSame(404, $o->post('/cases/open', ['token' => $jeton])->status());
        self::assertSame(404, $o->get('/cases/' . $id)->status());
        self::assertSame([], $o->get('/cases')->json()['received']);

        // Pas de dépôt dans sa propre boîte ni dans une boîte inconnue (rien n'est créé).
        self::assertSame(422, $e->post('/cases', ['title' => 'Moi', 'content' => self::CONTENU, 'dropbox' => $jeton])->status());
        self::assertSame(404, $s->post('/cases', ['title' => 'Perdu', 'content' => self::CONTENU, 'dropbox' => 'inconnu'])->status());
        self::assertCount(1, $s->get('/cases')->json()['sent']);

        // Seul le propriétaire supprime la boîte ; les cas déposés restent lisibles.
        self::assertSame(404, $s->delete('/case-dropboxes/' . $boite['id'])->status());
        self::assertSame(204, $e->delete('/case-dropboxes/' . $boite['id'])->status());
        self::assertSame(404, $o->post('/cases', ['title' => 'Trop tard', 'content' => self::CONTENU, 'dropbox' => $jeton])->status());
        self::assertSame([$id], array_column($e->get('/cases')->json()['received'], 'id'));
        self::assertNull($e->get('/cases/' . $id)->json()['case']['dropbox']);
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

    public function testBoiteDeReceptionEtSuivi(): void
    {
        $etudiant = $this->createUser('etudiant@example.org', displayName: 'Léa Étudiante');
        $enseignant = $this->createUser('enseignant@example.org', displayName: 'Pr Martin');
        $confrere = $this->createUser('confrere@example.org', displayName: 'Dr Confrère');
        $s = $this->client()->actingAs($etudiant);
        $e = $this->client()->actingAs($enseignant);
        $c = $this->client()->actingAs($confrere);

        $jetonBoite = (string) $e->post('/case-dropboxes', ['title' => 'TD A3'])->json()['dropbox']['token'];
        $r = $s->post('/cases', ['title' => 'Chat obèse', 'content' => self::CONTENU, 'dropbox' => $jetonBoite, 'live' => true, 'animalId' => 'animal-1']);
        self::assertSame(201, $r->status());
        $id = (string) $r->json()['case']['id'];
        $jeton = (string) $r->json()['token'];

        // Déposé : dans la boîte de réception de l'enseignant, jamais ouvert, à traiter.
        $recu = $e->get('/cases')->json()['received'][0];
        self::assertTrue($recu['unread']);
        self::assertSame('new', $recu['status']);
        self::assertSame(0, $recu['newComments']);
        self::assertArrayNotHasKey('recipients', $recu);
        // Suivi de l'étudiant : reçu, pas encore lu.
        $envoye = $s->get('/cases')->json()['sent'][0];
        self::assertNull($envoye['status']);
        self::assertFalse($envoye['unread']);
        self::assertCount(1, $envoye['recipients']);
        self::assertSame('Pr Martin', $envoye['recipients'][0]['displayName']);
        self::assertNull($envoye['recipients'][0]['seenAt']);
        self::assertSame('new', $envoye['recipients'][0]['status']);

        // L'enseignant ouvre le cas : lu. Son premier commentaire le passe « en cours ».
        $this->clock->advance(60);
        self::assertTrue($e->get('/cases/' . $id)->json()['case']['unread'], 'la réponse garde l\'état d\'avant la lecture');
        self::assertFalse($e->get('/cases')->json()['received'][0]['unread']);
        $this->clock->advance(60);
        self::assertSame(201, $e->post('/cases/' . $id . '/comments', ['kind' => 'to_fix', 'body' => 'Trop de lipides.'])->status());
        self::assertSame('in_progress', $e->get('/cases')->json()['received'][0]['status']);
        self::assertSame(0, $e->get('/cases')->json()['received'][0]['newComments'], 'son propre commentaire n\'est pas nouveau pour lui');

        // L'étudiant voit un commentaire nouveau et l'état ; sa lecture remet le compteur à zéro.
        $envoye = $s->get('/cases')->json()['sent'][0];
        self::assertSame(1, $envoye['newComments']);
        self::assertNotNull($envoye['recipients'][0]['seenAt']);
        self::assertSame('in_progress', $envoye['recipients'][0]['status']);
        $this->clock->advance(60);
        $s->get('/cases/' . $id);
        self::assertSame(0, $s->get('/cases')->json()['sent'][0]['newComments']);

        // Réponse de l'étudiant et mise à jour du cas vivant : nouveautés pour l'enseignant.
        $this->clock->advance(60);
        self::assertSame(201, $s->post('/cases/' . $id . '/comments', ['body' => 'Corrigé.'])->status());
        self::assertSame(200, $s->post('/cases/' . $id . '/content', ['content' => str_replace('Rex', 'Rex 2', self::CONTENU)])->status());
        $recu = $e->get('/cases')->json()['received'][0];
        self::assertSame(1, $recu['newComments']);
        self::assertTrue($recu['contentChanged']);

        // Avis rendu : l'étudiant le lit dans son suivi. État inconnu refusé ; l'auteur n'a pas d'état.
        self::assertSame(422, $e->post('/cases/' . $id . '/status', ['status' => 'fini'])->status());
        self::assertSame(404, $s->post('/cases/' . $id . '/status', ['status' => 'done'])->status());
        $r = $e->post('/cases/' . $id . '/status', ['status' => 'done']);
        self::assertSame(200, $r->status());
        self::assertSame('done', $r->json()['case']['status']);
        self::assertSame('done', $s->get('/cases')->json()['sent'][0]['recipients'][0]['status']);

        // Un confrère qui ouvre le lien s'ajoute au suivi ; un tiers ne peut rien changer.
        self::assertSame(404, $c->post('/cases/' . $id . '/status', ['status' => 'done'])->status());
        self::assertSame(200, $c->post('/cases/open', ['token' => $jeton])->status());
        self::assertSame(['Pr Martin', 'Dr Confrère'], array_column($s->get('/cases')->json()['sent'][0]['recipients'], 'displayName'));

        // Dernière activité d'abord dans la boîte de réception.
        $this->clock->advance(60);
        $autre = (string) $s->post('/cases', ['title' => 'Chien âgé', 'content' => self::CONTENU, 'dropbox' => $jetonBoite])->json()['case']['id'];
        self::assertSame([$autre, $id], array_column($e->get('/cases')->json()['received'], 'id'));
        $this->clock->advance(60);
        $s->post('/cases/' . $id . '/comments', ['body' => 'Merci.']);
        self::assertSame([$id, $autre], array_column($e->get('/cases')->json()['received'], 'id'));
    }
}
