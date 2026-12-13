<?php

declare(strict_types=1);

namespace VetNutri\Support;

/**
 * Identifiants UUID v4 (CHAR(36), minuscules), comme genUUID() côté application.
 */
final class Uuid
{
    public static function v4(): string
    {
        $octets = random_bytes(16);
        $octets[6] = chr((ord($octets[6]) & 0x0f) | 0x40);
        $octets[8] = chr((ord($octets[8]) & 0x3f) | 0x80);
        $hex = bin2hex($octets);
        return sprintf(
            '%s-%s-%s-%s-%s',
            substr($hex, 0, 8),
            substr($hex, 8, 4),
            substr($hex, 12, 4),
            substr($hex, 16, 4),
            substr($hex, 20, 12)
        );
    }

    /** Vrai pour un UUID textuel bien formé (toute version, casse indifférente). */
    public static function isValid(string $valeur): bool
    {
        return preg_match('/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i', $valeur) === 1;
    }
}
