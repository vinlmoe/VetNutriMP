<?php

declare(strict_types=1);

/*
 * Groupes de partage des bases personnelles, partages et fiches de groupe
 * (compte actif exigé). Un membre de groupe est un ESPACE.
 *
 *   POST   /catalog/groups {name, workspaceId?}           crée un groupe (responsable de l'espace ; défaut : espace personnel) → 201
 *   GET    /catalog/groups                                groupes de mes espaces (rôle, état)
 *   GET    /catalog/groups/{id}                           détail ; membres acceptés si l'un de mes espaces l'est
 *   PATCH  /catalog/groups/{id} {name}                    renomme (responsable du groupe)
 *   DELETE /catalog/groups/{id}                           supprime (responsable du groupe) → 204
 *   POST   /catalog/groups/{id}/invitations {email} | {workspaceId}
 *                                                         invite (responsable du groupe) : adresse → 202 identique
 *                                                         que le compte existe ou non ; espace dont on est membre → 201
 *   POST   /catalog/groups/{id}/invitations/cancel {email} annule l'invitation en attente d'une adresse → 204
 *   POST   /catalog/groups/{id}/accept {workspaceId?}     accepte (responsable de l'espace invité)
 *   POST   /catalog/groups/{id}/decline {workspaceId?}    refuse (responsable de l'espace invité)
 *   POST   /catalog/groups/{id}/leave {workspaceId?}      quitte (responsable de l'espace ; défaut : espace personnel) → 204
 *   PATCH  /catalog/groups/{id}/members/{workspaceId} {role}  rôle responsable / membre (responsable du groupe)
 *   DELETE /catalog/groups/{id}/members/{workspaceId}     retire un espace (responsable du groupe) → 204
 *
 *   POST   /workspaces/{id}/catalog/shares {groupId, table?, rowId?}  partage une fiche ou toute la base
 *                                                         (vétérinaire, responsable) → 201 (200 si déjà partagé)
 *   GET    /workspaces/{id}/catalog/shares                partages de l'espace (tout membre)
 *   DELETE /workspaces/{id}/catalog/shares/{shareId}      arrête un partage (vétérinaire, responsable) → 204
 *   GET    /workspaces/{id}/catalog/visible?since=<empreinte>
 *                                                         fiches de groupe lisibles par l'espace (tout membre)
 *   POST   /workspaces/{id}/catalog/duplicate {table, rowId}
 *                                                         copie personnelle d'une fiche partagée ou de groupe
 *                                                         (vétérinaire, responsable) → 201
 *
 * Règles : Catalog\CatalogGroups, Catalog\GroupVisibility, Catalog\GroupCatalog ;
 * README (« Groupes et partage des bases personnelles »).
 */

use VetNutri\App;
use VetNutri\Catalog\CatalogGroups;
use VetNutri\Catalog\GroupCatalog;
use VetNutri\Catalog\Proposals;
use VetNutri\Http\ApiException;
use VetNutri\Http\Negotiation;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Support\Log;
use VetNutri\Workspace\Role;

return static function (Router $r): void {
    /** Identifiant d'espace facultatif du corps JSON. */
    $espace = static function (Request $req): ?string {
        $valeur = $req->json()['workspaceId'] ?? null;
        if ($valeur !== null && (!is_string($valeur) || $valeur === '' || strlen($valeur) > 64)) {
            throw ApiException::validation('« workspaceId » est invalide.', 'workspaceId');
        }
        return $valeur;
    };

    $r->post('/catalog/groups', static function (Request $req, App $app) use ($espace): Response {
        $groupe = $app->catalogGroups()->create($req->requireUser(), $espace($req), (string) $req->string('name', true, 200));
        return Response::json(['group' => $groupe], 201);
    });

    $r->get('/catalog/groups', static function (Request $req, App $app): array {
        return ['groups' => $app->catalogGroups()->listForUser($req->requireUser())];
    });

    $r->get('/catalog/groups/{id}', static function (Request $req, App $app): array {
        return ['group' => $app->catalogGroups()->get($req->requireUser(), $req->param('id'))];
    });

    $r->patch('/catalog/groups/{id}', static function (Request $req, App $app): array {
        return ['group' => $app->catalogGroups()->rename($req->requireUser(), $req->param('id'), (string) $req->string('name', true, 200))];
    });

    $r->delete('/catalog/groups/{id}', static function (Request $req, App $app): null {
        $app->catalogGroups()->delete($req->requireUser(), $req->param('id'));
        return null;
    });

    $r->post('/catalog/groups/{id}/invitations', static function (Request $req, App $app) use ($espace): Response {
        $email = $req->string('email', false, 254);
        if ($email !== null) {
            // Chaque invitation par courriel peut envoyer un message : limitée par compte
            // invitant (429) et par adresse invitée, annulations et refus compris (même
            // réponse 202, sans rien faire : la limite ne dit pas si l'adresse a un compte).
            $limiteur = $app->rateLimiter();
            if (!$limiteur->reserve('group_invite', $req->requireUser()->id, CatalogGroups::INVITATIONS_PAR_HEURE, 3600)) {
                throw ApiException::tooManyRequests(3600, 'Trop d\'invitations envoyées. Réessayez dans une heure.');
            }
            $adresse = \VetNutri\Crypto\BlindIndex::normalizeEmail($email);
            if (!$limiteur->reserve('group_invite_to', $adresse, CatalogGroups::INVITATIONS_PAR_ADRESSE_ET_PAR_JOUR, 86400)) {
                return Response::json([
                    'status' => 'sent',
                    'message' => 'Si cette adresse correspond à un compte, son titulaire a reçu l\'invitation.',
                ], 202);
            }
        }
        $membre = $app->catalogGroups()->invite($req->requireUser(), $req->param('id'), $email, $espace($req));
        if ($membre !== null) {
            return Response::json(['member' => $membre], 201);
        }
        // Même réponse que l'adresse ait un compte ou non.
        return Response::json([
            'status' => 'sent',
            'message' => 'Si cette adresse correspond à un compte, son titulaire a reçu l\'invitation.',
        ], 202);
    });

    $r->post('/catalog/groups/{id}/invitations/cancel', static function (Request $req, App $app): null {
        $app->catalogGroups()->cancelInvitation($req->requireUser(), $req->param('id'), (string) $req->string('email', true, 254));
        return null;
    });

    $r->post('/catalog/groups/{id}/accept', static function (Request $req, App $app) use ($espace): array {
        return ['group' => $app->catalogGroups()->respond($req->requireUser(), $req->param('id'), $espace($req), true)];
    });

    $r->post('/catalog/groups/{id}/decline', static function (Request $req, App $app) use ($espace): array {
        return ['group' => $app->catalogGroups()->respond($req->requireUser(), $req->param('id'), $espace($req), false)];
    });

    $r->post('/catalog/groups/{id}/leave', static function (Request $req, App $app) use ($espace): null {
        $user = $req->requireUser();
        $ws = $espace($req) ?? $app->workspaces()->personalWorkspaceId($user->id)
            ?? throw ApiException::notFound('workspace_not_found', 'Espace de travail introuvable.');
        $app->catalogGroups()->leave($user, $req->param('id'), $ws);
        return null;
    });

    $r->patch('/catalog/groups/{id}/members/{workspaceId}', static function (Request $req, App $app): array {
        $role = (string) $req->string('role', true, 32);
        return ['member' => $app->catalogGroups()->changeRole($req->requireUser(), $req->param('id'), $req->param('workspaceId'), $role)];
    });

    $r->delete('/catalog/groups/{id}/members/{workspaceId}', static function (Request $req, App $app): null {
        $app->catalogGroups()->removeMember($req->requireUser(), $req->param('id'), $req->param('workspaceId'));
        return null;
    });

    // --- Partages et fiches de groupe d'un espace -------------------------------

    $r->post('/workspaces/{id}/catalog/shares', static function (Request $req, App $app): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        $groupe = (string) $req->string('groupId', true, 64);
        $table = $req->string('table', false, 64);
        $rowId = $req->string('rowId', false, 191);
        [$partage, $cree] = $app->catalogGroups()->share($membre, $groupe, $table, $rowId);
        return Response::json(['share' => $partage], $cree ? 201 : 200);
    });

    $r->get('/workspaces/{id}/catalog/shares', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return ['shares' => $app->catalogGroups()->shares($membre->workspaceId)];
    });

    $r->delete('/workspaces/{id}/catalog/shares/{shareId}', static function (Request $req, App $app): null {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        $app->catalogGroups()->unshare($membre->workspaceId, $req->param('shareId'));
        return null;
    });

    $r->get('/workspaces/{id}/catalog/visible', static function (Request $req, App $app): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        $depuis = $req->query('since');
        $siDifferent = $req->header('If-None-Match');
        if ($depuis !== null || $siDifferent !== null) {
            // Empreinte d'abord (sans lire les lignes) : une liste inchangée ne
            // coûte ni la lecture des fiches ni leur encodage.
            $empreinte = $app->groupCatalog()->fingerprint($membre);
            $entetes = ['ETag' => '"' . $empreinte . '"', 'Cache-Control' => 'private, no-cache'];
            if (Negotiation::etagMatches($siDifferent, $entetes['ETag'])) {
                return new Response(304, '', $entetes);
            }
            if ($depuis !== null && hash_equals($empreinte, $depuis)) {
                $reponse = Response::json(['fingerprint' => $empreinte, 'unchanged' => true]);
                foreach ($entetes as $nom => $valeur) {
                    $reponse = $reponse->withHeader($nom, $valeur);
                }
                return $reponse;
            }
        }
        // Contenu écrit dans un fichier temporaire pendant la transaction de
        // lecture (une école peut voir des dizaines de milliers de lignes), puis
        // envoyé en flux après sa fin : une erreur de lecture donne encore une
        // vraie réponse d'erreur, un client lent ne retient aucune ressource de
        // la base. L'ETag est l'empreinte de l'instantané lu (celle du corps).
        $empreinte = '';
        $fichier = $app->groupCatalog()->visibleFile($membre, $empreinte);
        $entetes = ['ETag' => '"' . $empreinte . '"', 'Cache-Control' => 'private, no-cache'];
        return Response::stream(200, static function () use ($fichier): void {
            try {
                GroupCatalog::envoyerFichier($fichier, static function (string $morceau): void {
                    echo $morceau;
                });
            } catch (\Throwable $e) {
                // En-têtes déjà partis : le corps reste incomplet (JSON invalide),
                // le client recommence au passage suivant.
                Log::error('fiches de groupe : réponse interrompue : ' . $e::class . ' : ' . $e->getMessage());
            }
            // Fichier temporaire libéré (et effacé) avec la réponse.
        }, $entetes + ['Content-Type' => 'application/json; charset=utf-8']);
    });

    $r->post('/workspaces/{id}/catalog/duplicate', static function (Request $req, App $app): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        $table = Proposals::tableFiche($req->json()['table'] ?? null, 'table');
        $rowId = (string) $req->string('rowId', true, 191);
        return Response::json($app->groupCatalog()->duplicate($membre, $table, $rowId), 201);
    });
};
