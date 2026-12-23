<?php

declare(strict_types=1);

namespace VetNutri\Http;

use Closure;
use InvalidArgumentException;

/**
 * Table des routes de l'API. Les chemins sont relatifs au préfixe (/api/v1).
 *
 * Chaque module déclare ses routes dans son propre fichier src/Routes/<module>.php,
 * chargé automatiquement (voir Kernel) :
 *
 *     return static function (Router $r): void {
 *         $r->get('/workspaces/{id}', function (Request $req, App $app): array { … });
 *         $r->post('/auth/login', $handler, ['auth' => Router::AUTH_NONE, 'csrf' => false]);
 *     };
 *
 * Le gestionnaire reçoit (Request, App) et renvoie une Response, ou un tableau
 * (JSON 200), ou null (204).
 *
 * Options :
 *  - auth : AUTH_ACTIVE (défaut : compte actif), AUTH_SESSION (toute session,
 *           y compris compte en attente), AUTH_ADMIN (rôle admin + session
 *           validée par TOTP), AUTH_NONE (public) ;
 *  - csrf : vrai par défaut ; pour toute méthode autre que GET, l'en-tête
 *           X-CSRF-Token doit égaler le jeton de la session. À mettre à false
 *           seulement pour les routes publiques listées dans la spécification
 *           (register, login, verify-email, password/forgot, password/reset) ;
 *  - externe : faux par défaut ; vrai pour le retour d'un fournisseur d'identité (formulaire
 *           POST d'un autre site, voir Route::$externe), jamais pour une autre route.
 */
final class Router
{
    public const AUTH_NONE = 'none';
    public const AUTH_SESSION = 'session';
    public const AUTH_ACTIVE = 'active';
    public const AUTH_ADMIN = 'admin';

    private const AUTHS = [self::AUTH_NONE, self::AUTH_SESSION, self::AUTH_ACTIVE, self::AUTH_ADMIN];
    private const METHODES = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'];

    /** @var list<Route> */
    private array $routes = [];

    /** @param array{auth?: string, csrf?: bool, externe?: bool} $options */
    public function get(string $motif, callable $handler, array $options = []): void
    {
        $this->add('GET', $motif, $handler, $options);
    }

    /** @param array{auth?: string, csrf?: bool, externe?: bool} $options */
    public function post(string $motif, callable $handler, array $options = []): void
    {
        $this->add('POST', $motif, $handler, $options);
    }

    /** @param array{auth?: string, csrf?: bool, externe?: bool} $options */
    public function put(string $motif, callable $handler, array $options = []): void
    {
        $this->add('PUT', $motif, $handler, $options);
    }

    /** @param array{auth?: string, csrf?: bool, externe?: bool} $options */
    public function patch(string $motif, callable $handler, array $options = []): void
    {
        $this->add('PATCH', $motif, $handler, $options);
    }

    /** @param array{auth?: string, csrf?: bool, externe?: bool} $options */
    public function delete(string $motif, callable $handler, array $options = []): void
    {
        $this->add('DELETE', $motif, $handler, $options);
    }

    /** @param array{auth?: string, csrf?: bool, externe?: bool} $options */
    public function add(string $methode, string $motif, callable $handler, array $options = []): void
    {
        $methode = strtoupper($methode);
        if (!in_array($methode, self::METHODES, true)) {
            throw new InvalidArgumentException('Méthode HTTP non prise en charge : ' . $methode);
        }
        if (!str_starts_with($motif, '/')) {
            throw new InvalidArgumentException('Un motif de route commence par « / » : ' . $motif);
        }
        $auth = $options['auth'] ?? self::AUTH_ACTIVE;
        if (!in_array($auth, self::AUTHS, true)) {
            throw new InvalidArgumentException('Option auth inconnue : ' . $auth);
        }
        foreach ($this->routes as $existante) {
            if ($existante->method === $methode && $existante->pattern === $motif) {
                // Deux modules qui déclarent la même route : erreur de programmation.
                throw new InvalidArgumentException(sprintf('Route déjà déclarée : %s %s', $methode, $motif));
            }
        }

        $noms = [];
        $regex = preg_replace_callback(
            '#\{([a-zA-Z_][a-zA-Z0-9_]*)\}|[^{]+#',
            static function (array $m) use (&$noms): string {
                if (isset($m[1]) && $m[1] !== '') {
                    $noms[] = $m[1];
                    return '([^/]+)';
                }
                return preg_quote($m[0], '#');
            },
            $motif
        );

        $this->routes[] = new Route(
            $methode,
            $motif,
            '#^' . $regex . '$#',
            $noms,
            Closure::fromCallable($handler),
            $auth,
            (bool) ($options['csrf'] ?? true),
            (bool) ($options['externe'] ?? false),
        );
    }

    /**
     * Cherche la route d'une requête.
     *
     * @return array{0: Route, 1: array<string, string>}
     * @throws ApiException 404 (chemin inconnu) ou 405 (méthode non permise)
     */
    public function match(string $methode, string $chemin): array
    {
        $permises = [];
        foreach ($this->routes as $route) {
            if (!preg_match($route->regex, $chemin, $m)) {
                continue;
            }
            if ($route->method !== $methode) {
                $permises[] = $route->method;
                continue;
            }
            $params = [];
            foreach ($route->noms as $i => $nom) {
                $params[$nom] = rawurldecode($m[$i + 1]);
            }
            return [$route, $params];
        }
        if ($permises !== []) {
            throw new ApiException(405, 'method_not_allowed', 'Méthode non permise pour cette adresse.', [], [
                'Allow' => implode(', ', array_unique($permises)),
            ]);
        }
        throw ApiException::notFound();
    }

    /** @return list<Route> */
    public function routes(): array
    {
        return $this->routes;
    }

    /**
     * Charge tous les fichiers de routes d'un dossier (ordre alphabétique).
     * Chaque fichier renvoie une fonction (Router $r): void.
     */
    public function loadDirectory(string $dossier): void
    {
        $fichiers = glob(rtrim($dossier, '/') . '/*.php') ?: [];
        sort($fichiers);
        foreach ($fichiers as $fichier) {
            $enregistreur = (static fn (string $f): mixed => require $f)($fichier);
            if (!is_callable($enregistreur)) {
                throw new InvalidArgumentException('Le fichier de routes doit renvoyer une fonction : ' . basename($fichier));
            }
            $enregistreur($this);
        }
    }
}
