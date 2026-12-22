<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * Notation d'examen en ligne : école, examens, inscription des étudiants par clé, remise des
 * copies, notes et publication ; contrôle d'accès (étudiant, enseignant d'une autre école,
 * clôture, publication, espace personnel de l'étudiant) et chiffrement.
 */
final class ExamensTest extends IntegrationTestCase
{
    private User $enseignant;
    private User $etudiant;
    private string $ecoleId;
    private HttpClient $prof;
    private HttpClient $eleve;

    protected function setUp(): void
    {
        parent::setUp();
        $this->enseignant = $this->createUser('prof@example.org', User::STATUS_ACTIVE, 'Pr Jeanne Lemaire', 'enseignant');
        $this->etudiant = $this->createUser('eleve@example.org', User::STATUS_ACTIVE, 'Paul Étudiant', 'etudiant');
        $this->prof = $this->client()->actingAs($this->enseignant);
        $r = $this->prof->post('/workspaces', ['type' => 'ecole', 'name' => 'École vétérinaire']);
        self::assertSame(201, $r->status());
        $this->ecoleId = (string) $r->json()['id'];
        $this->eleve = $this->client()->actingAs($this->etudiant);
    }

    // --- Outils -------------------------------------------------------------------------------

    private function cleEtudiants(?HttpClient $client = null, ?string $ecole = null): string
    {
        $r = ($client ?? $this->prof)->post('/workspaces/' . ($ecole ?? $this->ecoleId) . '/invitations', [
            'role' => 'etudiant',
            'expiresAt' => $this->clock->now()->modify('+30 days')->format('Y-m-d\TH:i:s\Z'),
            'maxUses' => 100,
        ]);
        self::assertSame(201, $r->status(), $r->body());
        return (string) $r->json()['key'];
    }

    private function inscrire(HttpClient $client, string $cle): void
    {
        $r = $client->post('/invitations/redeem', ['key' => $cle]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('etudiant', $r->json()['workspace']['role']);
    }

    /** @return array<string, mixed> examen créé */
    private function examen(array $autres = []): array
    {
        $r = $this->prof->post("/workspaces/{$this->ecoleId}/exams", $autres + [
            'examCode' => 'EXAM-2026',
            'exerciseCode' => 'CHIEN-OBESE',
            'title' => 'Chien obèse',
            'instructions' => "Établir une ration d'amaigrissement.\nDeux rations au plus.",
            'opensAt' => '2026-12-13T08:00:00Z',
            'closesAt' => '2026-12-13T18:00:00Z',
            'status' => 'publie',
        ]);
        self::assertSame(201, $r->status(), $r->body());
        return $r->json();
    }

    private static function copie(string $nom = 'Rex', string $proprietaire = 'M. Dupont'): string
    {
        return (string) json_encode([
            'version' => '1',
            'generatedAtEpochMs' => 0,
            'animals' => [[
                'uuid' => '11111111-1111-4111-8111-111111111111',
                'name' => $nom,
                'ownerName' => $proprietaire,
                'consultations' => [['uuid' => '22222222-2222-4222-8222-222222222222', 'rations' => []]],
            ]],
        ], JSON_UNESCAPED_UNICODE);
    }

    private function rendre(string $examId, ?HttpClient $client = null, string $nom = 'Rex', ?string $numero = 'E123'): \VetNutri\Tests\Support\TestResponse
    {
        return ($client ?? $this->eleve)->post("/student/exams/$examId/submission",
            ['copy' => self::copie($nom)] + ($numero === null ? [] : ['studentNumber' => $numero]));
    }

    /** Clôture manuelle de l'examen (la publication des notes attend la clôture). */
    private function clore(array $examen): void
    {
        $r = $this->prof->patch("/workspaces/{$this->ecoleId}/exams/{$examen['id']}", ['status' => 'clos']);
        self::assertSame(200, $r->status(), $r->body());
    }

    // --- Parcours -----------------------------------------------------------------------------

    public function testParcoursCompletDeLExamen(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $examen = $this->examen();
        self::assertTrue($examen['open']);
        self::assertSame(0, $examen['submissions']);

        // L'étudiant voit l'examen ouvert de son école, sans remise ni note.
        $r = $this->eleve->get('/student/exams');
        self::assertSame(200, $r->status());
        self::assertCount(1, $r->json()['exams']);
        $vu = $r->json()['exams'][0];
        self::assertSame('École vétérinaire', $vu['schoolName']);
        self::assertSame('EXAM-2026', $vu['examCode']);
        self::assertTrue($vu['open']);
        self::assertNull($vu['submission']);
        self::assertNull($vu['result']);

        // Remise puis nouvelle remise : la dernière remplace la précédente.
        self::assertSame(200, $this->rendre($examen['id'], nom: 'Rex')->status());
        $this->clock->advance(60);
        $r = $this->rendre($examen['id'], nom: 'Rex (corrigé)', numero: 'E-2026-042');
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(2, $r->json()['submission']['attempt']);
        self::assertSame('Rex (corrigé)', $r->json()['submission']['animalName']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM exam_submissions'));

        // L'enseignant récupère la copie et l'identité de l'étudiant.
        $r = $this->prof->get("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/submissions?withCopies=1");
        self::assertSame(200, $r->status());
        $copies = $r->json()['submissions'];
        self::assertCount(1, $copies);
        self::assertSame('Paul Étudiant', $copies[0]['displayName']);
        self::assertSame('eleve@example.org', $copies[0]['email']);
        self::assertSame('E-2026-042', $copies[0]['studentNumber']);
        self::assertSame(self::copie('Rex (corrigé)'), $copies[0]['copy']);
        $sansCopie = $this->prof->get("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/submissions");
        self::assertArrayNotHasKey('copy', $sansCopie->json()['submissions'][0]);

        // Notes enregistrées : invisibles de l'étudiant avant la publication.
        $r = $this->prof->request('PUT', "/workspaces/{$this->ecoleId}/exams/{$examen['id']}/results", ['results' => [[
            'submissionId' => $copies[0]['id'], 'attempt' => 2, 'score' => 14.5, 'maxScore' => 20,
            'detail' => [['label' => 'Densité énergétique', 'points' => 5, 'maxPoints' => 5, 'ok' => true]],
            'comment' => 'Bonne démarche.',
        ]]]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(1, $r->json()['saved']);
        self::assertSame(0, $r->json()['outdated']);
        $vu = $this->eleve->get("/student/exams/{$examen['id']}")->json();
        self::assertNull($vu['result']);
        self::assertFalse($vu['gradesPublished']);
        self::assertStringNotContainsString('14.5', $this->eleve->get('/student/exams')->body());

        // Publication : attend la clôture ; la note apparaît ensuite ; dépublication : elle disparaît.
        $r = $this->prof->post("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/results/publish");
        self::assertSame(409, $r->status());
        self::assertSame('exam_still_open', $r->error());
        $this->clore($examen);
        $r = $this->prof->post("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/results/publish");
        self::assertSame(200, $r->status());
        self::assertTrue($r->json()['gradesPublished']);
        $vu = $this->eleve->get("/student/exams/{$examen['id']}")->json();
        self::assertEquals(14.5, $vu['result']['score']);
        self::assertEquals(20, $vu['result']['maxScore']);
        self::assertSame('Densité énergétique', $vu['result']['detail'][0]['label']);
        self::assertSame('Bonne démarche.', $vu['result']['comment']);
        self::assertFalse($vu['result']['outdated']);

        self::assertSame(200, $this->prof->delete("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/results/publish")->status());
        self::assertNull($this->eleve->get("/student/exams/{$examen['id']}")->json()['result']);
    }

    public function testInscriptionDUnNouveauCompteAvecLaCleEtudiant(): void
    {
        $cle = $this->cleEtudiants();
        $client = $this->client();
        $r = $client->post('/auth/register', [
            'email' => 'nouvel-eleve@example.org', 'password' => 'Un mot de passe solide 2026',
            'displayName' => 'Léa Nouvelle', 'profession' => 'etudiant', 'invitationKey' => $cle,
            'acceptTerms' => true,
        ]);
        self::assertSame(201, $r->status(), $r->body());
        $messages = $this->mailer->sentTo('nouvel-eleve@example.org');
        self::assertSame(1, preg_match('/#jeton=([A-Za-z0-9_%-]+)/', $messages[array_key_last($messages)]->body, $m));
        $r = $client->post('/auth/verify-email', ['token' => rawurldecode($m[1])]);
        self::assertSame('active', $r->json()['status']);

        $id = (string) $this->db()->fetchValue('SELECT user_id FROM school_students');
        // Inscrit dans l'école, jamais membre de l'espace.
        self::assertSame(0, (int) $this->db()->fetchValue(
            'SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND user_id = ?', [$this->ecoleId, $id]));
        $etudiants = $this->prof->get("/workspaces/{$this->ecoleId}/students")->json()['students'];
        self::assertSame(['Léa Nouvelle'], array_column($etudiants, 'displayName'));
    }

    // --- Contrôle d'accès ---------------------------------------------------------------------

    public function testLEtudiantNAAucunAccesALEspaceDeLEcole(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $examen = $this->examen();
        $base = "/workspaces/{$this->ecoleId}";
        foreach ([
            $base, "$base/members", "$base/sync", "$base/exams", "$base/exams/{$examen['id']}",
            "$base/exams/{$examen['id']}/submissions", "$base/students", "$base/invitations", "$base/catalog/visible",
        ] as $chemin) {
            self::assertSame(404, $this->eleve->get($chemin)->status(), $chemin);
        }
        self::assertSame(404, $this->eleve->post("$base/sync", ['changes' => []])->status());
        self::assertSame(404, $this->eleve->request('PUT', "$base/exams/{$examen['id']}/results", ['results' => []])->status());
        self::assertSame(404, $this->eleve->post("$base/exams/{$examen['id']}/results/publish")->status());
        self::assertSame(404, $this->eleve->post("$base/exams", ['title' => 'x'])->status());
        // L'école n'apparaît pas dans ses espaces.
        $types = array_column($this->eleve->get('/workspaces')->json()['workspaces'], 'type');
        self::assertSame(['personal'], $types);
    }

    public function testLEtudiantNeVoitNiLesCopiesNiLesNotesDesAutres(): void
    {
        $cle = $this->cleEtudiants();
        $this->inscrire($this->eleve, $cle);
        $autre = $this->createUser('autre@example.org', User::STATUS_ACTIVE, 'Anne Autre', 'etudiant');
        $clientAutre = $this->client()->actingAs($autre);
        $this->inscrire($clientAutre, $cle);
        $examen = $this->examen();
        self::assertSame(200, $this->rendre($examen['id'], $clientAutre, 'Copie secrète d\'Anne')->status());
        self::assertSame(200, $this->rendre($examen['id'])->status());

        $copies = $this->prof->get("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/submissions")->json()['submissions'];
        $parNom = array_column($copies, 'id', 'displayName');
        $this->prof->request('PUT', "/workspaces/{$this->ecoleId}/exams/{$examen['id']}/results", ['results' => [
            ['submissionId' => $parNom['Anne Autre'], 'attempt' => 1, 'score' => 17.25, 'maxScore' => 20],
            ['submissionId' => $parNom['Paul Étudiant'], 'attempt' => 1, 'score' => 9, 'maxScore' => 20],
        ]]);
        $this->clore($examen);
        self::assertSame(200, $this->prof->post("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/results/publish")->status());

        foreach (['/student/exams', "/student/exams/{$examen['id']}"] as $chemin) {
            $corps = $this->eleve->get($chemin)->body();
            self::assertStringNotContainsString('Anne', $corps, $chemin);
            self::assertStringNotContainsString('17.25', $corps, $chemin);
            self::assertStringNotContainsString($parNom['Anne Autre'], $corps, $chemin);
        }
        self::assertEquals(9, $this->eleve->get("/student/exams/{$examen['id']}")->json()['result']['score']);
    }

    public function testUnEnseignantDUneAutreEcoleEstRefuse(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $examen = $this->examen();
        $this->rendre($examen['id']);
        $autreProf = $this->createUser('autre-prof@example.org', User::STATUS_ACTIVE, 'Pr Autre', 'enseignant');
        $client = $this->client()->actingAs($autreProf);
        $client->post('/workspaces', ['type' => 'ecole', 'name' => 'Autre école']);
        $base = "/workspaces/{$this->ecoleId}/exams/{$examen['id']}";
        self::assertSame(404, $client->get("/workspaces/{$this->ecoleId}/exams")->status());
        self::assertSame(404, $client->get($base)->status());
        self::assertSame(404, $client->get("$base/submissions?withCopies=1")->status());
        self::assertSame(404, $client->patch($base, ['status' => 'clos'])->status());
        self::assertSame(404, $client->post("$base/results/publish")->status());
        // Ni par la porte « étudiant » : il n'est pas inscrit.
        self::assertSame(404, $client->get("/student/exams/{$examen['id']}")->status());
        self::assertSame(404, $this->rendre($examen['id'], $client)->status());
        self::assertSame([], $client->get('/student/exams')->json()['exams']);
    }

    public function testRolesDeLEcole(): void
    {
        $examen = $this->examen();
        // Un assistant de l'école voit les examens mais pas les copies, et n'en crée pas.
        $assistant = $this->createUser('assistant@example.org');
        $this->app->workspaces()->addMember($this->ecoleId, $assistant->id, 'assistant');
        $client = $this->client()->actingAs($assistant);
        self::assertSame(200, $client->get("/workspaces/{$this->ecoleId}/exams")->status());
        self::assertSame(403, $client->get("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/submissions")->status());
        self::assertSame(403, $client->patch("/workspaces/{$this->ecoleId}/exams/{$examen['id']}", ['status' => 'clos'])->status());
        // Pas d'examen dans un cabinet, pas de clé « etudiant » hors d'une école.
        $cabinet = (string) $this->prof->post('/workspaces', ['type' => 'cabinet', 'name' => 'Clinique'])->json()['id'];
        $r = $this->prof->post("/workspaces/$cabinet/exams", ['title' => 'x']);
        self::assertSame(403, $r->status());
        self::assertSame('not_a_school', $r->error());
        $r = $this->prof->post("/workspaces/$cabinet/invitations", [
            'role' => 'etudiant', 'expiresAt' => '2027-01-01T00:00:00Z', 'maxUses' => 5,
        ]);
        self::assertSame(422, $r->status());
        // « etudiant » n'est jamais le rôle d'un membre.
        $r = $this->prof->patch("/workspaces/{$this->ecoleId}/members/{$assistant->id}", ['role' => 'etudiant']);
        self::assertSame(422, $r->status());
    }

    public function testRemiseRefuseeApresLaClotureOuAvantLOuverture(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $plusTard = $this->examen(['exerciseCode' => 'PLUS-TARD', 'opensAt' => '2026-12-14T08:00:00Z', 'closesAt' => '2026-12-14T10:00:00Z']);
        $r = $this->rendre($plusTard['id']);
        self::assertSame(409, $r->status());
        self::assertSame('exam_not_open', $r->error());

        $examen = $this->examen();
        self::assertSame(200, $this->rendre($examen['id'])->status());
        // Heure de clôture passée.
        $this->clock->advance(7 * 3600);
        // Sessions rouvertes (30 min d'inactivité au plus).
        $this->eleve->actingAs($this->etudiant);
        $this->prof->actingAs($this->enseignant);
        $r = $this->rendre($examen['id'], nom: 'Trop tard');
        self::assertSame(409, $r->status());
        self::assertSame('exam_closed', $r->error());
        self::assertFalse($this->eleve->get("/student/exams/{$examen['id']}")->json()['open']);

        // Clôture manuelle par l'enseignant, avec contrôle de version.
        $troisieme = $this->examen(['exerciseCode' => 'TROIS', 'closesAt' => '2026-12-20T18:00:00Z']);
        $r = $this->prof->patch("/workspaces/{$this->ecoleId}/exams/{$troisieme['id']}", ['status' => 'clos', 'rowVersion' => 99]);
        self::assertSame(409, $r->status());
        $r = $this->prof->patch("/workspaces/{$this->ecoleId}/exams/{$troisieme['id']}", ['status' => 'clos', 'rowVersion' => $troisieme['rowVersion']]);
        self::assertSame(200, $r->status());
        self::assertSame('exam_closed', $this->rendre($troisieme['id'])->error());

        // La copie rendue à temps reste, intacte.
        $copies = $this->prof->get("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/submissions")->json()['submissions'];
        self::assertSame('Rex', $copies[0]['animalName']);
        self::assertSame(1, $copies[0]['attempt']);
    }

    public function testExamenBrouillonInvisibleEtEtudiantNonInscrit(): void
    {
        $brouillon = $this->examen(['status' => 'brouillon']);
        // Non inscrit : rien.
        self::assertSame([], $this->eleve->get('/student/exams')->json()['exams']);
        self::assertSame(404, $this->rendre($brouillon['id'])->status());
        // Inscrit : le brouillon reste invisible.
        $this->inscrire($this->eleve, $this->cleEtudiants());
        self::assertSame([], $this->eleve->get('/student/exams')->json()['exams']);
        self::assertSame(404, $this->eleve->get("/student/exams/{$brouillon['id']}")->status());
        self::assertSame(404, $this->rendre($brouillon['id'])->status());
        // Une seconde inscription est refusée sans décompter la clé.
        $r = $this->eleve->post('/invitations/redeem', ['key' => $this->cleEtudiants()]);
        self::assertSame(409, $r->status());
        // Quitter l'école : plus d'examen.
        $this->prof->patch("/workspaces/{$this->ecoleId}/exams/{$brouillon['id']}", ['status' => 'publie']);
        self::assertCount(1, $this->eleve->get('/student/exams')->json()['exams']);
        self::assertSame(204, $this->eleve->delete("/student/schools/{$this->ecoleId}")->status());
        self::assertSame([], $this->eleve->get('/student/exams')->json()['exams']);
    }

    public function testLEspacePersonnelDeLEtudiantResteFermeALEnseignant(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $personnel = (string) $this->app->workspaces()->personalWorkspaceId($this->etudiant->id);
        foreach (["/workspaces/$personnel", "/workspaces/$personnel/sync", "/workspaces/$personnel/members", "/workspaces/$personnel/exams"] as $chemin) {
            self::assertSame(404, $this->prof->get($chemin)->status(), $chemin);
        }
        // La liste des étudiants ne révèle rien de son espace personnel.
        $etudiants = $this->prof->get("/workspaces/{$this->ecoleId}/students")->json()['students'];
        self::assertSame(['userId', 'displayName', 'email', 'studentNumber', 'enrolledAt', 'groupIds'], array_keys($etudiants[0]));
    }

    public function testCopiesRenduesParPages(): void
    {
        $cle = $this->cleEtudiants();
        $this->inscrire($this->eleve, $cle);
        $examen = $this->examen();
        $this->rendre($examen['id'], nom: 'Premier');
        foreach (['deux', 'trois'] as $i => $nom) {
            $this->clock->advance(60);
            $client = $this->client()->actingAs($this->createUser("$nom@example.org", User::STATUS_ACTIVE, "Élève $nom", 'etudiant'));
            $this->inscrire($client, $cle);
            self::assertSame(200, $this->rendre($examen['id'], $client, nom: "Copie $nom", numero: 'E' . $i)->status());
        }
        $taille = (int) $this->db()->fetchValue('SELECT MAX(copy_bytes) FROM exam_submissions');
        $examens = $this->app->exams();

        // Sans les copies : toutes les remises, sans leur contenu.
        $liste = $examens->submissions($this->ecoleId, $examen['id'], false);
        self::assertCount(3, $liste['submissions']);
        self::assertNull($liste['nextOffset']);
        self::assertArrayNotHasKey('copy', $liste['submissions'][0]);

        // Avec les copies : pages bornées en volume, au moins une copie par page.
        $page = $examens->submissions($this->ecoleId, $examen['id'], true, 0, 2 * $taille);
        self::assertSame(['Premier', 'Copie deux'], array_column($page['submissions'], 'animalName'));
        self::assertSame(2, $page['nextOffset']);
        self::assertStringContainsString('Premier', $page['submissions'][0]['copy']);
        $page = $examens->submissions($this->ecoleId, $examen['id'], true, 2, 2 * $taille);
        self::assertSame(['Copie trois'], array_column($page['submissions'], 'animalName'));
        self::assertNull($page['nextOffset']);
        $page = $examens->submissions($this->ecoleId, $examen['id'], true, 0, 1);
        self::assertCount(1, $page['submissions'], 'une copie au moins, même plus grosse que la page');
        self::assertSame(1, $page['nextOffset']);

        // Par la route : offset et nextOffset.
        $r = $this->prof->get("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/submissions?withCopies=1&offset=1");
        self::assertSame(200, $r->status());
        self::assertCount(2, $r->json()['submissions']);
        self::assertNull($r->json()['nextOffset']);
        self::assertSame(422, $this->prof->get("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/submissions?offset=x")->status());
    }

    public function testNumeroDEtudiantSansFormuleDeTableur(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $examen = $this->examen();
        foreach (['=HYPERLINK("https://exemple.test";"voir")', '+33123', '-1', '@SUM(A1)', "E1\t2"] as $numero) {
            $r = $this->rendre($examen['id'], numero: $numero);
            self::assertSame(422, $r->status(), $numero);
            self::assertSame('studentNumber', $r->json()['field']);
        }
        foreach (['E-2026-042', '2026/17', 'M2 VET.3', 'Élève 12'] as $numero) {
            self::assertSame(200, $this->rendre($examen['id'], numero: $numero)->status(), $numero);
        }
    }

    public function testCopiesEtIdentitesChiffrees(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $examen = $this->examen();
        $this->rendre($examen['id'], nom: 'Médor', numero: 'NUM-778899');
        $brut = json_encode($this->db()->fetchAll('SELECT * FROM exam_submissions'))
            . json_encode($this->db()->fetchAll('SELECT * FROM school_students'));
        foreach (['Médor', 'M. Dupont', 'NUM-778899', 'Paul', 'eleve@example.org'] as $clair) {
            self::assertStringNotContainsString($clair, (string) $brut, $clair);
            self::assertStringNotContainsString((string) json_encode($clair), (string) $brut, $clair);
        }
    }

    public function testValidations(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $examen = $this->examen();
        $base = "/workspaces/{$this->ecoleId}/exams";
        $r = $this->prof->post($base, ['examCode' => 'EXAM-2026', 'exerciseCode' => 'chien-obese', 'title' => 'Doublon',
            'opensAt' => '2026-12-13T08:00:00Z', 'closesAt' => '2026-12-14T08:00:00Z']);
        self::assertSame(409, $r->status(), 'mêmes identifiants (casse ignorée)');
        $r = $this->prof->post($base, ['examCode' => 'A', 'exerciseCode' => 'B', 'title' => 'T',
            'opensAt' => '2026-12-14T08:00:00Z', 'closesAt' => '2026-12-13T08:00:00Z']);
        self::assertSame('closesAt', $r->json()['field']);

        foreach (['pas du json', '{"animals":[]}', '{"animals":[{"uuid":"a","consultations":[]}]}', '[1]'] as $copie) {
            $r = $this->eleve->post("/student/exams/{$examen['id']}/submission", ['copy' => $copie]);
            self::assertSame(422, $r->status(), $copie);
        }
        $r = $this->eleve->post("/student/exams/{$examen['id']}/submission", ['copy' => str_repeat(' ', 4 * 1024 * 1024 + 1)]);
        self::assertSame(413, $r->status());

        $this->rendre($examen['id']);
        $r = $this->prof->request('PUT', "$base/{$examen['id']}/results", ['results' => [
            ['submissionId' => '33333333-3333-4333-8333-333333333333', 'attempt' => 1, 'score' => 1, 'maxScore' => 20],
        ]]);
        self::assertSame(422, $r->status(), 'copie d\'un autre examen');
        $id = $this->prof->get("$base/{$examen['id']}/submissions")->json()['submissions'][0]['id'];
        foreach ([null, 0, '1', 2] as $tentative) {
            $note = ['submissionId' => $id, 'score' => 1, 'maxScore' => 20] + ($tentative === null ? [] : ['attempt' => $tentative]);
            $r = $this->prof->request('PUT', "$base/{$examen['id']}/results", ['results' => [$note]]);
            self::assertSame(422, $r->status(), 'remise notée : ' . var_export($tentative, true));
        }
        self::assertSame(409, $this->prof->delete("$base/{$examen['id']}")->status(), 'examen avec copies');
        $vide = $this->examen(['exerciseCode' => 'VIDE']);
        self::assertSame(204, $this->prof->delete("$base/{$vide['id']}")->status());
    }

    public function testNoteDUneRemisePrecedenteSignalee(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $examen = $this->examen();
        $base = "/workspaces/{$this->ecoleId}/exams/{$examen['id']}";
        $this->rendre($examen['id']);
        // L'enseignant charge et note la remise 1…
        $id = $this->prof->get("$base/submissions")->json()['submissions'][0]['id'];
        // … l'étudiant rend une copie corrigée (remise 2) avant la clôture…
        $this->rendre($examen['id'], nom: 'Rex v2');
        // … et la note de la remise 1 est envoyée ensuite : elle reste celle de la remise 1.
        $r = $this->prof->request('PUT', "$base/results", ['results' => [
            ['submissionId' => $id, 'attempt' => 1, 'score' => 12, 'maxScore' => 20],
        ]]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(1, $r->json()['outdated']);
        $copie = $this->prof->get("$base/submissions")->json()['submissions'][0];
        self::assertTrue($copie['result']['outdated']);
        self::assertSame(1, $copie['result']['gradedAttempt']);
        $this->clore($examen);
        $this->prof->post("$base/results/publish");
        $resultat = $this->eleve->get("/student/exams/{$examen['id']}")->json()['result'];
        self::assertTrue($resultat['outdated']);
        self::assertSame(1, $resultat['gradedAttempt']);

        // Nouvelle notation de la remise 2 : à jour.
        $r = $this->prof->request('PUT', "$base/results", ['results' => [
            ['submissionId' => $id, 'attempt' => 2, 'score' => 15, 'maxScore' => 20],
        ]]);
        self::assertSame(0, $r->json()['outdated']);
        $resultat = $this->eleve->get("/student/exams/{$examen['id']}")->json()['result'];
        self::assertFalse($resultat['outdated']);
        self::assertEquals(15, $resultat['score']);
    }

    public function testNotesInvisiblesTantQueLExamenAccepteDesCopies(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $examen = $this->examen();
        $base = "/workspaces/{$this->ecoleId}/exams/{$examen['id']}";
        $this->rendre($examen['id']);
        $id = $this->prof->get("$base/submissions")->json()['submissions'][0]['id'];
        $this->prof->request('PUT', "$base/results", ['results' => [[
            'submissionId' => $id, 'attempt' => 1, 'score' => 11, 'maxScore' => 20,
            'detail' => [['label' => 'Critère secret', 'points' => 0, 'maxPoints' => 5, 'ok' => false]],
        ]]]);
        // Publication refusée pendant la période de remise.
        $r = $this->prof->post("$base/results/publish");
        self::assertSame(409, $r->status());
        self::assertSame('exam_still_open', $r->error());
        self::assertStringNotContainsString('Critère secret', $this->eleve->get('/student/exams')->body());

        // Après la clôture : publiée et visible.
        $this->clore($examen);
        self::assertSame(200, $this->prof->post("$base/results/publish")->status());
        self::assertEquals(11, $this->eleve->get("/student/exams/{$examen['id']}")->json()['result']['score']);
        self::assertStringContainsString('Critère secret', $this->eleve->get('/account/export')->body());

        // Examen rouvert après la publication : la note et le barème redeviennent invisibles.
        $r = $this->prof->patch($base, ['status' => 'publie']);
        self::assertSame(200, $r->status(), $r->body());
        $vu = $this->eleve->get("/student/exams/{$examen['id']}")->json();
        self::assertTrue($vu['open']);
        self::assertNull($vu['result']);
        self::assertFalse($vu['gradesPublished']);
        self::assertStringNotContainsString('Critère secret', $this->eleve->get('/student/exams')->body());
        // Même règle pour l'export du compte : il ne montre pas plus que la vue.
        self::assertStringNotContainsString('Critère secret', $this->eleve->get('/account/export')->body());
    }

    public function testLaCopieGardeSonAuteurApresLeDepartDeLEtudiant(): void
    {
        $this->inscrire($this->eleve, $this->cleEtudiants());
        $examen = $this->examen();
        $this->rendre($examen['id'], numero: 'E-777');
        // Le numéro changé ensuite ne modifie pas celui de la copie déjà rendue.
        self::assertSame(200, $this->eleve->patch("/student/schools/{$this->ecoleId}", ['studentNumber' => 'AUTRE'])->status());
        self::assertSame(204, $this->eleve->delete("/student/schools/{$this->ecoleId}")->status());

        $copie = $this->prof->get("/workspaces/{$this->ecoleId}/exams/{$examen['id']}/submissions")->json()['submissions'][0];
        self::assertFalse($copie['enrolled']);
        self::assertSame('Paul Étudiant', $copie['displayName']);
        self::assertSame('eleve@example.org', $copie['email']);
        self::assertSame('E-777', $copie['studentNumber']);
        // Identité figée chiffrée.
        $brut = (string) json_encode($this->db()->fetchAll('SELECT * FROM exam_submissions'));
        foreach (['Paul', 'eleve@example.org', 'E-777'] as $clair) {
            self::assertStringNotContainsString($clair, $brut, $clair);
        }
    }

    public function testLaCleEtudiantNeRevelePasLesCoordonneesDeLEcole(): void
    {
        $r = $this->prof->patch("/workspaces/{$this->ecoleId}", ['coordonnees' => ['adresse' => '7 avenue Bourgelat', 'telephone' => '0102030405']]);
        self::assertSame(200, $r->status(), $r->body());
        $r = $this->eleve->post('/invitations/redeem', ['key' => $this->cleEtudiants()]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(['id', 'type', 'name', 'role'], array_keys($r->json()['workspace']));
        self::assertSame('École vétérinaire', $r->json()['workspace']['name']);
        self::assertStringNotContainsString('Bourgelat', $r->body());
        // Un membre (clé de vétérinaire) reçoit toujours l'espace complet.
        $veto = $this->createUser('veto@example.org');
        $cle = $this->prof->post("/workspaces/{$this->ecoleId}/invitations", [
            'role' => 'veterinaire', 'expiresAt' => '2027-01-01T00:00:00Z', 'maxUses' => 1,
        ])->json()['key'];
        $r = $this->client()->actingAs($veto)->post('/invitations/redeem', ['key' => $cle]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertStringContainsString('Bourgelat', $r->body());
    }
}
