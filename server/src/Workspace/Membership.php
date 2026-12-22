<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

/**
 * Appartenance vérifiée d'un utilisateur à un espace (renvoyée par Access).
 */
final class Membership
{
    public function __construct(
        public readonly string $workspaceId,
        public readonly string $workspaceType,
        public readonly string $userId,
        public readonly string $role,
        /** L'espace exige la double authentification, que ce compte n'a pas activée (Access). */
        public readonly bool $totpMissing = false,
    ) {
    }

    public function isPersonal(): bool
    {
        return $this->workspaceType === WorkspaceType::PERSONAL;
    }

    /** @param list<string> $roles */
    public function hasRole(array $roles): bool
    {
        return in_array($this->role, $roles, true);
    }
}
