<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;

/**
 * Profil modifiable par son titulaire (nom, numéro d'ordre, école), changement de type de
 * compte décidé par un administrateur, école obligatoire à l'inscription d'un enseignant.
 */
final class ProfilTest extends IntegrationTestCase
{
    public function testNomNumeroEtEcoleSeModifientLibrement(): void
    {
        $user = $this->createUser('profil@example.org');
        $client = $this->client()->actingAs($user);

        $r = $client->post('/account/profile', ['displayName' => '  Dr Nouveau Nom ', 'ordinalNumber' => '12345', 'school' => 'VetAgro Sup']);
        self::assertSame(200, $r->status());
        $profil = $r->json()['user'];
        self::assertSame('Dr Nouveau Nom', $profil['displayName']);
        self::assertSame('12345', $profil['ordinalNumber']);
        self::assertSame('VetAgro Sup', $profil['school']);
        self::assertSame('veterinaire', $profil['profession']);
        self::assertNull($profil['professionRequest']);

        // École chiffrée en base.
        $ligne = $this->db()->fetchOne('SELECT school_enc FROM users WHERE id = ?', [$user->id]);
        self::assertStringNotContainsString('VetAgro', (string) ($ligne['school_enc'] ?? ''));

        // Chaîne vide : efface le numéro d'ordre et l'école ; les champs absents ne changent pas.
        $profil = $client->post('/account/profile', ['ordinalNumber' => '', 'school' => ''])->json()['user'];
        self::assertNull($profil['ordinalNumber']);
        self::assertNull($profil['school']);
        self::assertSame('Dr Nouveau Nom', $profil['displayName']);
        self::assertSame($profil, $client->get('/account/profile')->json()['user']);
    }

    public function testChangementDeTypeDecideParUnAdministrateur(): void
    {
        $user = $this->createUser('type@example.org');
        $client = $this->client()->actingAs($user);

        // Enseignant sans école : refusé.
        $r = $client->post('/account/profile', ['profession' => 'enseignant']);
        self::assertSame(422, $r->status());

        $profil = $client->post('/account/profile', ['profession' => 'enseignant', 'school' => 'ENVA'])->json()['user'];
        self::assertSame('veterinaire', $profil['profession'], 'le type ne change qu\'après la décision');
        self::assertSame('enseignant', $profil['professionRequest']['profession']);

        self::assertSame(403, $client->get('/admin/profession-requests')->status());
        [$admin] = $this->createAdmin();
        $adminClient = $this->client()->actingAs($admin, true);
        self::assertSame([$user->id], array_column($adminClient->get('/admin/profession-requests')->json()['accounts'], 'id'));

        $r = $adminClient->post('/admin/accounts/' . $user->id . '/profession', ['accept' => true]);
        self::assertSame(200, $r->status());
        self::assertSame('enseignant', $r->json()['account']['profession']);
        self::assertSame('ENVA', $r->json()['account']['school']);
        self::assertNull($r->json()['account']['professionRequest']);
        self::assertSame([], $adminClient->get('/admin/profession-requests')->json()['accounts']);

        // Plus de demande : 409.
        $r = $adminClient->post('/admin/accounts/' . $user->id . '/profession', ['accept' => true]);
        self::assertSame(409, $r->status());
        self::assertSame('no_profession_request', $r->error());

        // Un enseignant ne peut pas effacer son école.
        self::assertSame(422, $client->post('/account/profile', ['school' => ''])->status());

        // Demande refusée : le type reste ; demande retirée par le titulaire (type actuel).
        $client->post('/account/profile', ['profession' => 'autre']);
        $r = $adminClient->post('/admin/accounts/' . $user->id . '/profession', ['accept' => false]);
        self::assertSame('enseignant', $r->json()['account']['profession']);
        $client->post('/account/profile', ['profession' => 'etudiant']);
        $profil = $client->post('/account/profile', ['profession' => 'enseignant'])->json()['user'];
        self::assertNull($profil['professionRequest']);
    }

    public function testUnEnseignantDeclareSonEcoleALInscription(): void
    {
        $inscription = [
            'email' => 'prof-inscrit@example.org',
            'password' => 'Un mot de passe assez long 2026',
            'displayName' => 'Pr Test',
            'profession' => 'enseignant',
            'acceptTerms' => true,
        ];
        $r = $this->client()->post('/auth/register', $inscription);
        self::assertSame(422, $r->status());

        $r = $this->client()->post('/auth/register', $inscription + ['school' => 'Oniris']);
        self::assertSame(201, $r->status());
        $compte = $this->app->users()->findByEmail('prof-inscrit@example.org');
        self::assertNotNull($compte);
        self::assertSame('Oniris', $compte->school);
    }
}
