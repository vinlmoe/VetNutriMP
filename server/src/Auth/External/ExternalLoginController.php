<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

use VetNutri\App;
use VetNutri\Auth\AuthController;
use VetNutri\Auth\KnownDevices;
use VetNutri\Auth\SessionManager;
use VetNutri\Auth\SignupScreening;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Legal\Terms;
use VetNutri\Support\Log;
use VetNutri\User\User;
use VetNutri\User\UserRepository;

/**
 * Routes /auth/external/* : connexion par un compte Google ou Apple (voir ExternalLogins).
 *
 * Compte retrouvé par l'identité déjà liée, sinon par l'adresse vérifiée par le fournisseur :
 *  - compte dont l'adresse est confirmée : l'identité y est liée (courriel d'information) ;
 *  - aucun compte, ou inscription jamais confirmée : 409 registration_required avec l'adresse et
 *    le nom proposés ; la même connexion revient avec le formulaire (nom, type de compte,
 *    acceptation des conditions…) et crée le compte, adresse déjà confirmée par le fournisseur.
 *    Une inscription jamais confirmée est remplacée, comme par une nouvelle inscription : son
 *    auteur (peut-être pas le titulaire de l'adresse) n'en garde rien.
 * La double authentification reste exigée des comptes qui l'ont activée et des administrateurs.
 * Un compte créé ainsi a un mot de passe aléatoire inconnu : « Mot de passe oublié » en donne un.
 */
final class ExternalLoginController
{
    private const NOM_MAX = 200;
    private const NUMERO_ORDRE_MAX = 50;
    private const REGISTER_MAX_PAR_IP = 10;
    private const HEURE = 3600;
    private const APP_LINK_MAX = 20;

    /** GET /auth/external/providers → {providers: ["google", "apple"], appLink: true} (fournisseurs configurés ; connexion par le site). */
    public static function providers(Request $req, App $app): array
    {
        return ['providers' => $app->externalLogins()->providers(), 'appLink' => true];
    }

    /**
     * GET /auth/external/{provider}/start?mode=web|app&handoff=<sha256 hex du secret>
     * → 303 vers le fournisseur. Web : pose le cookie qui lie la connexion à ce navigateur.
     */
    public static function start(Request $req, App $app): Response
    {
        $mode = $req->query('mode') === 'app' ? 'app' : 'web';
        $connexions = $app->externalLogins();
        $nom = $req->param('provider');
        $retour = $nom === ExternalLogins::SITE ? $app->config()->baseUrl() . '/connecter-application' : self::adresseRetour($app, $nom);
        $resultat = $connexions->start($nom, $mode, $req->query('handoff'), $retour);
        $reponse = (new Response(303))->withHeader('Location', $resultat['url']);
        return $resultat['cookie'] === null ? $reponse : $reponse->withCookie($connexions->cookieHeader($resultat['cookie']));
    }

    /**
     * POST /auth/external/{provider}/callback (formulaire posté par le fournisseur : state,
     * id_token, error, user pour Apple). Web : 303 vers la page avec le ticket dans l'ancre
     * (#externe=…, jamais envoyée au serveur ni aux journaux) ; application : page de confirmation.
     */
    public static function callback(Request $req, App $app): Response
    {
        $champs = $req->form() + ['state' => '', 'id_token' => '', 'error' => ''];
        $nom = $req->param('provider');
        $connexions = $app->externalLogins();
        $connexions->provider($nom); // 404 si le fournisseur n'est pas configuré
        $site = $app->config()->baseUrl();
        try {
            if ($champs['error'] !== '' || $champs['id_token'] === '' || $champs['state'] === '') {
                throw new ApiException(400, 'external_login_cancelled', 'Connexion annulée.');
            }
            $resultat = $connexions->callback($nom, $champs['state'], $champs['id_token'], self::nomApple($champs['user'] ?? null));
        } catch (ApiException $e) {
            // On ne sait pas toujours si la demande venait de la page ou d'une application :
            // la page web sait lire l'erreur, et une page d'explication sert aux deux.
            Log::info('Connexion externe interrompue : ' . $e->errorCode());
            return self::page(
                'Connexion interrompue',
                '<p>' . self::h($e->getMessage()) . '</p><p><a href="' . self::h($site) . '/#externe-erreur=' . rawurlencode($e->errorCode()) . '">Revenir à VetNutri</a></p>',
                $e->status()
            );
        }
        if ($resultat['mode'] === 'web') {
            return (new Response(303))->withHeader('Location', $site . '/#externe=' . $resultat['token']);
        }
        return self::pageDeConfirmation($app, (string) $resultat['token'], false);
    }

    /**
     * POST /auth/app-link {handoff, code} (compte connecté dans le navigateur, page
     * /connecter-application) : connecte l'application qui affiche ce code. 422 invalid_code ;
     * 410 external_login_expired. Un courriel prévient le titulaire.
     */
    public static function appLink(Request $req, App $app): array
    {
        $user = $req->user();
        $empreinte = (string) $req->string('handoff', true, 64);
        $code = (string) $req->string('code', true, 40);
        if (!$app->rateLimiter()->reserve('app_link', $user->id, self::APP_LINK_MAX, self::HEURE)) {
            throw ApiException::tooManyRequests(self::HEURE, 'Trop d\'essais. Réessayez plus tard.');
        }
        $resultat = $app->externalLogins()->approveApp($empreinte, $code, $user->id, $req->session()->totpVerified);
        if ($resultat === 'code') {
            throw new ApiException(422, 'invalid_code', 'Ce code n\'est pas celui de l\'application. Vérifiez-le et recommencez.', ['field' => 'code']);
        }
        if ($resultat !== 'ok') {
            throw ApiException::gone('external_login_expired', 'Cette connexion a expiré : recommencez depuis l\'application.');
        }
        self::envoyer($app, $app->mailTemplates()->appLinked($user->email, $user->displayName));
        return ['linked' => true];
    }

    /** Page où la personne saisit le code affiché par son application. */
    private static function pageDeConfirmation(App $app, string $jeton, bool $codeFaux): Response
    {
        $action = self::h(rtrim($app->config()->string('api_prefix', '/api/v1'), '/') . '/auth/external/confirm');
        return self::page(
            'Connecter l\'application',
            ($codeFaux ? '<p class="erreur">Ce code n\'est pas celui de l\'application. Vérifiez-le et recommencez.</p>' : '')
            . '<p>Saisissez le code affiché par l\'application VetNutri sur votre appareil :</p>'
            . '<form method="post" action="' . $action . '"><input type="hidden" name="token" value="' . self::h($jeton) . '">'
            . '<input class="code" type="text" name="code" required autofocus autocomplete="off" autocapitalize="characters" spellcheck="false" maxlength="12" placeholder="XXXX-XXXX">'
            . '<button type="submit">Connecter cette application</button></form>'
            . '<p class="petit">Vous n\'avez pas d\'application VetNutri ouverte qui affiche un code ? Fermez cette page : quelqu\'un d\'autre essaie peut-être de se connecter à votre compte, et personne ne le sera sans ce code.</p>',
            $codeFaux ? 422 : 200
        );
    }

    /** POST /auth/external/confirm (page de confirmation : champs token et code). */
    public static function confirm(Request $req, App $app): Response
    {
        $jeton = $req->form()['token'] ?? '';
        $code = $req->form()['code'] ?? '';
        $resultat = $jeton === '' || strlen($jeton) > 100 || strlen($code) > 40 ? 'expire' : $app->externalLogins()->confirmApp($jeton, $code);
        if ($resultat === 'code') {
            return self::pageDeConfirmation($app, $jeton, true);
        }
        if ($resultat !== 'ok') {
            return self::page('Connexion expirée', '<p>Cette connexion a expiré, a déjà été confirmée, ou le code a été faux trop de fois. Recommencez depuis l\'application.</p>', 410);
        }
        return self::page('Connexion confirmée', '<p>C\'est fait : revenez dans l\'application VetNutri, la connexion s\'y termine.</p><p class="petit">Vous pouvez fermer cette page.</p>');
    }

    /**
     * POST /auth/external/complete {ticket | handoff, totp?, remember?,
     *   register?, displayName?, profession?, ordinalNumber?, school?, invitationKey?, acceptTerms?, termsVersion?}
     *
     * → 200 profil et cookie de session (comme /auth/login) ; 409 external_login_pending
     * (l'application attend encore) ; 409 registration_required {email, displayName, provider} ;
     * 401 totp_required / invalid_totp ; 403 compte refusé ou désactivé ; 410 expirée ;
     * 422 external_email_unverified (le fournisseur ne garantit aucune adresse).
     */
    public static function complete(Request $req, App $app): Response
    {
        $connexions = $app->externalLogins();
        $secret = $req->string('handoff', false, 200);
        $identite = $connexions->authenticated(
            $req->string('ticket', false, 200),
            $req->cookie(ExternalLogins::COOKIE_NAME),
            $secret
        );
        $users = $app->users();
        $userId = $identite['userId'] ?? $connexions->userIdFor($identite['provider'], $identite['subject']);
        $nouveau = false;
        if ($userId === null) {
            $email = $identite['emailVerified'] ? $identite['email'] : null;
            if ($email === null) {
                throw new ApiException(422, 'external_email_unverified', 'Votre compte ' . self::libelle($identite['provider']) . ' ne fournit pas d\'adresse électronique vérifiée : inscrivez-vous avec une adresse et un mot de passe.');
            }
            $existant = $users->findByEmail($email);
            if ($existant !== null && $existant->status !== User::STATUS_PENDING_EMAIL) {
                self::refuserCompteBloque($existant);
                $userId = $existant->id;
                $connexions->link($userId, $identite['provider'], $identite['subject'], $identite['email']);
                $app->adminLog()->record(null, 'user_external_link', 'user', $userId, ['provider' => $identite['provider']]);
                self::envoyer($app, $app->mailTemplates()->externalIdentityLinked($existant->email, $existant->displayName, self::libelle($identite['provider'])));
            } else {
                if (($req->json()['register'] ?? false) !== true) {
                    throw new ApiException(409, 'registration_required', 'Aucun compte VetNutri n\'utilise encore cette adresse : complétez votre inscription.', [
                        'provider' => $identite['provider'],
                        'email' => $email,
                        'displayName' => $identite['name'],
                    ]);
                }
                $userId = self::inscrire($req, $app, $email, $existant);
                $connexions->link($userId, $identite['provider'], $identite['subject'], $identite['email']);
                $nouveau = true;
            }
        }
        $user = $users->requireById($userId);
        self::refuserCompteBloque($user);

        // Second facteur déjà donné dans le navigateur ; un administrateur le redonne toujours.
        $totpVerifie = $identite['totpVerified'] && $user->totpEnabled && !$user->isAdmin();
        if (!$totpVerifie && ($user->isAdmin() || $user->totpEnabled)) {
            $code = $req->string('totp', false, 64);
            if ($code === null) {
                throw ApiException::unauthorized('totp_required', 'Saisissez le code de votre application d\'authentification ou un code de secours.');
            }
            $limiteur = $app->rateLimiter();
            $limiteur->assertTotpAllowed($user->id);
            if (!$app->twoFactor()->verify($user->id, $code)) {
                $limiteur->recordTotpFailure($user->id, $user->email, $req->ip());
                throw ApiException::unauthorized('invalid_totp', 'Code de double authentification incorrect.');
            }
            $limiteur->recordTotpSuccess($user->id);
            $totpVerifie = true;
        }
        if (!$connexions->consume($identite['id'])) {
            throw ApiException::gone('external_login_expired', 'Cette connexion a expiré : recommencez.');
        }
        $connexions->touch($identite['provider'], $identite['subject']);
        $users->recordExternalLogin($user->id);
        // Session durable : application installée seulement (jamais une page, qui envoie Origin).
        $durable = $identite['mode'] === 'app' && ($req->json()['remember'] ?? false) === true && $req->header('Origin') === null;
        [$session, $jeton] = $app->sessions()->start($user->id, $totpVerifie, $req->cookie(SessionManager::COOKIE_NAME), $durable);
        $user = $users->requireById($user->id);
        $appareils = $app->knownDevices();
        $reponse = Response::json(AuthController::profil($app, $user, $session) + ['created' => $nouveau])
            ->withCookie($app->sessions()->cookieHeader($jeton, $durable))
            ->withCookie($appareils->cookieHeader($appareils->remember($user->id, $req->cookie(KnownDevices::COOKIE_NAME))));
        return $identite['mode'] === 'web' ? $reponse->withCookie($connexions->clearCookieHeader()) : $reponse;
    }

    /**
     * Crée le compte (ou remplace une inscription jamais confirmée) avec le formulaire de la
     * requête ; l'adresse est confirmée d'emblée. Renvoie l'identifiant du compte.
     */
    private static function inscrire(Request $req, App $app, string $email, ?User $existant): string
    {
        $limiteur = $app->rateLimiter();
        if ($limiteur->isLimited('register_ip', $req->ip(), self::REGISTER_MAX_PAR_IP, self::HEURE)) {
            throw ApiException::tooManyRequests(self::HEURE, 'Trop d\'inscriptions depuis cette adresse réseau. Réessayez plus tard.');
        }
        $nom = UserRepository::validateDisplayName((string) $req->string('displayName', true, self::NOM_MAX));
        $profession = (string) $req->enum('profession', User::PROFESSIONS);
        $numeroOrdre = UserRepository::validateOrdinalNumber($req->string('ordinalNumber', false, self::NUMERO_ORDRE_MAX));
        $ecole = UserRepository::validateSchool($req->string('school', false, self::NOM_MAX));
        if ($profession === 'enseignant' && $ecole === null) {
            throw ApiException::validation('Indiquez votre établissement d\'enseignement.', 'school');
        }
        AuthController::exigerAcceptationConditions($req);
        $invitationId = null;
        $cle = $req->string('invitationKey', false, 200);
        if ($cle !== null) {
            $invitation = $app->invitations()->findValid($cle)
                ?? throw new ApiException(422, 'invalid_invitation', 'Clé d\'invitation invalide ou expirée.', ['field' => 'invitationKey']);
            $invitationId = $invitation['id'];
        }
        $signaux = SignupScreening::encode(SignupScreening::evaluate([
            'email' => $email,
            'displayName' => $nom,
            'profession' => $profession,
            'ordinalNumber' => $numeroOrdre,
            'userAgent' => $req->header('User-Agent'),
            'acceptLanguage' => $req->header('Accept-Language'),
            'origin' => $req->header('Origin'),
            'secFetchSite' => $req->header('Sec-Fetch-Site'),
            'secondsToSubmit' => null,
            'registrationsFromNetwork' => $limiteur->count('register_ip', $req->ip(), self::HEURE),
            'siteBusy' => $app->registrationChallenge()->isSiteBusy(),
        ]));
        if (!$limiteur->reserve('register_ip', $req->ip(), self::REGISTER_MAX_PAR_IP, self::HEURE)) {
            throw ApiException::tooManyRequests(self::HEURE, 'Trop d\'inscriptions depuis cette adresse réseau. Réessayez plus tard.');
        }
        $app->registrationChallenge()->recordRegistration();

        // Mot de passe aléatoire, jamais montré : la connexion passe par le fournisseur.
        $motDePasse = rtrim(strtr(base64_encode(random_bytes(32)), '+/', '-_'), '=');
        $users = $app->users();
        if ($existant !== null) {
            if (!$users->replacePendingRegistration($existant->id, $motDePasse, $nom, $profession, $numeroOrdre, $invitationId, $ecole)) {
                throw ApiException::conflict('registration_changed', 'Ce compte vient de changer : recommencez la connexion.');
            }
            $id = $existant->id;
        } else {
            try {
                $id = $users->create($email, $motDePasse, $nom, $profession, $numeroOrdre, $invitationId, $ecole)->id;
            } catch (ApiException $e) {
                if ($e->errorCode() === 'email_taken') {
                    throw ApiException::conflict('registration_changed', 'Ce compte vient d\'être créé : recommencez la connexion.');
                }
                throw $e;
            }
        }
        $users->recordTermsAcceptance($id, Terms::VERSION);
        $users->recordSignupFlags($id, $signaux);
        // Adresse vérifiée par le fournisseur : confirmée d'emblée (validation par un
        // administrateur ensuite, selon accounts.require_validation et les domaines validés).
        $users->confirmEmail($id);
        return $id;
    }

    private static function refuserCompteBloque(User $user): void
    {
        if ($user->status === User::STATUS_REFUSED) {
            throw ApiException::forbidden('account_refused', 'Votre inscription n\'a pas été validée.');
        }
        if ($user->status === User::STATUS_DISABLED) {
            throw ApiException::forbidden('account_disabled', 'Ce compte est désactivé.');
        }
    }

    /** Nom transmis par Apple à la première autorisation (champ « user », JSON non signé). */
    private static function nomApple(?string $user): ?string
    {
        $donnees = $user === null ? null : json_decode($user, true);
        if (!is_array($donnees) || !is_array($donnees['name'] ?? null)) {
            return null;
        }
        $nom = trim(implode(' ', array_filter([
            is_string($donnees['name']['firstName'] ?? null) ? $donnees['name']['firstName'] : '',
            is_string($donnees['name']['lastName'] ?? null) ? $donnees['name']['lastName'] : '',
        ])));
        return $nom === '' ? null : $nom;
    }

    public static function adresseRetour(App $app, string $fournisseur): string
    {
        return $app->config()->baseUrl() . rtrim($app->config()->string('api_prefix', '/api/v1'), '/')
            . '/auth/external/' . rawurlencode($fournisseur) . '/callback';
    }

    private static function libelle(string $fournisseur): string
    {
        return $fournisseur === Provider::APPLE ? 'Apple' : 'Google';
    }

    /** Petite page HTML (retour du fournisseur), sans script ni ressource externe. */
    private static function page(string $titre, string $corps, int $statut = 200): Response
    {
        $html = '<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">'
            . '<title>' . self::h($titre) . ' — VetNutri</title><style>'
            . 'body{font-family:system-ui,sans-serif;background:#F5F5F5;margin:0;display:flex;min-height:100vh;align-items:center;justify-content:center}'
            . 'main{background:#fff;border-radius:6px;padding:24px;max-width:420px;box-shadow:0 1px 4px rgba(0,0,0,.2)}'
            . 'h1{color:#008B8B;font-weight:400;font-size:22px;margin-top:0}.code{font-size:28px;letter-spacing:.1em;font-family:monospace;text-align:center}input.code{box-sizing:border-box;width:100%;padding:8px;margin-bottom:12px;border:1px solid #999;border-radius:4px;text-transform:uppercase}.erreur{color:#B00020}'
            . 'button{border:0;padding:12px;width:100%;background:#008B8B;color:#fff;font-size:15px;border-radius:4px;cursor:pointer}.petit{font-size:13px;color:#555}a{color:#008B8B}'
            . '</style></head><body><main><h1>' . self::h($titre) . '</h1>' . $corps . '</main></body></html>';
        return (new Response($statut, $html, ['Content-Type' => 'text/html; charset=utf-8']))
            ->withHeader('Content-Security-Policy', "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'");
    }

    private static function h(string $texte): string
    {
        return htmlspecialchars($texte, ENT_QUOTES | ENT_HTML5, 'UTF-8');
    }

    private static function envoyer(App $app, \VetNutri\Mail\Message $message): void
    {
        try {
            $app->mailer()->send($message);
        } catch (\Throwable $e) {
            Log::warning('auth : échec d\'envoi d\'un courriel (' . $e::class . ')');
        }
    }
}
