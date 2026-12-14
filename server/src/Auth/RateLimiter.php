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
 *  - 5 échecs par couple (adresse, IP) bloquent (429) ;
 *  - 30 échecs par IP, tous comptes confondus : nettement plus haut, car une
 *    école ou un cabinet sort par une seule adresse (quelques fautes de
 *    frappe ne doivent pas fermer la connexion à tout l'établissement) ;
 *  - un plafond global par adresse, plus haut encore (50), arrête une
 *    attaque répartie sur de nombreuses IP. Il ne bloque ni un appareil
 *    connu du compte (KnownDevices) qui donne le bon mot de passe, ni le
 *    titulaire d'un compte à double authentification : bon mot de passe et
 *    bon code, depuis une IP sans échec récent (voir AuthController::login) ;
 *  - 5 codes de double authentification faux par compte bloquent la saisie
 *    du code (seul qui connaît le mot de passe peut atteindre ce seuil).
 * Un tiers qui ne connaît pas le mot de passe ne peut donc plus tenir un
 * compte hors ligne avec quelques requêtes depuis des IP différentes.
 *
 * Une adresse IPv6 est comptée par réseau /64 : une machine dispose d'un /64
 * entier et changerait d'adresse à chaque requête.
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
        private readonly int $maxEchecsIp = 30,
    ) {
    }

    /** Vrai si le sujet a atteint $max échecs dans la fenêtre. */
    public function isLimited(string $bucket, string $sujet, ?int $max = null, ?int $fenetre = null): bool
    {
        return $this->count($bucket, $sujet, $fenetre) >= ($max ?? $this->maxEchecs);
    }

    /**
     * Compte une tentative PUIS dit si elle tient dans le plafond : des
     * requêtes simultanées ne passent pas ensemble (chacune voit celles des
     * autres), au contraire de isLimited() suivi de hit().
     */
    public function reserve(string $bucket, string $sujet, int $max, ?int $fenetre = null): bool
    {
        $this->hit($bucket, $sujet);
        return $this->count($bucket, $sujet, $fenetre) <= $max;
    }

    /** Retire l'essai le plus récent du sujet : le secret essayé était le bon. */
    public function release(string $bucket, string $sujet): void
    {
        $this->db->execute(
            'DELETE FROM login_attempts WHERE bucket = ? AND subject_hash = ? ORDER BY attempted_at DESC LIMIT 1',
            [$bucket, $this->empreinte($bucket, $sujet)]
        );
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
            || ($ip !== '' && $this->isLimited(self::BUCKET_LOGIN_IP, $ip, $this->maxEchecsIp))) {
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

    /**
     * À appeler AVANT de vérifier un code de double authentification : compte
     * l'essai, et lève 429 si le compte a déjà reçu trop de codes faux. L'essai
     * est compté d'avance pour que des requêtes simultanées ne puissent pas
     * essayer chacune un code ; un bon code le retire (recordTotpSuccess, ou
     * recordLoginSuccess à la connexion).
     */
    public function assertTotpAllowed(string $userId): void
    {
        if (!$this->reserve(self::BUCKET_LOGIN_TOTP, $userId, $this->maxEchecs)) {
            throw $this->tooManyAttempts();
        }
    }

    /** Code de double authentification faux (déjà compté pour le compte) : aussi un échec de connexion. */
    public function recordTotpFailure(string $userId, string $email, string $ip): void
    {
        $this->recordLoginFailure($email, $ip);
    }

    /** Bon code hors connexion (confirmation d'identité) : l'essai compté d'avance est retiré. */
    public function recordTotpSuccess(string $userId): void
    {
        $this->release(self::BUCKET_LOGIN_TOTP, $userId);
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

    /**
     * Sujet de comptage d'une adresse IP : l'adresse elle-même en IPv4, le
     * réseau /64 en IPv6. Une valeur qui n'est pas une IP est rendue telle quelle.
     */
    public static function reseau(string $ip): string
    {
        if (filter_var($ip, FILTER_VALIDATE_IP, FILTER_FLAG_IPV6) === false) {
            return $ip;
        }
        $binaire = inet_pton($ip);
        if ($binaire === false || strlen($binaire) !== 16) {
            return $ip;
        }
        // Adresse IPv4 écrite en IPv6 (::ffff:a.b.c.d) : c'est une IPv4.
        if (str_starts_with($binaire, str_repeat("\0", 10) . "\xff\xff")) {
            return (string) inet_ntop(substr($binaire, 12));
        }
        return inet_ntop(substr($binaire, 0, 8) . str_repeat("\0", 8)) . '/64';
    }

    private static function couple(string $email, string $ip): string
    {
        return BlindIndex::normalizeEmail($email) . "\n" . self::reseau($ip);
    }

    private function empreinte(string $bucket, string $sujet): string
    {
        return $this->blindIndex->compute('ratelimit:' . $bucket, self::reseau($sujet));
    }
}
