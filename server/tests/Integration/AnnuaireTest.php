<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * Annuaire des référents et des enseignants (inscription volontaire), cas adressé à un compte
 * de l'annuaire sans lien, et courriels de suivi (sans rien du cas, un par cas tant qu'il n'est
 * pas relu, coupés à la demande).
 */
final class AnnuaireTest extends IntegrationTestCase
{
    private const CONTENU = '{"version":"1","animals":[{"uuid":"a-1","name":"Rex"}]}';

    public function testInscriptionVolontaireRechercheEtRetrait(): void
    {
        $referent = $this->createUser('nephro@example.org', displayName: 'Dr Élodie Néphro');
        $enseignant = $this->createUser('prof@example.org', displayName: 'Pr Paul Nutrition', profession: 'enseignant');
        $etudiant = $this->createUser('etu@example.org', displayName: 'Léa Étudiante', profession: 'etudiant');
        $absent = $this->createUser('discret@example.org', displayName: 'Dr Discret');
        $r = $this->client()->actingAs($referent);
        $p = $this->client()->actingAs($enseignant);
        $e = $this->client()->actingAs($etudiant);

        // Personne n'y figure d'office.
        self::assertSame([], $e->get('/directory')->json()['entries']);
        $moi = $r->get('/directory/me')->json();
        self::assertNull($moi['entry']);
        self::assertTrue($moi['allowed']);
        self::assertSame('veterinaire', $moi['kind']);

        // Un étudiant consulte, mais ne s'inscrit pas.
        self::assertFalse($e->get('/directory/me')->json()['allowed']);
        self::assertSame(403, $e->put('/directory/me', ['specialties' => ['nutrition']])->status());

        $reponse = $r->put('/directory/me', [
            'specialties' => ['nephrologie', 'nutrition', 'nephrologie'],
            'structure' => 'Clinique des Lilas',
            'city' => 'Lyon',
            'presentation' => 'Insuffisance rénale chronique du chat.',
        ]);
        self::assertSame(200, $reponse->status());
        $fiche = $reponse->json()['entry'];
        self::assertSame(['nephrologie', 'nutrition'], $fiche['specialties']);
        self::assertTrue($fiche['acceptsCases']);
        self::assertSame('veterinaire', $fiche['kind']);
        self::assertArrayNotHasKey('email', $fiche, 'l\'adresse de connexion n\'est jamais montrée');
        self::assertSame(422, $r->put('/directory/me', ['specialties' => ['astrologie']])->status());
        self::assertSame(422, $r->put('/directory/me', ['specialties' => ['nutrition'], 'city' => str_repeat('x', 101)])->status());

        // Structure et présentation chiffrées.
        $ligne = $this->db()->fetchOne('SELECT structure_enc, presentation_enc FROM directory_entries WHERE user_id = ?', [$referent->id]);
        self::assertNotNull($ligne);
        self::assertStringNotContainsString('Lilas', (string) $ligne['structure_enc']);

        $p->put('/directory/me', ['specialties' => ['nutrition'], 'structure' => 'École vétérinaire de Lyon']);
        self::assertSame('enseignant', $p->get('/directory/me')->json()['entry']['kind']);

        // Recherche : mots sans accents ni casse, type, domaine.
        $noms = static fn (array $l): array => array_column($l, 'displayName');
        self::assertSame(['Dr Élodie Néphro', 'Pr Paul Nutrition'], $noms($e->get('/directory')->json()['entries']));
        self::assertSame(['Dr Élodie Néphro'], $noms($e->get('/directory?q=lilas%20LYON')->json()['entries']));
        self::assertSame(['Dr Élodie Néphro'], $noms($e->get('/directory?q=elodie')->json()['entries']));
        self::assertSame(['Pr Paul Nutrition'], $noms($e->get('/directory?kind=enseignant')->json()['entries']));
        self::assertSame(['Dr Élodie Néphro'], $noms($e->get('/directory?specialty=nephrologie')->json()['entries']));
        self::assertSame(['Pr Paul Nutrition'], $noms($e->get('/directory?q=ecole%20veterinaire')->json()['entries']));
        self::assertSame(422, $e->get('/directory?specialty=inconnu')->status());
        self::assertNotContains('Dr Discret', $noms($e->get('/directory')->json()['entries']));

        // Un compte désactivé disparaît de l'annuaire.
        $this->app->users()->disable($enseignant->id);
        self::assertSame(['Dr Élodie Néphro'], $noms($e->get('/directory')->json()['entries']));

        // Export des données du compte : son inscription y figure.
        self::assertSame('Clinique des Lilas', $this->app->accounts()->export($this->app->users()->findById($referent->id))['directory']['structure']);

        // Retrait : la ligne est effacée.
        self::assertSame(204, $r->delete('/directory/me')->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM directory_entries WHERE user_id = ?', [$referent->id]));
        self::assertSame([], $e->get('/directory')->json()['entries']);
        unset($absent);
    }

    public function testCasAdresseSansLienEtCourrielsDeSuivi(): void
    {
        $auteur = $this->createUser('traitant@example.org', displayName: 'Dr Traitant');
        $referent = $this->createUser('referent@example.org', displayName: 'Dr Référent');
        $ferme = $this->createUser('ferme@example.org', displayName: 'Dr Fermé');
        $hors = $this->createUser('hors@example.org', displayName: 'Dr Hors annuaire');
        $a = $this->client()->actingAs($auteur);
        $r = $this->client()->actingAs($referent);
        $f = $this->client()->actingAs($ferme);
        $r->put('/directory/me', ['specialties' => ['nutrition']]);
        $f->put('/directory/me', ['specialties' => ['nutrition'], 'acceptsCases' => false]);

        // Seuls les comptes de l'annuaire qui acceptent des cas se voient adresser un cas.
        foreach ([$hors->id, $ferme->id, $auteur->id, 'pas-un-uuid'] as $refuse) {
            $reponse = $a->post('/cases', ['title' => 'Rex', 'content' => self::CONTENU, 'recipients' => [$refuse]]);
            self::assertSame(422, $reponse->status(), $refuse);
        }
        self::assertSame(422, $a->post('/cases', ['title' => 'Rex', 'content' => self::CONTENU, 'recipients' => [$referent->id], 'urgency' => 'demain'])->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM shared_cases'));
        self::assertSame([], $this->mailer->sent());

        $reponse = $a->post('/cases', [
            'title' => 'Rex, IRC stade 3', 'content' => self::CONTENU, 'message' => 'Quelle ration ?',
            'recipients' => [$referent->id], 'urgency' => 'urgent',
        ]);
        self::assertSame(201, $reponse->status());
        $id = (string) $reponse->json()['case']['id'];
        self::assertSame('urgent', $reponse->json()['case']['urgency']);
        $suivi = $reponse->json()['case']['recipients'];
        self::assertSame([$referent->id], array_column($suivi, 'userId'));
        self::assertTrue($suivi[0]['addressed']);

        // Reçu sans lien, à traiter, adressé.
        $recus = $r->get('/cases')->json()['received'];
        self::assertSame([$id], array_column($recus, 'id'));
        self::assertTrue($recus[0]['unread']);
        self::assertTrue($recus[0]['addressed']);
        self::assertFalse($recus[0]['viaEmail'], 'choisi dans l\'annuaire');

        // Courriel au référent, sans rien du cas.
        $courriels = $this->mailer->sentTo('referent@example.org');
        self::assertCount(1, $courriels);
        self::assertStringStartsWith('Urgent', $courriels[0]->subject);
        self::assertStringContainsString('Dr Traitant', $courriels[0]->body);
        foreach (['Rex', 'IRC', 'ration'] as $secret) {
            self::assertStringNotContainsString($secret, $courriels[0]->subject . $courriels[0]->body);
        }
        $this->mailer->clear();

        // Message du référent : un courriel à l'auteur ; le suivant attend qu'il relise le cas.
        $this->clock->advance(60);
        self::assertSame(201, $r->post('/cases/' . $id . '/comments', ['body' => 'Moins de phosphore'])->status());
        self::assertCount(1, $this->mailer->sentTo('traitant@example.org'));
        $this->clock->advance(60);
        $r->post('/cases/' . $id . '/comments', ['body' => 'Et contrôler la créatinine'])->status();
        self::assertCount(1, $this->mailer->sentTo('traitant@example.org'), 'un seul courriel tant que le cas n\'est pas relu');
        $this->clock->advance(60);
        $a->get('/cases/' . $id);
        $this->clock->advance(60);
        $r->post('/cases/' . $id . '/comments', ['body' => 'Revoir dans un mois']);
        self::assertCount(2, $this->mailer->sentTo('traitant@example.org'), 'relu : le message suivant est annoncé');
        self::assertSame([], $this->mailer->sentTo('referent@example.org'), 'on n\'est pas prévenu de ses propres messages');

        // Réponse de l'auteur : le référent est prévenu (déjà prévenu de l'envoi, relu depuis).
        $this->clock->advance(60);
        $r->get('/cases/' . $id);
        $this->clock->advance(60);
        $a->post('/cases/' . $id . '/comments', ['body' => 'Merci']);
        self::assertCount(1, $this->mailer->sentTo('referent@example.org'));

        // Avis rendu : l'auteur est prévenu une fois.
        $this->mailer->clear();
        self::assertSame(200, $r->post('/cases/' . $id . '/status', ['status' => 'done'])->status());
        $r->post('/cases/' . $id . '/status', ['status' => 'done']);
        $avis = $this->mailer->sentTo('traitant@example.org');
        self::assertCount(1, $avis);
        self::assertStringContainsString('Dr Référent', $avis[0]->body);

        // Courriels coupés : plus rien, même pour un nouvel envoi.
        $this->mailer->clear();
        self::assertSame('none', $r->put('/case-notifications', ['mail' => 'none'])->json()['mail']);
        self::assertSame('none', $r->get('/case-notifications')->json()['mail']);
        self::assertSame(422, $r->put('/case-notifications', ['mail' => 'parfois'])->status());
        self::assertSame(201, $a->post('/cases', ['title' => 'Autre', 'content' => self::CONTENU, 'recipients' => [$referent->id]])->status());
        self::assertSame([], $this->mailer->sentTo('referent@example.org'));
        self::assertCount(2, $r->get('/cases')->json()['received'], 'le cas arrive quand même');

        // Un référent retiré de l'annuaire ne reçoit plus de nouveaux cas.
        $r->delete('/directory/me');
        self::assertSame(422, $a->post('/cases', ['title' => 'Encore', 'content' => self::CONTENU, 'recipients' => [$referent->id]])->status());
        self::assertSame(User::STATUS_ACTIVE, $this->app->users()->findById($hors->id)?->status);
    }

    public function testCasAdresseParCourrielEtRetourDeRefere(): void
    {
        $auteur = $this->createUser('traitant@example.org', displayName: 'Dr Traitant');
        $existant = $this->createUser('existant@example.org', displayName: 'Dr Existant');
        $tiers = $this->createUser('tiers@example.org', displayName: 'Dr Tiers');
        $a = $this->client()->actingAs($auteur);
        $x = $this->client()->actingAs($existant);
        $t = $this->client()->actingAs($tiers);

        self::assertSame(422, $a->post('/cases', ['title' => 'Rex', 'content' => self::CONTENU, 'emails' => ['pas une adresse']])->status());
        self::assertSame(422, $a->post('/cases', ['title' => 'Rex', 'content' => self::CONTENU, 'emails' => ['Traitant@Example.org']])->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM shared_cases'), 'rien n\'est gardé d\'un envoi refusé');

        $r = $a->post('/cases', [
            'title' => 'Rex, IRC', 'content' => self::CONTENU, 'urgency' => 'soon',
            'emails' => [' existant@example.org ', 'nouveau@example.org', 'EXISTANT@example.org'],
        ]);
        self::assertSame(201, $r->status());
        $id = (string) $r->json()['case']['id'];

        // L'auteur voit les adresses saisies, pas qui avait un compte
        self::assertSame(['existant@example.org', 'nouveau@example.org'], array_column($r->json()['case']['invitations'], 'email'));
        self::assertSame([], $r->json()['case']['recipients']);

        // Compte existant : le cas est dans son application, un courriel le prévient
        self::assertSame([$id], array_column($x->get('/cases')->json()['received'], 'id'));
        $prevenu = $this->mailer->sentTo('existant@example.org');
        self::assertCount(1, $prevenu);
        self::assertStringContainsString('Dr Traitant vous adresse un cas', $prevenu[0]->body);

        // Sans compte : invitation à s'inscrire, rien du cas
        $invitation = $this->mailer->sentTo('nouveau@example.org');
        self::assertCount(1, $invitation);
        self::assertStringContainsString('créez votre compte avec cette adresse', $invitation[0]->body);
        self::assertStringContainsString('48 heures', $invitation[0]->body);
        self::assertStringContainsString('/#inscription', $invitation[0]->body, 'lien direct vers l\'inscription');
        foreach (['Rex', 'IRC'] as $secret) {
            self::assertStringNotContainsString($secret, $invitation[0]->subject . $invitation[0]->body);
        }
        $ligne = $this->db()->fetchOne('SELECT email_enc FROM shared_case_invites WHERE claimed_at IS NULL');
        self::assertNotNull($ligne);
        self::assertStringNotContainsString('nouveau', (string) $ligne['email_enc']);

        // Inscription avec cette adresse : l'administrateur voit qu'un cas l'attend, puis valide
        $nouveau = $this->createUser('nouveau@example.org', User::STATUS_PENDING_ADMIN, 'Dr Nouveau');
        [$admin] = $this->createAdmin();
        $adm = $this->client()->actingAs($admin, totpVerified: true);
        $attente = array_values(array_filter($adm->get('/admin/accounts')->json()['accounts'], static fn (array $c): bool => $c['id'] === $nouveau->id));
        self::assertTrue($attente[0]['caseInvite'], 'invité par un cas');
        self::assertNull($attente[0]['autoDomain']);
        self::assertSame(200, $adm->post('/admin/accounts/' . $nouveau->id . '/validate', [])->status());
        // Le cas l'attend
        $n = $this->client()->actingAs($nouveau);
        $recus = $n->get('/cases')->json()['received'];
        self::assertSame([$id], array_column($recus, 'id'));
        self::assertTrue($recus[0]['addressed']);
        self::assertTrue($recus[0]['viaEmail'], 'reçu par son adresse');
        self::assertSame(self::CONTENU, $n->get('/cases/' . $id)->json()['case']['content']);

        // Un destinataire par adresse apparaît au suivi de l'auteur une fois le cas ouvert
        $x->get('/cases/' . $id);
        $noms = array_column($a->get('/cases/' . $id)->json()['case']['recipients'], 'displayName');
        sort($noms);
        self::assertSame(['Dr Existant', 'Dr Nouveau'], $noms);

        // Retour de référé, en lecture seule : à l'auteur du cas reçu, lié au cas d'origine
        $this->mailer->clear();
        self::assertSame(422, $a->post('/cases', ['title' => 'Retour', 'content' => self::CONTENU, 'replyTo' => $id])->status(), 'pas de retour à soi-même');
        self::assertSame(404, $t->post('/cases', ['title' => 'Retour', 'content' => self::CONTENU, 'replyTo' => $id])->status(), 'un tiers ne voit pas le cas');
        $r = $x->post('/cases', ['title' => 'Retour : Rex', 'content' => self::CONTENU, 'replyTo' => $id, 'readOnly' => true]);
        self::assertSame(201, $r->status());
        $retour = (string) $r->json()['case']['id'];
        self::assertSame(['id' => $id, 'title' => 'Rex, IRC'], $r->json()['case']['replyTo']);
        $recu = array_values(array_filter($a->get('/cases')->json()['received'], static fn (array $c): bool => $c['id'] === $retour));
        self::assertCount(1, $recu, 'l\'auteur reçoit le retour sans être dans l\'annuaire');
        self::assertTrue($recu[0]['readOnly']);
        self::assertSame($id, $recu[0]['replyTo']['id']);
        $courriel = $this->mailer->sentTo('traitant@example.org');
        self::assertCount(1, $courriel);
        self::assertSame('Retour de référé — VetNutri', $courriel[0]->subject);

        // Purge : les adresses échues sont effacées
        $this->clock->advance(31 * 86400);
        self::assertSame(2, $this->app->purger()->run()['caseInvites']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM shared_case_invites'));
    }

    public function testContactsCollegueEtCorrespondantSansAnnuaire(): void
    {
        $durand = $this->createUser('durand@example.org', displayName: 'Dr Durand');
        $petit = $this->createUser('petit@example.org', displayName: 'Dr Petit');
        $asv = $this->createUser('asv@example.org', displayName: 'ASV Léa', profession: 'autre');
        $inconnu = $this->createUser('inconnu@example.org', displayName: 'Dr Inconnu');
        $prof = $this->createUser('prof@example.org', displayName: 'Pr Bernard', profession: 'enseignant');
        $etudiant = $this->createUser('etu@example.org', displayName: 'Lucas', profession: 'etudiant');
        $clinique = $this->app->workspaces()->create($durand->id, 'cabinet', 'Clinique des Tilleuls')['id'];
        $this->app->workspaces()->addMember($clinique, $petit->id, 'veterinaire');
        $this->app->workspaces()->addMember($clinique, $asv->id, 'assistant');
        $ecole = $this->app->workspaces()->create($prof->id, 'ecole', 'École d\'essai')['id'];
        $this->app->schoolStudents()->enroll($ecole, $etudiant->id, null);
        $d = $this->client()->actingAs($durand);
        $p = $this->client()->actingAs($petit);

        // Collègue vétérinaire de la clinique proposé (pas l'assistante), sans inscription à l'annuaire
        $contacts = $d->get('/cases/contacts')->json();
        self::assertSame([], $contacts['recent']);
        self::assertSame([$petit->id], array_column($contacts['colleagues'], 'userId'));
        self::assertSame('Clinique des Tilleuls', $contacts['colleagues'][0]['workspace']);
        self::assertSame(422, $d->post('/cases', ['title' => 'Rex', 'content' => self::CONTENU, 'recipients' => [$inconnu->id]])->status(), 'ni annuaire ni contact');
        self::assertSame(422, $d->post('/cases', ['title' => 'Rex', 'content' => self::CONTENU, 'recipients' => [$asv->id]])->status(), 'assistante : pas un contact');
        $r = $d->post('/cases', ['title' => 'Rex', 'content' => self::CONTENU, 'recipients' => [$petit->id]]);
        self::assertSame(201, $r->status());
        self::assertSame([(string) $r->json()['case']['id']], array_column($p->get('/cases')->json()['received'], 'id'));

        // Correspondant récent : chacun retrouve l'autre en tête
        self::assertSame([$durand->id], array_column($p->get('/cases/contacts')->json()['recent'], 'userId'));
        self::assertSame([], $d->get('/cases/contacts')->json()['recent'], 'Petit n\'accepte pas de cas d\'inconnus : collègue seulement');
        // Petit répond à Durand (correspondant qui lui a écrit), puis Durand le retrouve en récent une fois Petit dans l'annuaire
        self::assertSame(201, $p->post('/cases', ['title' => 'Retour', 'content' => self::CONTENU, 'recipients' => [$durand->id]])->status());
        $p->put('/directory/me', ['specialties' => ['nutrition']]);
        self::assertSame([$petit->id], array_column($d->get('/cases/contacts')->json()['recent'], 'userId'));

        // Un étudiant voit les enseignants de son école, l'enseignant ne voit pas ses étudiants comme collègues
        $e = $this->client()->actingAs($etudiant);
        self::assertSame([$prof->id], array_column($e->get('/cases/contacts')->json()['colleagues'], 'userId'));
        self::assertSame(201, $e->post('/cases', ['title' => 'Copie', 'content' => self::CONTENU, 'recipients' => [$prof->id]])->status());
        self::assertSame([], $this->client()->actingAs($prof)->get('/cases/contacts')->json()['colleagues']);

        // Deux destinataires : chacun sait qu'un autre lit le cas (un nombre, sans nom) ; l'auteur, non
        $b = $this->client()->actingAs($prof);
        $b->put('/directory/me', ['specialties' => ['nutrition']]);
        $deux = (string) $d->post('/cases', ['title' => 'Deux avis', 'content' => self::CONTENU, 'recipients' => [$petit->id, $prof->id]])->json()['case']['id'];
        $lu = static fn (array $liste): array => array_values(array_filter($liste, static fn (array $c): bool => $c['id'] === $deux))[0];
        self::assertSame(1, $lu($p->get('/cases')->json()['received'])['otherRecipients']);
        self::assertSame(1, $lu($b->get('/cases')->json()['received'])['otherRecipients']);
        self::assertNull($lu($d->get('/cases')->json()['sent'])['otherRecipients']);
    }
}
