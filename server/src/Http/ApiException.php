<?php

declare(strict_types=1);

namespace VetNutri\Http;

use RuntimeException;

/**
 * Erreur destinée au client : convertie par le Kernel en
 * {"error": "code_machine", "message": "texte en français"} avec le code HTTP.
 *
 * Les services métier la lèvent aussi (règle violée, ressource absente) : le
 * contrôleur n'a rien à traduire.
 */
class ApiException extends RuntimeException
{
    /** @var array<string, string> */
    private array $headers;

    /** @var array<string, mixed> */
    private array $extra;

    /**
     * @param array<string, mixed> $extra champs ajoutés au corps JSON (ex. status du compte)
     * @param array<string, string> $headers
     */
    public function __construct(
        private readonly int $status,
        private readonly string $errorCode,
        string $message,
        array $extra = [],
        array $headers = [],
    ) {
        parent::__construct($message);
        $this->extra = $extra;
        $this->headers = $headers;
    }

    public function status(): int
    {
        return $this->status;
    }

    public function errorCode(): string
    {
        return $this->errorCode;
    }

    /** @return array<string, mixed> */
    public function extra(): array
    {
        return $this->extra;
    }

    /** @return array<string, string> */
    public function headers(): array
    {
        return $this->headers;
    }

    public static function badRequest(string $code, string $message): self
    {
        return new self(400, $code, $message);
    }

    public static function unauthorized(string $code = 'unauthenticated', string $message = 'Connexion requise.'): self
    {
        return new self(401, $code, $message);
    }

    public static function forbidden(string $code = 'forbidden', string $message = 'Action non autorisée.'): self
    {
        return new self(403, $code, $message);
    }

    public static function notFound(string $code = 'not_found', string $message = 'Ressource introuvable.'): self
    {
        return new self(404, $code, $message);
    }

    public static function conflict(string $code, string $message): self
    {
        return new self(409, $code, $message);
    }

    public static function gone(string $code, string $message): self
    {
        return new self(410, $code, $message);
    }

    /** Donnée envoyée invalide ; $champ est renvoyé dans le corps pour l'interface. */
    public static function validation(string $message, ?string $champ = null): self
    {
        return new self(422, 'validation_error', $message, $champ === null ? [] : ['field' => $champ]);
    }

    public static function tooManyRequests(int $retryAfter, string $message = 'Trop de tentatives. Réessayez plus tard.'): self
    {
        return new self(429, 'too_many_requests', $message, [], ['Retry-After' => (string) max(1, $retryAfter)]);
    }
}
