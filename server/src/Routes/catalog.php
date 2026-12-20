<?php

declare(strict_types=1);

/*
 * Base partagée (catalogue) : dernière version publiée et son instantané
 * (compte actif exigé, comme toute l'API ; les fiches personnelles passent
 * par la synchronisation des espaces).
 *
 *   GET /catalog/version    { version, publishedAt, sha256 } (léger : à interroger avant de télécharger)
 *   GET /catalog/snapshot   instantané JSON de la dernière version (voir CatalogSnapshots)
 *   GET /catalog/snapshot?light=1   le même sans NUTRIENT_VALUES, avec « nutrientLabels » (version
 *                           web) ; 404 light_snapshot_unavailable si ce fichier n'existe pas encore
 *                           (version publiée avant lui : bin/import-catalog.php --rebuild-snapshot)
 *   POST /catalog/nutrient-values   { foods: [uuid…] (1000 au plus) } → valeurs nutritionnelles
 *                           partagées de ces aliments : { labels: [libellé…],
 *                           values: { uuid: [[indice de libellé, valeur]…] } }
 *   GET /catalog/nutrient-values?label=…   valeur de ce nutriment pour chaque aliment partagé qui
 *                           l'a : { label, values: { uuid: valeur } } (tri et filtre d'une liste)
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
        $allege = in_array($req->query('light'), ['1', 'true'], true);
        $chemin = $allege ? $app->catalogSnapshots()->lightPath($version['version']) : $app->catalogSnapshots()->path($version['version']);
        if ($allege && $version['sha256'] !== null && !is_file($chemin)) {
            throw ApiException::notFound('light_snapshot_unavailable', 'L\'instantané allégé de cette version n\'existe pas.');
        }
        if ($version['sha256'] === null || !is_file($chemin) || !is_readable($chemin)) {
            Log::error(sprintf('catalogue : instantané de la version %d absent (bin/import-catalog.php --rebuild-snapshot)', $version['version']));
            throw new ApiException(503, 'snapshot_unavailable', 'L\'instantané de la base partagée est indisponible. Réessayez plus tard.');
        }

        $etag = sprintf('W/"%d-%s%s"', $version['version'], $version['sha256'], $allege ? '-light' : '');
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

    $r->post('/catalog/nutrient-values', static function (Request $req, App $app): array {
        $aliments = $req->json()['foods'] ?? null;
        if (!is_array($aliments) || !array_is_list($aliments) || count($aliments) > 1000) {
            throw ApiException::validation('Liste de 1000 identifiants d\'aliments au plus.', 'foods');
        }
        $ids = [];
        foreach ($aliments as $id) {
            if (!is_string($id) || $id === '' || strlen($id) > 191) {
                throw ApiException::validation('Identifiant d\'aliment invalide.', 'foods');
            }
            $ids[$id] = true;
        }
        $ids = array_keys($ids);
        $libelles = [];
        $valeurs = [];
        foreach (array_chunk($ids, 250) as $lot) {
            $marques = implode(', ', array_fill(0, count($lot), '?'));
            $lignes = $app->db()->stream(
                'SELECT `refAliment`, `nutrientLabel`, `value` FROM `NUTRIENT_VALUES`'
                . ' WHERE `workspace_id` IS NULL AND `deleted` = 0 AND `refAliment` IN (' . $marques . ')'
                . ' ORDER BY `refAliment`, `nutrientLabel`',
                $lot
            );
            foreach ($lignes as $l) {
                $libelle = (string) $l['nutrientLabel'];
                $indice = $libelles[$libelle] ??= count($libelles);
                $valeurs[(string) $l['refAliment']][] = [$indice, (float) $l['value']];
            }
        }
        return ['labels' => array_keys($libelles), 'values' => (object) $valeurs];
    });

    $r->get('/catalog/nutrient-values', static function (Request $req, App $app): Response {
        $libelle = $req->query('label');
        if ($libelle === null || $libelle === '' || strlen($libelle) > 191) {
            throw ApiException::validation('Libellé de nutriment attendu.', 'label');
        }
        // La colonne d'un nutriment ne change qu'à une publication : le navigateur la garde
        // et la revalide par la version du catalogue (304 sans relire la table).
        $entetes = [
            'ETag' => sprintf('W/"%d-%s"', (int) ($app->catalogSnapshots()->latest()['version'] ?? 0), hash('sha256', $libelle)),
            'Cache-Control' => 'private, no-cache',
        ];
        if (Negotiation::etagMatches($req->header('If-None-Match'), $entetes['ETag'])) {
            return new Response(304, '', $entetes);
        }
        $valeurs = [];
        $lignes = $app->db()->stream(
            'SELECT `refAliment`, `value` FROM `NUTRIENT_VALUES` WHERE `nutrientLabel` = ? AND `workspace_scope` = \'\' AND `workspace_id` IS NULL AND `deleted` = 0',
            [$libelle]
        );
        foreach ($lignes as $l) {
            $valeurs[(string) $l['refAliment']] = (float) $l['value'];
        }
        $reponse = Response::json(['label' => $libelle, 'values' => (object) $valeurs]);
        foreach ($entetes as $nom => $valeur) {
            $reponse = $reponse->withHeader($nom, $valeur);
        }
        return $reponse;
    });
};
