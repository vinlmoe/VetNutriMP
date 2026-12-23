<?php

declare(strict_types=1);

namespace VetNutri\Auth\External;

/**
 * Jeton d'identité OpenID Connect (JWT) reçu du point d'échange du fournisseur.
 *
 * La signature n'est pas vérifiée : le jeton arrive en réponse directe du point d'échange, appelé
 * par le serveur en HTTPS (certificat vérifié) avec le secret du client. OpenID Connect Core 1.0,
 * § 3.1.3.7, point 6 : la validation TLS du serveur tient alors lieu de vérification de la
 * signature. Un jeton venu d'ailleurs (navigateur, application) ne doit JAMAIS passer par ici.
 * Les claims sont en revanche toutes contrôlées : émetteur, destinataire, expiration, nonce.
 */
final class IdToken
{
    /** Tolérance sur les horloges (secondes). */
    private const TOLERANCE = 300;

    /**
     * Claims vérifiées du jeton.
     *
     * @param list<string> $emetteurs valeurs admises de « iss »
     * @return array<string, mixed>
     * @throws \RuntimeException jeton illisible ou claims refusées
     */
    public static function verifiedClaims(string $jeton, array $emetteurs, string $destinataire, string $nonce, int $maintenant): array
    {
        $parties = explode('.', $jeton);
        if (count($parties) !== 3) {
            throw new \RuntimeException('Jeton d\'identité illisible.');
        }
        $json = self::base64UrlDecode($parties[1]);
        $claims = $json === null ? null : json_decode($json, true);
        if (!is_array($claims)) {
            throw new \RuntimeException('Jeton d\'identité illisible.');
        }
        if (!in_array($claims['iss'] ?? null, $emetteurs, true)) {
            throw new \RuntimeException('Jeton d\'identité : émetteur inattendu.');
        }
        $aud = $claims['aud'] ?? null;
        $destinataires = is_array($aud) ? $aud : [$aud];
        if (!in_array($destinataire, $destinataires, true)) {
            throw new \RuntimeException('Jeton d\'identité : destinataire inattendu.');
        }
        if (is_array($aud) && count($aud) > 1 && ($claims['azp'] ?? null) !== $destinataire) {
            throw new \RuntimeException('Jeton d\'identité : partie autorisée inattendue.');
        }
        $exp = $claims['exp'] ?? null;
        if (!is_int($exp) || $exp + self::TOLERANCE < $maintenant) {
            throw new \RuntimeException('Jeton d\'identité expiré.');
        }
        $iat = $claims['iat'] ?? null;
        if (is_int($iat) && $iat - self::TOLERANCE > $maintenant) {
            throw new \RuntimeException('Jeton d\'identité daté du futur.');
        }
        if (!is_string($claims['nonce'] ?? null) || !hash_equals($nonce, $claims['nonce'])) {
            throw new \RuntimeException('Jeton d\'identité : nonce inattendu.');
        }
        $sub = $claims['sub'] ?? null;
        if (!is_string($sub) || $sub === '' || strlen($sub) > 255) {
            throw new \RuntimeException('Jeton d\'identité sans sujet.');
        }
        return $claims;
    }

    /** « email_verified » : booléen chez Google, parfois la chaîne « true » chez Apple. */
    public static function bool(mixed $valeur): bool
    {
        return $valeur === true || $valeur === 'true';
    }

    public static function base64UrlDecode(string $texte): ?string
    {
        $brut = base64_decode(strtr($texte, '-_', '+/') . str_repeat('=', (4 - strlen($texte) % 4) % 4), true);
        return $brut === false ? null : $brut;
    }

    public static function base64UrlEncode(string $octets): string
    {
        return rtrim(strtr(base64_encode($octets), '+/', '-_'), '=');
    }
}
