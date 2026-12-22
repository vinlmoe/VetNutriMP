<?php

declare(strict_types=1);

namespace VetNutri\User;

use VetNutri\Crypto\BlindIndex;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Tokens;

/**
 * Changement de l'adresse de connexion : la nouvelle adresse n'est prise qu'une fois ouvert le
 * lien qui y est envoyé (jeton à usage unique, seule son empreinte est gardée). Jusque-là, le
 * compte garde son adresse. L'appelant a vérifié l'identité du demandeur (mot de passe, code).
 */
final class EmailChanges
{
    public const DUREE_HEURES = 24;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly BlindIndex $blindIndex,
        private readonly UserRepository $users,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Note la demande (elle remplace la précédente) et rend le jeton du lien ; null si un autre
     * compte utilise l'adresse : l'appelant répond pareil dans les deux cas. Un compte jamais
     * confirmé ne retient pas l'adresse, que rien ne prouve être la sienne.
     */
    public function request(User $user, string $email): ?string
    {
        if (!$this->disponible()) {
            throw new ApiException(503, 'unavailable', 'Changement d\'adresse indisponible : le serveur est en cours de mise à jour.');
        }
        $email = trim($email);
        if ($this->blindIndex->email($email) === $this->blindIndex->email($user->email)) {
            throw ApiException::validation('C\'est déjà l\'adresse de votre compte.', 'email');
        }
        $this->cancel($user->id);
        $occupant = $this->users->findByEmail($email);
        if ($occupant !== null && $occupant->status !== User::STATUS_PENDING_EMAIL) {
            return null;
        }
        $jeton = Tokens::random(32);
        $maintenant = $this->clock->now();
        $this->db->insert('email_changes', [
            'user_id' => $user->id,
            'token_hash' => Tokens::hash($jeton),
            'email_enc' => $this->cipher->encrypt(null, 'email_changes', 'email_enc', $user->id, $email),
            'expires_at' => Dates::toDb($maintenant->modify('+' . self::DUREE_HEURES . ' hours')),
            'created_at' => Dates::toDb($maintenant),
        ]);
        return $jeton;
    }

    /**
     * Prend la nouvelle adresse : elle est confirmée, les liens de mot de passe envoyés à
     * l'ancienne ne servent plus. Null : lien inconnu, échu, déjà utilisé, ou compte bloqué.
     *
     * @return array{before: User, after: User}|null
     */
    public function confirm(string $jeton): ?array
    {
        if ($jeton === '' || strlen($jeton) > 128) {
            return null;
        }
        $maintenant = Dates::toDb($this->clock->now());
        try {
            return $this->db->transaction(function () use ($jeton, $maintenant): ?array {
                $l = $this->db->fetchOne(
                    'SELECT user_id, email_enc FROM email_changes WHERE token_hash = ? AND expires_at > ? FOR UPDATE',
                    [Tokens::hash($jeton), $maintenant]
                );
                if ($l === null) {
                    return null;
                }
                $id = (string) $l['user_id'];
                $this->cancel($id);
                $avant = $this->users->requireById($id);
                if (!$avant->isActive()) {
                    return null;
                }
                $email = $this->cipher->decrypt(null, 'email_changes', 'email_enc', $id, (string) $l['email_enc']);
                $empreinte = $this->blindIndex->email($email);
                // Inscription jamais confirmée avec cette adresse : son titulaire vient de se prouver.
                $this->db->execute("DELETE FROM users WHERE email_bidx = ? AND status = 'pending_email'", [$empreinte]);
                $this->db->execute(
                    'UPDATE users SET email_enc = ?, email_bidx = ?, email_verified_at = ?, updated_at = ? WHERE id = ?',
                    [$this->cipher->encrypt(null, 'users', 'email_enc', $id, $email), $empreinte, $maintenant, $maintenant, $id]
                );
                $this->db->execute('DELETE FROM password_resets WHERE user_id = ?', [$id]);
                return ['before' => $avant, 'after' => $this->users->requireById($id)];
            });
        } catch (\PDOException $e) {
            if (Database::isDuplicateKey($e)) {
                throw ApiException::conflict('email_taken', 'Un compte utilise déjà cette adresse.');
            }
            throw $e;
        }
    }

    /** Demande en attente d'un compte. @return array{email: string, expiresAt: string|null}|null */
    public function pending(string $userId): ?array
    {
        if (!$this->disponible()) {
            return null;
        }
        $l = $this->db->fetchOne(
            'SELECT email_enc, expires_at FROM email_changes WHERE user_id = ? AND expires_at > ?',
            [$userId, Dates::toDb($this->clock->now())]
        );
        return $l === null ? null : [
            'email' => $this->cipher->decrypt(null, 'email_changes', 'email_enc', $userId, (string) $l['email_enc']),
            'expiresAt' => Dates::dbToIso((string) $l['expires_at']),
        ];
    }

    public function cancel(string $userId): void
    {
        if ($this->disponible()) {
            $this->db->execute('DELETE FROM email_changes WHERE user_id = ?', [$userId]);
        }
    }

    public function purge(): int
    {
        return $this->disponible()
            ? $this->db->execute('DELETE FROM email_changes WHERE expires_at <= ?', [Dates::toDb($this->clock->now())])
            : 0;
    }

    /** Table de la migration 0033 : absente entre la mise en ligne et son application. */
    private function disponible(): bool
    {
        return $this->db->tableExists('email_changes');
    }
}
