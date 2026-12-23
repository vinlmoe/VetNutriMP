<?php

declare(strict_types=1);

/*
 * GET /downloads (public) : où télécharger les applications {latest, releases, appStore, googlePlay}
 * (configuration « downloads » ; null : non proposé). Lu par la page publique /telecharger.
 */

use VetNutri\App;
use VetNutri\Http\Request;
use VetNutri\Http\Router;

return static function (Router $r): void {
    $r->get('/downloads', static function (Request $req, App $app): array {
        $lire = static function (string $cle, ?string $defaut) use ($app): ?string {
            $adresse = $app->config()->get('downloads.' . $cle, $defaut);
            return is_string($adresse) && str_starts_with($adresse, 'https://') ? $adresse : null;
        };
        $depot = 'https://github.com/vinlmoe/VetNutriMP/releases';
        return [
            'latest' => $lire('latest', $depot . '/latest'),
            'releases' => $lire('releases', $depot),
            'appStore' => $lire('app_store', 'https://apps.apple.com/app/id6751589592'),
            'googlePlay' => $lire('google_play', 'https://play.google.com/store/apps/details?id=fr.vetbrain.vetnutri_mp'),
        ];
    }, ['auth' => Router::AUTH_NONE]);
};
