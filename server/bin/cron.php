<?php

declare(strict_types=1);

/*
 * Tâche planifiée (OVH : « Tâches planifiées - Cron », une fois par heure) :
 * purge des sessions expirées, des jetons expirés ou utilisés, des anciennes
 * tentatives de connexion, des comptes non validés depuis 30 jours et de
 * l'historique des imports du catalogue au-delà des catalog.history_versions
 * dernières versions. Puis résumé quotidien des administrateurs (Admin\AdminDigest).
 */

if (PHP_SAPI !== 'cli') {
    http_response_code(404);
    exit;
}

require dirname(__DIR__) . '/bootstrap.php';

use VetNutri\App;

try {
    $app = App::fromConfigFile();
    $resultat = $app->serverStatus()->purge('cron');
    printf(
        "Purge : %d session(s), %d jeton(s), %d tentative(s), %d compte(s) non validé(s), %d ligne(s) d'historique du catalogue.\n",
        $resultat['sessions'],
        $resultat['tokens'],
        $resultat['loginAttempts'],
        $resultat['staleAccounts'],
        $resultat['catalogHistory']
    );
} catch (Throwable $e) {
    fwrite(STDERR, 'Échec de la purge : ' . $e::class . "\n");
    exit(1);
}

try {
    printf("Résumé quotidien : %d courriel(s).\n", $app->adminDigest()->send());
} catch (Throwable $e) {
    fwrite(STDERR, 'Échec du résumé quotidien : ' . $e::class . "\n");
    exit(1);
}
