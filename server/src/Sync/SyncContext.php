<?php

declare(strict_types=1);

namespace VetNutri\Sync;

/**
 * État d'un envoi de synchronisation en cours (une transaction) : espace,
 * auteur, rôle, révision attribuée, date serveur et nombre d'écritures.
 */
final class SyncContext
{
    public int $writes = 0;

    public function __construct(
        public readonly string $workspaceId,
        public readonly string $userId,
        public readonly string $role,
        public readonly int $revision,
        /** Date serveur des écritures (DATETIME(3), UTC). */
        public readonly string $now,
    ) {
    }
}
