<?php

declare(strict_types=1);

/*
 * Espaces de travail et membres (compte actif exigé).
 *
 *   GET    /workspaces                          espaces dont on est membre (avec son rôle)
 *   POST   /workspaces {type,name,coordonnees?} crée un cabinet ou une école (créateur responsable) ;
 *                                               réservé aux administrateurs du site quand
 *                                               workspaces.require_validation est vrai (défaut) :
 *                                               403 workspace_validation_required sinon
 *   GET    /workspaces/{id}/logo                logo de l'espace {logo: {mime,data,updatedAt}|null} (tout membre)
 *   PUT    /workspaces/{id}/logo {data}         pose le logo (PNG ou JPEG base64, 300 Ko ; responsable)
 *   DELETE /workspaces/{id}/logo                retire le logo → 204 (responsable)
 *   GET    /workspace-requests                  mes demandes de création d'une organisation
 *   POST   /workspace-requests {type,name,message?}  dépose une demande → 201 (en attente)
 *   DELETE /workspace-requests/{id}             retire une demande en attente → 204
 *   GET    /workspaces/{id}                     un espace (tout membre)
 *   PATCH  /workspaces/{id} {name?,coordonnees?} nom, coordonnées (responsable)
 *   GET    /workspaces/{id}/consultations/authors?animalId=…  auteur de chaque consultation (tout membre)
 *   GET    /workspaces/{id}/overview            nombres de l'espace {overview} (responsable)
 *   GET    /workspaces/{id}/log?before=id       journal de l'espace {entries}, 50 par page (responsable)
 *   GET    /workspaces/{id}/members             membres (tout membre)
 *   PATCH  /workspaces/{id}/members/{userId} {role}  rôle d'un membre (responsable)
 *   DELETE /workspaces/{id}/members/{userId}    retrait (responsable) ou départ (soi-même)
 *
 * Toutes les routes d'un espace passent d'abord par Access : l'identité vient
 * de la session, un non-membre reçoit 404. Les règles (jamais zéro
 * responsable, espace personnel non partageable) sont tenues par
 * WorkspaceService.
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Workspace\Role;
use VetNutri\Workspace\WorkspaceService;
use VetNutri\Workspace\WorkspaceType;

return static function (Router $r): void {
    /**
     * Coordonnées du corps JSON : objet (adresse, téléphone…) ou absentes (null).
     *
     * @return array<string, mixed>|null
     */
    $coordonnees = static function (Request $req): ?array {
        $valeur = $req->json()['coordonnees'] ?? null;
        if ($valeur === null) {
            return null;
        }
        if (!is_array($valeur) || ($valeur !== [] && array_is_list($valeur))) {
            throw ApiException::validation('Les coordonnées doivent être un objet JSON.', 'coordonnees');
        }
        return $valeur;
    };

    $r->get('/workspaces', static function (Request $req, App $app): array {
        return ['workspaces' => $app->workspaces()->listForUser($req->requireUser()->id)];
    });

    $r->post('/workspaces', static function (Request $req, App $app) use ($coordonnees): Response {
        $type = (string) $req->enum('type', WorkspaceType::SHARED);
        $nom = (string) $req->string('name', true, 200);
        $corps = $coordonnees($req);
        $user = $req->requireUser();
        // Une organisation passe par une demande validée par un administrateur.
        if ($app->config()->bool('workspaces.require_validation', true) && !$user->isAdmin()) {
            throw ApiException::forbidden(
                'workspace_validation_required',
                'La création d\'un cabinet ou d\'une école passe par une demande validée par un administrateur.'
            );
        }
        $espace = $app->workspaces()->create($user->id, $type, $nom, $corps);
        return Response::json($espace, 201);
    });

    $r->get('/workspace-requests', static function (Request $req, App $app): array {
        return ['requests' => $app->workspaceRequests()->listForUser($req->requireUser()->id)];
    });

    $r->post('/workspace-requests', static function (Request $req, App $app): Response {
        $type = (string) $req->enum('type', WorkspaceType::SHARED);
        $nom = (string) $req->string('name', true, 200);
        $message = $req->string('message', false, 2000);
        // Une demande déposée puis retirée en boucle n'occupe pas la file de l'administration.
        if (!$app->rateLimiter()->reserve('workspace_request', $req->requireUser()->id, 10, 86400)) {
            throw ApiException::tooManyRequests(3600, 'Trop de demandes aujourd\'hui. Réessayez demain.');
        }
        return Response::json($app->workspaceRequests()->create($req->requireUser()->id, $type, $nom, $message), 201);
    });

    $r->delete('/workspace-requests/{id}', static function (Request $req, App $app): null {
        $app->workspaceRequests()->cancel($req->requireUser()->id, $req->param('id'));
        return null;
    });

    $r->get('/workspaces/{id}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return $app->workspaces()->get($membre->workspaceId) + ['role' => $membre->role];
    });

    $r->patch('/workspaces/{id}', static function (Request $req, App $app) use ($coordonnees): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $nom = $req->string('name', false, 200);
        $coord = $coordonnees($req);
        if ($nom === null && $coord === null) {
            throw ApiException::validation('Rien à modifier (name ou coordonnees attendu).');
        }
        return $app->db()->transaction(static function () use ($app, $membre, $nom, $coord): array {
            $espace = $app->workspaces()->update($membre->workspaceId, $nom, $coord);
            $app->workspaceLog()->record($membre->workspaceId, $membre->userId, 'workspace_update', null, ['name' => $nom !== null, 'coordonnees' => $coord !== null]);
            return $espace + ['role' => $membre->role];
        });
    });

    // Logo de l'espace, en tête des comptes rendus et ordonnances : lu par tout membre, posé ou retiré
    // par un responsable (comme les coordonnées).
    $r->get('/workspaces/{id}/logo', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return ['logo' => $app->workspaces()->logo($membre->workspaceId)];
    });
    $r->put('/workspaces/{id}/logo', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $data = $req->json()['data'] ?? null;
        if (!is_string($data) || strlen($data) > 2 * WorkspaceService::LOGO_MAX) {
            throw ApiException::validation('Image attendue (base64, 300 Ko au plus).', 'data');
        }
        $logo = $app->workspaces()->setLogo($membre->workspaceId, $data);
        $app->workspaceLog()->record($membre->workspaceId, $membre->userId, 'logo_set');
        return ['logo' => $logo];
    });
    $r->delete('/workspaces/{id}/logo', static function (Request $req, App $app): null {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $app->workspaces()->deleteLogo($membre->workspaceId);
        $app->workspaceLog()->record($membre->workspaceId, $membre->userId, 'logo_remove');
        return null;
    });

    // Qui a créé et modifié en dernier chaque consultation d'un animal (tout membre).
    $r->get('/workspaces/{id}/consultations/authors', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        $animal = $req->query('animalId');
        if ($animal === null || $animal === '' || strlen($animal) > 191) {
            throw ApiException::validation('Le paramètre « animalId » est obligatoire.', 'animalId');
        }
        return ['consultations' => $app->workspaces()->consultationAuthors($membre->workspaceId, $animal)];
    });

    // Vue d'ensemble et journal de l'espace : ses responsables seulement.
    $r->get('/workspaces/{id}/overview', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        return ['overview' => $app->workspaceOverview()->of($membre->workspaceId)];
    });

    $r->get('/workspaces/{id}/log', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $avant = $req->query('before');
        if ($avant !== null && !preg_match('/^\d{1,18}$/', $avant)) {
            throw ApiException::validation('Le paramètre « before » doit être un entier.', 'before');
        }
        return ['entries' => $app->workspaceLog()->list($membre->workspaceId, 50, $avant === null ? null : (int) $avant)];
    });

    $r->get('/workspaces/{id}/members', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return ['members' => $app->workspaces()->members($membre->workspaceId)];
    });

    $r->patch('/workspaces/{id}/members/{userId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $role = (string) $req->enum('role', Role::ALL);
        $modifie = $app->workspaces()->changeRole($membre->workspaceId, $req->param('userId'), $role, $membre->userId);
        return ['userId' => $modifie->userId, 'role' => $modifie->role];
    });

    $r->delete('/workspaces/{id}/members/{userId}', static function (Request $req, App $app): null {
        $moi = $req->requireUser()->id;
        $cible = $req->param('userId');
        // Quitter l'espace : tout membre ; retirer quelqu'un d'autre : responsable.
        $membre = $app->access()->requireForRequest($req, $req->param('id'), $cible === $moi ? [] : Role::MANAGERS);
        $app->workspaces()->removeMember($membre->workspaceId, $cible, $moi);
        return null;
    });
};
