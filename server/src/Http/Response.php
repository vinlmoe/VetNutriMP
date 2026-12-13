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

    public static function json(mixed $donnees, int $status = 200): self
    {
        $corps = json_encode($donnees, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES | JSON_THROW_ON_ERROR);
        return new self($status, $corps, ['Content-Type' => 'application/json; charset=utf-8']);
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

    public function body(): string
    {
        return $this->body;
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
        echo $this->body;
    }

    private static function normaliser(string $nom): string
    {
        return implode('-', array_map('ucfirst', explode('-', strtolower($nom))));
    }
}
