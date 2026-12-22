<?php

declare(strict_types=1);

/*
 * État et maintenance du serveur depuis l'administration du site (AUTH_ADMIN).
 *
 *   GET  /admin/server                  état technique et alertes (Admin\ServerStatus)
 *   POST /admin/server/purge            lance la purge de la tâche planifiée → {result}
 *   POST /admin/server/mail-test        envoie un courriel d'essai à l'administrateur → {sent}
 *   POST /admin/server/digest {mail}    résumé quotidien de l'administrateur connecté : daily | none → {digest}
 *   POST /admin/server/restore-test     note un essai de restauration de la sauvegarde → {restoreTest}
 *   POST /admin/server/migrate {code}   applique les migrations en attente → {applied}
 *
 * Les migrations modifient la structure de la base sans retour possible : un code de double
 * authentification frais est exigé, en plus de la session validée (comme les extractions pour la
 * recherche). La sauvegarde de la base se fait avant, chez l'hébergeur (README, « Migrations »).
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Router;
use VetNutri\Support\Log;

return static function (Router $r): void {
    $admin = ['auth' => Router::AUTH_ADMIN];

    $r->get('/admin/server', static function (Request $req, App $app): array {
        // digest : réglage de l'administrateur connecté (null avant la migration 0029).
        return $app->serverStatus()->summary() + ['digest' => $app->adminDigest()->preference($req->requireUser()->id)];
    }, $admin);

    $r->post('/admin/server/purge', static function (Request $req, App $app): array {
        $resultat = $app->serverStatus()->purge('admin');
        $app->adminLog()->record($req->requireUser()->id, 'server_purge', null, null, array_filter($resultat));
        return ['result' => $resultat];
    }, $admin);

    $r->post('/admin/server/mail-test', static function (Request $req, App $app): array {
        $compte = $req->requireUser();
        if (!$app->rateLimiter()->reserve('admin_mail_test', $compte->id, 5, 3600)) {
            throw ApiException::tooManyRequests(3600);
        }
        try {
            $app->mailer()->send($app->mailTemplates()->mailTest($compte->email, $compte->displayName));
            $envoye = true;
        } catch (\RuntimeException $e) {
            Log::warning('administration : essai de courriel en échec (' . $e::class . ')');
            $envoye = false;
        }
        $app->adminLog()->record($compte->id, 'server_mail_test', null, null, ['sent' => $envoye]);
        return ['sent' => $envoye];
    }, $admin);

    $r->post('/admin/server/digest', static function (Request $req, App $app): array {
        return ['digest' => $app->adminDigest()->setPreference($req->requireUser()->id, (string) $req->string('mail', true, 16))];
    }, $admin);

    // Déclaration : la restauration elle-même se fait chez l'hébergeur (README, « Sauvegardes »).
    $r->post('/admin/server/restore-test', static function (Request $req, App $app): array {
        $compte = $req->requireUser();
        $app->serverStatus()->recordRestoreTest($compte->id);
        $app->adminLog()->record($compte->id, 'server_restore_test');
        return ['restoreTest' => $app->serverStatus()->summary()['restoreTest']];
    }, $admin);

    $r->post('/admin/server/migrate', static function (Request $req, App $app): array {
        $compte = $req->requireUser();
        $code = (string) $req->string('code', true, 64);
        $limiteur = $app->rateLimiter();
        // Essai compté avant la vérification, retiré si le code est bon.
        if (!$limiteur->reserve('admin_migrate_totp', $compte->id, 5, 900)) {
            throw ApiException::tooManyRequests(900);
        }
        if (!$app->twoFactor()->verify($compte->id, $code)) {
            throw ApiException::forbidden('totp_invalid', 'Code de double authentification invalide ou déjà utilisé : attendez le code suivant.');
        }
        $limiteur->release('admin_migrate_totp', $compte->id);
        $appliquees = [];
        try {
            $app->migrator()->migrate(static function (string $version) use (&$appliquees): void {
                $appliquees[] = $version;
            });
        } catch (\Throwable $e) {
            Log::error('administration : migration en échec après ' . count($appliquees) . ' appliquée(s) (' . $e::class . ', ' . (string) $e->getCode() . ')');
            $app->adminLog()->record($compte->id, 'server_migrate', null, null, ['applied' => $appliquees, 'failed' => true]);
            throw new ApiException(500, 'migration_failed', 'Une migration a échoué : consultez le journal d\'erreurs de l\'hébergeur avant de recommencer.');
        }
        $app->adminLog()->record($compte->id, 'server_migrate', null, null, ['applied' => $appliquees]);
        return ['applied' => $appliquees];
    }, $admin);
};
