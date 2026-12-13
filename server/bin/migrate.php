<?php

declare(strict_types=1);

/*
 * Applique les migrations SQL en attente (migrations/NNNN_nom.sql).
 *
 *   php bin/migrate.php            applique les migrations en attente
 *   php bin/migrate.php --status   liste les migrations appliquées et en attente
 *
 * Sans SSH : tâche planifiée OVH ponctuelle sur ce script, ou route
 * POST /api/v1/maintenance/migrate (voir README.md).
 */

if (PHP_SAPI !== 'cli') {
    http_response_code(404);
    exit;
}

require dirname(__DIR__) . '/bootstrap.php';

use VetNutri\App;

try {
    $migrator = App::fromConfigFile()->migrator();
    if (in_array('--status', $argv, true)) {
        foreach ($migrator->applied() as $version) {
            echo "  appliquée   $version\n";
        }
        foreach (array_keys($migrator->pending()) as $version) {
            echo "  en attente  $version\n";
        }
        exit(0);
    }
    $appliquees = $migrator->migrate(static function (string $version): void {
        echo "Appliquée : $version\n";
    });
    echo $appliquees === [] ? "Base à jour, aucune migration en attente.\n" : count($appliquees) . " migration(s) appliquée(s).\n";
    exit(0);
} catch (Throwable $e) {
    fwrite(STDERR, 'Échec : ' . $e::class . ' : ' . $e->getMessage() . "\n");
    exit(1);
}
