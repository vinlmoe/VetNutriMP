<?php

declare(strict_types=1);

namespace VetNutri\Auth;

use InvalidArgumentException;
use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Tokens;

/**
 * Jetons à usage unique envoyés par courriel :
 *  - confirmation d'adresse (email_verifications, 48 h) ;
 *  - réinitialisation du mot de passe (password_resets, 1 h).
 * Seule l'empreinte SHA-256 est stockée ; un nouveau jeton annule les
 * précédents non utilisés du même compte.
 */
final class OneTimeTokens
{
    public const EMAIL_VERIFICATION = 'email_verifications';
    public const PASSWORD_RESET = 'password_resets';

    private const DUREES = [
        self::EMAIL_VERIFICATION => 48 * 3600,
        self::PASSWORD_RESET => 3600,
    ];

    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
    ) {
    }

    /** Crée un jeton ; renvoie le jeton brut (à mettre dans le lien du courriel). */
    public function create(string $type, string $userId): string
    {
        $duree = self::duree($type);
        $jeton = Tokens::random(32);
        $maintenant = $this->clock->now();
        $this->db->transaction(function (Database $db) use ($type, $userId, $jeton, $maintenant, $duree): void {
            $db->execute("DELETE FROM `$type` WHERE user_id = ? AND used_at IS NULL", [$userId]);
            $db->insert($type, [
                'token_hash' => Tokens::hash($jeton),
                'user_id' => $userId,
                'expires_at' => Dates::toDb($maintenant->modify('+' . $duree . ' seconds')),
                'used_at' => null,
                'created_at' => Dates::toDb($maintenant),
            ]);
        });
        return $jeton;
    }

    /**
     * Consomme un jeton : renvoie l'identifiant du compte, ou null si le jeton
     * est inconnu, expiré ou déjà utilisé (sans dire lequel). Atomique : deux
     * requêtes simultanées ne peuvent pas consommer le même jeton.
     */
    public function consume(string $type, string $jeton): ?string
    {
        self::duree($type);
        if ($jeton === '' || strlen($jeton) > 128) {
            return null;
        }
        $empreinte = Tokens::hash($jeton);
        $maintenant = Dates::toDb($this->clock->now());
        $touchees = $this->db->execute(
            "UPDATE `$type` SET used_at = ? WHERE token_hash = ? AND used_at IS NULL AND expires_at > ?",
            [$maintenant, $empreinte, $maintenant]
        );
        if ($touchees !== 1) {
            return null;
        }
        $userId = $this->db->fetchValue("SELECT user_id FROM `$type` WHERE token_hash = ?", [$empreinte]);
        return $userId === null ? null : (string) $userId;
    }

    /** Purge des jetons expirés ou utilisés (tâche planifiée). */
    public function purge(): int
    {
        $maintenant = Dates::toDb($this->clock->now());
        $total = 0;
        foreach (array_keys(self::DUREES) as $type) {
            $total += $this->db->execute("DELETE FROM `$type` WHERE expires_at <= ? OR used_at IS NOT NULL", [$maintenant]);
        }
        return $total;
    }

    private static function duree(string $type): int
    {
        return self::DUREES[$type] ?? throw new InvalidArgumentException('Type de jeton inconnu : ' . $type);
    }
}
