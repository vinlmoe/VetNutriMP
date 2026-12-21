<?php

declare(strict_types=1);

/*
 * Cabinets et écoles, vus par l'administration du site (AUTH_ADMIN). Voir Admin\Organisations :
 * rien des données d'un espace, jamais soi-même.
 *
 *   GET    /admin/workspaces?limit=&offset=              organisations {workspaces}
 *   GET    /admin/workspaces/{id}                        une organisation et ses membres {workspace, members}
 *   POST   /admin/workspaces/{id}/members {email, role}  fait entrer un compte actif
 *   PATCH  /admin/workspaces/{id}/members/{userId} {role}
 *   DELETE /admin/workspaces/{id}/members/{userId}
 *
 * Les responsables (d'avant et d'après) et le compte concerné sont prévenus par courriel.
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Router;
use VetNutri\Support\Log;
use VetNutri\Workspace\Role;

return static function (Router $r): void {
    $admin = ['auth' => Router::AUTH_ADMIN];

    /**
     * Fait l'intervention puis prévient. $travail rend l'identifiant du compte concerné.
     *
     * @param callable(): string $travail
     */
    $intervenir = static function (App $app, string $espaceId, string $action, callable $travail): array {
        $avant = $app->organisations()->managers($espaceId);
        $cible = $travail();
        $destinataires = array_unique([...$avant, ...$app->organisations()->managers($espaceId), $cible]);
        $nomEspace = (string) $app->workspaces()->get($espaceId)['name'];
        $nomCible = $app->users()->requireById($cible)->displayName;
        foreach ($destinataires as $id) {
            $compte = $app->users()->requireById($id);
            try {
                $app->mailer()->send($app->mailTemplates()->workspaceAdminIntervention($compte->email, $compte->displayName, $nomEspace, $nomCible, $action));
            } catch (\RuntimeException $e) {
                Log::warning('administration : courriel « membres modifiés » non envoyé (' . $e::class . ')');
            }
        }
        return $app->organisations()->get($espaceId);
    };

    $r->get('/admin/workspaces', static function (Request $req, App $app): array {
        $entier = static function (string $nom, int $defaut) use ($req): int {
            $v = $req->query($nom);
            if ($v === null || $v === '') {
                return $defaut;
            }
            if (!preg_match('/^\d{1,9}$/', $v)) {
                throw ApiException::validation(sprintf('Le paramètre « %s » doit être un entier.', $nom), $nom);
            }
            return (int) $v;
        };
        return ['workspaces' => $app->organisations()->list($entier('limit', 200), $entier('offset', 0))];
    }, $admin);

    $r->get('/admin/workspaces/{id}', static function (Request $req, App $app): array {
        return $app->organisations()->get($req->param('id'));
    }, $admin);

    $r->post('/admin/workspaces/{id}/members', static function (Request $req, App $app) use ($intervenir): array {
        $adminId = $req->requireUser()->id;
        $courriel = trim((string) $req->string('email', true, 254));
        $role = (string) $req->enum('role', Role::ALL);
        $espace = $req->param('id');
        return $intervenir($app, $espace, 'membre ajouté', static fn (): string => $app->organisations()->addMember($adminId, $espace, $courriel, $role));
    }, $admin);

    $r->patch('/admin/workspaces/{id}/members/{userId}', static function (Request $req, App $app) use ($intervenir): array {
        $adminId = $req->requireUser()->id;
        $role = (string) $req->enum('role', Role::ALL);
        $espace = $req->param('id');
        $cible = $req->param('userId');
        return $intervenir($app, $espace, 'rôle modifié', static function () use ($app, $adminId, $espace, $cible, $role): string {
            $app->organisations()->changeRole($adminId, $espace, $cible, $role);
            return $cible;
        });
    }, $admin);

    $r->delete('/admin/workspaces/{id}/members/{userId}', static function (Request $req, App $app) use ($intervenir): array {
        $adminId = $req->requireUser()->id;
        $espace = $req->param('id');
        $cible = $req->param('userId');
        return $intervenir($app, $espace, 'membre retiré', static function () use ($app, $adminId, $espace, $cible): string {
            $app->organisations()->removeMember($adminId, $espace, $cible);
            return $cible;
        });
    }, $admin);
};
