<?php

declare(strict_types=1);

/*
 * Nomme un administrateur du site, en particulier le PREMIER (aucun ne peut
 * encore le faire par l'API).
 *
 *   php bin/make-admin.php adresse@exemple.fr
 *
 * À relancer jusqu'au message « Rôle administrateur donné » :
 *  1. la personne s'inscrit par l'application et confirme son adresse ;
 *  2. premier passage : compte activé (espace personnel créé) ;
 *  3. la personne se connecte et active la double authentification
 *     (obligatoire pour un administrateur) ;
 *  4. second passage : rôle admin donné.
 * Chaque changement est inscrit dans le journal d'administration (source « cli »).
 *
 * Sans SSH : tâche planifiée OVH ponctuelle sur ce script, avec l'adresse en
 * paramètre (voir README.md). Codes de sortie : 0 terminé, 2 double
 * authentification à activer avant de relancer, 1 erreur.
 */

if (PHP_SAPI !== 'cli') {
    http_response_code(404);
    exit;
}

require dirname(__DIR__) . '/bootstrap.php';

use VetNutri\Admin\AdminBootstrap;
use VetNutri\App;

$email = trim((string) ($argv[1] ?? ''));
if ($email === '') {
    fwrite(STDERR, "Usage : php bin/make-admin.php adresse@exemple.fr\n");
    exit(1);
}

try {
    $resultat = App::fromConfigFile()->adminBootstrap()->promote($email);
    $id = $resultat['user']->id;
    if ($resultat['activated']) {
        echo "Compte $id activé (espace personnel créé).\n";
    }
    switch ($resultat['result']) {
        case AdminBootstrap::ALREADY_ADMIN:
            echo "Le compte $id est déjà administrateur.\n";
            exit(0);
        case AdminBootstrap::PROMOTED:
            echo "Rôle administrateur donné au compte $id.\n";
            exit(0);
        default:
            echo "Double authentification non activée : la personne doit se connecter, l'activer dans son profil, puis ce script doit être relancé.\n";
            exit(2);
    }
} catch (DomainException $e) {
    fwrite(STDERR, 'Impossible : ' . $e->getMessage() . "\n");
    exit(1);
} catch (Throwable $e) {
    fwrite(STDERR, 'Échec : ' . $e::class . "\n");
    exit(1);
}
