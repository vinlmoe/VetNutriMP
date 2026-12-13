<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

/**
 * Rôles d'un membre dans un espace de travail, et ensembles usuels à passer
 * à Access::require().
 */
final class Role
{
    public const RESPONSABLE = 'responsable';
    public const VETERINAIRE = 'veterinaire';
    public const ASSISTANT = 'assistant';
    public const LECTURE = 'lecture';

    /** Tous les rôles (lecture des données de l'espace). */
    public const ALL = [self::RESPONSABLE, self::VETERINAIRE, self::ASSISTANT, self::LECTURE];

    /** Saisie (animaux, pesées, préparation des consultations). */
    public const EDITORS = [self::RESPONSABLE, self::VETERINAIRE, self::ASSISTANT];

    /** Validation (rations, comptes rendus, bases d'aliments et de référentiels). */
    public const VETERINARIANS = [self::RESPONSABLE, self::VETERINAIRE];

    /** Gestion de l'espace (membres, rôles, coordonnées, invitations). */
    public const MANAGERS = [self::RESPONSABLE];

    public static function isValid(string $role): bool
    {
        return in_array($role, self::ALL, true);
    }
}
