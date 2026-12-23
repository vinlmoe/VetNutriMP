<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

use VetNutri\Crypto\BlindIndex;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Identités externes liées aux comptes (table user_identities). Le sujet n'est gardé que sous
 * forme d'index aveugle ; l'adresse du fournisseur est chiffrée.
 */
final class ExternalIdentities
{
    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly BlindIndex $blindIndex,
        private readonly Clock $clock,
    ) {
    }

    /** Compte lié à cette identité, ou null. */
    public function findUserId(string $provider, string $subject): ?string
    {
        $id = $this->db->fetchValue(
            'SELECT user_id FROM user_identities WHERE provider = ? AND subject_bidx = ?',
            [$provider, $this->sujet($provider, $subject)]
        );
        return $id === null ? null : (string) $id;
    }

    /**
     * Lie l'identité au compte. 409 identity_in_use : liée à un autre compte ;
     * 409 provider_already_linked : le compte a déjà une autre identité de ce fournisseur.
     */
    public function link(string $userId, ExternalIdentity $identite): void
    {
        $existant = $this->findUserId($identite->provider, $identite->subject);
        if ($existant === $userId) {
            $this->touch($identite);
            return;
        }
        if ($existant !== null) {
            throw ApiException::conflict('identity_in_use', 'Ce compte ' . self::libelle($identite->provider) . ' est déjà lié à un autre compte VetNutri.');
        }
        $sujet = $this->sujet($identite->provider, $identite->subject);
        $maintenant = Dates::toDb($this->clock->now());
        try {
            $this->db->insert('user_identities', [
                'provider' => $identite->provider,
                'subject_bidx' => $sujet,
                'user_id' => $userId,
                'email_enc' => $this->cipher->encryptNullable(null, 'user_identities', 'email_enc', $identite->provider . ':' . $sujet, $identite->email),
                'created_at' => $maintenant,
                'last_used_at' => $maintenant,
            ]);
        } catch (\PDOException $e) {
            if (Database::isDuplicateKey($e)) {
                throw ApiException::conflict('provider_already_linked', 'Un autre compte ' . self::libelle($identite->provider) . ' est déjà lié à ce compte VetNutri : retirez-le d\'abord dans « Mon compte ».');
            }
            throw $e;
        }
    }

    public function touch(ExternalIdentity $identite): void
    {
        $this->db->execute(
            'UPDATE user_identities SET last_used_at = ? WHERE provider = ? AND subject_bidx = ?',
            [Dates::toDb($this->clock->now()), $identite->provider, $this->sujet($identite->provider, $identite->subject)]
        );
    }

    /** @return list<array{provider: string, email: ?string, createdAt: ?string, lastUsedAt: ?string}> */
    public function listForUser(string $userId): array
    {
        $resultat = [];
        foreach ($this->db->fetchAll('SELECT * FROM user_identities WHERE user_id = ? ORDER BY provider', [$userId]) as $l) {
            $resultat[] = [
                'provider' => (string) $l['provider'],
                'email' => $this->cipher->decryptNullable(null, 'user_identities', 'email_enc', $l['provider'] . ':' . $l['subject_bidx'], $l['email_enc'] === null ? null : (string) $l['email_enc']),
                'createdAt' => Dates::dbToIso((string) $l['created_at']),
                'lastUsedAt' => Dates::dbToIso($l['last_used_at'] === null ? null : (string) $l['last_used_at']),
            ];
        }
        return $resultat;
    }

    public function countForUser(string $userId): int
    {
        return (int) $this->db->fetchValue('SELECT COUNT(*) FROM user_identities WHERE user_id = ?', [$userId]);
    }

    /** Vrai si une identité a été retirée. */
    public function unlink(string $userId, string $provider): bool
    {
        return $this->db->execute('DELETE FROM user_identities WHERE user_id = ? AND provider = ?', [$userId, $provider]) > 0;
    }

    public static function libelle(string $provider): string
    {
        return $provider === 'apple' ? 'Apple' : 'Google';
    }

    private function sujet(string $provider, string $subject): string
    {
        return $this->blindIndex->compute('external_' . $provider, $subject);
    }
}
