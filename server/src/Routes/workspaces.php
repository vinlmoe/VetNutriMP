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
 *   PUT    /workspaces/{id}/security {requireTotp, password?, totp?}  double authentification exigée des membres
 *                                               après un délai ; la retirer demande l'identité → {workspace} (responsable)
 *   POST   /workspaces/{id}/export {password, totp?}   données de l'espace, sans les copies d'examen (responsable)
 *   POST   /workspaces/{id}/closure {password, totp?}  ferme : effacement dans 30 jours → {workspace: {closingAt}}
 *                                               (responsable ; 409 cited_by_other_workspaces, sole_group_responsible)
 *   POST   /workspaces/{id}/transfer {userId, myRole, password, totp?}  transmet la responsabilité à un membre ;
 *                                               myRole : mon rôle ensuite, ou leave → {workspace | null}
 *   DELETE /workspaces/{id}/closure             annule la fermeture (responsable)
 *   GET    /workspaces/{id}/members             membres (tout membre ; totpEnabled pour un responsable)
 *   PATCH  /workspaces/{id}/members/{userId} {role}  rôle d'un membre (responsable)
 *   DELETE /workspaces/{id}/members/{userId}    retrait (responsable) ou départ (soi-même)
 *
 * Toutes les routes d'un espace passent d'abord par Access : l'identité vient
 * de la session, un non-membre reçoit 404 ; un membre sans la double
 * authentification exigée, 403 workspace_totp_required (il peut partir). Les règles (jamais zéro
 * responsable, espace personnel non partageable) sont tenues par
 * WorkspaceService.
 */

use VetNutri\App;
use VetNutri\Auth\AuthController;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Support\Log;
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
                'La création d\'une clinique ou d\'une école passe par une demande validée par un administrateur.'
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
        return ['members' => $app->workspaces()->members($membre->workspaceId, $membre->hasRole(Role::MANAGERS))];
    });

    // Double authentification exigée des membres : activée par un responsable qui l'a lui-même ;
    // la retirer demande son mot de passe et son code, comme l'export et la fermeture.
    $r->put('/workspaces/{id}/security', static function (Request $req, App $app): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $exiger = $req->json()['requireTotp'] ?? null;
        if (!is_bool($exiger)) {
            throw ApiException::validation('Le champ « requireTotp » doit être un booléen.', 'requireTotp');
        }
        $moi = $req->requireUser();
        if (!$exiger) {
            AuthController::exigerIdentite($req, $app, $moi);
        }
        $change = $app->workspaces()->requireTotp($membre->workspaceId, $moi->id, $exiger);
        $espace = $app->workspaces()->get($membre->workspaceId);
        $reponse = Response::json(['workspace' => $espace + ['role' => $membre->role]]);
        if (!$change || !$exiger) {
            return $reponse;
        }
        return $reponse->after(static function () use ($app, $membre, $espace): void {
            foreach ($app->workspaces()->membersWithoutTotp($membre->workspaceId) as $id) {
                try {
                    $compte = $app->users()->requireById($id);
                    $app->mailer()->send($app->mailTemplates()->workspaceTotpRequired(
                        $compte->email, $compte->displayName, (string) $espace['name'],
                        (new \DateTimeImmutable((string) $espace['totpRequiredFrom']))->setTimezone(new \DateTimeZone('Europe/Paris'))->format('d/m/Y')
                    ));
                } catch (\RuntimeException $e) {
                    Log::warning('double authentification exigée : courriel non envoyé (' . $e::class . ')');
                }
            }
        });
    });

    $r->post('/workspaces/{id}/export', static function (Request $req, App $app): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        if ($membre->isPersonal()) {
            throw ApiException::forbidden('personal_workspace', 'L\'espace personnel s\'exporte avec le compte.');
        }
        AuthController::exigerIdentite($req, $app, $req->requireUser());
        if (!$app->rateLimiter()->reserve('workspace_export', $membre->workspaceId, 10, 86400)) {
            throw ApiException::tooManyRequests(86400, 'Trop d\'exports aujourd\'hui.');
        }
        $app->workspaceLog()->record($membre->workspaceId, $membre->userId, 'workspace_export');
        return Response::json($app->workspaceExport()->export($membre->workspaceId))->withHeader('Cache-Control', 'no-store');
    });

    $r->post('/workspaces/{id}/closure', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        AuthController::exigerIdentite($req, $app, $req->requireUser());
        // Chaque demande écrit à tous les membres : fermer et annuler en boucle ne les inonde pas.
        if (!$app->rateLimiter()->reserve('workspace_closure', $membre->workspaceId, 5, 86400)) {
            throw ApiException::tooManyRequests(86400, 'Trop de demandes de fermeture aujourd\'hui.');
        }
        return ['workspace' => $app->workspaceClosure()->request($membre) + ['role' => $membre->role]];
    });

    $r->post('/workspaces/{id}/transfer', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $moi = $req->requireUser();
        $cible = (string) $req->string('userId', true, 36);
        $role = (string) $req->enum('myRole', [...array_values(array_diff(Role::ALL, [Role::RESPONSABLE])), 'leave']);
        AuthController::exigerIdentite($req, $app, $moi);
        $autres = $app->workspaces()->transfer($membre->workspaceId, $moi->id, $cible, $role === 'leave' ? null : $role);
        $espace = $app->workspaces()->get($membre->workspaceId);
        $nouveau = $app->users()->requireById($cible);
        foreach ([$cible, ...$autres] as $id) {
            $compte = $app->users()->requireById($id);
            AuthController::envoyer($app, $app->mailTemplates()->workspaceTransferred(
                $compte->email, $compte->displayName, (string) $espace['name'], $moi->displayName, $id === $cible ? null : $nouveau->displayName
            ));
        }
        return ['workspace' => $role === 'leave' ? null : $espace + ['role' => $role]];
    });

    // Annuler ne détruit rien : sans mot de passe.
    $r->delete('/workspaces/{id}/closure', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        return ['workspace' => $app->workspaceClosure()->cancel($membre) + ['role' => $membre->role]];
    });

    $r->patch('/workspaces/{id}/members/{userId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::MANAGERS);
        $role = (string) $req->enum('role', Role::ALL);
        $avant = $app->workspaces()->membership($membre->workspaceId, $req->param('userId'));
        $modifie = $app->workspaces()->changeRole($membre->workspaceId, $req->param('userId'), $role, $membre->userId);
        if ($avant?->role === Role::RESPONSABLE && $modifie->role !== Role::RESPONSABLE && $modifie->userId !== $membre->userId) {
            $app->workspaceClosure()->notifyFormerManager($membre, $modifie->userId, false);
        }
        return ['userId' => $modifie->userId, 'role' => $modifie->role];
    });

    $r->delete('/workspaces/{id}/members/{userId}', static function (Request $req, App $app): null {
        $moi = $req->requireUser()->id;
        $cible = $req->param('userId');
        // Quitter l'espace : tout membre ; retirer quelqu'un d'autre : responsable.
        $membre = $app->access()->requireForRequest($req, $req->param('id'), $cible === $moi ? [] : Role::MANAGERS, $cible === $moi);
        $avant = $app->workspaces()->membership($membre->workspaceId, $cible);
        $app->workspaces()->removeMember($membre->workspaceId, $cible, $moi);
        if ($avant?->role === Role::RESPONSABLE && $cible !== $moi) {
            $app->workspaceClosure()->notifyFormerManager($membre, $cible, true);
        }
        return null;
    });
};
