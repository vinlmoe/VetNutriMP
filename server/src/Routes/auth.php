<?php

declare(strict_types=1);

/*
 * Module AUTH : inscription, confirmation d'adresse, connexion (double
 * authentification), session, mot de passe oublié, TOTP.
 * Logique dans VetNutri\Auth\AuthController.
 *
 * Routes publiques sans CSRF (pas encore de session) : register,
 * register/challenge (défi anti-robot de l'inscription), verify-email, confirm-email-change,
 * login, password/forgot, password/reset. /auth/me et /auth/logout sont
 * ouvertes aux comptes en attente ; le reste exige un compte actif.
 */

use VetNutri\Auth\AuthController;
use VetNutri\Auth\External\ExternalLoginController;
use VetNutri\Http\Router;

return static function (Router $r): void {
    $public = ['auth' => Router::AUTH_NONE, 'csrf' => false];
    $r->post('/auth/register/challenge', AuthController::registerChallenge(...), $public);
    $r->post('/auth/register', AuthController::register(...), $public);
    $r->post('/auth/verify-email', AuthController::verifyEmail(...), $public);
    $r->post('/auth/confirm-email-change', AuthController::confirmEmailChange(...), $public);
    $r->post('/auth/login', AuthController::login(...), $public);
    $r->post('/auth/password/forgot', AuthController::forgotPassword(...), $public);
    $r->post('/auth/password/reset', AuthController::resetPassword(...), $public);

    // Connexion par un compte Google ou Apple (voir VetNutri\Auth\External). Le retour du
    // fournisseur et le bouton de confirmation de l'application sont des formulaires postés.
    $r->get('/auth/external/providers', ExternalLoginController::providers(...), $public);
    $r->get('/auth/external/{provider}/start', ExternalLoginController::start(...), $public);
    $r->post('/auth/external/{provider}/callback', ExternalLoginController::callback(...), $public + ['formPost' => true]);
    $r->post('/auth/external/confirm', ExternalLoginController::confirm(...), $public + ['formPost' => true]);
    $r->post('/auth/external/complete', ExternalLoginController::complete(...), $public);

    // Application connectée par la session ouverte dans le navigateur (page /connecter-application)
    $r->post('/auth/app-link', ExternalLoginController::appLink(...));

    $r->post('/auth/logout', AuthController::logout(...), ['auth' => Router::AUTH_SESSION]);
    $r->get('/auth/me', AuthController::me(...), ['auth' => Router::AUTH_SESSION]);

    $r->post('/auth/totp/setup', AuthController::totpSetup(...));
    $r->post('/auth/totp/confirm', AuthController::totpConfirm(...));
    $r->post('/auth/totp/disable', AuthController::totpDisable(...));
};
