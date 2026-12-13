<?php

declare(strict_types=1);

namespace VetNutri\Support;

/**
 * Jetons aléatoires (session, confirmation d'adresse, réinitialisation…).
 * Le jeton brut n'est donné qu'au client ; la base n'en garde que l'empreinte.
 */
final class Tokens
{
    /** Jeton aléatoire encodé en base64url sans remplissage (32 octets = 43 caractères). */
    public static function random(int $octets = 32): string
    {
        return rtrim(strtr(base64_encode(random_bytes($octets)), '+/', '-_'), '=');
    }

    /** Empreinte SHA-256 hexadécimale (64 caractères) d'un jeton. */
    public static function hash(string $jeton): string
    {
        return hash('sha256', $jeton);
    }
}
