<?php

declare(strict_types=1);

namespace VetNutri\Support;

/**
 * Journal technique minimal (error_log de PHP : fichier de logs de l'hébergement).
 *
 * Règle : jamais de donnée personnelle ni de secret dans un message
 * (identifiants techniques seulement : UUID, codes d'erreur, noms de classe).
 */
final class Log
{
    public static function error(string $message): void
    {
        error_log('[vetnutri] ERREUR ' . $message);
    }

    public static function warning(string $message): void
    {
        error_log('[vetnutri] ATTENTION ' . $message);
    }

    public static function info(string $message): void
    {
        error_log('[vetnutri] ' . $message);
    }
}
