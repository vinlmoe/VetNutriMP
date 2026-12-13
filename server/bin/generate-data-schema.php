<?php

declare(strict_types=1);

/*
 * Génère la migration des tables de données (migrations/0003_donnees.sql)
 * à partir du schéma Room exporté par l'application :
 * composeApp/schemas/fr.vetbrain.vetnutri_mp.DataBase.AppDatabase/<version>.json
 * (version : DataSchema::ROOM_VERSION).
 *
 *   php bin/generate-data-schema.php           écrit la migration
 *   php bin/generate-data-schema.php --check   vérifie qu'elle est à jour (code 1 sinon)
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
    $cible = App::rootDir() . '/migrations/' . DataSchema::MIGRATION . '.sql';
    $sql = RoomSchemaConverter::fromFile($source)->toSql();

    if (in_array('--check', $argv, true)) {
        if (!is_file($cible) || file_get_contents($cible) !== $sql) {
            fwrite(STDERR, 'migrations/' . DataSchema::MIGRATION . ".sql n'est pas à jour : relancer php bin/generate-data-schema.php\n");
            exit(1);
        }
        echo 'migrations/' . DataSchema::MIGRATION . ".sql est à jour.\n";
        exit(0);
    }

    if (file_put_contents($cible, $sql) === false) {
        throw new RuntimeException('Écriture impossible : ' . $cible);
    }
    echo 'Écrit : migrations/' . DataSchema::MIGRATION . '.sql (schéma Room v' . DataSchema::ROOM_VERSION . ")\n";
    exit(0);
} catch (Throwable $e) {
    fwrite(STDERR, 'Échec : ' . $e::class . ' : ' . $e->getMessage() . "\n");
    exit(1);
}
