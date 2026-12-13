<?php

declare(strict_types=1);

namespace VetNutri\Auth;

/**
 * TOTP (RFC 6238) : HMAC-SHA1, 6 chiffres, pas de 30 s, fenêtre de ±1 pas.
 * Calcul pur, sans état ; l'anti-rejeu (dernier pas accepté) est tenu par
 * l'appelant (TwoFactor) via le paramètre $dernierPas.
 */
final class Totp
{
    public const PERIOD = 30;
    public const DIGITS = 6;
    public const WINDOW = 1;

    /** Secret aléatoire de 160 bits encodé en base32 (32 caractères). */
    public static function generateSecret(): string
    {
        return Base32::encode(random_bytes(20));
    }

    public static function timeStep(int $timestamp): int
    {
        return intdiv($timestamp, self::PERIOD);
    }

    /**
     * Code d'un pas de temps (HOTP de la RFC 4226 avec le compteur = pas).
     *
     * @param string $secretBrut secret en octets (pas en base32)
     */
    public static function codeForStep(string $secretBrut, int $pas, int $chiffres = self::DIGITS): string
    {
        $compteur = pack('N2', ($pas >> 32) & 0xffffffff, $pas & 0xffffffff);
        $hmac = hash_hmac('sha1', $compteur, $secretBrut, true);
        $decalage = ord($hmac[19]) & 0x0f;
        $binaire = ((ord($hmac[$decalage]) & 0x7f) << 24)
            | ((ord($hmac[$decalage + 1]) & 0xff) << 16)
            | ((ord($hmac[$decalage + 2]) & 0xff) << 8)
            | (ord($hmac[$decalage + 3]) & 0xff);
        return str_pad((string) ($binaire % (10 ** $chiffres)), $chiffres, '0', STR_PAD_LEFT);
    }

    /** Code courant pour un secret base32. */
    public static function code(string $secretBase32, int $timestamp): string
    {
        return self::codeForStep(self::decoderSecret($secretBase32), self::timeStep($timestamp));
    }

    /**
     * Vérifie un code dans la fenêtre ±1 pas. Renvoie le pas reconnu, ou null.
     * Un pas inférieur ou égal à $dernierPas est refusé (anti-rejeu).
     */
    public static function verify(string $secretBase32, string $code, int $timestamp, ?int $dernierPas = null): ?int
    {
        $code = preg_replace('/\s+/', '', $code) ?? '';
        if (!preg_match('/^\d{' . self::DIGITS . '}$/', $code)) {
            return null;
        }
        $secret = self::decoderSecret($secretBase32);
        $courant = self::timeStep($timestamp);
        $trouve = null;
        // Toute la fenêtre est parcourue (pas d'arrêt anticipé : durée constante).
        for ($ecart = -self::WINDOW; $ecart <= self::WINDOW; $ecart++) {
            $pas = $courant + $ecart;
            if (hash_equals(self::codeForStep($secret, $pas), $code) && ($dernierPas === null || $pas > $dernierPas)) {
                $trouve ??= $pas;
            }
        }
        return $trouve;
    }

    /** URI otpauth:// à afficher en QR code dans l'application d'authentification. */
    public static function uri(string $secretBase32, string $compte, string $emetteur = 'VetNutri'): string
    {
        return sprintf(
            'otpauth://totp/%s:%s?secret=%s&issuer=%s&algorithm=SHA1&digits=%d&period=%d',
            rawurlencode($emetteur),
            rawurlencode($compte),
            $secretBase32,
            rawurlencode($emetteur),
            self::DIGITS,
            self::PERIOD
        );
    }

    private static function decoderSecret(string $secretBase32): string
    {
        $secret = Base32::decode($secretBase32);
        if ($secret === null || $secret === '') {
            throw new \InvalidArgumentException('Secret TOTP invalide.');
        }
        return $secret;
    }
}
