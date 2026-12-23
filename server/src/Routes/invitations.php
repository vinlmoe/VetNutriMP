<?php

declare(strict_types=1);

/*
 * Clés d'invitation (compte actif exigé).
 *
 *   POST   /workspaces/{id}/invitations {role,expiresAt,maxUses,email?,groupId?}  crée une clé (responsable) ;
 *                                                                  email : la clé, d'une seule utilisation, est aussi
 *                                                                  envoyée à cette adresse (emailed dans la réponse),
 *                                                                  qui n'est pas conservée
 *   POST   /workspaces/{id}/invitations/batch {emails,expiresAt,batchId?,groupId?}  promotion d'une école (responsable) :
 *                                                                  une clé étudiant personnelle par adresse, envoyée par
 *                                                                  courriel → {batchId, results:[{email,status}]}
 *                                                                  (Workspace\ClassInvitations) ; un lot compte pour
 *                                                                  une seule clé dans la liste et à la révocation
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
use VetNutri\Crypto\BlindIndex;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;
use VetNutri\Workspace\InvitationService;
use VetNutri\Workspace\ClassInvitations;
use VetNutri\Workspace\Role;

return static function (Router $r): void {
    $bucket = 'invitation_redeem';
    $maxEchecs = 10;
    $fenetre = 900;
    $parJour = 50;
    $parAdresseEtParJour = 3;

    $r->post('/workspaces/{id}/invitations', static function (Request $req, App $app) use ($parJour, $parAdresseEtParJour): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        // « etudiant » (école) : inscription sans accès à l'espace (voir routes exams.php).
        $role = (string) $req->enum('role', Role::INVITATION_ROLES);
        $expiration = Dates::parseIso((string) $req->string('expiresAt', true, 64))
            ?? throw ApiException::validation('Date d\'expiration invalide (ISO 8601 attendu).', 'expiresAt');
        $maxUses = (int) $req->int('maxUses', true, 1, InvitationService::MAX_USES_LIMIT);
        $courriel = $req->string('email', false, 254);
        $courriel = $courriel === null || trim($courriel) === '' ? null : trim($courriel);
        $groupe = $req->string('groupId', false, 36);
        if ($courriel === null) {
            $cree = $app->invitations()->create($membre->workspaceId, $membre->userId, $role, $expiration, $maxUses, false, $groupe);
            return Response::json($cree['invitation'] + ['key' => $cree['key']], 201);
        }
        if (filter_var($courriel, FILTER_VALIDATE_EMAIL) === false) {
            throw ApiException::validation('Adresse électronique invalide.', 'email');
        }
        // Personnelle : une seule utilisation, quel que soit maxUses.
        $limiteur = $app->rateLimiter();
        $adresse = BlindIndex::normalizeEmail($courriel);
        if (!$limiteur->reserve('workspace_invite', $membre->userId, $parJour, 86400)
            || !$limiteur->reserve('workspace_invite_to', ClassInvitations::boite($adresse), $parAdresseEtParJour, 86400)) {
            throw ApiException::tooManyRequests(86400, 'Trop d\'invitations envoyées par courriel aujourd\'hui. Créez une clé et transmettez-la vous-même.');
        }
        $cree = $app->invitations()->create($membre->workspaceId, $membre->userId, $role, $expiration, 1, true, $groupe);
        $envoye = true;
        try {
            $app->mailer()->send($app->mailTemplates()->workspaceInvitation(
                $courriel,
                (string) $app->workspaces()->get($membre->workspaceId)['name'],
                $req->requireUser()->displayName,
                $cree['key'],
                $expiration->format('d/m/Y'),
            ));
        } catch (\RuntimeException $e) {
            Log::warning('invitation : courriel non envoyé (' . $e::class . ')');
            $envoye = false; // la clé, dans la réponse, reste à transmettre autrement
        }
        return Response::json($cree['invitation'] + ['key' => $cree['key'], 'emailed' => $envoye], 201);
    });

    $r->post('/workspaces/{id}/invitations/batch', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $expiration = Dates::parseIso((string) $req->string('expiresAt', true, 64))
            ?? throw ApiException::validation('Date d\'expiration invalide (ISO 8601 attendu).', 'expiresAt');
        return $app->classInvitations()->send(
            $membre,
            $req->requireUser()->displayName,
            $req->json()['emails'] ?? null,
            $expiration,
            $req->string('batchId', false, 36),
            $req->string('groupId', false, 36),
        );
    });

    $r->get('/workspaces/{id}/invitations', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        return ['invitations' => $app->invitations()->listForWorkspace($membre->workspaceId)];
    });

    $r->delete('/workspaces/{id}/invitations/{invitationId}', static function (Request $req, App $app): null {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $app->invitations()->revoke($membre->workspaceId, $req->param('invitationId'), $membre->userId);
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
