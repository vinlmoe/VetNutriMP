<?php

declare(strict_types=1);

namespace VetNutri\Tests\Support;

use VetNutri\App;
use VetNutri\Auth\SessionManager;
use VetNutri\Http\Request;
use VetNutri\User\User;

/**
 * Client HTTP interne : appelle le Kernel (la même chaîne que
 * public/index.php) sans serveur web. Garde les cookies (Set-Cookie) et le
 * jeton CSRF, qu'il renvoie dans X-CSRF-Token sur les requêtes d'écriture.
 *
 *     $client = $this->client();
 *     $client->actingAs($user);                 // session ouverte directement
 *     $r = $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'Clinique']);
 *     self::assertSame(201, $r->status());
 *
 * Le jeton CSRF est aussi capté dans toute réponse JSON qui contient
 * « csrfToken » (ex. login, /auth/me).
 */
final class HttpClient
{
    /** @var array<string, string> */
    private array $cookies = [];

    private ?string $csrfToken = null;

    public string $ip = '203.0.113.10';

    public function __construct(private readonly App $app)
    {
    }

    /** Ouvre une session pour $user comme l'aurait fait une connexion. */
    public function actingAs(User $user, bool $totpVerified = false): self
    {
        [$session, $jeton] = $this->app->sessions()->start($user->id, $totpVerified);
        $this->cookies[SessionManager::COOKIE_NAME] = $jeton;
        $this->csrfToken = $session->csrfToken;
        return $this;
    }

    public function logout(): self
    {
        $this->cookies = [];
        $this->csrfToken = null;
        return $this;
    }

    public function setCsrfToken(?string $jeton): self
    {
        $this->csrfToken = $jeton;
        return $this;
    }

    public function csrfToken(): ?string
    {
        return $this->csrfToken;
    }

    public function cookie(string $nom): ?string
    {
        return $this->cookies[$nom] ?? null;
    }

    public function setCookie(string $nom, string $valeur): self
    {
        $this->cookies[$nom] = $valeur;
        return $this;
    }

    /** @param array<string, string> $headers */
    public function get(string $chemin, array $headers = []): TestResponse
    {
        return $this->request('GET', $chemin, null, $headers);
    }

    /**
     * @param array<string, mixed>|null $json
     * @param array<string, string> $headers
     */
    public function post(string $chemin, ?array $json = null, array $headers = []): TestResponse
    {
        return $this->request('POST', $chemin, $json, $headers);
    }

    /**
     * @param array<string, mixed>|null $json
     * @param array<string, string> $headers
     */
    public function put(string $chemin, ?array $json = null, array $headers = []): TestResponse
    {
        return $this->request('PUT', $chemin, $json, $headers);
    }

    /**
     * @param array<string, mixed>|null $json
     * @param array<string, string> $headers
     */
    public function patch(string $chemin, ?array $json = null, array $headers = []): TestResponse
    {
        return $this->request('PATCH', $chemin, $json, $headers);
    }

    /** @param array<string, string> $headers */
    public function delete(string $chemin, array $headers = []): TestResponse
    {
        return $this->request('DELETE', $chemin, null, $headers);
    }

    /**
     * Requête vers l'API. $chemin est relatif au préfixe (/health) ou absolu
     * (/api/v1/health) ; il peut porter une chaîne de requête.
     *
     * @param array<string, mixed>|null $json
     * @param array<string, string> $headers
     */
    public function request(string $methode, string $chemin, ?array $json = null, array $headers = [], ?string $corpsBrut = null): TestResponse
    {
        $prefixe = rtrim($this->app->config()->string('api_prefix', '/api/v1'), '/');
        if (!str_starts_with($chemin, $prefixe . '/') && $chemin !== $prefixe) {
            $chemin = $prefixe . $chemin;
        }
        $query = [];
        $partie = parse_url($chemin, PHP_URL_QUERY);
        if (is_string($partie)) {
            parse_str($partie, $query);
        }
        $chemin = (string) parse_url($chemin, PHP_URL_PATH);

        $corps = $corpsBrut ?? ($json === null ? '' : json_encode($json, JSON_THROW_ON_ERROR));
        if ($corps !== '') {
            $headers += ['Content-Type' => 'application/json'];
        }
        if ($methode !== 'GET' && $this->csrfToken !== null) {
            $headers += ['X-CSRF-Token' => $this->csrfToken];
        }

        $reponse = new TestResponse($this->app->kernel()->handle(new Request(
            strtoupper($methode),
            $chemin,
            $query,
            $headers,
            $corps,
            $this->cookies,
            $this->ip,
        )));

        $reponse->response->runAfter(); // travaux d'après envoi (courriels)
        foreach ($reponse->response->cookies() as $setCookie) {
            $this->appliquerCookie($setCookie);
        }
        $contenu = $reponse->header('Content-Type');
        if ($contenu !== null && str_starts_with($contenu, 'application/json') && $reponse->header('Content-Encoding') === null) {
            $json = $reponse->json();
            if (isset($json['csrfToken']) && is_string($json['csrfToken'])) {
                $this->csrfToken = $json['csrfToken'];
            }
        }
        return $reponse;
    }

    private function appliquerCookie(string $setCookie): void
    {
        $parties = array_map('trim', explode(';', $setCookie));
        [$nom, $valeur] = array_pad(explode('=', (string) array_shift($parties), 2), 2, '');
        $supprimer = $valeur === '';
        foreach ($parties as $attribut) {
            if (stripos($attribut, 'Max-Age=') === 0 && (int) substr($attribut, 8) <= 0) {
                $supprimer = true;
            }
        }
        if ($supprimer) {
            unset($this->cookies[$nom]);
            if ($nom === SessionManager::COOKIE_NAME) {
                $this->csrfToken = null;
            }
        } else {
            $this->cookies[$nom] = $valeur;
        }
    }
}
