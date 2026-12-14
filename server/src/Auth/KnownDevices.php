<?php

declare(strict_types=1);

namespace VetNutri\Auth;

use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Tokens;

/**
 * Appareils connus d'un compte (table known_devices).
 *
 * Après une connexion réussie, le navigateur reçoit un jeton aléatoire dans
 * le cookie « __Host-vn_device » (HttpOnly, Secure, SameSite=Strict) ; la
 * base n'en garde que l'empreinte SHA-256. Le jeton ne donne AUCUN accès : il
 * dit seulement que cet appareil s'est déjà connecté à ce compte avec le bon
 * mot de passe. Il sert à une chose : quand le compte a atteint le plafond
 * global d'échecs (attaque répartie, ou tiers qui veut le tenir hors ligne),
 * un appareil connu qui donne le bon mot de passe se connecte quand même.
 */
final class KnownDevices
{
    public const COOKIE_NAME = '__Host-vn_device';
    /** Durée de vie du cookie et délai de purge d'un appareil qui ne sert plus (180 jours). */
    public const DUREE = 15552000;
    /** Appareils gardés par compte : les plus anciens sont retirés. */
    public const MAX_PAR_COMPTE = 20;

    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
    ) {
    }

    /** Vrai si ce jeton de cookie est celui d'un appareil connu de ce compte. */
    public function isKnown(string $userId, ?string $jeton): bool
    {
        if ($jeton === null || !self::formeValide($jeton)) {
            return false;
        }
        $depuis = $this->clock->now()->modify('-' . self::DUREE . ' seconds');
        return $this->db->fetchValue(
            'SELECT 1 FROM known_devices WHERE token_hash = ? AND user_id = ? AND last_used_at > ?',
            [self::hash($jeton), $userId, Dates::toDb($depuis)]
        ) !== null;
    }

    /**
     * Connexion réussie : note l'usage de l'appareil s'il est connu, sinon en
     * enregistre un nouveau. Renvoie le jeton à (re)poser en cookie.
     */
    public function remember(string $userId, ?string $jeton): string
    {
        $maintenant = Dates::toDb($this->clock->now());
        if ($this->isKnown($userId, $jeton)) {
            $this->db->execute(
                'UPDATE known_devices SET last_used_at = ? WHERE token_hash = ?',
                [$maintenant, self::hash((string) $jeton)]
            );
            return (string) $jeton;
        }
        $nouveau = Tokens::random(32);
        $this->db->insert('known_devices', [
            'token_hash' => self::hash($nouveau),
            'user_id' => $userId,
            'created_at' => $maintenant,
            'last_used_at' => $maintenant,
        ]);
        $this->limiter($userId);
        return $nouveau;
    }

    /** Oublie tous les appareils d'un compte. */
    public function forgetAll(string $userId): void
    {
        $this->db->execute('DELETE FROM known_devices WHERE user_id = ?', [$userId]);
    }

    /** Purge des appareils qui n'ont pas servi depuis DUREE (tâche planifiée). */
    public function purge(): int
    {
        return $this->db->execute(
            'DELETE FROM known_devices WHERE last_used_at <= ?',
            [Dates::toDb($this->clock->now()->modify('-' . self::DUREE . ' seconds'))]
        );
    }

    /** Valeur d'en-tête Set-Cookie qui pose le jeton d'appareil. */
    public function cookieHeader(string $jeton): string
    {
        return sprintf(
            '%s=%s; Path=/; Max-Age=%d; Secure; HttpOnly; SameSite=Strict',
            self::COOKIE_NAME,
            $jeton,
            self::DUREE
        );
    }

    private function limiter(string $userId): void
    {
        $anciens = $this->db->fetchAll(
            'SELECT token_hash FROM known_devices WHERE user_id = ? ORDER BY last_used_at DESC, token_hash LIMIT 1000 OFFSET ' . self::MAX_PAR_COMPTE,
            [$userId]
        );
        foreach ($anciens as $ligne) {
            $this->db->execute('DELETE FROM known_devices WHERE token_hash = ?', [(string) $ligne['token_hash']]);
        }
    }

    private static function formeValide(string $jeton): bool
    {
        return preg_match('/^[A-Za-z0-9_-]{20,128}$/', $jeton) === 1;
    }

    private static function hash(string $jeton): string
    {
        return hash('sha256', $jeton);
    }
}
