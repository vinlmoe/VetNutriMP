<?php

declare(strict_types=1);

namespace VetNutri\Http;

/**
 * Réponse HTTP immuable (corps JSON le plus souvent).
 */
final class Response
{
    /** @var array<string, string> */
    private array $headers = [];

    /** @var list<string> valeurs d'en-têtes Set-Cookie */
    private array $cookies = [];

    /** @var (\Closure(): void)|null corps envoyé en flux (gros fichier), voir stream() */
    private ?\Closure $emetteur = null;

    /** @var list<\Closure(): void> travaux faits après l'envoi de la réponse, voir after() */
    private array $apres = [];

    /** @param array<string, string> $headers */
    public function __construct(
        private readonly int $status = 200,
        private readonly string $body = '',
        array $headers = [],
    ) {
        foreach ($headers as $nom => $valeur) {
            $this->headers[self::normaliser($nom)] = $valeur;
        }
    }

    /**
     * Réponse JSON. Un nombre à virgule garde sa partie décimale (12.0 et non
     * 12) : la synchronisation rend chaque colonne Room avec son type.
     */
    public static function json(mixed $donnees, int $status = 200): self
    {
        $corps = json_encode($donnees, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_PRESERVE_ZERO_FRACTION | JSON_THROW_ON_ERROR);
        return new self($status, $corps, ['Content-Type' => 'application/json; charset=utf-8']);
    }

    /**
     * Réponse dont le corps est produit en flux par $emetteur (echo), sans
     * être gardé en mémoire : instantané du catalogue (plusieurs Mo).
     *
     * @param callable(): void $emetteur
     * @param array<string, string> $headers
     */
    public static function stream(int $status, callable $emetteur, array $headers = []): self
    {
        $reponse = new self($status, '', $headers);
        $reponse->emetteur = \Closure::fromCallable($emetteur);
        return $reponse;
    }

    /**
     * Travail fait APRÈS l'envoi de la réponse au client (envoi d'un courriel) :
     * la durée de la requête ne dit pas s'il a eu lieu. Le client est libéré
     * avant le travail quand PHP le permet (fastcgi_finish_request) ; sinon le
     * travail a lieu quand même, en fin de requête.
     *
     * @param callable(): void $travail
     */
    public function after(callable $travail): self
    {
        $copie = clone $this;
        $copie->apres[] = \Closure::fromCallable($travail);
        return $copie;
    }

    /** Exécute les travaux d'après envoi (send() le fait ; les tests l'appellent). */
    public function runAfter(): void
    {
        $travaux = $this->apres;
        $this->apres = [];
        foreach ($travaux as $travail) {
            $travail();
        }
    }

    public function isStreamed(): bool
    {
        return $this->emetteur !== null;
    }

    public static function noContent(): self
    {
        return new self(204);
    }

    /** @param array<string, mixed> $extra */
    public static function error(int $status, string $code, string $message, array $extra = []): self
    {
        return self::json(['error' => $code, 'message' => $message] + $extra, $status);
    }

    public function status(): int
    {
        return $this->status;
    }

    /** Corps de la réponse (pour une réponse en flux : produit et capturé en mémoire, tests). */
    public function body(): string
    {
        if ($this->emetteur === null) {
            return $this->body;
        }
        ob_start();
        try {
            ($this->emetteur)();
        } finally {
            $corps = (string) ob_get_clean();
        }
        return $corps;
    }

    /** @return array<string, string> */
    public function headers(): array
    {
        return $this->headers;
    }

    public function header(string $nom): ?string
    {
        return $this->headers[self::normaliser($nom)] ?? null;
    }

    /** @return list<string> */
    public function cookies(): array
    {
        return $this->cookies;
    }

    public function withHeader(string $nom, string $valeur): self
    {
        if (preg_match('/[\r\n]/', $nom . $valeur)) {
            throw new \InvalidArgumentException('En-tête invalide.');
        }
        $copie = clone $this;
        $copie->headers[self::normaliser($nom)] = $valeur;
        return $copie;
    }

    /** Ajoute un en-tête Set-Cookie déjà formé (voir SessionManager::cookieHeader). */
    public function withCookie(string $setCookie): self
    {
        if (preg_match('/[\r\n]/', $setCookie)) {
            throw new \InvalidArgumentException('Cookie invalide.');
        }
        $copie = clone $this;
        $copie->cookies[] = $setCookie;
        return $copie;
    }

    /** Envoie la réponse au client (contrôleur frontal uniquement). */
    public function send(): void
    {
        if (!headers_sent()) {
            http_response_code($this->status);
            foreach ($this->headers as $nom => $valeur) {
                header($nom . ': ' . $valeur);
            }
            foreach ($this->cookies as $cookie) {
                header('Set-Cookie: ' . $cookie, false);
            }
        }
        if ($this->emetteur !== null) {
            ($this->emetteur)();
        } else {
            echo $this->body;
        }
        if ($this->apres !== []) {
            if (function_exists('fastcgi_finish_request')) {
                fastcgi_finish_request();
            }
            $this->runAfter();
        }
    }

    private static function normaliser(string $nom): string
    {
        return implode('-', array_map('ucfirst', explode('-', strtolower($nom))));
    }
}
