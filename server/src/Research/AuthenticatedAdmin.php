<?php

declare(strict_types=1);

namespace VetNutri\Research;

use VetNutri\User\User;

/**
 * Administrateur dont l'identité vient d'être prouvée par un code de double
 * authentification ({@see ResearchExporter::authenticate()}). Seul objet
 * accepté par l'extraction et la transmission d'un jeu de données.
 */
final class AuthenticatedAdmin
{
    /** @internal créé par ResearchExporter::authenticate() seulement */
    public function __construct(public readonly User $user, string $jeton)
    {
        if (!hash_equals(ResearchExporter::jetonInterne(), $jeton)) {
            throw new ResearchException('admin_required', 'Administrateur non authentifié.');
        }
    }
}
