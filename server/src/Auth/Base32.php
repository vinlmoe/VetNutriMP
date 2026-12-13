<?php

declare(strict_types=1);

namespace VetNutri\Auth;

/**
 * Base32 RFC 4648 (alphabet A–Z2–7, sans remplissage) : format des secrets TOTP.
 */
final class Base32
{
    private const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';

    public static function encode(string $octets): string
    {
        $bits = '';
        foreach (str_split($octets) as $c) {
            if ($c === '') {
                continue;
            }
            $bits .= str_pad(decbin(ord($c)), 8, '0', STR_PAD_LEFT);
        }
        $sortie = '';
        foreach (str_split($bits, 5) as $groupe) {
            if ($groupe === '') {
                continue;
            }
            $sortie .= self::ALPHABET[bindec(str_pad($groupe, 5, '0'))];
        }
        return $sortie;
    }

    /** Décode (casse, espaces et « = » ignorés) ; null si un caractère est invalide. */
    public static function decode(string $texte): ?string
    {
        $texte = strtoupper((string) preg_replace('/[\s=]/', '', $texte));
        $bits = '';
        foreach (str_split($texte) as $c) {
            if ($c === '') {
                continue;
            }
            $position = strpos(self::ALPHABET, $c);
            if ($position === false) {
                return null;
            }
            $bits .= str_pad(decbin($position), 5, '0', STR_PAD_LEFT);
        }
        $sortie = '';
        foreach (str_split($bits, 8) as $octet) {
            if (strlen($octet) === 8) {
                $sortie .= chr(bindec($octet));
            }
        }
        return $sortie;
    }
}
