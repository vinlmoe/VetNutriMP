<?php

declare(strict_types=1);

namespace VetNutri\Legal;

/**
 * Conditions générales d'utilisation et politique de confidentialité publiées par le site.
 *
 * Source de rédaction : docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex ; version publiée :
 * public/cgu.html, public/confidentialite.html (et terms.html, privacy.html en anglais).
 * VERSION change avec le texte publié : les comptes qui ont accepté une version antérieure
 * sont invités à accepter la nouvelle (GET /auth/me : terms.upToDate). Le client garde la même
 * valeur (VERSION_CONDITIONS, vérifiée par ConditionsUtilisationTest côté serveur et client).
 */
final class Terms
{
    public const VERSION = '2026-12-23';

    /** Pages publiées, chemins relatifs à la racine du site. */
    public const PAGES = [
        'fr' => ['terms' => '/cgu.html', 'privacy' => '/confidentialite.html'],
        'en' => ['terms' => '/terms.html', 'privacy' => '/privacy.html'],
    ];

    /**
     * Description publique (GET /api/v1/legal).
     *
     * @return array<string, mixed>
     */
    public static function describe(): array
    {
        return ['termsVersion' => self::VERSION, 'pages' => self::PAGES];
    }

    /**
     * État de l'acceptation d'un compte (GET /auth/me).
     *
     * @return array{acceptedVersion: string|null, acceptedAt: string|null, currentVersion: string, upToDate: bool}
     */
    public static function status(?string $versionAcceptee, ?string $acceptedAtIso): array
    {
        return [
            'acceptedVersion' => $versionAcceptee,
            'acceptedAt' => $acceptedAtIso,
            'currentVersion' => self::VERSION,
            'upToDate' => $versionAcceptee === self::VERSION,
        ];
    }
}
