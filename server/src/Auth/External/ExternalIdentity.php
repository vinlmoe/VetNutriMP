<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

/**
 * Identité vérifiée rendue par un fournisseur (claims du jeton d'identité).
 */
final class ExternalIdentity
{
    public function __construct(
        public readonly string $provider,
        /** Identifiant stable du compte chez le fournisseur (« sub »). */
        public readonly string $subject,
        public readonly ?string $email,
        /** Adresse vérifiée par le fournisseur (seule une adresse vérifiée désigne un compte). */
        public readonly bool $emailVerified,
        /** Nom proposé pour l'inscription (null : aucun). */
        public readonly ?string $name = null,
    ) {
    }

    /** @return array<string, mixed> */
    public function toArray(): array
    {
        return [
            'provider' => $this->provider,
            'subject' => $this->subject,
            'email' => $this->email,
            'emailVerified' => $this->emailVerified,
            'name' => $this->name,
        ];
    }

    /** @param array<string, mixed> $d */
    public static function fromArray(array $d): self
    {
        return new self(
            (string) ($d['provider'] ?? ''),
            (string) ($d['subject'] ?? ''),
            isset($d['email']) && is_string($d['email']) ? $d['email'] : null,
            ($d['emailVerified'] ?? false) === true,
            isset($d['name']) && is_string($d['name']) ? $d['name'] : null,
        );
    }
}
