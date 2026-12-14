<?php

declare(strict_types=1);

namespace VetNutri\Sync;

/**
 * État d'un envoi de synchronisation en cours (une transaction) : espace,
 * auteur, rôle, révision attribuée, date serveur, nombre d'écritures, fiches
 * et citations créées ou retirées (règle des versions du catalogue personnel,
 * accès aux fiches de groupe).
 */
final class SyncContext
{
    public int $writes = 0;

    /** @var array<string, true> fiches versionnées créées par cet envoi (« table\0id ») */
    public array $createdFiches = [];

    /** @var array<string, int> citations créées par cet envoi, par fiche citée (« table\0id ») */
    public array $createdCitations = [];

    /**
     * Fiches de l'espace déjà citées AVANT cet envoi (« table\0id » => bool) :
     * un comptage par fiche et par envoi ; oublié quand une ligne qui cite est
     * modifiée ou supprimée dans l'envoi.
     *
     * @var array<string, bool>
     */
    public array $citedBefore = [];

    /** @var list<array{0: string, 1: string}> fiches dont une citation a été modifiée ou supprimée par cet envoi */
    public array $releasedCitations = [];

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
