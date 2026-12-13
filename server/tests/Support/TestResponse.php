<?php

declare(strict_types=1);

namespace VetNutri\Tests\Support;

use VetNutri\Http\Response;

/**
 * Réponse reçue par le client de test.
 */
final class TestResponse
{
    public function __construct(public readonly Response $response)
    {
    }

    public function status(): int
    {
        return $this->response->status();
    }

    /** @return array<string, mixed> */
    public function json(): array
    {
        $corps = $this->response->body();
        if ($corps === '') {
            return [];
        }
        $valeur = json_decode($corps, true, 512, JSON_THROW_ON_ERROR);
        return is_array($valeur) ? $valeur : [];
    }

    public function header(string $nom): ?string
    {
        return $this->response->header($nom);
    }

    public function body(): string
    {
        return $this->response->body();
    }

    /** Code d'erreur machine (« error ») ou null. */
    public function error(): ?string
    {
        $json = $this->json();
        return isset($json['error']) ? (string) $json['error'] : null;
    }
}
