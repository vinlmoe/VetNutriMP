<?php

declare(strict_types=1);

/*
 * Tâche planifiée (OVH : « Tâches planifiées - Cron », une fois par heure) :
 * purge des sessions expirées, des jetons expirés ou utilisés, des anciennes
 * tentatives de connexion et des comptes non validés depuis 30 jours.
 */

if (PHP_SAPI !== 'cli') {
    http_response_code(404);
    exit;
}

require dirname(__DIR__) . '/bootstrap.php';

use VetNutri\App;

try {
    $resultat = App::fromConfigFile()->purger()->run();
    printf(
        "Purge : %d session(s), %d jeton(s), %d tentative(s), %d compte(s) non validé(s).\n",
        $resultat['sessions'],
        $resultat['tokens'],
        $resultat['loginAttempts'],
        $resultat['staleAccounts']
    );
    exit(0);
} catch (Throwable $e) {
    fwrite(STDERR, 'Échec de la purge : ' . $e::class . "\n");
    exit(1);
}
