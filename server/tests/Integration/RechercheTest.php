<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\Totp;
use VetNutri\Research\ResearchCommand;
use VetNutri\Research\ResearchConsents;
use VetNutri\Research\ResearchException;
use VetNutri\Schema\RoomTables;
use VetNutri\Research\ResearchOptOuts;
use VetNutri\Support\Uuid;
use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;
use VetNutri\Workspace\Role;

/**
 * Recherche sur données anonymisées : accord de l'espace, opposition par
 * animal, extraction (exclusions, k-anonymat, fichier, journal) réservée à un
 * administrateur avec double authentification, transmissions.
 */
final class RechercheTest extends IntegrationTestCase
{
    private string $dossier;

    protected function setUp(): void
    {
        parent::setUp();
        $this->dossier = sys_get_temp_dir() . '/vetnutri-recherche-' . bin2hex(random_bytes(4));
        $this->app = $this->createApp(['research' => ['export_dir' => $this->dossier]]);
    }

    protected function tearDown(): void
    {
        foreach (glob($this->dossier . '/*') ?: [] as $f) {
            @unlink($f);
        }
        @rmdir($this->dossier);
        parent::tearDown();
    }

    // --- Accord de l'espace -----------------------------------------------------------------

    public function testAccordFacultatifRevocableAvecHistorique(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);

        $etat = $client->get("/workspaces/$ws/research/consent")->json();
        self::assertFalse($etat['granted'], 'non coché par défaut');
        self::assertTrue($etat['eligible']);
        self::assertTrue($etat['canDecide'], 'le titulaire décide pour son espace personnel');
        self::assertSame(ResearchConsents::POLICY_VERSION, $etat['currentPolicyVersion']);
        self::assertSame([], $etat['history']);

        $r = $client->put("/workspaces/$ws/research/consent", ['granted' => true, 'policyVersion' => ResearchConsents::POLICY_VERSION]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertTrue($r->json()['granted']);
        self::assertSame([$ws], $this->app->researchConsents()->consentingWorkspaces());

        $this->clock->advance(600);
        $r = $client->put("/workspaces/$ws/research/consent", ['granted' => false]);
        self::assertFalse($r->json()['granted']);
        self::assertSame([false, true], array_column($r->json()['history'], 'granted'), 'historique conservé, le plus récent d\'abord');
        self::assertSame([], $this->app->researchConsents()->consentingWorkspaces(), 'retrait : effet sur les extractions suivantes');
        self::assertSame(2, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM research_consents WHERE workspace_id = ?', [$ws]));
    }

    public function testAccordSurUneAncienneRegleRefuseOuARenouveler(): void
    {
        $user = $this->createUser();
        $ws = $this->personnel($user);
        $client = $this->client()->actingAs($user);
        $r = $client->put("/workspaces/$ws/research/consent", ['granted' => true, 'policyVersion' => '2020-01']);
        self::assertSame(409, $r->status());
        self::assertSame('policy_outdated', $r->error());
        $r = $client->put("/workspaces/$ws/research/consent", ['granted' => true]);
        self::assertSame(409, $r->status(), 'accord sans version lue');
        self::assertSame(422, $client->put("/workspaces/$ws/research/consent", ['granted' => 'oui'])->status());

        // Accord donné pour une version antérieure de la règle : plus en vigueur.
        $this->db()->insert('research_consents', ['workspace_id' => $ws, 'granted' => 1, 'policy_version' => '2025-01', 'decided_by' => $user->id, 'decided_at' => '2026-01-01 00:00:00']);
        $etat = $client->get("/workspaces/$ws/research/consent")->json();
        self::assertFalse($etat['granted']);
        self::assertTrue($etat['outdated']);
        self::assertSame([], $this->app->researchConsents()->consentingWorkspaces());
    }

    public function testAccordDuCabinetParLeResponsableSeulement(): void
    {
        $responsable = $this->createUser('r@example.org');
        $veto = $this->createUser('v@example.org');
        $lecteur = $this->createUser('l@example.org');
        $etranger = $this->createUser('e@example.org');
        $ws = $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique')['id'];
        $this->app->workspaces()->addMember($ws, $veto->id, Role::VETERINAIRE);
        $this->app->workspaces()->addMember($ws, $lecteur->id, Role::LECTURE);

        $corps = ['granted' => true, 'policyVersion' => ResearchConsents::POLICY_VERSION];
        self::assertSame(403, $this->client()->actingAs($veto)->put("/workspaces/$ws/research/consent", $corps)->status());
        self::assertSame(404, $this->client()->actingAs($etranger)->get("/workspaces/$ws/research/consent")->status());
        self::assertSame(200, $this->client()->actingAs($responsable)->put("/workspaces/$ws/research/consent", $corps)->status());
        $lu = $this->client()->actingAs($lecteur)->get("/workspaces/$ws/research/consent")->json();
        self::assertTrue($lu['granted'], 'lecture pour les rôles non responsables');
        self::assertFalse($lu['canDecide']);
    }

    public function testEcoleJamaisExtraite(): void
    {
        $enseignant = $this->createUser();
        $ecole = $this->app->workspaces()->create($enseignant->id, 'ecole', 'École vétérinaire')['id'];
        $client = $this->client()->actingAs($enseignant);
        $etat = $client->get("/workspaces/$ecole/research/consent")->json();
        self::assertFalse($etat['eligible']);
        self::assertFalse($etat['canDecide']);
        $r = $client->put("/workspaces/$ecole/research/consent", ['granted' => true, 'policyVersion' => ResearchConsents::POLICY_VERSION]);
        self::assertSame(403, $r->status());
        self::assertSame('research_school_excluded', $r->error());
        // Même une ligne d'accord écrite à la main n'en fait pas un espace extrait.
        $this->db()->insert('research_consents', ['workspace_id' => $ecole, 'granted' => 1, 'policy_version' => ResearchConsents::POLICY_VERSION, 'decided_by' => $enseignant->id, 'decided_at' => '2026-12-13 12:00:00']);
        self::assertSame([], $this->app->researchConsents()->consentingWorkspaces());
    }

    // --- Opposition par animal --------------------------------------------------------------

    public function testOppositionsSansFicheBornees(): void
    {
        $responsable = $this->createUser('r@example.org');
        $ws = $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique')['id'];
        $maintenant = '2026-12-13 12:00:00';
        for ($i = 0; $i < ResearchOptOuts::MAX_SANS_FICHE; $i++) {
            $this->db()->insert('research_opt_outs', ['workspace_id' => $ws, 'animal_uuid' => Uuid::v4(), 'decided_by' => $responsable->id, 'decided_at' => $maintenant]);
        }
        $client = $this->client()->actingAs($responsable);
        $r = $client->request('PUT', "/workspaces/$ws/research/opt-outs/" . Uuid::v4());
        self::assertSame(409, $r->status(), $r->body());
        self::assertSame('too_many_pending_opt_outs', $r->error());
    }

    public function testOppositionParAnimal(): void
    {
        $responsable = $this->createUser('r@example.org');
        $assistant = $this->createUser('a@example.org');
        $lecteur = $this->createUser('l@example.org');
        $ws = $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique')['id'];
        $this->app->workspaces()->addMember($ws, $assistant->id, Role::ASSISTANT);
        $this->app->workspaces()->addMember($ws, $lecteur->id, Role::LECTURE);
        $animal = Uuid::v4();

        $lecture = $this->client()->actingAs($lecteur);
        // Rôle lecture : lecture seule annoncée (canChange), modification refusée.
        self::assertSame(['animalId' => $animal, 'optedOut' => false, 'decidedAt' => null, 'canChange' => false], $lecture->get("/workspaces/$ws/research/opt-outs/$animal")->json());
        self::assertTrue($this->client()->actingAs($assistant)->get("/workspaces/$ws/research/opt-outs/$animal")->json()['canChange']);
        self::assertSame(403, $lecture->request('PUT', "/workspaces/$ws/research/opt-outs/$animal")->status());

        // Animal pas encore envoyé par l'application : l'opposition est notée quand même.
        $r = $this->client()->actingAs($assistant)->request('PUT', "/workspaces/$ws/research/opt-outs/$animal");
        self::assertSame(200, $r->status(), $r->body());
        self::assertTrue($r->json()['optedOut']);
        self::assertSame('2026-12-13T12:00:00Z', $r->json()['decidedAt']);
        self::assertSame([$animal], $lecture->get("/workspaces/$ws/research/opt-outs")->json()['animals']);
        $ligne = $this->db()->fetchOne('SELECT decided_by FROM research_opt_outs WHERE workspace_id = ? AND animal_uuid = ?', [$ws, $animal]);
        self::assertSame($assistant->id, $ligne['decided_by'] ?? null);

        // Autre espace : rien.
        $autre = $this->createUser('o@example.org');
        self::assertFalse($this->client()->actingAs($autre)->get('/workspaces/' . $this->personnel($autre) . "/research/opt-outs/$animal")->json()['optedOut']);

        $r = $this->client()->actingAs($responsable)->delete("/workspaces/$ws/research/opt-outs/$animal");
        self::assertFalse($r->json()['optedOut']);
        self::assertSame([], $lecture->get("/workspaces/$ws/research/opt-outs")->json()['animals']);
    }

    // --- Extraction ------------------------------------------------------------------------

    public function testExtractionExclusionsEtAnonymisation(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $veto = $this->createUser('veto@clinique.test', User::STATUS_ACTIVE, 'Dr Jeanne Arnaud');
        $wsA = $this->personnel($veto);
        $clientA = $this->client()->actingAs($veto);
        $this->accorder($clientA, $wsA);
        $croquettes = $this->insererPartage('FOOD', $this->ligne('FOOD', ['uuid' => 'C49', 'nameDef' => 'Croquettes', 'version' => 2]));
        self::assertSame(2, (int) $this->db()->fetchValue("SELECT version FROM FOOD WHERE uuid = 'C49'"));
        $referentiel = $this->insererPartage('REFERENCE_EV', $this->ligne('REFERENCE_EV', ['uuid' => 'REF-CHIEN-ADULTE', 'nom' => 'Chien adulte', 'espece' => 'DOG', 'stadePhysio' => 'ADULTE']) + ['version' => 3]);
        $patee = $this->ligne('FOOD', ['uuid' => Uuid::v4(), 'nameDef' => 'Pâtée de la clinique Arnaud', 'groupAlim' => 3, 'version' => 1]);
        $this->envoyerOk($clientA, $wsA, [['FOOD', $patee]]);

        // 6 labradors mâles adultes (gardés) dans deux espaces, puis des cas à exclure.
        $confrere = $this->createUser('confrere@example.org');
        $wsD = $this->personnel($confrere);
        $clientD = $this->client()->actingAs($confrere);
        $this->accorder($clientD, $wsD);
        $gardes = [];
        for ($i = 0; $i < 4; $i++) {
            $gardes[] = $this->dossier($clientA, $wsA, ['nom' => "Rex$i", 'ownerName' => "M. Dupont$i"], [$croquettes['uuid'], $patee['uuid']], $referentiel['uuid']);
        }
        for ($i = 4; $i < 6; $i++) {
            $gardes[] = $this->dossier($clientD, $wsD, ['nom' => "Rex$i", 'ownerName' => "M. Dupont$i"], [$croquettes['uuid']], $referentiel['uuid']);
        }
        $oppose = $this->dossier($clientA, $wsA, ['nom' => 'Opposé']);
        $this->client()->actingAs($veto)->request('PUT', "/workspaces/$wsA/research/opt-outs/$oppose");
        $this->dossier($clientA, $wsA, ['nom' => 'Troupeau', 'herdTypesJson' => '[{"nom":"Brebis","nombre":120}]']);
        $this->dossier($clientA, $wsA, ['nom' => 'Copie', 'exam' => true, 'examStudentNumber' => 'E-17']);
        $supprime = $this->dossier($clientA, $wsA, ['nom' => 'Supprimé']);
        $this->db()->execute('UPDATE `ANIMALS` SET deleted = 1 WHERE uuid = ?', [$supprime]);
        $this->dossier($clientA, $wsA, ['nom' => 'Minou', 'specieId' => 'CAT']);
        $this->dossier($clientA, $wsA, ['nom' => 'Rare', 'race' => 'Mudi']);
        // Animal sans consultation dans la période demandée.
        $this->dossier($clientA, $wsA, ['nom' => 'Ancien'], [], null, '2019-05-01');

        // Cabinet sans accord, école, espace dont l'accord est retiré.
        $sansAccord = $this->createUser('b@example.org');
        $this->dossier($this->client()->actingAs($sansAccord), $this->personnel($sansAccord), ['nom' => 'Sans accord']);
        $ecole = $this->app->workspaces()->create($sansAccord->id, 'ecole', 'École')['id'];
        $this->dossier($this->client()->actingAs($sansAccord), $ecole, ['nom' => 'École']);
        $retire = $this->createUser('c@example.org');
        $clientRetire = $this->client()->actingAs($retire);
        $this->accorder($clientRetire, $this->personnel($retire));
        $this->dossier($clientRetire, $this->personnel($retire), ['nom' => 'Retiré']);
        $clientRetire->put('/workspaces/' . $this->personnel($retire) . '/research/consent', ['granted' => false]);

        $r = $this->app->researchExporter()->export($this->authentifier($admin, $secret), 'Étude du rationnement des chiens adultes', ['species' => ['DOG'], 'yearFrom' => 2024], 5);
        $rapport = $r['report'];
        self::assertSame(6, $rapport['animals']);
        self::assertSame(2, $rapport['workspacesWithConsent']);
        self::assertSame([
            'espace_ecole' => 1, 'espace_sans_accord' => 2, 'supprime' => 1, 'opposition' => 1, 'troupeau' => 1, 'copie_examen' => 1,
            'hors_criteres' => 2, 'sans_consultation_datee' => 0, 'k_anonymat' => 1,
        ], $rapport['excluded']);

        // Fichier hors de la racine web, empreinte, journal.
        self::assertStringStartsWith((string) realpath($this->dossier), $r['file']);
        self::assertSame(hash_file('sha256', $r['file']), $r['sha256']);
        self::assertSame('0600', substr(sprintf('%o', fileperms($r['file'])), -4));
        $journal = $this->db()->fetchOne('SELECT * FROM research_exports WHERE id = ?', [$r['exportId']]);
        self::assertNotNull($journal);
        self::assertSame($admin->id, $journal['created_by']);
        self::assertSame($r['sha256'], $journal['file_sha256']);
        self::assertSame(5, (int) $journal['k_threshold']);
        self::assertSame(6, (int) $journal['animal_count']);
        self::assertSame(['species' => ['DOG'], 'yearFrom' => 2024, 'yearTo' => null, 'minConsultations' => 1], json_decode((string) $journal['criteria_json'], true));
        self::assertSame(1, (int) $this->db()->fetchValue("SELECT COUNT(*) FROM admin_log WHERE action = 'research_export' AND admin_id = ?", [$admin->id]));

        $contenu = (string) file_get_contents($r['file']);
        $jeu = json_decode($contenu, true);
        self::assertSame('vetnutri-research-dataset', $jeu['format']);
        self::assertSame([3, 2], [$jeu['formatVersion'], $jeu['minWorkspacesPerGroup']]);
        self::assertCount(6, $jeu['animals']);
        foreach (['Rex', 'Dupont', 'Arnaud', 'Jeanne', 'clinique', 'Insuffisance', 'Abattement', 'Ration du soir', 'E-17', $wsA, $wsD, $veto->id, $admin->id, 'veto@clinique.test', $patee['uuid'], ...$gardes] as $interdit) {
            self::assertStringNotContainsString($interdit, $contenu, "« $interdit » ne doit pas figurer dans le jeu de données");
        }
        self::assertDoesNotMatchRegularExpression('/"\d{4}-\d{2}-\d{2}/', str_replace('"createdOn":"2026-12-13"', '', $contenu), 'aucune date');
        // Un animal du premier espace (ration à deux aliments, dont un personnel).
        $animal = array_values(array_filter($jeu['animals'], static fn (array $a): bool => count($a['consultations'][0]['rations'][0]['foods']) === 2))[0];
        self::assertSame('DOG', $animal['species']);
        self::assertSame('labrador retriever', $animal['breed']);
        self::assertSame(['M', false], [$animal['sex'], $animal['neutered']]);
        self::assertSame(2025, $animal['firstConsultationYear']);
        $c = $animal['consultations'][0];
        self::assertSame(0, $c['day']);
        self::assertSame('1 à 6 ans', $animal['ageClass']);
        self::assertArrayNotHasKey('ageMonths', $c, 'pas d\'âge par consultation');
        self::assertArrayNotHasKey('year', $c, 'pas d\'année par consultation');
        self::assertSame(12.5, $c['weightKg']);
        self::assertSame(6, $c['bodyConditionScore']);
        self::assertSame([['catalogId' => 'REF-CHIEN-ADULTE', 'version' => 3]], $c['references']);
        $aliments = $c['rations'][0]['foods'];
        usort($aliments, static fn (array $x, array $y): int => isset($x['personalFood']) <=> isset($y['personalFood']));
        self::assertSame([
            ['catalogFoodId' => 'C49', 'version' => 2, 'quantity' => 150.0, 'target' => 1],
            ['personalFood' => true, 'foodGroup' => 3, 'foodType' => 0, 'quantity' => 150.0, 'target' => 1],
        ], $aliments);
        self::assertSame('STANDARD', $c['type']);
        // Pesée du 1er janvier (12 jours avant, 12,1 kg) : semaine la plus proche, poids à 0,5 kg.
        self::assertSame([['day' => -14, 'weightKg' => 12.0]], $animal['weights']);

        // Le rapport à côté du jeu.
        $rapportFichier = json_decode((string) file_get_contents($r['reportFile']), true);
        self::assertSame($rapport['excluded'], $rapportFichier['excluded']);
        self::assertSame($r['sha256'], $rapportFichier['sha256']);

        // Deux extractions : identifiants sans lien.
        $r2 = $this->app->researchExporter()->export($this->authentifier($admin, $secret), 'Étude du rationnement des chiens adultes', ['species' => ['DOG'], 'yearFrom' => 2024], 5);
        $ids2 = array_column(json_decode((string) file_get_contents($r2['file']), true)['animals'], 'id');
        self::assertSame([], array_intersect(array_column($jeu['animals'], 'id'), $ids2));
        self::assertNotSame($r['sha256'], $r2['sha256']);
    }

    /** Audit F7 : cinq animaux d'un seul espace (un élevage) ne forment pas une classe. */
    public function testUnSeulEspaceNeSuffitPasAUneClasse(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $veto = $this->createUser('veto@example.org');
        $ws = $this->personnel($veto);
        $client = $this->client()->actingAs($veto);
        $this->accorder($client, $ws);
        for ($i = 0; $i < 6; $i++) {
            $this->dossier($client, $ws);
        }
        $r = $this->app->researchExporter()->export($this->authentifier($admin, $secret), 'Étude du rationnement des chiens adultes', ['species' => ['DOG']], 5);
        self::assertSame(0, $r['report']['animals']);
        self::assertSame(6, $r['report']['excluded']['k_anonymat']);
    }

    /** Relecture J7 : les pesées suivent les critères d'années, comme les consultations. */
    public function testPeseesLimiteesAuxAnneesDesCriteres(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $veto = $this->createUser('veto@example.org');
        $ws = $this->personnel($veto);
        $client = $this->client()->actingAs($veto);
        $this->accorder($client, $ws);
        $confrere = $this->createUser('confrere@example.org');
        $wsD = $this->personnel($confrere);
        $clientD = $this->client()->actingAs($confrere);
        $this->accorder($clientD, $wsD);
        for ($i = 0; $i < 5; $i++) {
            [$client, $ws] = $i < 3 ? [$client, $ws] : [$clientD, $wsD];
            $animal = $this->dossier($client, $ws);
            $this->envoyerOk($client, $ws, array_map(
                fn (string $date): array => ['WEIGHT', $this->ligne('WEIGHT', ['uuid' => Uuid::v4(), 'refAnimal' => $animal, 'date' => $date, 'value' => 11.0])],
                ['2019-01-01', '2024-12-31', '2025-06-01', '2026-06-01']
            ));
        }
        $r = $this->app->researchExporter()->export($this->authentifier($admin, $secret), 'Étude du rationnement des chiens adultes', ['species' => ['DOG'], 'yearFrom' => 2025, 'yearTo' => 2025], 5);
        $jeu = json_decode((string) file_get_contents($r['file']), true);
        self::assertCount(5, $jeu['animals']);
        foreach ($jeu['animals'] as $animal) {
            self::assertSame([-14, 140], array_column($animal['weights'], 'day'), 'seules les pesées de 2025 sortent');
        }

        // Sans critère d'années : toutes les pesées.
        $r = $this->app->researchExporter()->export($this->authentifier($admin, $secret), 'Étude du rationnement des chiens adultes', ['species' => ['DOG']], 5);
        $jeu = json_decode((string) file_get_contents($r['file']), true);
        self::assertCount(5, $jeu['animals'][0]['weights']);
    }

    public function testSeulUnAdministrateurAvecDoubleAuthentification(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $veto = $this->createUser('v@example.org');
        $exporteur = $this->app->researchExporter();

        $this->assertRefus('admin_required', fn () => $exporteur->authenticate($veto->email, '123456'));
        $this->assertRefus('admin_required', fn () => $exporteur->authenticate('inconnu@example.org', '123456'));
        $this->assertRefus('totp_invalid', fn () => $exporteur->authenticate($admin->email, '000000'));
        $this->assertRefus('totp_invalid', fn () => $exporteur->authenticate($admin->id, ''));
        $session = $this->authentifier($admin, $secret);
        // Même code rejoué : refusé (anti-rejeu).
        $this->assertRefus('totp_invalid', fn () => $exporteur->authenticate($admin->id, Totp::code($secret, $this->clock->now()->getTimestamp())));

        // Paramètres obligatoires, k jamais sous 5.
        $this->assertRefus('invalid_purpose', fn () => $exporteur->export($session, 'trop court', ['species' => ['DOG']]));
        $this->assertRefus('invalid_criteria', fn () => $exporteur->export($session, 'Étude du rationnement des chiens adultes', []));
        $this->assertRefus('invalid_criteria', fn () => $exporteur->export($session, 'Étude du rationnement des chiens adultes', ['species' => ['DRAGON']]));
        $this->assertRefus('invalid_k', fn () => $exporteur->export($session, 'Étude du rationnement des chiens adultes', ['species' => ['DOG']], 4));

        // Rôle retiré après l'authentification : refusé au moment d'extraire.
        $this->db()->execute("UPDATE users SET role = 'user' WHERE id = ?", [$admin->id]);
        $this->assertRefus('admin_required', fn () => $this->createApp(['research' => ['export_dir' => $this->dossier]])->researchExporter()
            ->export($session, 'Étude du rationnement des chiens adultes', ['species' => ['DOG']]));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM research_exports'));
    }

    /**
     * Administration du site : extraction, téléchargement et transmission, chacun avec un code
     * de double authentification frais en plus de la session.
     */
    public function testExtractionDepuisLAdministrationAvecUnCodeFraisAChaqueAction(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $veto = $this->createUser('v@example.org');
        $adminHttp = $this->client()->actingAs($admin, totpVerified: true);
        $code = function () use ($secret): string {
            // Pas suivant : un code ne sert qu'une fois (anti-rejeu).
            $this->clock->advance(30);
            return Totp::code($secret, $this->clock->now()->getTimestamp());
        };
        $demande = ['purpose' => 'Étude du rationnement des chiens adultes', 'species' => ['DOG'], 'yearFrom' => 2024];

        // Réservé à un administrateur dont la session est validée par TOTP.
        self::assertSame(403, $this->client()->actingAs($veto)->post('/admin/research/exports', $demande + ['code' => '123456'])->status());
        self::assertSame(403, $this->client()->actingAs($admin)->post('/admin/research/exports', $demande + ['code' => $code()])->status());
        self::assertContains($this->client()->post('/admin/research/exports', $demande + ['code' => '123456'])->status(), [401, 403]);

        // Sans code, ou avec un code faux : rien n'est extrait, l'échec est journalisé.
        self::assertSame(422, $adminHttp->post('/admin/research/exports', $demande)->status());
        $r = $adminHttp->post('/admin/research/exports', $demande + ['code' => '000000']);
        self::assertSame(403, $r->status());
        self::assertSame('totp_invalid', $r->error());
        self::assertSame('research_auth_failed', $this->app->adminLog()->list()[0]['action']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM research_exports'));

        // Une demande refusée pour ses paramètres ne consomme pas le code.
        $bon = $code();
        self::assertSame(422, $adminHttp->post('/admin/research/exports', ['purpose' => 'court', 'species' => ['DOG'], 'code' => $bon])->status());
        self::assertSame(422, $adminHttp->post('/admin/research/exports', ['species' => ['DRAGON'], 'code' => $bon] + $demande)->status());
        self::assertSame(422, $adminHttp->post('/admin/research/exports', ['k' => 4, 'code' => $bon] + $demande)->status());

        $r = $adminHttp->post('/admin/research/exports', $demande + ['code' => $bon]);
        self::assertSame(200, $r->status(), $r->body());
        $extraction = $r->json()['export'];
        self::assertSame(0, $extraction['report']['animals']);
        self::assertSame(5, $extraction['report']['k']);
        self::assertFileExists($this->dossier . '/' . $extraction['file']);
        self::assertStringNotContainsString($this->dossier, $r->body(), 'aucun chemin du serveur dans la réponse');
        self::assertSame('research_export', $this->app->adminLog()->list()[0]['action']);

        // Le même code rejoué ne télécharge rien ; aucune route GET ne sert le fichier.
        $r = $adminHttp->post("/admin/research/exports/{$extraction['id']}/download", ['code' => $bon]);
        self::assertSame(403, $r->status());
        self::assertSame('totp_invalid', $r->error());
        self::assertSame(404, $adminHttp->get("/admin/research/exports/{$extraction['id']}/file")->status());
        self::assertContains($adminHttp->get("/admin/research/exports/{$extraction['id']}/download")->status(), [404, 405]);
        self::assertSame(403, $this->client()->actingAs($veto)->post("/admin/research/exports/{$extraction['id']}/download", ['code' => '123456'])->status());

        $r = $adminHttp->post("/admin/research/exports/{$extraction['id']}/download", ['code' => $code()]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('vetnutri-research-dataset', $r->json()['format']);
        self::assertSame($extraction['sha256'], $r->header('X-Content-SHA256'));
        self::assertSame($extraction['sha256'], hash('sha256', $r->body()), 'fichier rendu tel quel');
        self::assertSame('no-store', $r->header('Cache-Control'));
        $entree = $this->app->adminLog()->list()[0];
        self::assertSame('research_download', $entree['action']);
        self::assertSame($extraction['id'], $entree['targetId']);

        // Transmission notée ; le journal web ne rend ni destinataire ni contenu.
        $transmission = ['recipient' => 'Dr Chercheur, INRAE', 'commitmentRef' => 'ENG-2026-001', 'commitmentDate' => '2026-12-10'];
        self::assertSame(422, $adminHttp->post("/admin/research/exports/{$extraction['id']}/transmissions", ['commitmentDate' => '2027-06-01', 'code' => $code()] + $transmission)->status());
        self::assertSame(404, $adminHttp->post('/admin/research/exports/' . Uuid::v4() . '/transmissions', $transmission + ['code' => $code()])->status());
        $r = $adminHttp->post("/admin/research/exports/{$extraction['id']}/transmissions", $transmission + ['code' => $code()]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame($extraction['id'], $r->json()['transmission']['exportId']);

        self::assertSame(403, $this->client()->actingAs($veto)->get('/admin/research/exports')->status());
        self::assertSame(403, $this->client()->actingAs($admin)->get('/admin/research/exports')->status());
        $journal = $adminHttp->get('/admin/research/exports');
        self::assertSame(200, $journal->status(), $journal->body());
        self::assertTrue($journal->json()['webExport']);
        self::assertSame($extraction['id'], $journal->json()['exports'][0]['id']);
        self::assertSame('ENG-2026-001', $journal->json()['exports'][0]['transmissions'][0]['commitmentRef']);
        self::assertNull($journal->json()['exports'][0]['transmissions'][0]['recipient']);
        self::assertStringNotContainsString('Chercheur', $journal->body());
        self::assertStringNotContainsString('"animals":[', $journal->body());

        // Fichier modifié ou retiré du serveur : plus de téléchargement, sans chemin dans le message.
        file_put_contents($this->dossier . '/' . $extraction['file'], ' ', FILE_APPEND);
        $r = $adminHttp->post("/admin/research/exports/{$extraction['id']}/download", ['code' => $code()]);
        self::assertSame(409, $r->status());
        self::assertSame('file_altered', $r->error());
        unlink($this->dossier . '/' . $extraction['file']);
        $r = $adminHttp->post("/admin/research/exports/{$extraction['id']}/download", ['code' => $code()]);
        self::assertSame(410, $r->status());
        self::assertStringNotContainsString($this->dossier, $r->body());
    }

    public function testVoieWebFermeeParLaConfigurationEtCodesFauxLimites(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $demande = ['purpose' => 'Étude du rationnement des chiens adultes', 'species' => ['DOG']];

        // research.web_export à faux : ligne de commande seulement, même avec un bon code.
        $ferme = $this->createApp(['research' => ['export_dir' => $this->dossier, 'web_export' => false]]);
        $client = $this->client($ferme)->actingAs($admin, totpVerified: true);
        $this->clock->advance(30);
        $r = $client->post('/admin/research/exports', $demande + ['code' => Totp::code($secret, $this->clock->now()->getTimestamp())]);
        self::assertSame(403, $r->status());
        self::assertSame('research_web_disabled', $r->error());
        self::assertFalse($client->get('/admin/research/exports')->json()['webExport']);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM research_exports'));

        // Cinq codes faux en un quart d'heure : le suivant est refusé sans être essayé, même bon.
        $adminHttp = $this->client()->actingAs($admin, totpVerified: true);
        for ($i = 0; $i < 5; $i++) {
            self::assertSame(403, $adminHttp->post('/admin/research/exports', $demande + ['code' => '000000'])->status());
        }
        $this->clock->advance(30);
        $r = $adminHttp->post('/admin/research/exports', $demande + ['code' => Totp::code($secret, $this->clock->now()->getTimestamp())]);
        self::assertSame(429, $r->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM research_exports'));
    }

    public function testDossierDansLaRacineWebRefuse(): void
    {
        $app = $this->createApp(['research' => ['export_dir' => \VetNutri\App::rootDir() . '/public/research']]);
        try {
            $app->researchExporter()->dossier();
            self::fail('dossier public accepté');
        } catch (ResearchException $e) {
            self::assertSame('export_dir', $e->raison);
        } finally {
            @rmdir(\VetNutri\App::rootDir() . '/public/research');
        }
    }

    public function testTransmissionJournaliseeEtFichierIntact(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $exporteur = $this->app->researchExporter();
        $session = $this->authentifier($admin, $secret);
        $r = $exporteur->export($session, 'Étude du rationnement des chiens adultes', ['species' => ['DOG']]);

        $this->assertRefus('invalid_commitment', fn () => $exporteur->transmit($session, $r['exportId'], 'Dr Chercheur, INRAE', '', '2026-12-01'));
        $this->assertRefus('invalid_commitment', fn () => $exporteur->transmit($session, $r['exportId'], 'Dr Chercheur, INRAE', 'ENG-1', '2027-01-01'));
        $this->assertRefus('export_not_found', fn () => $exporteur->transmit($session, Uuid::v4(), 'Dr Chercheur, INRAE', 'ENG-1', '2026-12-01'));

        $t = $exporteur->transmit($session, $r['exportId'], 'Dr Chercheur, INRAE', 'ENG-2026-001', '2026-12-10');
        $ligne = $this->db()->fetchOne('SELECT * FROM research_export_transmissions WHERE id = ?', [$t['id']]);
        self::assertNotNull($ligne);
        self::assertStringNotContainsString('Chercheur', (string) $ligne['recipient_enc'], 'destinataire chiffré');
        self::assertSame('ENG-2026-001', $ligne['commitment_ref']);
        self::assertSame($admin->id, $ligne['transmitted_by']);
        self::assertSame('Dr Chercheur, INRAE', $exporteur->journal(true)[0]['transmissions'][0]['recipient']);
        self::assertNull($exporteur->journal(false)[0]['transmissions'][0]['recipient']);

        file_put_contents($r['file'], ' ', FILE_APPEND);
        $this->assertRefus('file_altered', fn () => $exporteur->transmit($session, $r['exportId'], 'Dr Chercheur, INRAE', 'ENG-2', '2026-12-10'));
        unlink($r['file']);
        $this->assertRefus('file_missing', fn () => $exporteur->transmit($session, $r['exportId'], 'Dr Chercheur, INRAE', 'ENG-2', '2026-12-10'));
    }

    public function testLigneDeCommande(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $veto = $this->createUser('v@example.org');

        [$code, $sortie, $erreurs] = $this->commande(['--admin', $veto->email, '--totp', '123456', '--purpose', 'Étude du rationnement des chiens adultes', '--species', 'DOG']);
        self::assertSame(ResearchCommand::REFUS, $code);
        self::assertStringContainsString('Refusé', $erreurs);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM research_exports'));

        [$code] = $this->commande(['--admin', $admin->email, '--purpose', 'Étude', '--species', 'DOG']);
        self::assertSame(ResearchCommand::REFUS, $code, 'sans code TOTP');

        $this->clock->advance(30);
        [$code, $sortie, $erreurs] = $this->commande(['--admin', $admin->email, '--totp', Totp::code($secret, $this->clock->now()->getTimestamp()), '--purpose', 'Étude du rationnement des chiens adultes', '--species', 'DOG,CAT', '--k', '7']);
        self::assertSame(ResearchCommand::OK, $code, $erreurs);
        self::assertStringContainsString('k = 7', $sortie);
        self::assertStringContainsString('espace_sans_accord', $sortie);
        $id = (string) $this->db()->fetchValue('SELECT id FROM research_exports');

        $this->clock->advance(30);
        [$code, $sortie, $erreurs] = $this->commande(['--admin', $admin->id, '--totp', Totp::code($secret, $this->clock->now()->getTimestamp()), '--transmission', $id, '--recipient', 'Dr Chercheur', '--commitment-ref', 'ENG-1', '--commitment-date', '2026-12-12']);
        self::assertSame(ResearchCommand::OK, $code, $erreurs);

        $this->clock->advance(30);
        [$code, $sortie] = $this->commande(['--admin', $admin->id, '--totp', Totp::code($secret, $this->clock->now()->getTimestamp()), '--list']);
        self::assertSame(ResearchCommand::OK, $code);
        self::assertStringContainsString('Dr Chercheur', $sortie);

        $this->clock->advance(30);
        [$code] = $this->commande(['--admin', $admin->id, '--totp', Totp::code($secret, $this->clock->now()->getTimestamp()), '--species', 'DOG', '--k', '3', '--purpose', 'Étude du rationnement des chiens adultes']);
        self::assertSame(ResearchCommand::ERREUR, $code, 'k < 5 refusé');
        [$code] = $this->commande(['--admin', $admin->id, '--inconnue', 'x']);
        self::assertSame(ResearchCommand::ERREUR, $code);
    }

    // --- Outils ---------------------------------------------------------------------------

    private function personnel(User $user): string
    {
        return (string) $this->app->workspaces()->personalWorkspaceId($user->id);
    }

    private function accorder(HttpClient $client, string $ws): void
    {
        $r = $client->put("/workspaces/$ws/research/consent", ['granted' => true, 'policyVersion' => ResearchConsents::POLICY_VERSION]);
        self::assertSame(200, $r->status(), $r->body());
    }

    private function authentifier(User $admin, string $secret): \VetNutri\Research\AuthenticatedAdmin
    {
        // Pas suivant : le code de l'activation est déjà consommé (anti-rejeu).
        $this->clock->advance(30);
        return $this->app->researchExporter()->authenticate($admin->email, Totp::code($secret, $this->clock->now()->getTimestamp()));
    }

    private function assertRefus(string $raison, callable $action): void
    {
        try {
            $action();
            self::fail("refus $raison attendu");
        } catch (ResearchException $e) {
            self::assertSame($raison, $e->raison, $e->getMessage());
        }
    }

    /**
     * @param list<string> $arguments
     * @return array{0: int, 1: string, 2: string}
     */
    private function commande(array $arguments): array
    {
        $sortie = fopen('php://memory', 'w+');
        $erreurs = fopen('php://memory', 'w+');
        self::assertIsResource($sortie);
        self::assertIsResource($erreurs);
        $code = (new ResearchCommand($this->app, $sortie, $erreurs, static fn (): string => ''))->run($arguments);
        rewind($sortie);
        rewind($erreurs);
        return [$code, (string) stream_get_contents($sortie), (string) stream_get_contents($erreurs)];
    }

    /**
     * Animal (labrador mâle entier né en 2020), consultation avec compte rendu,
     * pesée, ration, lignes de ration ; envoyés par la synchronisation.
     *
     * @param array<string, mixed> $animal
     * @param list<string> $aliments
     */
    private function dossier(HttpClient $client, string $ws, array $animal = [], array $aliments = [], ?string $referentiel = null, string $date = '2025-01-13'): string
    {
        $a = $this->ligne('ANIMALS', $animal + [
            'uuid' => Uuid::v4(), 'nom' => 'Rex', 'ownerName' => 'M. Dupont', 'sexId' => 0, 'specieId' => 'DOG',
            'birthdate' => '2020-09-01', 'race' => 'Labrador Retriever', 'summary' => 'Chien de la clinique Arnaud',
        ]);
        $c = $this->ligne('CONSULTATIONS', [
            'uuid' => Uuid::v4(), 'idAnim' => $a['uuid'], 'date' => $date, 'observation' => 'Abattement', 'cRendu' => 'Insuffisance rénale',
            'objectConsult' => 'Contrôle clinique Arnaud', 'weight' => 12.5, 'idealWeight' => 11.0, 'BCS' => 6, 'typeConsultation' => 'STANDARD',
            'coefficientAjustement' => 1.0, 'referenceGeneraleId' => $referentiel,
        ]);
        $ration = $this->ligne('RATIONS', ['uuid' => Uuid::v4(), 'idConsult' => $c['uuid'], 'name' => 'Ration du soir', 'nomLibre' => 'Ration du soir', 'coef' => 1.0, 'actual' => true, 'description' => 'Régime clinique', 'poids' => 12.5]);
        $lignes = [['ANIMALS', $a], ['CONSULTATIONS', $c], ['WEIGHT', $this->ligne('WEIGHT', ['uuid' => Uuid::v4(), 'refAnimal' => $a['uuid'], 'date' => '2025-01-01', 'value' => 12.1])], ['RATIONS', $ration]];
        foreach ($aliments as $aliment) {
            $lignes[] = ['ALIMENTS', $this->ligne('ALIMENTS', ['uuid' => Uuid::v4(), 'refAlimUnif' => $aliment, 'refRation' => $ration['uuid'], 'quantity' => 150.0, 'refTarget' => 1])];
        }
        $this->envoyerOk($client, $ws, $lignes);
        return (string) $a['uuid'];
    }

    /** @param list<array{0: string, 1: array<string, mixed>}> $lignes */
    private function envoyerOk(HttpClient $client, string $ws, array $lignes): void
    {
        $r = $client->post("/workspaces/$ws/sync", ['changes' => array_map(
            static fn (array $l): array => ['table' => $l[0], 'row' => $l[1], 'baseRowVersion' => null],
            $lignes
        )]);
        self::assertSame(200, $r->status(), $r->body());
        foreach ($r->json()['results'] as $resultat) {
            self::assertSame('applied', $resultat['status'], json_encode($resultat, JSON_THROW_ON_ERROR));
        }
    }

    /**
     * @param array<string, mixed> $valeurs
     * @return array<string, mixed>
     */
    private function ligne(string $table, array $valeurs): array
    {
        $ligne = [];
        foreach (RoomTables::TABLES[$table]['columns'] as $nom => $colonne) {
            $ligne[$nom] = array_key_exists($nom, $valeurs) ? $valeurs[$nom] : ($colonne['nullable'] ? null : match ($colonne['type']) {
                'bool' => false,
                'int', 'bigint' => 0,
                'double' => 0.0,
                default => '',
            });
        }
        return $ligne;
    }

    /**
     * Fiche de la base partagée insérée directement (comme une publication).
     *
     * @param array<string, mixed> $ligne
     * @return array<string, mixed>
     */
    private function insererPartage(string $table, array $ligne): array
    {
        $valeurs = array_map(static fn (mixed $v): mixed => is_bool($v) ? (int) $v : $v, $ligne);
        $this->db()->insert($table, $valeurs + [
            'workspace_id' => null, 'workspace_scope' => '', 'created_at' => '2026-12-01 00:00:00', 'updated_at' => '2026-12-01 00:00:00',
            'row_version' => 1, 'deleted' => 0, 'server_revision' => 1,
        ]);
        return $ligne;
    }
}
