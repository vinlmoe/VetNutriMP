<?php

declare(strict_types=1);

namespace VetNutri\User;

use VetNutri\Support\Dates;

/**
 * Compte utilisateur déchiffré (lecture seule). Créé par UserRepository.
 */
final class User
{
    public const STATUS_PENDING_EMAIL = 'pending_email';
    public const STATUS_PENDING_ADMIN = 'pending_admin';
    public const STATUS_ACTIVE = 'active';
    public const STATUS_REFUSED = 'refused';
    public const STATUS_DISABLED = 'disabled';

    public const ROLE_USER = 'user';
    public const ROLE_ADMIN = 'admin';

    public const PROFESSIONS = ['veterinaire', 'etudiant', 'enseignant', 'autre'];

    public function __construct(
        public readonly string $id,
        public readonly string $email,
        public readonly string $displayName,
        public readonly ?string $ordinalNumber,
        public readonly string $profession,
        public readonly string $status,
        public readonly string $role,
        public readonly bool $totpEnabled,
        /**
         * Empreinte du mot de passe : jamais renvoyée au client. Null : compte créé par Google ou
         * Apple, sans mot de passe tant qu'il n'en définit pas un (« Mot de passe oublié »).
         */
        public readonly ?string $passwordHash,
        public readonly ?string $pendingInvitationId,
        public readonly string $createdAt,
        public readonly ?string $emailVerifiedAt,
        public readonly ?string $validatedAt,
        public readonly ?string $lastLoginAt,
        /** Version des conditions d'utilisation acceptée (null : jamais, compte antérieur à la 3.4.0). */
        public readonly ?string $termsVersion = null,
        public readonly ?string $termsAcceptedAt = null,
        /**
         * Compte activé par une clé d'invitation, jamais validé par un
         * administrateur : il ne peut pas créer d'espace.
         */
        public readonly bool $invitedOnly = false,
        /** École déclarée (compte de type enseignant). */
        public readonly ?string $school = null,
        /** Changement de type de compte demandé, en attente d'un administrateur. */
        public readonly ?string $professionRequest = null,
        public readonly ?string $professionRequestSchool = null,
        public readonly ?string $professionRequestAt = null,
        /** Signaux du pré-tri de l'inscription (codes, voir SignupScreening) ; null : compte antérieur. */
        public readonly ?string $signupFlags = null,
    ) {
    }

    public function isActive(): bool
    {
        return $this->status === self::STATUS_ACTIVE;
    }

    public function isPending(): bool
    {
        return $this->status === self::STATUS_PENDING_EMAIL || $this->status === self::STATUS_PENDING_ADMIN;
    }

    /** Compte refusé ou désactivé : aucune connexion possible. */
    public function isBlocked(): bool
    {
        return $this->status === self::STATUS_REFUSED || $this->status === self::STATUS_DISABLED;
    }

    public function isAdmin(): bool
    {
        return $this->role === self::ROLE_ADMIN;
    }

    /**
     * Représentation API (camelCase, dates ISO 8601 UTC), sans secret.
     *
     * @return array<string, mixed>
     */
    public function toArray(): array
    {
        return [
            'id' => $this->id,
            'email' => $this->email,
            'displayName' => $this->displayName,
            'ordinalNumber' => $this->ordinalNumber,
            'profession' => $this->profession,
            'status' => $this->status,
            'role' => $this->role,
            'totpEnabled' => $this->totpEnabled,
            'hasPassword' => $this->passwordHash !== null,
            'createdAt' => Dates::dbToIso($this->createdAt),
            'emailVerifiedAt' => Dates::dbToIso($this->emailVerifiedAt),
            'validatedAt' => Dates::dbToIso($this->validatedAt),
            'lastLoginAt' => Dates::dbToIso($this->lastLoginAt),
            'termsVersion' => $this->termsVersion,
            'termsAcceptedAt' => Dates::dbToIso($this->termsAcceptedAt),
            'invitedOnly' => $this->invitedOnly,
            'school' => $this->school,
            'professionRequest' => $this->professionRequest === null ? null : [
                'profession' => $this->professionRequest,
                'school' => $this->professionRequestSchool,
                'requestedAt' => Dates::dbToIso($this->professionRequestAt),
            ],
        ];
    }
}
