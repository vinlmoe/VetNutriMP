<?php

declare(strict_types=1);

/*
 * Clés d'invitation (compte actif exigé).
 *
 *   POST   /workspaces/{id}/invitations {role,expiresAt,maxUses}  crée une clé (responsable)
 *   GET    /workspaces/{id}/invitations                           clés de l'espace, sans la clé brute (responsable)
 *   DELETE /workspaces/{id}/invitations/{invitationId}            révoque (responsable)
 *   POST   /invitations/redeem {key}                              un compte actif rejoint l'espace émetteur
 *                                                                  (clé « etudiant » : inscription dans l'école, pas membre)
 *
 * La clé brute n'est renvoyée qu'une fois, à la création : la base n'en garde
 * que l'empreinte. Une clé expirée, révoquée ou épuisée est refusée par le
 * même message (422 invalid_invitation). Les essais infructueux sont limités
 * par compte pour décourager les tentatives au hasard.
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Support\Dates;
use VetNutri\Workspace\InvitationService;
use VetNutri\Workspace\Role;

return static function (Router $r): void {
    $bucket = 'invitation_redeem';
    $maxEchecs = 10;
    $fenetre = 900;

    $r->post('/workspaces/{id}/invitations', static function (Request $req, App $app): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        // « etudiant » (école) : inscription sans accès à l'espace (voir routes exams.php).
        $role = (string) $req->enum('role', Role::INVITATION_ROLES);
        $expiration = Dates::parseIso((string) $req->string('expiresAt', true, 64))
            ?? throw ApiException::validation('Date d\'expiration invalide (ISO 8601 attendu).', 'expiresAt');
        $maxUses = (int) $req->int('maxUses', true, 1, InvitationService::MAX_USES_LIMIT);
        $cree = $app->invitations()->create($membre->workspaceId, $membre->userId, $role, $expiration, $maxUses);
        return Response::json($cree['invitation'] + ['key' => $cree['key']], 201);
    });

    $r->get('/workspaces/{id}/invitations', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        return ['invitations' => $app->invitations()->listForWorkspace($membre->workspaceId)];
    });

    $r->delete('/workspaces/{id}/invitations/{invitationId}', static function (Request $req, App $app): null {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $app->invitations()->revoke($membre->workspaceId, $req->param('invitationId'));
        return null;
    });

    $r->post('/invitations/redeem', static function (Request $req, App $app) use ($bucket, $maxEchecs, $fenetre): array {
        $userId = $req->requireUser()->id;
        $limiteur = $app->rateLimiter();
        $cle = (string) $req->string('key', true, 200);
        // Essai compté avant la vérification (des requêtes simultanées ne passent pas
        // ensemble), retiré si la clé n'était pas fausse.
        if (!$limiteur->reserve($bucket, $userId, $maxEchecs, $fenetre)) {
            throw ApiException::tooManyRequests($fenetre);
        }
        try {
            $membre = $app->invitations()->redeem($cle, $userId);
        } catch (ApiException $e) {
            if ($e->errorCode() !== 'invalid_invitation') {
                $limiteur->release($bucket, $userId);
            }
            throw $e;
        }
        $limiteur->release($bucket, $userId);
        $espace = $app->workspaces()->get($membre->workspaceId);
        if ($membre->role === Role::STUDENT) {
            // Étudiant : inscrit, pas membre ; il ne reçoit que le nom de l'école (comme
            // /student/schools), jamais ses coordonnées ni rien d'autre de l'espace.
            $espace = ['id' => $espace['id'], 'type' => $espace['type'], 'name' => $espace['name']];
        }
        return ['workspace' => $espace + ['role' => $membre->role]];
    });
};
