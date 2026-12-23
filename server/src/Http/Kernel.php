<?php

declare(strict_types=1);

namespace VetNutri\Http;

use Throwable;
use VetNutri\App;
use VetNutri\Auth\Session;
use VetNutri\Auth\SessionManager;
use VetNutri\Support\Log;
use VetNutri\User\User;

/**
 * Chaîne de traitement d'une requête API :
 * routage → session (cookie) → plafond de requêtes → contrôle d'accès de la route → CSRF →
 * contrôleur → réponse JSON. Toute exception devient une réponse JSON
 * {"error", "message"} ; une erreur inattendue donne 500 sans aucun détail
 * (sauf en mode debug) et est journalisée sans donnée personnelle.
 */
final class Kernel
{
    /** En-têtes de toutes les réponses de l'API (doublent ceux du .htaccess). */
    private const ENTETES = [
        'Cache-Control' => 'no-store',
        'X-Content-Type-Options' => 'nosniff',
        'Referrer-Policy' => 'no-referrer',
        'Content-Security-Policy' => "default-src 'none'; frame-ancestors 'none'",
        'X-Frame-Options' => 'DENY',
        // Aussi posés par public/.htaccess : ils restent là si mod_headers manque.
        'Strict-Transport-Security' => 'max-age=31536000; includeSubDomains',
        'Cross-Origin-Opener-Policy' => 'same-origin',
        'Permissions-Policy' => 'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
    ];

    /** Taille maximale d'un corps de requête par défaut (http.max_body_bytes). */
    public const DEFAULT_MAX_BODY_BYTES = 16 * 1024 * 1024;
    /** Taille maximale du corps d'une route publique (connexion, inscription… : quelques champs). */
    public const MAX_PUBLIC_BODY_BYTES = 64 * 1024;

    public function __construct(private readonly App $app)
    {
    }

    public function handle(Request $request): Response
    {
        $effacerCookie = false;
        try {
            $response = $this->traiter($request, $effacerCookie);
        } catch (ApiException $e) {
            $response = Response::error($e->status(), $e->errorCode(), $e->getMessage(), $e->extra());
            foreach ($e->headers() as $nom => $valeur) {
                $response = $response->withHeader($nom, $valeur);
            }
        } catch (Throwable $e) {
            $response = $this->erreurInterne($e);
        }
        if ($effacerCookie) {
            $response = $response->withCookie($this->app->sessions()->clearCookieHeader());
        }
        foreach (self::ENTETES as $nom => $valeur) {
            if ($response->header($nom) === null) {
                $response = $response->withHeader($nom, $valeur);
            }
        }
        return $response;
    }

    private function traiter(Request $request, bool &$effacerCookie): Response
    {
        $prefixe = rtrim($this->app->config()->string('api_prefix', '/api/v1'), '/');
        $chemin = $request->path();
        if ($chemin !== $prefixe && !str_starts_with($chemin, $prefixe . '/')) {
            throw ApiException::notFound();
        }
        $chemin = substr($chemin, strlen($prefixe));
        $chemin = $chemin === '' ? '/' : ($chemin !== '/' ? rtrim($chemin, '/') : $chemin);

        [$route, $params] = $this->app->router()->match($request->method(), $chemin);
        $this->controlerTaille($request, $route);
        if (!$route->formPost) {
            self::controlerOrigineEtType($request);
        }

        [$session, $user] = $this->resoudreSession($request, $effacerCookie);
        $this->controlerDebit($request, $user);
        $this->controlerAcces($route, $session, $user);

        if ($route->csrf && $request->method() !== 'GET') {
            if ($session === null || !$this->app->sessions()->verifyCsrf($session, $request->header('X-CSRF-Token'))) {
                throw ApiException::forbidden('csrf_invalid', 'Jeton anti-CSRF absent ou invalide. Rechargez la page.');
            }
        }

        $resultat = ($route->handler)($request->withRouting($params, $session, $user), $this->app);
        return match (true) {
            $resultat instanceof Response => $resultat,
            $resultat === null => Response::noContent(),
            is_array($resultat) => Response::json($resultat),
            default => throw new \UnexpectedValueException('Le contrôleur doit renvoyer une Response, un tableau ou null.'),
        };
    }

    /**
     * @return array{0: Session|null, 1: User|null}
     */
    private function resoudreSession(Request $request, bool &$effacerCookie): array
    {
        $jeton = $request->cookie(SessionManager::COOKIE_NAME);
        if ($jeton === null || $jeton === '') {
            return [null, null];
        }
        $sessions = $this->app->sessions();
        $session = $sessions->resume($jeton);
        if ($session === null) {
            $effacerCookie = true;
            return [null, null];
        }
        $user = $this->app->users()->findById($session->userId);
        if ($user === null || $user->isBlocked()) {
            // Compte supprimé, refusé ou désactivé entre-temps : la session tombe.
            $sessions->destroyById($session->id);
            $effacerCookie = true;
            return [null, null];
        }
        return [$session, $user];
    }

    /**
     * Requêtes d'écriture (toute méthode autre que GET/HEAD) :
     *  - un corps non vide doit être déclaré « Content-Type: application/json »
     *    (sinon 415). Un formulaire HTML d'un autre site ne peut envoyer que
     *    text/plain, urlencoded ou multipart sans requête de prévérification
     *    CORS (refusée : l'API n'envoie aucun en-tête CORS). Sans ce contrôle,
     *    un formulaire « text/plain » dont le corps forme un JSON valide
     *    connecterait la victime au compte d'un tiers (login CSRF) : les routes
     *    publiques n'ont pas de jeton CSRF ;
     *  - « Sec-Fetch-Site: cross-site » (envoyé par les navigateurs récents)
     *    est refusé (403) : l'application ne sert jamais d'écriture intersite.
     */
    /**
     * Corps trop gros (Content-Length annoncé ou corps lu) : 413 too_large,
     * avant toute lecture du JSON. Le client découpe alors son envoi.
     */
    private function controlerTaille(Request $request, Route $route): void
    {
        $max = $this->app->config()->int('http.max_body_bytes', self::DEFAULT_MAX_BODY_BYTES);
        if ($route->auth === Router::AUTH_NONE) {
            // Sans session, personne n'a de raison d'envoyer plus que quelques champs.
            $max = min($max, self::MAX_PUBLIC_BODY_BYTES);
        }
        $annoncee = $request->header('content-length');
        $trop = strlen($request->body()) > $max
            || ($annoncee !== null && ctype_digit($annoncee) && (strlen($annoncee) > 18 || (int) $annoncee > $max));
        if ($trop) {
            throw new ApiException(413, 'too_large', sprintf('Requête trop volumineuse : %d octets au plus. Découpez l\'envoi.', $max));
        }
    }

    private static function controlerOrigineEtType(Request $request): void
    {
        $methode = $request->method();
        if ($methode === 'GET' || $methode === 'HEAD') {
            return;
        }
        if (strtolower(trim((string) $request->header('Sec-Fetch-Site'))) === 'cross-site') {
            throw ApiException::forbidden('cross_site_request', 'Requête refusée : elle provient d\'un autre site.');
        }
        if ($request->body() === '') {
            return;
        }
        $type = strtolower(trim(explode(';', (string) $request->header('Content-Type'))[0]));
        if ($type !== 'application/json') {
            throw new ApiException(415, 'unsupported_media_type', 'Le corps de la requête doit être envoyé en JSON (Content-Type: application/json).');
        }
    }

    /**
     * Plafond du nombre de requêtes (RequestThrottle) : par compte quand la
     * session est valide (un cookie inventé compte pour l'adresse réseau),
     * sinon par adresse réseau. 429 rate_limited avant tout travail.
     */
    private function controlerDebit(Request $request, ?User $user): void
    {
        try {
            $attente = $this->app->requestThrottle()->admit($user?->id, $request->ip());
        } catch (Throwable $e) {
            // Compteur indisponible (migration 0018 pas encore passée…) : la requête passe,
            // sinon la route de migration elle-même serait fermée.
            Log::error('Plafond de requêtes indisponible : ' . $e::class);
            return;
        }
        if ($attente !== null) {
            throw new ApiException(
                429,
                'rate_limited',
                sprintf('Trop de requêtes : réessayez dans %d secondes.', $attente),
                [],
                ['Retry-After' => (string) $attente]
            );
        }
    }

    private function controlerAcces(Route $route, ?Session $session, ?User $user): void
    {
        if ($route->auth === Router::AUTH_NONE) {
            return;
        }
        if ($session === null || $user === null) {
            throw ApiException::unauthorized();
        }
        if ($route->auth === Router::AUTH_SESSION) {
            return;
        }
        if (!$user->isActive()) {
            throw new ApiException(403, 'account_pending', 'Votre compte est en attente de validation.', ['status' => $user->status]);
        }
        if ($route->auth === Router::AUTH_ADMIN) {
            if (!$user->isAdmin()) {
                throw ApiException::forbidden('admin_required', 'Réservé aux administrateurs.');
            }
            if (!$session->totpVerified) {
                throw ApiException::forbidden('admin_totp_required', 'Reconnectez-vous avec la double authentification pour administrer.');
            }
        }
    }

    private function erreurInterne(Throwable $e): Response
    {
        // Pas de message d'exception PDO dans le journal : il peut citer une valeur.
        $resume = $e instanceof \PDOException
            ? sprintf('%s SQLSTATE %s', $e::class, (string) $e->getCode())
            : sprintf('%s : %s', $e::class, $e->getMessage());
        Log::error(sprintf('%s (%s:%d)', $resume, basename($e->getFile()), $e->getLine()));

        $extra = [];
        if ($this->app->config()->isDebug()) {
            $extra['debug'] = [
                'exception' => $e::class,
                'detail' => $e->getMessage(),
                'at' => basename($e->getFile()) . ':' . $e->getLine(),
            ];
        }
        return Response::error(500, 'internal_error', 'Erreur interne du serveur.', $extra);
    }
}
