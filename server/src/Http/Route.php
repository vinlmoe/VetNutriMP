<?php

declare(strict_types=1);

namespace VetNutri\Http;

use Closure;

/**
 * Route déclarée par un module (voir Router).
 */
final class Route
{
    /** @param list<string> $noms noms des paramètres du motif, dans l'ordre */
    public function __construct(
        public readonly string $method,
        public readonly string $pattern,
        public readonly string $regex,
        public readonly array $noms,
        public readonly Closure $handler,
        public readonly string $auth,
        public readonly bool $csrf,
        /**
         * Retour d'un fournisseur d'identité (formulaire posté par une autre origine) : corps
         * en application/x-www-form-urlencoded et requête intersite admis pour cette route seule.
         */
        public readonly bool $formPost = false,
    ) {
    }
}
