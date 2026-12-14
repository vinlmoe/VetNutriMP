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
