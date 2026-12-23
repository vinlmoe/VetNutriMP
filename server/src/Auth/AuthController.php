<?php

declare(strict_types=1);

namespace VetNutri\Auth;

use VetNutri\App;
use VetNutri\Crypto\BlindIndex;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Legal\Terms;
use VetNutri\Mail\Message;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;
use VetNutri\User\User;
use VetNutri\User\UserRepository;

/**
 * Contrôleur des routes /auth/* (voir src/Routes/auth.php).
 *
 * Principes :
 *  - aucune réponse ne permet de savoir si une adresse a un compte
 *    (inscription et mot de passe oublié répondent toujours de la même façon,
 *    après les mêmes validations) ;
 *  - la connexion est limitée (voir RateLimiter) : 5 échecs en 15 min par
 *    IP et par couple (adresse, IP), plafond global par adresse, 5 codes de
 *    double authentification faux par compte ;
 *  - la double authentification est exigée à la connexion de tout compte qui
 *    l'a activée, donc de tout administrateur (elle lui est obligatoire) ;
 *  - un échec d'envoi de courriel est journalisé sans adresse et ne change
 *    pas la réponse ;
 *  - un courriel n'appelle la personne par son nom que si l'adresse a été
 *    confirmée : avant, le nom est un texte choisi par quiconque a saisi
 *    l'adresse (voir nomPourCourriel).
 */
final class AuthController
{
    /** Inscriptions par IP et par heure (courriels envoyés à des tiers). */
    private const REGISTER_MAX_PAR_IP = 10;
    /** Inscriptions par adresse de courriel et par heure (courriels envoyés à cette adresse). */
    private const REGISTER_MAX_PAR_ADRESSE = 3;
    /** Demandes de réinitialisation : par adresse et par IP, par heure. */
    private const FORGOT_MAX_PAR_ADRESSE = 3;
    private const FORGOT_MAX_PAR_IP = 20;
    private const HEURE = 3600;
    /** Confirmations par mot de passe (désactivation de la double authentification). */
    private const REAUTH_MAX = 5;
    private const REAUTH_FENETRE = 900;

    private const NOM_MAX = 200;
    private const NUMERO_ORDRE_MAX = 50;

    // --- Inscription -------------------------------------------------------

    /**
     * POST /auth/register/challenge → {required, challenge?, difficulty?, minDelay?, expiresIn?}
     *
     * Défi anti-robot à résoudre avant l'inscription (voir RegistrationChallenge).
     * required à faux quand il est désactivé (registration.challenge).
     */
    public static function registerChallenge(Request $req, App $app): array
    {
        if (!$app->config()->bool('registration.challenge', true)) {
            return ['required' => false];
        }
        return ['required' => true] + $app->registrationChallenge()->issue($req->ip());
    }

    /**
     * POST /auth/register {email, password, displayName, profession, ordinalNumber?, school?, invitationKey?,
     *                     acceptTerms: true, termsVersion?, challenge, solution}
     * → 201, même réponse que l'adresse ait déjà un compte ou non.
     *
     * challenge / solution : défi de POST /auth/register/challenge et sa solution, vérifiés après
     * les champs du formulaire (une faute de saisie ne consomme pas le défi) et avant tout travail
     * coûteux ; 422 challenge_required ou challenge_invalid.
     *
     * acceptTerms (case « J'accepte les conditions générales d'utilisation ») est obligatoire ;
     * termsVersion, si présent, doit être la version publiée (Terms::VERSION, sinon 409
     * terms_outdated : la page affichait un texte ancien). La version acceptée est notée sur le
     * compte créé ou remplacé, jamais sur un compte existant (la personne qui saisit l'adresse
     * n'en est peut-être pas titulaire).
     */
    public static function register(Request $req, App $app): Response
    {
        $limiteur = $app->rateLimiter();
        if ($limiteur->isLimited('register_ip', $req->ip(), self::REGISTER_MAX_PAR_IP, self::HEURE)) {
            throw ApiException::tooManyRequests(self::HEURE, 'Trop d\'inscriptions depuis cette adresse réseau. Réessayez plus tard.');
        }

        // Toutes les validations AVANT de chercher l'adresse : une erreur ne
        // doit pas dépendre de l'existence du compte.
        $email = self::emailValide($req);
        $motDePasse = (string) $req->rawString('password');
        $app->passwords()->validate($motDePasse);
        $nom = UserRepository::validateDisplayName((string) $req->string('displayName', true, self::NOM_MAX));
        $profession = (string) $req->enum('profession', User::PROFESSIONS);
        $numeroOrdre = UserRepository::validateOrdinalNumber($req->string('ordinalNumber', false, self::NUMERO_ORDRE_MAX));
        // Un enseignant déclare son établissement dès l'inscription (montré à l'administrateur).
        $ecole = UserRepository::validateSchool($req->string('school', false, self::NOM_MAX));
        if ($profession === 'enseignant' && $ecole === null) {
            throw ApiException::validation('Indiquez votre établissement d\'enseignement.', 'school');
        }
        self::exigerAcceptationConditions($req);
        // Défi anti-robot, avant la clé d'invitation : essayer des clés coûte un défi par essai.
        $defiExige = $app->config()->bool('registration.challenge', true);
        $dureeSaisie = null;
        if ($defiExige) {
            $dureeSaisie = $app->registrationChallenge()->verify(
                $req->string('challenge', false, 200),
                $req->string('solution', false, 20),
                $req->ip()
            );
        }
        $invitationId = null;
        $cle = $req->string('invitationKey', false, 200);
        if ($cle !== null) {
            $invitation = $app->invitations()->findValid($cle)
                ?? throw new ApiException(422, 'invalid_invitation', 'Clé d\'invitation invalide ou expirée.', ['field' => 'invitationKey']);
            $invitationId = $invitation['id'];
        }
        // Pré-tri (SignupScreening) : signaux relevés AVANT de compter cette inscription, gardés
        // sur le compte pour l'administrateur ; la réponse n'en dépend pas.
        $signaux = SignupScreening::encode(SignupScreening::evaluate([
            'email' => $email,
            'displayName' => $nom,
            'profession' => $profession,
            'ordinalNumber' => $numeroOrdre,
            'userAgent' => $req->header('User-Agent'),
            'acceptLanguage' => $req->header('Accept-Language'),
            'origin' => $req->header('Origin'),
            'secFetchSite' => $req->header('Sec-Fetch-Site'),
            'secondsToSubmit' => $dureeSaisie,
            'registrationsFromNetwork' => $limiteur->count('register_ip', $req->ip(), self::HEURE),
            'siteBusy' => $app->registrationChallenge()->isSiteBusy(),
        ]));
        // Compté puis vérifié : des inscriptions simultanées ne passent pas ensemble sous le plafond
        if (!$limiteur->reserve('register_ip', $req->ip(), self::REGISTER_MAX_PAR_IP, self::HEURE)) {
            throw ApiException::tooManyRequests(self::HEURE, 'Trop d\'inscriptions depuis cette adresse réseau. Réessayez plus tard.');
        }
        $app->registrationChallenge()->recordRegistration();

        $reponse = Response::json([
            'status' => User::STATUS_PENDING_EMAIL,
            'message' => 'Si cette adresse peut être utilisée, un courriel de confirmation vient d\'y être envoyé. Ouvrez le lien qu\'il contient (valable 48 heures).',
        ], 201);
        // Au plus 3 inscriptions par adresse et par heure : au-delà, même
        // réponse mais plus aucun courriel (un tiers ne peut pas faire écrire
        // en boucle à une adresse qui n'est pas la sienne).
        $adresse = BlindIndex::normalizeEmail($email);
        if (!$limiteur->reserve('register_account', $adresse, self::REGISTER_MAX_PAR_ADRESSE, self::HEURE)) {
            return $reponse;
        }

        $existant = $app->users()->findByEmail($email);
        if ($existant === null) {
            try {
                $user = $app->users()->create($email, $motDePasse, $nom, $profession, $numeroOrdre, $invitationId, $ecole);
                $app->users()->recordTermsAcceptance($user->id, Terms::VERSION);
                $app->users()->recordSignupFlags($user->id, $signaux);
                $jeton = $app->tokens()->create(OneTimeTokens::EMAIL_VERIFICATION, $user->id);
                self::envoyer($app, $app->mailTemplates()->emailVerification($user->email, $jeton));
            } catch (ApiException $e) {
                if ($e->errorCode() !== 'email_taken') {
                    throw $e;
                }
                // Inscription simultanée avec la même adresse : même réponse.
            }
        } elseif ($existant->status === User::STATUS_PENDING_EMAIL) {
            // Adresse jamais confirmée : la nouvelle inscription REMPLACE
            // l'ancienne (mot de passe, nom, profession, clé d'invitation) et
            // ferme ses sessions. Sinon, la première personne à avoir saisi
            // l'adresse garderait le compte que le titulaire va confirmer
            // (pré-détournement de compte).
            if ($app->users()->replacePendingRegistration($existant->id, $motDePasse, $nom, $profession, $numeroOrdre, $invitationId, $ecole)) {
                $app->users()->recordTermsAcceptance($existant->id, Terms::VERSION);
                $app->users()->recordSignupFlags($existant->id, $signaux);
                $jeton = $app->tokens()->create(OneTimeTokens::EMAIL_VERIFICATION, $existant->id);
                self::envoyer($app, $app->mailTemplates()->emailVerification($existant->email, $jeton));
            }
        } else {
            // Même coût de calcul que la création (hachage du mot de passe).
            $app->passwords()->hash($motDePasse);
            self::envoyer($app, $app->mailTemplates()->accountAlreadyExists($existant->email, self::nomPourCourriel($existant)));
        }

        return $reponse;
    }

    /**
     * POST /auth/verify-email {token} : confirme l'adresse. Le compte devient
     * actif (avec une clé d'invitation valide, il rejoint aussi l'espace) ;
     * si accounts.require_validation est vrai, un compte sans clé attend la
     * validation d'un administrateur.
     */
    public static function verifyEmail(Request $req, App $app): array
    {
        $jeton = (string) $req->string('token', true, 128);
        $userId = $app->tokens()->consume(OneTimeTokens::EMAIL_VERIFICATION, $jeton)
            ?? throw self::jetonInvalide();
        $user = $app->users()->confirmEmail($userId);
        $message = $user->isActive()
            ? 'Adresse confirmée : votre compte est actif.'
            : 'Adresse confirmée : votre inscription attend la validation d\'un administrateur.';
        return ['status' => $user->status, 'message' => $message];
    }

    /**
     * POST /auth/confirm-email-change {token} : l'adresse de connexion devient celle qui a reçu le
     * lien. Toutes les sessions sont fermées ; l'ancienne adresse est prévenue.
     */
    public static function confirmEmailChange(Request $req, App $app): array
    {
        $change = $app->emailChanges()->confirm((string) $req->string('token', true, 128)) ?? throw self::jetonInvalide();
        $user = $change['after'];
        $app->sessions()->destroyAllForUser($user->id);
        // Identité recopiée dans les écoles où le compte est inscrit.
        foreach (array_column($app->schoolStudents()->schoolsOf($user->id), 'workspaceId') as $ecole) {
            $app->schoolStudents()->refresh($ecole, $user->id);
        }
        $app->adminLog()->record(null, 'user_email_change', 'user', $user->id);
        self::envoyer($app, $app->mailTemplates()->emailChanged($change['before']->email, self::nomPourCourriel($change['before'])));
        return ['status' => 'email_changed', 'message' => 'Adresse modifiée. Reconnectez-vous avec votre nouvelle adresse.'];
    }

    // --- Connexion ---------------------------------------------------------

    /**
     * POST /auth/login {email, password, totp?, remember?}
     *
     * « remember » vrai (applications installées) : session durable, voir SessionManager.
     *
     * 401 invalid_credentials (adresse inconnue ou mot de passe faux, même
     * réponse), 401 totp_required (code absent), 401 invalid_totp, 403 pour un
     * compte refusé ou désactivé, 429 après trop d'échecs (voir RateLimiter).
     * Un compte en attente se connecte mais n'accède qu'à /auth/me et
     * /auth/logout.
     *
     * Plafond global du compte atteint (attaque répartie) : 429, que le mot
     * de passe soit juste ou non (aucun indice), sauf pour un compte à double
     * authentification qui présente le bon mot de passe depuis une IP sans
     * échec récent : il passe à la vérification du code. Le titulaire d'un
     * compte administrateur ne peut donc pas être tenu hors ligne.
     */
    public static function login(Request $req, App $app): Response
    {
        $email = (string) $req->string('email', true, 254);
        $motDePasse = (string) $req->rawString('password', true, PasswordHasher::MAX_BYTES);
        $code = $req->string('totp', false, 64);
        $ip = $req->ip();

        $limiteur = $app->rateLimiter();
        $limiteur->assertLoginAllowed($email, $ip);
        $sousAttaque = $limiteur->isAccountUnderAttack($email);

        $user = $app->users()->findByEmail($email);
        $ipSansEchec = !$limiteur->hasRecentFailures($ip);
        if (!$app->passwords()->verify($motDePasse, $user?->passwordHash) || $user === null) {
            $limiteur->recordLoginFailure($email, $ip);
            // Compte à double authentification sous attaque, depuis une IP sans échec : un bon
            // mot de passe y recevrait « totp_required » (ou « invalid_totp » avec un code faux).
            // Même réponse pour un mauvais : sinon le mot de passe se chercherait en ligne,
            // une IP neuve par essai, le second facteur restant seul rempart.
            if ($sousAttaque && $ipSansEchec && $user !== null && ($user->isAdmin() || $user->totpEnabled)) {
                throw $code === null
                    ? ApiException::unauthorized('totp_required', 'Saisissez le code de votre application d\'authentification ou un code de secours.')
                    : ApiException::unauthorized('invalid_totp', 'Code de double authentification incorrect.');
            }
            throw $sousAttaque
                ? $limiteur->tooManyAttempts()
                : ApiException::unauthorized('invalid_credentials', 'Adresse ou mot de passe incorrect.');
        }
        $doubleAuthentification = $user->isAdmin() || $user->totpEnabled;
        // Compte sous attaque : passent encore un appareil déjà connu de ce
        // compte (le bon mot de passe vient d'être vérifié) et un compte à
        // double authentification depuis une IP sans échec récent.
        $jetonAppareil = $req->cookie(KnownDevices::COOKIE_NAME);
        $appareilConnu = $app->knownDevices()->isKnown($user->id, $jetonAppareil);
        if ($sousAttaque && !$appareilConnu && (!$doubleAuthentification || $limiteur->hasRecentFailures($ip))) {
            throw $limiteur->tooManyAttempts();
        }

        if ($user->status === User::STATUS_REFUSED) {
            throw ApiException::forbidden('account_refused', 'Votre inscription n\'a pas été validée.');
        }
        if ($user->status === User::STATUS_DISABLED) {
            throw ApiException::forbidden('account_disabled', 'Ce compte est désactivé.');
        }

        // Double authentification : obligatoire pour un administrateur, exigée
        // aussi de tout compte qui l'a activée.
        $totpVerifie = false;
        if ($doubleAuthentification) {
            if ($code === null) {
                throw ApiException::unauthorized('totp_required', 'Saisissez le code de votre application d\'authentification ou un code de secours.');
            }
            $limiteur->assertTotpAllowed($user->id);
            if (!$app->twoFactor()->verify($user->id, $code)) {
                $limiteur->recordTotpFailure($user->id, $email, $ip);
                throw ApiException::unauthorized('invalid_totp', 'Code de double authentification incorrect.');
            }
            $totpVerifie = true;
        }

        $limiteur->recordLoginSuccess($email, $ip, $user->id);
        $app->users()->recordLogin($user, $motDePasse);
        // Régénération : l'éventuelle session précédente de ce navigateur est détruite.
        // Session durable : applications installées seulement. Un navigateur envoie toujours
        // l'en-tête Origin avec une requête POST : une page web garde une session ordinaire.
        $durable = ($req->json()['remember'] ?? false) === true && $req->header('Origin') === null;
        [$session, $jeton] = $app->sessions()->start($user->id, $totpVerifie, $req->cookie(SessionManager::COOKIE_NAME), $durable);
        $user = $app->users()->requireById($user->id);

        $appareils = $app->knownDevices();
        return Response::json(self::profil($app, $user, $session))
            ->withCookie($app->sessions()->cookieHeader($jeton, $durable))
            ->withCookie($appareils->cookieHeader($appareils->remember($user->id, $jetonAppareil)));
    }

    /** POST /auth/logout : ferme la session courante et efface le cookie. */
    public static function logout(Request $req, App $app): Response
    {
        $app->sessions()->destroyById($req->requireSession()->id);
        return Response::noContent()->withCookie($app->sessions()->clearCookieHeader());
    }

    /** GET /auth/me : compte, statut, rôle, espaces et jeton CSRF de la session. */
    public static function me(Request $req, App $app): array
    {
        return self::profil($app, $req->requireUser(), $req->requireSession());
    }

    // --- Mot de passe ------------------------------------------------------

    /**
     * POST /auth/password/forgot {email} : toujours 202, que l'adresse ait un
     * compte ou non. Au plus 3 courriels par adresse et par heure.
     */
    public static function forgotPassword(Request $req, App $app): Response
    {
        $reponse = Response::json([
            'status' => 'accepted',
            'message' => 'Si un compte correspond à cette adresse, un courriel de réinitialisation vient d\'y être envoyé (lien valable 1 heure).',
        ], 202);

        $valeur = $req->json()['email'] ?? null;
        if (!is_string($valeur) || strlen($valeur) > 254) {
            return $reponse;
        }
        $email = trim($valeur);
        if (filter_var($email, FILTER_VALIDATE_EMAIL) === false) {
            return $reponse;
        }
        $limiteur = $app->rateLimiter();
        $adresse = BlindIndex::normalizeEmail($email);
        if ($limiteur->isLimited('password_forgot_ip', $req->ip(), self::FORGOT_MAX_PAR_IP, self::HEURE)
            || $limiteur->isLimited('password_forgot_account', $adresse, self::FORGOT_MAX_PAR_ADRESSE, self::HEURE)) {
            return $reponse;
        }
        $limiteur->hit('password_forgot_ip', $req->ip());
        $limiteur->hit('password_forgot_account', $adresse);

        $user = $app->users()->findByEmail($email);
        if ($user !== null && !$user->isBlocked()) {
            $jeton = $app->tokens()->create(OneTimeTokens::PASSWORD_RESET, $user->id);
            $message = $app->mailTemplates()->passwordReset($user->email, self::nomPourCourriel($user), $jeton);
            // Courriel envoyé après la réponse : sa durée ne dit pas si l'adresse a un compte.
            return $reponse->after(static fn () => self::envoyer($app, $message));
        }
        return $reponse;
    }

    /**
     * POST /auth/password/reset {token, newPassword} : jeton d'une heure, à
     * usage unique ; toutes les sessions du compte sont fermées.
     */
    public static function resetPassword(Request $req, App $app): Response
    {
        $jeton = (string) $req->string('token', true, 128);
        $nouveau = (string) $req->rawString('newPassword', true, PasswordHasher::MAX_BYTES);
        // Règles vérifiées avant de consommer le jeton : une saisie trop
        // courte ne doit pas faire perdre le lien.
        $app->passwords()->validate($nouveau, 'newPassword');

        $userId = $app->tokens()->consume(OneTimeTokens::PASSWORD_RESET, $jeton) ?? throw self::jetonInvalide();
        $user = $app->users()->findById($userId);
        if ($user === null || $user->isBlocked()) {
            throw self::jetonInvalide();
        }
        $app->db()->transaction(static function () use ($app, $user, $nouveau): void {
            $app->users()->updatePassword($user->id, $nouveau);
            $app->sessions()->destroyAllForUser($user->id);
            // Les appareils connus sont oubliés avec l'ancien mot de passe : un appareil
            // perdu ou volé ne garde pas le droit de passer le plafond d'échecs.
            $app->knownDevices()->forgetAll($user->id);
            // Comptes Google ou Apple liés : retirés aussi, sinon une liaison abusive
            // survivrait au changement de mot de passe.
            $app->externalLogins()->unlink($user->id);
            // Changement d'adresse demandé avec l'ancien mot de passe : annulé.
            $app->emailChanges()->cancel($user->id);
        });
        $app->rateLimiter()->resetAccount($user->email);
        self::envoyer($app, $app->mailTemplates()->passwordChanged($user->email, self::nomPourCourriel($user)));

        return Response::json([
            'status' => 'password_reset',
            'message' => 'Mot de passe modifié. Toutes les sessions ont été fermées : reconnectez-vous.',
        ])->withCookie($app->sessions()->clearCookieHeader());
    }

    // --- Double authentification -------------------------------------------

    /**
     * POST /auth/totp/setup {password} : nouveau secret (pas encore actif) et
     * URI otpauth. Mot de passe exigé : une session volée ou laissée ouverte
     * ne doit pas suffire à lier le compte à l'application d'un tiers.
     */
    public static function totpSetup(Request $req, App $app): array
    {
        $user = $req->requireUser();
        self::exigerMotDePasse($req, $app, $user);
        $resultat = $app->twoFactor()->setup($user->id, $user->email);
        return [
            'secret' => $resultat['secret'],
            'uri' => $resultat['uri'],
            'enabled' => false,
        ];
    }

    /**
     * POST /auth/totp/confirm {code} : active la double authentification et
     * renvoie les 10 codes de secours (affichés une seule fois). La session
     * courante est marquée comme validée.
     */
    public static function totpConfirm(Request $req, App $app): array
    {
        $user = $req->requireUser();
        $code = (string) $req->string('code', true, 64);
        // Essais limités comme à la connexion : sur une session laissée
        // ouverte, le code ne doit pas pouvoir être cherché par essais.
        $limiteur = $app->rateLimiter();
        if (!$limiteur->reserve('totp_confirm', $user->id, self::REAUTH_MAX, self::REAUTH_FENETRE)) {
            throw ApiException::tooManyRequests(self::REAUTH_FENETRE);
        }
        try {
            $codes = $app->twoFactor()->confirm($user->id, $code);
        } catch (ApiException $e) {
            if ($e->errorCode() !== 'validation_error') {
                $limiteur->release('totp_confirm', $user->id); // pas un code faux : essai non compté
            }
            throw $e;
        }
        $limiteur->clear('totp_confirm', $user->id);
        $session = $req->requireSession();
        $app->sessions()->markTotpVerified($session);
        // Les autres sessions du compte (ouvertes avant l'activation) sont fermées.
        $app->sessions()->destroyAllForUser($user->id, $session->id);
        self::envoyer($app, $app->mailTemplates()->totpEnabled($user->email, self::nomPourCourriel($user)));
        return [
            'enabled' => true,
            'recoveryCodes' => $codes,
            'message' => 'Double authentification activée. Conservez ces codes de secours en lieu sûr : ils ne seront plus affichés.',
        ];
    }

    /**
     * POST /auth/totp/disable {password} : désactive la double
     * authentification (mot de passe exigé). Refusé pour un administrateur.
     */
    public static function totpDisable(Request $req, App $app): ?array
    {
        $user = $req->requireUser();
        if ($user->isAdmin()) {
            throw ApiException::forbidden('totp_required_for_admin', 'La double authentification est obligatoire pour un administrateur.');
        }
        self::exigerMotDePasse($req, $app, $user);
        $app->twoFactor()->disable($user->id);
        $app->sessions()->destroyAllForUser($user->id, $req->requireSession()->id);
        self::envoyer($app, $app->mailTemplates()->totpDisabled($user->email, self::nomPourCourriel($user)));
        return null;
    }

    // --- Outils --------------------------------------------------------------

    /**
     * Réponse de /auth/me et de la connexion (par mot de passe ou par un fournisseur d'identité).
     *
     * @return array<string, mixed>
     */
    public static function profil(App $app, User $user, Session $session): array
    {
        return [
            'user' => $user->toArray(),
            'status' => $user->status,
            'role' => $user->role,
            'workspaces' => $user->isActive() ? $app->workspaces()->listForUser($user->id) : [],
            'terms' => Terms::status($user->termsVersion, Dates::dbToIso($user->termsAcceptedAt)),
            'session' => [
                'totpVerified' => $session->totpVerified,
                'expiresAt' => Dates::toIso($session->expiresAt),
            ],
            'csrfToken' => $session->csrfToken,
        ];
    }

    public static function emailValide(Request $req): string
    {
        $email = (string) $req->string('email', true, 254);
        if (filter_var($email, FILTER_VALIDATE_EMAIL) === false) {
            throw ApiException::validation('Adresse de courriel invalide.', 'email');
        }
        return $email;
    }

    /**
     * Nouvelle preuve d'identité (champ « password ») pour une action sensible
     * de la session : 422 si absent, 403 invalid_password, 429 après
     * 5 échecs en 15 min.
     */
    /**
     * Case des conditions d'utilisation cochée (acceptTerms vrai) et, si le client l'envoie,
     * version affichée identique à la version publiée.
     */
    public static function exigerAcceptationConditions(Request $req): void
    {
        $corps = $req->json();
        if (($corps['acceptTerms'] ?? null) !== true) {
            throw new ApiException(422, 'terms_not_accepted', 'Acceptez les conditions générales d\'utilisation pour continuer.', ['field' => 'acceptTerms']);
        }
        $version = $corps['termsVersion'] ?? null;
        if ($version !== null && $version !== Terms::VERSION) {
            throw new ApiException(409, 'terms_outdated', 'Les conditions générales d\'utilisation ont changé : relisez la nouvelle version avant de l\'accepter.', ['currentVersion' => Terms::VERSION]);
        }
    }

    /**
     * Preuve d'identité pour une action irréversible (suppression du compte) : mot de passe
     * (champ « password »), puis code de double authentification (champ « totp ») si le compte
     * l'a activée ou est administrateur. 403 invalid_password / 401 totp_required ou
     * invalid_totp ; mêmes limites que la connexion.
     */
    public static function exigerIdentite(Request $req, App $app, User $user): void
    {
        self::exigerMotDePasse($req, $app, $user);
        if (!$user->totpEnabled && !$user->isAdmin()) {
            return;
        }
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
    }

    private static function exigerMotDePasse(Request $req, App $app, User $user): void
    {
        $motDePasse = (string) $req->rawString('password', true, PasswordHasher::MAX_BYTES);
        $limiteur = $app->rateLimiter();
        // Essai compté avant la vérification (requêtes simultanées), retiré si le mot de passe est bon.
        if (!$limiteur->reserve('reauth', $user->id, self::REAUTH_MAX, self::REAUTH_FENETRE)) {
            throw ApiException::tooManyRequests(self::REAUTH_FENETRE);
        }
        if (!$app->passwords()->verify($motDePasse, $user->passwordHash)) {
            throw ApiException::forbidden('invalid_password', 'Mot de passe incorrect.');
        }
        $limiteur->release('reauth', $user->id);
    }

    /**
     * Nom à mettre dans un courriel : celui du compte si l'adresse a été
     * confirmée, sinon aucun (« Bonjour, ») : avant confirmation, le nom a été
     * choisi par quiconque a saisi l'adresse, peut-être pas son titulaire.
     */
    private static function nomPourCourriel(User $user): ?string
    {
        return $user->emailVerifiedAt === null ? null : $user->displayName;
    }

    /** Envoie un courriel ; un échec est journalisé (sans adresse) et n'interrompt pas la requête. */
    public static function envoyer(App $app, Message $message): void
    {
        try {
            $app->mailer()->send($message);
        } catch (\Throwable $e) {
            Log::warning('auth : échec d\'envoi d\'un courriel (' . $e::class . ')');
        }
    }

    private static function jetonInvalide(): ApiException
    {
        return ApiException::badRequest('invalid_token', 'Lien invalide ou expiré. Refaites la demande.');
    }
}
