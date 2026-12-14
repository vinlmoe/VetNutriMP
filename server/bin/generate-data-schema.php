<?php

declare(strict_types=1);

/*
 * Génère la migration des tables de données (migrations/0003_donnees.sql)
 * et les métadonnées des tables synchronisées (src/Schema/RoomTables.php,
 * lues par l'API de synchronisation) à partir du schéma Room exporté par
 * l'application :
 * composeApp/schemas/fr.vetbrain.vetnutri_mp.DataBase.AppDatabase/<version>.json
 * (version : DataSchema::ROOM_VERSION).
 *
 *   php bin/generate-data-schema.php           écrit les deux fichiers
 *   php bin/generate-data-schema.php --check   vérifie qu'ils sont à jour (code 1 sinon)
 *
 * Outil de développement : il lit le dépôt complet, pas l'hébergement.
 * Règles : src/Schema/DataSchema.php ; décisions : docs/schema-donnees.md.
 * Une migration déjà déployée ne se régénère pas : un nouveau schéma Room
 * (v44…) demande une nouvelle migration (0004…).
 */

if (PHP_SAPI !== 'cli') {
    http_response_code(404);
    exit;
}

require dirname(__DIR__) . '/bootstrap.php';

use VetNutri\App;
use VetNutri\Schema\DataSchema;
use VetNutri\Schema\RoomSchemaConverter;

try {
    $source = RoomSchemaConverter::roomSchemaDir(App::rootDir()) . '/' . DataSchema::ROOM_VERSION . '.json';
    $convertisseur = RoomSchemaConverter::fromFile($source);
    /** @var array<string, string> $fichiers chemin relatif => contenu attendu */
    $fichiers = [
        'migrations/' . DataSchema::MIGRATION . '.sql' => $convertisseur->toSql(),
        RoomSchemaConverter::ROOM_TABLES_FILE => $convertisseur->toRoomTablesPhp(),
    ];

    if (in_array('--check', $argv, true)) {
        $perimes = [];
        foreach ($fichiers as $relatif => $contenu) {
            $cible = App::rootDir() . '/' . $relatif;
            if (!is_file($cible) || file_get_contents($cible) !== $contenu) {
                $perimes[] = $relatif;
            }
        }
        if ($perimes !== []) {
            fwrite(STDERR, implode(', ', $perimes) . " pas à jour : relancer php bin/generate-data-schema.php\n");
            exit(1);
        }
        echo implode(' et ', array_keys($fichiers)) . " sont à jour.\n";
        exit(0);
    }

    foreach ($fichiers as $relatif => $contenu) {
        $cible = App::rootDir() . '/' . $relatif;
        if (file_put_contents($cible, $contenu) === false) {
            throw new RuntimeException('Écriture impossible : ' . $cible);
        }
        echo 'Écrit : ' . $relatif . ' (schéma Room v' . DataSchema::ROOM_VERSION . ")\n";
    }
    exit(0);
} catch (Throwable $e) {
    fwrite(STDERR, 'Échec : ' . $e::class . ' : ' . $e->getMessage() . "\n");
    exit(1);
}
