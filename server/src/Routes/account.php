<?php

declare(strict_types=1);

/*
 * Droits du titulaire d'un compte (RGPD) et conditions d'utilisation. Toute session, y compris
 * un compte en attente de validation (il peut retirer son inscription).
 *
 *   GET  /account/export     toutes les données du compte, déchiffrées (fichier JSON à télécharger)
 *   GET  /account/deletion   ce que la suppression ferait (espaces effacés, quittés, obstacles)
 *   POST /account/delete {password, totp?}
 *                            supprime le compte (mot de passe ; code TOTP si la double
 *                            authentification est active) ; 409 sole_responsible / last_admin
 *   POST /account/email {email, password, totp?}
 *                            demande une nouvelle adresse de connexion : rien ne change avant le lien
 *                            envoyé à cette adresse (POST /auth/confirm-email-change) ; même réponse si
 *                            l'adresse a déjà un compte
 *   DELETE /account/email    annule la demande
 *   POST /account/terms {termsVersion}
 *                            accepte la version publiée des conditions d'utilisation
 *
 *   GET  /legal              (public) version des conditions et adresses des pages publiées
 *
 * Logique : VetNutri\User\AccountService ; textes : VetNutri\Legal\Terms.
 */

use VetNutri\App;
use VetNutri\Auth\AuthController;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Legal\Terms;
use VetNutri\Support\Log;

return static function (Router $r): void {
    $session = ['auth' => Router::AUTH_SESSION];

    $r->get('/legal', static fn (Request $req, App $app): array => Terms::describe(), ['auth' => Router::AUTH_NONE]);

    $r->get('/account/export', static function (Request $req, App $app): Response {
        $donnees = $app->accounts()->export($req->requireUser());
        $nom = 'vetnutri-export-' . $app->clock()->now()->format('Y-m-d') . '.json';
        return Response::json($donnees)
            ->withHeader('Content-Disposition', 'attachment; filename="' . $nom . '"')
            ->withHeader('Cache-Control', 'no-store');
    }, $session);

    $r->get('/account/deletion', static fn (Request $req, App $app): array => $app->accounts()->deletionImpact($req->requireUser()), $session);

    $r->post('/account/delete', static function (Request $req, App $app): Response {
        $user = $req->requireUser();
        AuthController::exigerIdentite($req, $app, $user);
        $resultat = $app->accounts()->delete($user);
        Log::info(sprintf('compte supprimé par son titulaire (%d espace(s) effacé(s))', $resultat['workspacesDeleted']));
        try {
            $app->mailer()->send($app->mailTemplates()->accountDeleted($user->email, $user->emailVerifiedAt === null ? null : $user->displayName));
        } catch (\Throwable $e) {
            Log::warning('compte : échec d\'envoi du courriel de suppression (' . $e::class . ')');
        }
        return Response::json(['deleted' => true] + $resultat)->withCookie($app->sessions()->clearCookieHeader());
    }, $session);

    // Comptes Google ou Apple liés : les voir, en retirer un (mot de passe et code TOTP
    // redemandés). Sans cette route, une liaison abusive ne pouvait pas être coupée.
    $r->get('/account/identities', static fn (Request $req, App $app): array => [
        'identities' => array_map(
            static fn (array $i): array => ['provider' => $i['provider'], 'linkedAt' => $i['linkedAt'], 'lastUsedAt' => $i['lastUsedAt']],
            $app->externalLogins()->identitiesOf($req->requireUser()->id)
        ),
    ], $session);

    $r->post('/account/identities/unlink', static function (Request $req, App $app): array {
        $user = $req->requireUser();
        $fournisseur = (string) $req->string('provider', true, 16);
        AuthController::exigerIdentite($req, $app, $user);
        $retirees = $app->externalLogins()->unlink($user->id, $fournisseur);
        if ($retirees > 0) {
            $app->adminLog()->record(null, 'user_external_unlink', 'user', $user->id, ['provider' => $fournisseur]);
        }
        return ['unlinked' => $retirees];
    }, $session);

    // Profil : nom, numéro d'ordre et école se modifient librement ; un autre type de compte
    // (profession) devient une demande qu'un administrateur décide. Le type actuel retire la
    // demande en attente.
    $r->get('/account/profile', static fn (Request $req, App $app): array => [
        'user' => $req->requireUser()->toArray(),
        // Nouvelle adresse en attente de confirmation (null : aucune).
        'emailChange' => $app->emailChanges()->pending($req->requireUser()->id),
    ], $session);

    $r->post('/account/profile', static function (Request $req, App $app): array {
        $user = $req->requireUser();
        $corps = $req->json();
        $texte = static function (string $champ) use ($corps): ?string {
            if (!array_key_exists($champ, $corps) || $corps[$champ] === null) {
                return null;
            }
            if (!is_string($corps[$champ])) {
                throw ApiException::validation('Champ « ' . $champ . ' » invalide.', $champ);
            }
            return $corps[$champ];
        };
        $nom = $texte('displayName');
        $numero = $texte('ordinalNumber');
        $ecole = $texte('school');
        $profession = $req->enum('profession', \VetNutri\User\User::PROFESSIONS, false);
        $visee = $profession ?? $user->profession;
        if ($ecole !== null && trim($ecole) === '' && ($visee === 'enseignant' || $user->profession === 'enseignant')) {
            throw ApiException::validation('Un compte enseignant garde un établissement déclaré.', 'school');
        }
        return $app->db()->transaction(static function () use ($app, $user, $nom, $numero, $ecole, $profession): array {
            if ($nom !== null || $numero !== null || $ecole !== null) {
                $app->users()->updateProfile($user->id, $nom, null, $numero, $ecole);
            }
            if ($profession !== null) {
                $app->users()->requestProfession($user->id, $profession, $profession === $user->profession ? null : $ecole);
            }
            return ['user' => $app->users()->requireById($user->id)->toArray()];
        });
    }, $session);

    $r->post('/account/email', static function (Request $req, App $app): Response {
        $user = $req->requireUser();
        $email = AuthController::emailValide($req);
        AuthController::exigerIdentite($req, $app, $user);
        // Chaque demande écrit à deux adresses, dont une que le compte ne prouve pas encore.
        $limiteur = $app->rateLimiter();
        if (!$limiteur->reserve('email_change', $user->id, 5, 86400)
            || !$limiteur->reserve('email_change_target', \VetNutri\Crypto\BlindIndex::normalizeEmail($email), 3, 86400)) {
            throw ApiException::tooManyRequests(86400, 'Trop de demandes de changement d\'adresse aujourd\'hui.');
        }
        $jeton = $app->emailChanges()->request($user, $email);
        $nom = $user->emailVerifiedAt === null ? null : $user->displayName;
        $modeles = $app->mailTemplates();
        $messages = [
            $jeton === null ? $modeles->emailChangeTaken($email) : $modeles->emailChangeConfirm($email, $jeton),
            $modeles->emailChangeRequested($user->email, $nom),
        ];
        $app->adminLog()->record(null, 'user_email_change_request', 'user', $user->id);
        // Envoi après la réponse : sa durée ne dit pas si l'adresse a un compte.
        return Response::json(['status' => 'accepted'], 202)->after(static function () use ($app, $messages): void {
            foreach ($messages as $message) {
                AuthController::envoyer($app, $message);
            }
        });
    });

    $r->delete('/account/email', static function (Request $req, App $app): null {
        $app->emailChanges()->cancel($req->requireUser()->id);
        return null;
    });

    $r->post('/account/terms', static function (Request $req, App $app): array {
        $version = $req->json()['termsVersion'] ?? null;
        if (!is_string($version)) {
            throw ApiException::validation('Le champ « termsVersion » est obligatoire.', 'termsVersion');
        }
        if ($version !== Terms::VERSION) {
            throw new ApiException(409, 'terms_outdated', 'Les conditions générales d\'utilisation ont changé : relisez la nouvelle version avant de l\'accepter.', ['currentVersion' => Terms::VERSION]);
        }
        $user = $app->users()->recordTermsAcceptance($req->requireUser()->id, Terms::VERSION);
        return Terms::status($user->termsVersion, \VetNutri\Support\Dates::dbToIso($user->termsAcceptedAt));
    }, $session);
};
