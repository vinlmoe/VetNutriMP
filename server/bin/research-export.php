<?php

declare(strict_types=1);

/*
 * Recherche sur données anonymisées : extraction d'un jeu de données,
 * transmission à un chercheur, journal. Réservé à un administrateur actif
 * avec la double authentification : le compte est contrôlé en base et un
 * code TOTP (ou de secours) valide est exigé à chaque lancement.
 * Conception : docs/RECHERCHE_DONNEES_ANONYMISEES.tex.
 *
 *   php bin/research-export.php --admin admin@exemple.fr --purpose "finalité de l'étude" --species DOG,CAT
 *        [--year-from 2024] [--year-to 2026] [--min-consultations 1] [--k 5]
 *   php bin/research-export.php --admin admin@exemple.fr --transmission <exportId>
 *        --recipient "Dr X, laboratoire Y" --commitment-ref "ENG-2027-001" --commitment-date 2027-01-15
 *   php bin/research-export.php --admin admin@exemple.fr --list
 *
 * Code : --totp 123456, variable VETNUTRI_TOTP, sinon demandé au clavier.
 * Fichiers : dossier research.export_dir de la configuration (var/research par
 * défaut), jamais dans public/. Codes de sortie : 0 fait, 1 erreur, 3 refus.
 */

if (PHP_SAPI !== 'cli') {
    http_response_code(404);
    exit;
}

require dirname(__DIR__) . '/bootstrap.php';

use VetNutri\App;
use VetNutri\Research\ResearchCommand;

try {
    $commande = new ResearchCommand(App::fromConfigFile(), STDOUT, STDERR, static function (): string {
        if (!stream_isatty(STDIN)) {
            return '';
        }
        fwrite(STDOUT, 'Code de double authentification : ');
        return trim((string) fgets(STDIN));
    });
    exit($commande->run(array_slice($argv, 1)));
} catch (Throwable $e) {
    fwrite(STDERR, 'Échec : ' . $e::class . ' : ' . $e->getMessage() . "\n");
    exit(1);
}
