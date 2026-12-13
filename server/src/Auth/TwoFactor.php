<?php

declare(strict_types=1);

namespace VetNutri\Auth;

use VetNutri\Crypto\BlindIndex;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;

/**
 * Double authentification d'un compte : secret TOTP chiffré (clé système),
 * anti-rejeu (dernier pas accepté), 10 codes de secours à usage unique
 * (empreinte HMAC, affichés une seule fois).
 *
 * Parcours : setup() → l'utilisateur scanne l'URI → confirm(code) active et
 * renvoie les codes de secours. verify() sert à la connexion.
 */
final class TwoFactor
{
    public const RECOVERY_CODE_COUNT = 10;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly BlindIndex $blindIndex,
        private readonly Clock $clock,
    ) {
    }

    /**
     * Crée un nouveau secret (pas encore actif). Refusé si la double
     * authentification est déjà active (la désactiver d'abord).
     *
     * @param string $libelleCompte libellé affiché dans l'application (l'adresse)
     * @return array{secret: string, uri: string}
     */
    public function setup(string $userId, string $libelleCompte): array
    {
        $ligne = $this->ligne($userId);
        if ((bool) $ligne['totp_enabled']) {
            throw ApiException::conflict('totp_already_enabled', 'La double authentification est déjà active.');
        }
        $secret = Totp::generateSecret();
        $this->db->execute(
            'UPDATE users SET totp_secret_enc = ?, totp_last_step = NULL, updated_at = ? WHERE id = ?',
            [$this->chiffrer($userId, $secret), Dates::toDb($this->clock->now()), $userId]
        );
        return ['secret' => $secret, 'uri' => Totp::uri($secret, $libelleCompte)];
    }

    /**
     * Active la double authentification si le code correspond au secret en
     * attente. Renvoie les codes de secours (à afficher une seule fois).
     *
     * @return list<string>
     */
    public function confirm(string $userId, string $code): array
    {
        return $this->db->transaction(function () use ($userId, $code): array {
            $ligne = $this->ligne($userId, true);
            if ((bool) $ligne['totp_enabled']) {
                throw ApiException::conflict('totp_already_enabled', 'La double authentification est déjà active.');
            }
            if ($ligne['totp_secret_enc'] === null) {
                throw ApiException::conflict('totp_not_setup', 'Aucune configuration de double authentification en cours.');
            }
            $pas = Totp::verify($this->dechiffrer($userId, (string) $ligne['totp_secret_enc']), $code, $this->clock->now()->getTimestamp());
            if ($pas === null) {
                throw ApiException::validation('Code de vérification incorrect.', 'code');
            }
            $this->db->execute(
                'UPDATE users SET totp_enabled = 1, totp_last_step = ?, updated_at = ? WHERE id = ?',
                [$pas, Dates::toDb($this->clock->now()), $userId]
            );
            return $this->regenerateRecoveryCodes($userId);
        });
    }

    /**
     * Vérifie un code à la connexion : code TOTP (anti-rejeu) ou code de
     * secours (consommé). Faux si la double authentification n'est pas active.
     */
    public function verify(string $userId, string $code): bool
    {
        return $this->db->transaction(function () use ($userId, $code): bool {
            $ligne = $this->ligne($userId, true);
            if (!(bool) $ligne['totp_enabled'] || $ligne['totp_secret_enc'] === null) {
                return false;
            }
            $code = trim($code);
            if (preg_match('/^\d{6}$/', preg_replace('/\s+/', '', $code) ?? '')) {
                $dernier = $ligne['totp_last_step'] === null ? null : (int) $ligne['totp_last_step'];
                $pas = Totp::verify(
                    $this->dechiffrer($userId, (string) $ligne['totp_secret_enc']),
                    $code,
                    $this->clock->now()->getTimestamp(),
                    $dernier
                );
                if ($pas === null) {
                    return false;
                }
                $this->db->execute('UPDATE users SET totp_last_step = ? WHERE id = ?', [$pas, $userId]);
                return true;
            }
            return $this->consommerCodeSecours($userId, $code);
        });
    }

    public function isEnabled(string $userId): bool
    {
        return (bool) $this->ligne($userId)['totp_enabled'];
    }

    /**
     * Désactive la double authentification. Refusé pour un administrateur
     * (elle lui est obligatoire).
     */
    public function disable(string $userId): void
    {
        $this->db->transaction(function () use ($userId): void {
            $ligne = $this->ligne($userId, true);
            if ($ligne['role'] === 'admin') {
                throw ApiException::forbidden('totp_required_for_admin', 'La double authentification est obligatoire pour un administrateur.');
            }
            $this->db->execute(
                'UPDATE users SET totp_enabled = 0, totp_secret_enc = NULL, totp_last_step = NULL, updated_at = ? WHERE id = ?',
                [Dates::toDb($this->clock->now()), $userId]
            );
            $this->db->execute('DELETE FROM recovery_codes WHERE user_id = ?', [$userId]);
        });
    }

    /**
     * Remplace les codes de secours ; renvoie les nouveaux codes en clair
     * (format XXXXX-XXXXX, 50 bits), jamais stockés tels quels.
     *
     * @return list<string>
     */
    public function regenerateRecoveryCodes(string $userId): array
    {
        return $this->db->transaction(function () use ($userId): array {
            $this->db->execute('DELETE FROM recovery_codes WHERE user_id = ?', [$userId]);
            $codes = [];
            $maintenant = Dates::toDb($this->clock->now());
            while (count($codes) < self::RECOVERY_CODE_COUNT) {
                $brut = Base32::encode(random_bytes(7));
                $code = substr($brut, 0, 5) . '-' . substr($brut, 5, 5);
                if (isset($codes[$code])) {
                    continue;
                }
                $codes[$code] = true;
                $this->db->insert('recovery_codes', [
                    'id' => Uuid::v4(),
                    'user_id' => $userId,
                    'code_hash' => $this->empreinteCode($userId, $code),
                    'used_at' => null,
                    'created_at' => $maintenant,
                ]);
            }
            return array_keys($codes);
        });
    }

    public function remainingRecoveryCodes(string $userId): int
    {
        return (int) $this->db->fetchValue(
            'SELECT COUNT(*) FROM recovery_codes WHERE user_id = ? AND used_at IS NULL',
            [$userId]
        );
    }

    private function consommerCodeSecours(string $userId, string $code): bool
    {
        $normalise = strtoupper((string) preg_replace('/[\s-]/', '', $code));
        if (strlen($normalise) !== 10) {
            return false;
        }
        $code = substr($normalise, 0, 5) . '-' . substr($normalise, 5);
        return $this->db->execute(
            'UPDATE recovery_codes SET used_at = ? WHERE user_id = ? AND code_hash = ? AND used_at IS NULL',
            [Dates::toDb($this->clock->now()), $userId, $this->empreinteCode($userId, $code)]
        ) === 1;
    }

    private function empreinteCode(string $userId, string $code): string
    {
        return $this->blindIndex->compute('recovery:' . $userId, $code);
    }

    private function chiffrer(string $userId, string $secret): string
    {
        return $this->cipher->encrypt(null, 'users', 'totp_secret_enc', $userId, $secret);
    }

    private function dechiffrer(string $userId, string $valeur): string
    {
        return $this->cipher->decrypt(null, 'users', 'totp_secret_enc', $userId, $valeur);
    }

    /** @return array<string, mixed> */
    private function ligne(string $userId, bool $verrouiller = false): array
    {
        return $this->db->fetchOne(
            'SELECT id, role, totp_secret_enc, totp_enabled, totp_last_step FROM users WHERE id = ?'
                . ($verrouiller ? ' FOR UPDATE' : ''),
            [$userId]
        ) ?? throw ApiException::notFound('user_not_found', 'Compte introuvable.');
    }
}
