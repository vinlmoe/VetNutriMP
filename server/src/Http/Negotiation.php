<?php

declare(strict_types=1);

namespace VetNutri\Http;

/**
 * Négociation HTTP pour les gros contenus servis tels quels (instantané du
 * catalogue) : requête conditionnelle (If-None-Match) et encodage accepté.
 */
final class Negotiation
{
    /**
     * If-None-Match (liste, « * », étiquettes faibles « W/ ») contient-il
     * l'ETag ? Comparaison faible (RFC 9110, § 13.1.2).
     */
    public static function etagMatches(?string $ifNoneMatch, string $etag): bool
    {
        if ($ifNoneMatch === null || trim($ifNoneMatch) === '') {
            return false;
        }
        $attendu = self::sansFaible($etag);
        foreach (explode(',', $ifNoneMatch) as $candidat) {
            $candidat = trim($candidat);
            if ($candidat === '*' || self::sansFaible($candidat) === $attendu) {
                return true;
            }
        }
        return false;
    }

    /** Accept-Encoding autorise-t-il gzip (q > 0, nommé ou par « * ») ? */
    public static function acceptsGzip(?string $acceptEncoding): bool
    {
        if ($acceptEncoding === null) {
            return false;
        }
        $qualites = [];
        foreach (explode(',', strtolower($acceptEncoding)) as $partie) {
            $morceaux = array_map('trim', explode(';', $partie));
            $nom = (string) array_shift($morceaux);
            $q = 1.0;
            foreach ($morceaux as $parametre) {
                if (preg_match('/^q=([0-9.]+)$/', $parametre, $m) === 1) {
                    $q = (float) $m[1];
                }
            }
            if ($nom !== '') {
                $qualites[$nom] = $q;
            }
        }
        return ($qualites['gzip'] ?? $qualites['x-gzip'] ?? $qualites['*'] ?? 0.0) > 0.0;
    }

    private static function sansFaible(string $etag): string
    {
        return str_starts_with($etag, 'W/') ? substr($etag, 2) : $etag;
    }
}
