<?php

declare(strict_types=1);

/*
 * Espaces de travail et membres (compte actif exigé).
 *
 *   GET    /workspaces                          espaces dont on est membre (avec son rôle)
 *   POST   /workspaces {type,name,coordonnees?} crée un cabinet ou une école (créateur responsable)
 *   GET    /workspaces/{id}                     un espace (tout membre)
 *   PATCH  /workspaces/{id} {name?,coordonnees?} nom, coordonnées (responsable)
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
        $espace = $app->workspaces()->create($req->requireUser()->id, $type, $nom, $coordonnees($req));
        return Response::json($espace, 201);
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
        return $app->workspaces()->update($membre->workspaceId, $nom, $coord) + ['role' => $membre->role];
    });

    $r->get('/workspaces/{id}/members', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return ['members' => $app->workspaces()->members($membre->workspaceId)];
    });

    $r->patch('/workspaces/{id}/members/{userId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $role = (string) $req->enum('role', Role::ALL);
        $modifie = $app->workspaces()->changeRole($membre->workspaceId, $req->param('userId'), $role);
        return ['userId' => $modifie->userId, 'role' => $modifie->role];
    });

    $r->delete('/workspaces/{id}/members/{userId}', static function (Request $req, App $app): null {
        $moi = $req->requireUser()->id;
        $cible = $req->param('userId');
        // Quitter l'espace : tout membre ; retirer quelqu'un d'autre : responsable.
        $membre = $app->access()->requireForRequest($req, $req->param('id'), $cible === $moi ? [] : Role::MANAGERS);
        $app->workspaces()->removeMember($membre->workspaceId, $cible);
        return null;
    });
};
