<?php

declare(strict_types=1);

/*
 * Notation d'examen en ligne (compte actif exigé). Conception : docs/NOTATION_EXAMEN_EN_LIGNE.tex.
 *
 * Enseignant (membre de l'école ; Access::require d'abord, non-membre : 404) :
 *   GET    /workspaces/{id}/exams                       examens de l'école (tout membre)
 *   POST   /workspaces/{id}/exams                       crée un examen (école ; vétérinaire, responsable) → 201
 *   GET    /workspaces/{id}/exams/{examId}              un examen (tout membre)
 *   PATCH  /workspaces/{id}/exams/{examId}              modifie, publie, clôt (rowVersion facultatif)
 *   DELETE /workspaces/{id}/exams/{examId}              supprime un examen sans copie
 *   GET    /workspaces/{id}/exams/{examId}/submissions[?withCopies=1[&offset=n]] (nextOffset : page suivante)
 *                                                      copies rendues, identité des étudiants (et copies)
 *   PUT    /workspaces/{id}/exams/{examId}/results {results}   notes des copies (non publiées), chacune avec la
 *                                                      remise notée (attempt) → {saved, outdated, exam}
 *   POST   /workspaces/{id}/exams/{examId}/results/publish     publie les notes (examen clos ou clôture passée)
 *   DELETE /workspaces/{id}/exams/{examId}/results/publish     dépublie
 *   GET    /workspaces/{id}/students                    étudiants inscrits (vétérinaire, responsable)
 *   DELETE /workspaces/{id}/students/{userId}           désinscrit un étudiant (responsable)
 *   POST   /workspaces/{id}/students/remove {userIds}   désinscrit une promotion (responsable) → {removed}
 *   GET    /workspaces/{id}/student-groups              groupes d'étudiants (vétérinaire, responsable)
 *   POST   /workspaces/{id}/student-groups {name}       crée un groupe (responsable, comme les suivantes) → 201
 *   PATCH  /workspaces/{id}/student-groups/{groupId} {name}
 *   DELETE /workspaces/{id}/student-groups/{groupId}    409 si un examen non terminé lui est réservé
 *   POST   /workspaces/{id}/student-groups/{groupId}/students {add?, remove?}   comptes ajoutés, retirés
 *
 * Étudiant (inscrit par une clé d'invitation « etudiant » ; aucun accès à l'espace de l'école) :
 *   GET    /student/schools                             écoles où le compte est inscrit
 *   PATCH  /student/schools/{id} {studentNumber}        son numéro d'étudiant
 *   DELETE /student/schools/{id}                        quitte l'école
 *   GET    /student/exams                               examens publiés ou clos de ses écoles, sa remise, sa note publiée
 *   GET    /student/exams/{examId}
 *   POST   /student/exams/{examId}/submission {copy, studentNumber?}   rend (ou remplace) sa copie
 */

use VetNutri\App;
use VetNutri\Exam\SchoolStudents;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Workspace\Role;
use VetNutri\Workspace\WorkspaceType;

return static function (Router $r): void {
    /** @return array<string, mixed> champs de l'examen présents dans le corps */
    $saisie = static function (Request $req): array {
        $corps = $req->json();
        return array_intersect_key($corps, array_flip(['examCode', 'exerciseCode', 'title', 'instructions', 'opensAt', 'closesAt', 'status', 'groupIds']));
    };

    $r->get('/workspaces/{id}/exams', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return ['exams' => $app->exams()->listForWorkspace($membre->workspaceId)];
    });

    $r->post('/workspaces/{id}/exams', static function (Request $req, App $app) use ($saisie): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        if ($membre->workspaceType !== WorkspaceType::ECOLE) {
            throw ApiException::forbidden('not_a_school', 'Les examens en ligne se publient dans un espace de type école.');
        }
        return Response::json($app->exams()->create($membre->workspaceId, $membre->userId, $saisie($req)), 201);
    });

    $r->get('/workspaces/{id}/exams/{examId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return $app->exams()->get($membre->workspaceId, $req->param('examId'));
    });

    $r->patch('/workspaces/{id}/exams/{examId}', static function (Request $req, App $app) use ($saisie): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        $champs = $saisie($req);
        if ($champs === []) {
            throw ApiException::validation('Rien à modifier.');
        }
        $version = $req->int('rowVersion', false, 1);
        return $app->exams()->update($membre->workspaceId, $req->param('examId'), $membre->userId, $champs, $version);
    });

    $r->delete('/workspaces/{id}/exams/{examId}', static function (Request $req, App $app): null {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        $app->exams()->delete($membre->workspaceId, $req->param('examId'));
        return null;
    });

    $r->get('/workspaces/{id}/exams/{examId}/submissions', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        $avecCopies = in_array($req->query('withCopies'), ['1', 'true'], true);
        $offset = $req->query('offset');
        if ($offset !== null && !preg_match('/^\d{1,6}$/', $offset)) {
            throw ApiException::validation('Le paramètre « offset » doit être un entier.', 'offset');
        }
        return $app->exams()->submissions($membre->workspaceId, $req->param('examId'), $avecCopies, (int) $offset);
    });

    $r->put('/workspaces/{id}/exams/{examId}/results', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        $bilan = $app->exams()->saveResults($membre->workspaceId, $req->param('examId'), $membre->userId, $req->json()['results'] ?? null);
        return $bilan + ['exam' => $app->exams()->get($membre->workspaceId, $req->param('examId'))];
    });

    $r->post('/workspaces/{id}/exams/{examId}/results/publish', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        return $app->exams()->publishResults($membre->workspaceId, $req->param('examId'), $membre->userId, true);
    });

    $r->delete('/workspaces/{id}/exams/{examId}/results/publish', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        return $app->exams()->publishResults($membre->workspaceId, $req->param('examId'), $membre->userId, false);
    });

    $r->get('/workspaces/{id}/students', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        $groupes = $app->studentGroups()->byStudent($membre->workspaceId);
        return ['students' => array_map(
            static fn (array $e): array => $e + ['groupIds' => $groupes[$e['userId']] ?? []],
            $app->schoolStudents()->studentsOf($membre->workspaceId)
        )];
    });

    $r->post('/workspaces/{id}/students/remove', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        return $app->db()->transaction(static function () use ($app, $membre, $req): array {
            $n = $app->schoolStudents()->removeMany($membre->workspaceId, $req->json()['userIds'] ?? null);
            if ($n > 0) {
                $app->workspaceLog()->record($membre->workspaceId, $membre->userId, 'student_unenroll', null, ['count' => $n]);
            }
            return ['removed' => $n];
        });
    });

    $r->get('/workspaces/{id}/student-groups', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        return ['groups' => $app->studentGroups()->list($membre->workspaceId)];
    });

    $r->post('/workspaces/{id}/student-groups', static function (Request $req, App $app): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        return Response::json($app->studentGroups()->create($membre->workspaceId, (string) $req->string('name', true, 200)), 201);
    });

    $r->patch('/workspaces/{id}/student-groups/{groupId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        return $app->studentGroups()->rename($membre->workspaceId, $req->param('groupId'), (string) $req->string('name', true, 200));
    });

    $r->delete('/workspaces/{id}/student-groups/{groupId}', static function (Request $req, App $app): null {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $app->studentGroups()->delete($membre->workspaceId, $req->param('groupId'));
        return null;
    });

    $r->post('/workspaces/{id}/student-groups/{groupId}/students', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $corps = $req->json();
        return $app->studentGroups()->change($membre->workspaceId, $req->param('groupId'), $corps['add'] ?? null, $corps['remove'] ?? null);
    });

    $r->delete('/workspaces/{id}/students/{userId}', static function (Request $req, App $app): null {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $app->db()->transaction(static function () use ($app, $membre, $req): void {
            $app->schoolStudents()->remove($membre->workspaceId, $req->param('userId'));
            $app->workspaceLog()->record($membre->workspaceId, $membre->userId, 'student_remove', $req->param('userId'));
        });
        return null;
    });

    // --- Étudiant ---------------------------------------------------------------------------

    $r->get('/student/schools', static function (Request $req, App $app): array {
        return ['schools' => $app->schoolStudents()->schoolsOf($req->requireUser()->id)];
    });

    $r->patch('/student/schools/{id}', static function (Request $req, App $app): array {
        $userId = $req->requireUser()->id;
        $numero = $req->json()['studentNumber'] ?? null;
        if (!is_string($numero)) {
            throw ApiException::validation('Le champ « studentNumber » doit être un texte.', 'studentNumber');
        }
        $app->schoolStudents()->refresh($req->param('id'), $userId, SchoolStudents::validerNumero($numero));
        $ecole = array_values(array_filter(
            $app->schoolStudents()->schoolsOf($userId),
            static fn (array $e): bool => $e['workspaceId'] === $req->param('id')
        ));
        return $ecole[0];
    });

    $r->delete('/student/schools/{id}', static function (Request $req, App $app): null {
        $userId = $req->requireUser()->id;
        $app->schoolStudents()->requireEnrolled($req->param('id'), $userId);
        $app->schoolStudents()->remove($req->param('id'), $userId);
        return null;
    });

    $r->get('/student/exams', static function (Request $req, App $app): array {
        return ['exams' => $app->exams()->listForStudent($req->requireUser()->id)];
    });

    $r->get('/student/exams/{examId}', static function (Request $req, App $app): array {
        return $app->exams()->getForStudent($req->requireUser()->id, $req->param('examId'));
    });

    $r->post('/student/exams/{examId}/submission', static function (Request $req, App $app): array {
        $copie = $req->json()['copy'] ?? null;
        if (!is_string($copie) || $copie === '') {
            throw ApiException::validation('La copie (texte JSON) est obligatoire.', 'copy');
        }
        $numero = $req->json()['studentNumber'] ?? null;
        if ($numero !== null && !is_string($numero)) {
            throw ApiException::validation('Le champ « studentNumber » doit être un texte.', 'studentNumber');
        }
        return $app->exams()->submit($req->requireUser()->id, $req->param('examId'), $copie, $numero);
    });
};
