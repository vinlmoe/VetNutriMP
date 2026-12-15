<?php

declare(strict_types=1);

/*
 * Module AUTH : inscription, confirmation d'adresse, connexion (double
 * authentification), session, mot de passe oublié, TOTP.
 * Logique dans VetNutri\Auth\AuthController.
 *
 * Routes publiques sans CSRF (pas encore de session) : register,
 * register/challenge (défi anti-robot de l'inscription), verify-email,
 * login, password/forgot, password/reset. /auth/me et /auth/logout sont
 * ouvertes aux comptes en attente ; le reste exige un compte actif.
 */

use VetNutri\Auth\AuthController;
use VetNutri\Http\Router;

return static function (Router $r): void {
    $public = ['auth' => Router::AUTH_NONE, 'csrf' => false];
    $r->post('/auth/register/challenge', AuthController::registerChallenge(...), $public);
    $r->post('/auth/register', AuthController::register(...), $public);
    $r->post('/auth/verify-email', AuthController::verifyEmail(...), $public);
    $r->post('/auth/login', AuthController::login(...), $public);
    $r->post('/auth/password/forgot', AuthController::forgotPassword(...), $public);
    $r->post('/auth/password/reset', AuthController::resetPassword(...), $public);

    $r->post('/auth/logout', AuthController::logout(...), ['auth' => Router::AUTH_SESSION]);
    $r->get('/auth/me', AuthController::me(...), ['auth' => Router::AUTH_SESSION]);

    $r->post('/auth/totp/setup', AuthController::totpSetup(...));
    $r->post('/auth/totp/confirm', AuthController::totpConfirm(...));
    $r->post('/auth/totp/disable', AuthController::totpDisable(...));
};
