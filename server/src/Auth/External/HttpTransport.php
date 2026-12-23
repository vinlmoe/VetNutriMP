<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

/**
 * Appel sortant vers un fournisseur d'identité (point d'échange du code). Remplacé dans les tests
 * par un faux fournisseur (service « externalHttp » de App).
 */
interface HttpTransport
{
    /**
     * POST d'un formulaire (application/x-www-form-urlencoded) en HTTPS, certificat vérifié.
     *
     * @param array<string, string> $formulaire
     * @return array{status: int, body: string}
     * @throws \RuntimeException fournisseur injoignable
     */
    public function postForm(string $url, array $formulaire): array;
}
