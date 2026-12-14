<?php

declare(strict_types=1);

namespace VetNutri\Auth;

use DateTimeImmutable;

/**
 * Session serveur (ligne de la table sessions).
 */
final class Session
{
    public function __construct(
        /** Empreinte SHA-256 du jeton du cookie. */
        public readonly string $id,
        public readonly string $userId,
        public readonly string $csrfToken,
        public readonly bool $totpVerified,
        public readonly DateTimeImmutable $createdAt,
        public readonly DateTimeImmutable $lastSeenAt,
        public readonly DateTimeImmutable $expiresAt,
        /** Session durable d'une application installée (voir SessionManager). */
        public readonly bool $persistent = false,
    ) {
    }
}
