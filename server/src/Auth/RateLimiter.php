<?php

declare(strict_types=1);

namespace VetNutri\Auth;

use VetNutri\Crypto\BlindIndex;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Limitation des tentatives (table login_attempts).
 *
 * Usage générique : un « bucket » (ex. login_ip, maintenance) et un sujet
 * (adresse, IP), stocké sous forme d'empreinte HMAC.
 *
 * Connexion (fenêtre de 15 min) :
 *  - 5 échecs par IP, ou par couple (adresse, IP), bloquent (429) ;
 *  - un plafond global par adresse, nettement plus haut (50), arrête une
 *    attaque répartie sur de nombreuses IP. Il ne bloque pas le titulaire
 *    d'un compte à double authentification : bon mot de passe et bon code,
 *    depuis une IP sans échec récent (voir AuthController::login) ;
 *  - 5 codes de double authentification faux par compte bloquent la saisie
 *    du code (seul qui connaît le mot de passe peut atteindre ce seuil).
 * Un tiers qui ne connaît pas le mot de passe ne peut donc plus tenir un
 * compte hors ligne avec quelques requêtes depuis des IP différentes.
 */
final class RateLimiter
{
    /** Plafond global par adresse, toutes IP confondues. */
    public const BUCKET_LOGIN_ACCOUNT = 'login_account';
    /** Couple (adresse, IP). */
    public const BUCKET_LOGIN_ACCOUNT_IP = 'login_account_ip';
    public const BUCKET_LOGIN_IP = 'login_ip';
    /** Codes de double authentification faux, par compte. */
    public const BUCKET_LOGIN_TOTP = 'login_totp';

    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
        private readonly BlindIndex $blindIndex,
        private readonly int $maxEchecs = 5,
        private readonly int $fenetre = 900,
        private readonly int $maxEchecsCompte = 50,
    ) {
    }

    /** Vrai si le sujet a atteint $max échecs dans la fenêtre. */
    public function isLimited(string $bucket, string $sujet, ?int $max = null, ?int $fenetre = null): bool
    {
        return $this->count($bucket, $sujet, $fenetre) >= ($max ?? $this->maxEchecs);
    }

    public function count(string $bucket, string $sujet, ?int $fenetre = null): int
    {
        $depuis = $this->clock->now()->modify('-' . ($fenetre ?? $this->fenetre) . ' seconds');
        return (int) $this->db->fetchValue(
            'SELECT COUNT(*) FROM login_attempts WHERE bucket = ? AND subject_hash = ? AND attempted_at > ?',
            [$bucket, $this->empreinte($bucket, $sujet), Dates::toDb($depuis)]
        );
    }

    public function hit(string $bucket, string $sujet): void
    {
        $this->db->insert('login_attempts', [
            'bucket' => $bucket,
            'subject_hash' => $this->empreinte($bucket, $sujet),
            'attempted_at' => Dates::toDb($this->clock->now()),
        ]);
    }

    public function clear(string $bucket, string $sujet): void
    {
        $this->db->execute(
            'DELETE FROM login_attempts WHERE bucket = ? AND subject_hash = ?',
            [$bucket, $this->empreinte($bucket, $sujet)]
        );
    }

    /**
     * Lève 429 (avec Retry-After) si la connexion est bloquée pour cette IP
     * ou pour ce couple (adresse, IP). À appeler AVANT de vérifier le mot de
     * passe. Le plafond global du compte se teste à part (isAccountUnderAttack).
     */
    public function assertLoginAllowed(string $email, string $ip): void
    {
        if ($this->isLimited(self::BUCKET_LOGIN_ACCOUNT_IP, self::couple($email, $ip))
            || ($ip !== '' && $this->isLimited(self::BUCKET_LOGIN_IP, $ip))) {
            throw $this->tooManyAttempts();
        }
    }

    /** Vrai si l'adresse a atteint le plafond global d'échecs (attaque répartie). */
    public function isAccountUnderAttack(string $email): bool
    {
        return $this->isLimited(self::BUCKET_LOGIN_ACCOUNT, BlindIndex::normalizeEmail($email), $this->maxEchecsCompte);
    }

    /** Vrai si l'IP a au moins un échec de connexion dans la fenêtre. */
    public function hasRecentFailures(string $ip): bool
    {
        return $ip !== '' && $this->count(self::BUCKET_LOGIN_IP, $ip) > 0;
    }

    /** 429 de connexion (même message dans tous les cas). */
    public function tooManyAttempts(): ApiException
    {
        return ApiException::tooManyRequests($this->fenetre, 'Trop de tentatives de connexion. Réessayez dans quelques minutes.');
    }

    /** Compte un échec de connexion (mot de passe ou code TOTP faux). */
    public function recordLoginFailure(string $email, string $ip): void
    {
        $this->hit(self::BUCKET_LOGIN_ACCOUNT, BlindIndex::normalizeEmail($email));
        $this->hit(self::BUCKET_LOGIN_ACCOUNT_IP, self::couple($email, $ip));
        if ($ip !== '') {
            $this->hit(self::BUCKET_LOGIN_IP, $ip);
        }
    }

    /** Lève 429 si le compte a reçu trop de codes de double authentification faux. */
    public function assertTotpAllowed(string $userId): void
    {
        if ($this->isLimited(self::BUCKET_LOGIN_TOTP, $userId)) {
            throw $this->tooManyAttempts();
        }
    }

    /** Code de double authentification faux : compté pour le compte et comme échec de connexion. */
    public function recordTotpFailure(string $userId, string $email, string $ip): void
    {
        $this->hit(self::BUCKET_LOGIN_TOTP, $userId);
        $this->recordLoginFailure($email, $ip);
    }

    /**
     * Connexion réussie : remet à zéro le couple (adresse, IP) et les codes
     * faux du compte. Ni le compteur de l'IP ni le plafond global ne sont
     * remis à zéro : une attaque en cours depuis d'autres IP n'en profite pas.
     */
    public function recordLoginSuccess(string $email, string $ip, string $userId): void
    {
        $this->clear(self::BUCKET_LOGIN_ACCOUNT_IP, self::couple($email, $ip));
        $this->clear(self::BUCKET_LOGIN_TOTP, $userId);
    }

    /** Mot de passe réinitialisé par courriel : le plafond global du compte repart de zéro. */
    public function resetAccount(string $email): void
    {
        $this->clear(self::BUCKET_LOGIN_ACCOUNT, BlindIndex::normalizeEmail($email));
    }

    /** Purge des tentatives plus vieilles que $age secondes (tâche planifiée). */
    public function purge(int $age = 86400): int
    {
        return $this->db->execute(
            'DELETE FROM login_attempts WHERE attempted_at < ?',
            [Dates::toDb($this->clock->now()->modify('-' . $age . ' seconds'))]
        );
    }

    private static function couple(string $email, string $ip): string
    {
        return BlindIndex::normalizeEmail($email) . "\n" . $ip;
    }

    private function empreinte(string $bucket, string $sujet): string
    {
        return $this->blindIndex->compute('ratelimit:' . $bucket, $sujet);
    }
}
