<?php

declare(strict_types=1);

/*
 * Import du catalogue partagé et publication d'une nouvelle version de la
 * base partagée, depuis le fichier produit par la tâche Gradle
 * exportCatalogRows (format « vetnutri-room-rows »).
 *
 *   php bin/import-catalog.php catalog-rows.json [--notes "texte"] [--allow-mass-removal] [--allow-in-place-update] [--recheck]
 *   php bin/import-catalog.php --reserve catalog-rows.json
 *   php bin/import-catalog.php --rebuild-snapshot
 *
 * Sans fichier en argument : catalog.import_file de la configuration (tâche
 * planifiée OVH sans paramètre). Réimporter le même fichier ne publie rien
 * (même empreinte que la dernière version : arrêt avant toute lecture).
 * --reserve : réserve les identifiants des fiches du fichier sans rien
 * publier (aucune fiche personnelle ne pourra plus être créée sous l'un
 * d'eux) ; l'import le fait aussi, avant d'écrire.
 * --allow-mass-removal : accepte qu'un import déprécie ou supprime plus de
 * 20 % des lignes d'une table (refusé sinon : fichier tronqué ?).
 * --allow-in-place-update : accepte que le fichier change en place le contenu
 * de fiches déjà remplacées ou utilisées par des espaces (rations,
 * consultations, fiches personnelles) ; refusé sinon (règle des versions :
 * publier plutôt une nouvelle version de ces fiches).
 * --recheck : compare le fichier à la base même s'il est celui de la dernière
 * version (règle d'import changée, base retouchée) ; ne publie que s'il y a
 * une différence.
 * --rebuild-snapshot : régénère l'instantané de la dernière version (fichier
 * perdu, nouveau dossier catalog.snapshot_dir).
 *
 * Codes de sortie : 0 version publiée ou rien à publier, 1 erreur (rien
 * n'est écrit). Journal d'administration : action catalog_import, source cli.
 */

if (PHP_SAPI !== 'cli') {
    http_response_code(404);
    exit;
}

require dirname(__DIR__) . '/bootstrap.php';

use VetNutri\App;
use VetNutri\Catalog\CatalogImporter;
use VetNutri\Catalog\CatalogImportException;

$fichier = null;
$notes = null;
$retraitMassif = false;
$enPlace = false;
$regenerer = false;
$recomparer = false;
$reserver = false;
$arguments = array_slice($argv, 1);
for ($i = 0; $i < count($arguments); $i++) {
    $argument = $arguments[$i];
    switch ($argument) {
        case '--notes':
            $notes = $arguments[++$i] ?? null;
            if ($notes === null) {
                fwrite(STDERR, "--notes attend un texte.\n");
                exit(1);
            }
            break;
        case '--allow-mass-removal':
            $retraitMassif = true;
            break;
        case '--allow-in-place-update':
            $enPlace = true;
            break;
        case '--recheck':
            $recomparer = true;
            break;
        case '--rebuild-snapshot':
            $regenerer = true;
            break;
        case '--reserve':
            $reserver = true;
            break;
        default:
            if (str_starts_with($argument, '--') || $fichier !== null) {
                fwrite(STDERR, "Usage : php bin/import-catalog.php [catalog-rows.json] [--notes \"texte\"] [--allow-mass-removal] [--allow-in-place-update] [--recheck]\n"
                    . "        php bin/import-catalog.php --reserve [catalog-rows.json]\n"
                    . "        php bin/import-catalog.php --rebuild-snapshot\n");
                exit(1);
            }
            $fichier = $argument;
    }
}

$debut = microtime(true);
$mo = static fn (int $octets): string => number_format($octets / 1048576, 1, ',', ' ') . ' Mo';

try {
    $app = App::fromConfigFile();
    if ($regenerer) {
        $r = $app->catalogImporter()->rebuildSnapshot();
        printf(
            "Instantané de la version %d régénéré : %d lignes, %s (%s compressé), sha256 %s%s.\n",
            $r['version'],
            $r['rows'],
            $mo($r['bytes']),
            $mo($r['compressedBytes']),
            $r['sha256'],
            $r['sha256Changed'] ? ' (empreinte mise à jour : le contenu avait changé)' : ''
        );
        exit(0);
    }

    $fichier ??= $app->config()->get('catalog.import_file');
    if (!is_string($fichier) || $fichier === '') {
        fwrite(STDERR, "Aucun fichier : donnez-le en argument ou dans catalog.import_file.\n");
        exit(1);
    }
    if ($notes !== null && (mb_strlen($notes) > 2000 || !mb_check_encoding($notes, 'UTF-8'))) {
        fwrite(STDERR, "--notes : 2000 caractères UTF-8 au plus.\n");
        exit(1);
    }

    if ($reserver) {
        $r = $app->catalogImporter()->reserve($fichier);
        printf(
            "Identifiants réservés : %d nouveaux, %d déjà réservés.%s\n",
            $r['reserved'],
            $r['alreadyReserved'],
            $r['personal'] > 0 ? sprintf(' %d déjà pris par une fiche personnelle : elle sera reprise dans la base partagée à l\'import.', $r['personal']) : ''
        );
        exit(0);
    }

    $r = $app->catalogImporter()->import($fichier, $notes, $retraitMassif, $enPlace, $recomparer);
    $duree = microtime(true) - $debut;
    foreach ($r['tables'] as $table => $n) {
        $details = [];
        foreach (['created' => 'créées', 'updated' => 'modifiées', 'deprecated' => 'dépréciées', 'deleted' => 'supprimées', 'kept' => 'gardées avec leur fiche', 'duplicates' => 'doublons ignorés', 'takenOver' => 'fiches personnelles reprises (voir admin_log)', 'keptRetired' => 'retirées par un administrateur, laissées retirées', 'keptPublished' => 'publiées par un administrateur, gardées', 'inPlace' => 'fiches utilisées modifiées en place (--allow-in-place-update)'] as $cle => $libelle) {
            if ($n[$cle] > 0) {
                $details[] = $n[$cle] . ' ' . $libelle;
            }
        }
        printf("  %-26s %7d lignes%s\n", $table, $n['rows'], $details === [] ? '' : ' : ' . implode(', ', $details));
    }
    if ($r['status'] === CatalogImporter::STATUS_UNCHANGED) {
        printf(
            "%s : rien n'est publié%s.\n",
            ($r['sameFile'] ?? false) ? 'Même fichier que la dernière version publiée' : 'Aucun changement par rapport à la base partagée',
            $r['version'] > 0 ? sprintf(' (la version %d reste la dernière)', $r['version']) : ''
        );
    } else {
        printf(
            "Version %d publiée (source %s). Instantané : %d lignes, %s, %s compressé, sha256 %s.\n",
            $r['version'],
            $r['sourceVersion'] ?? 'inconnue',
            $r['snapshot']['rows'],
            $mo($r['snapshot']['bytes']),
            $mo($r['snapshot']['compressedBytes']),
            $r['snapshot']['sha256']
        );
    }
    printf("Durée : %.1f s, mémoire maximale : %s.\n", $duree, $mo(memory_get_peak_usage(true)));
    exit(0);
} catch (CatalogImportException $e) {
    fwrite(STDERR, 'Import refusé : ' . $e->getMessage() . "\n");
    exit(1);
} catch (Throwable $e) {
    fwrite(STDERR, 'Échec : ' . $e::class . ($e instanceof PDOException ? ' SQLSTATE ' . (string) $e->getCode() : ' : ' . $e->getMessage()) . "\n");
    exit(1);
}
