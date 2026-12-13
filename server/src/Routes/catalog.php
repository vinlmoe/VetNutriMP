<?php

declare(strict_types=1);

/*
 * Base partagée (catalogue) : dernière version publiée et son instantané
 * (compte actif exigé, comme toute l'API ; les fiches personnelles passent
 * par la synchronisation des espaces).
 *
 *   GET /catalog/version    { version, publishedAt, sha256 } (léger : à interroger avant de télécharger)
 *   GET /catalog/snapshot   instantané JSON de la dernière version (voir CatalogSnapshots)
 *
 * L'instantané est un fichier gzip produit à la publication (bin/import-catalog.php),
 * hors de public/. Il est servi tel quel si le client accepte gzip
 * (Content-Encoding: gzip), sinon décompressé à la volée, en flux.
 * ETag faible W/"<version>-<sha256>" (sha256 du JSON non compressé, le même
 * pour les deux encodages) ; If-None-Match correspondant : 304 sans corps.
 * Cache-Control « private, no-cache » : le client garde sa copie et la
 * revalide à chaque fois (sans la retélécharger si rien n'a changé).
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Negotiation;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Support\Log;

return static function (Router $r): void {
    // Le corps est déjà compressé ou volumineux : pas de compression de sortie par PHP.
    $sansCompressionPhp = static function (): void {
        if (filter_var(ini_get('zlib.output_compression'), FILTER_VALIDATE_BOOLEAN)) {
            @ini_set('zlib.output_compression', '0');
        }
    };

    /** @return array{version: int, publishedAt: string, sha256: string|null} */
    $derniere = static function (App $app): array {
        return $app->catalogSnapshots()->latest()
            ?? throw ApiException::notFound('catalog_not_published', 'Aucune version de la base partagée n\'est encore publiée.');
    };

    $r->get('/catalog/version', static function (Request $req, App $app) use ($derniere): array {
        return $derniere($app);
    });

    $r->get('/catalog/snapshot', static function (Request $req, App $app) use ($derniere, $sansCompressionPhp): Response {
        $version = $derniere($app);
        $chemin = $app->catalogSnapshots()->path($version['version']);
        if ($version['sha256'] === null || !is_file($chemin) || !is_readable($chemin)) {
            Log::error(sprintf('catalogue : instantané de la version %d absent (bin/import-catalog.php --rebuild-snapshot)', $version['version']));
            throw new ApiException(503, 'snapshot_unavailable', 'L\'instantané de la base partagée est indisponible. Réessayez plus tard.');
        }

        $etag = sprintf('W/"%d-%s"', $version['version'], $version['sha256']);
        $entetes = [
            'ETag' => $etag,
            'Cache-Control' => 'private, no-cache',
            'Vary' => 'Accept-Encoding',
        ];
        if (Negotiation::etagMatches($req->header('If-None-Match'), $etag)) {
            return new Response(304, '', $entetes);
        }
        $entetes['Content-Type'] = 'application/json; charset=utf-8';

        if (Negotiation::acceptsGzip($req->header('Accept-Encoding'))) {
            $entetes['Content-Encoding'] = 'gzip';
            $entetes['Content-Length'] = (string) filesize($chemin);
            return Response::stream(200, static function () use ($chemin, $sansCompressionPhp): void {
                $sansCompressionPhp();
                $f = fopen($chemin, 'rb');
                if ($f === false) {
                    return;
                }
                try {
                    while (!feof($f)) {
                        echo (string) fread($f, 65536);
                    }
                } finally {
                    fclose($f);
                }
            }, $entetes);
        }

        return Response::stream(200, static function () use ($chemin, $sansCompressionPhp): void {
            $sansCompressionPhp();
            $gz = gzopen($chemin, 'rb');
            if ($gz === false) {
                return;
            }
            try {
                while (!gzeof($gz)) {
                    echo (string) gzread($gz, 65536);
                }
            } finally {
                gzclose($gz);
            }
        }, $entetes);
    });
};
