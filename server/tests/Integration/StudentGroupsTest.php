<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/** Groupes d'étudiants : examen réservé, clé de groupe, promotion désinscrite. */
final class StudentGroupsTest extends IntegrationTestCase
{
    private HttpClient $prof;
    private string $ecole;
    private User $lea;
    private User $tom;

    protected function setUp(): void
    {
        parent::setUp();
        $prof = $this->createUser('prof@example.org', displayName: 'Pr Lemaire', profession: 'enseignant');
        $this->prof = $this->client()->actingAs($prof);
        $this->ecole = (string) $this->app->workspaces()->create($prof->id, 'ecole', 'École du Lac')['id'];
        $this->lea = $this->createUser('lea@example.org', displayName: 'Léa', profession: 'etudiant');
        $this->tom = $this->createUser('tom@example.org', displayName: 'Tom', profession: 'etudiant');
        $this->app->schoolStudents()->enroll($this->ecole, $this->lea->id, null);
        $this->app->schoolStudents()->enroll($this->ecole, $this->tom->id, null);
    }

    private function url(string $suite): string
    {
        return "/workspaces/{$this->ecole}/$suite";
    }

    private function groupe(string $nom): string
    {
        $r = $this->prof->post($this->url('student-groups'), ['name' => $nom]);
        self::assertSame(201, $r->status(), $r->body());
        return (string) $r->json()['id'];
    }

    /** @return array<string, mixed> */
    private function examen(array $autres = []): array
    {
        $r = $this->prof->post($this->url('exams'), $autres + [
            'examCode' => 'E1', 'exerciseCode' => 'X1', 'title' => 'Chien obèse', 'status' => 'publie',
            'opensAt' => $this->clock->now()->modify('-1 hour')->format(DATE_ATOM),
            'closesAt' => $this->clock->now()->modify('+1 hour')->format(DATE_ATOM),
        ]);
        self::assertSame(201, $r->status(), $r->body());
        return $r->json();
    }

    /** @return list<string> */
    private function examensDe(User $u): array
    {
        return array_column($this->client()->actingAs($u)->get('/student/exams')->json()['exams'], 'id');
    }

    private static function copie(): string
    {
        return (string) json_encode(['animals' => [['uuid' => 'a', 'name' => 'Rex', 'consultations' => [['uuid' => 'c']]]]]);
    }

    public function testExamenReserveAUnGroupe(): void
    {
        $g = $this->groupe('A3 — TD 1');
        $r = $this->prof->post($this->url("student-groups/$g/students"), ['add' => [$this->lea->id, 'ffffffff-ffff-4fff-8fff-ffffffffffff']]);
        self::assertSame(1, $r->json()['students'], 'un compte non inscrit est ignoré');

        $libre = $this->examen();
        self::assertSame([false, []], [$libre['groupRestricted'], $libre['groupIds']]);
        $examen = $this->examen(['exerciseCode' => 'X2', 'groupIds' => [$g]]);
        self::assertSame([true, [$g]], [$examen['groupRestricted'], $examen['groupIds']]);

        self::assertEqualsCanonicalizing([$libre['id'], $examen['id']], $this->examensDe($this->lea));
        self::assertSame([$libre['id']], $this->examensDe($this->tom));
        $tom = $this->client()->actingAs($this->tom);
        self::assertSame(404, $tom->get("/student/exams/{$examen['id']}")->status());
        self::assertSame(404, $tom->post("/student/exams/{$examen['id']}/submission", ['copy' => self::copie()])->status());

        // Une modification sans groupIds garde la réservation
        $this->prof->patch($this->url("exams/{$examen['id']}"), ['title' => 'Autre']);
        self::assertSame([$g], $this->prof->get($this->url('exams'))->json()['exams'][0]['groupIds'] ?: $this->prof->get($this->url('exams'))->json()['exams'][1]['groupIds']);

        // Copie rendue puis groupe quitté : l'étudiante garde sa remise
        $lea = $this->client()->actingAs($this->lea);
        self::assertSame(200, $lea->post("/student/exams/{$examen['id']}/submission", ['copy' => self::copie()])->status());
        self::assertSame(409, $this->prof->delete($this->url("student-groups/$g"))->status(), 'examen en cours');
        $this->prof->post($this->url("student-groups/$g/students"), ['remove' => [$this->lea->id]]);
        self::assertContains($examen['id'], $this->examensDe($this->lea));
        $r = $lea->post("/student/exams/{$examen['id']}/submission", ['copy' => self::copie()]);
        self::assertSame([403, 'exam_group_restricted'], [$r->status(), $r->error()], 'sans pouvoir la remplacer');

        // Groupe supprimé une fois l'examen clos : l'examen ne s'ouvre pas à toute l'école
        $this->prof->patch($this->url("exams/{$examen['id']}"), ['status' => 'clos']);
        self::assertSame(204, $this->prof->delete($this->url("student-groups/$g"))->status());
        self::assertNotContains($examen['id'], $this->examensDe($this->tom));
        self::assertTrue($this->prof->get($this->url("exams/{$examen['id']}"))->json()['groupRestricted']);
        // Rouvert à tous à la demande de l'enseignant
        self::assertFalse($this->prof->patch($this->url("exams/{$examen['id']}"), ['groupIds' => []])->json()['groupRestricted']);
        self::assertContains($examen['id'], $this->examensDe($this->tom));
    }

    public function testDroitsNomsEtGroupeDUneAutreEcole(): void
    {
        $g = $this->groupe('TD 1');
        self::assertSame(409, $this->prof->post($this->url('student-groups'), ['name' => ' td 1 '])->status());
        self::assertSame('TD 2', $this->prof->patch($this->url("student-groups/$g"), ['name' => 'TD 2'])->json()['name']);
        self::assertStringNotContainsString('TD 2', (string) $this->db()->fetchValue('SELECT name_enc FROM student_groups'));

        $enseignant = $this->createUser('ens@example.org', profession: 'enseignant');
        $this->app->workspaces()->addMember($this->ecole, $enseignant->id, 'veterinaire');
        $http = $this->client()->actingAs($enseignant);
        self::assertSame(200, $http->get($this->url('student-groups'))->status());
        self::assertSame(403, $http->post($this->url('student-groups'), ['name' => 'X'])->status());
        self::assertSame(403, $http->post($this->url('students/remove'), ['userIds' => [$this->lea->id]])->status());
        self::assertSame(404, $this->client()->actingAs($this->lea)->get($this->url('student-groups'))->status());

        $autre = $this->createUser('autre@example.org', profession: 'enseignant');
        $autreEcole = (string) $this->app->workspaces()->create($autre->id, 'ecole', 'Autre')['id'];
        $etranger = $this->app->studentGroups()->create($autreEcole, 'Ailleurs')['id'];
        self::assertSame(422, $this->prof->post($this->url('exams'), [
            'examCode' => 'E', 'exerciseCode' => 'X', 'title' => 'T', 'groupIds' => [$etranger],
            'opensAt' => '2026-12-13T08:00:00Z', 'closesAt' => '2026-12-13T18:00:00Z',
        ])->status());
        self::assertSame([], $this->prof->get($this->url('exams'))->json()['exams'], 'rien n\'est créé');
        self::assertSame(404, $this->prof->delete($this->url("student-groups/$etranger"))->status());
        $clinique = (string) $this->app->workspaces()->create($autre->id, 'cabinet', 'Clinique')['id'];
        self::assertSame(403, $this->client()->actingAs($autre)->post("/workspaces/$clinique/student-groups", ['name' => 'X'])->status());
    }

    public function testInvitationDansUnGroupePuisPromotionDesinscrite(): void
    {
        $g = $this->groupe('A3');
        $r = $this->prof->post($this->url('invitations/batch'), [
            'emails' => ['lea@example.org', 'zoe@example.org'], 'groupId' => $g,
            'expiresAt' => $this->clock->now()->modify('+30 days')->format(DATE_ATOM),
        ]);
        self::assertSame(['enrolled', 'sent'], array_column($r->json()['results'], 'status'));
        $zoe = $this->createUser('zoe@example.org', displayName: 'Zoé', profession: 'etudiant');
        self::assertSame(1, preg_match('/VN-[A-Z2-7-]+/', $this->mailer->sentTo('zoe@example.org')[0]->body, $m));
        self::assertSame(200, $this->client()->actingAs($zoe)->post('/invitations/redeem', ['key' => $m[0]])->status());

        $groupes = array_column($this->prof->get($this->url('students'))->json()['students'], 'groupIds', 'displayName');
        self::assertSame(['Léa' => [$g], 'Tom' => [], 'Zoé' => [$g]], $groupes);
        self::assertSame(['A3'], $this->client()->actingAs($zoe)->get('/account/export')->json()['schools'][0]['groups']);

        $r = $this->prof->post($this->url('students/remove'), ['userIds' => [$this->lea->id, $zoe->id]]);
        self::assertSame(2, $r->json()['removed'], $r->body());
        self::assertSame(['Tom'], array_column($this->prof->get($this->url('students'))->json()['students'], 'displayName'));
        self::assertSame(0, $this->prof->get($this->url('student-groups'))->json()['groups'][0]['students']);
        $journal = $this->prof->get($this->url('log'))->json()['entries'][0];
        self::assertSame(['student_unenroll', 2], [$journal['action'], $journal['details']['count']]);
        self::assertSame(422, $this->prof->post($this->url('students/remove'), ['userIds' => 'tous'])->status());
    }
}
