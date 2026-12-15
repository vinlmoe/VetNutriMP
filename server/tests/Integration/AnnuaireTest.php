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
}
