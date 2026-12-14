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

    /**
     * Étudiant d'une école : rôle d'une clé d'invitation seulement. Il n'est jamais celui d'un
     * membre (workspace_members) : la clé inscrit le compte dans school_students, sans aucun
     * accès aux données de l'espace (voir Exam\SchoolStudents).
     */
    public const STUDENT = 'etudiant';

    /** Rôles d'une clé d'invitation (STUDENT : école seulement). */
    public const INVITATION_ROLES = [...self::ALL, self::STUDENT];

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
