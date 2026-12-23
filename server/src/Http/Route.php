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
         * Retour d'un site tiers (fournisseur d'identité) : formulaire urlencoded et requête
         * intersite admis (Kernel::controlerOrigineEtType). La route se protège elle-même (état
         * lié à un cookie du navigateur).
         */
        public readonly bool $externe = false,
    ) {
    }
}
