<?php

declare(strict_types=1);

namespace VetNutri\Crypto;

/**
 * Clé de données déballée (en mémoire seulement).
 */
final class DataKey
{
    public function __construct(
        public readonly int $id,
        /** null : clé système (données des comptes) */
        public readonly ?string $workspaceId,
        public readonly string $key,
        public readonly bool $active,
    ) {
    }
}
