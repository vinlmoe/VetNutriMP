<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

/**
 * Lecture d'une adresse HTTPS (clés publiques des fournisseurs d'identité). Remplacée dans les
 * tests (service « httpFetcher » de App).
 */
interface HttpFetcher
{
    /** Corps de la réponse 200 ; RuntimeException sinon (réseau, autre statut). */
    public function get(string $url): string;
}
