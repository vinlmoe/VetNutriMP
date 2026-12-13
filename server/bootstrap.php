<?php

declare(strict_types=1);

/*
 * Amorçage commun (contrôleur frontal, scripts bin/ et tests).
 *
 * Aucune dépendance d'exécution : l'hébergement OVH ne lance pas composer.
 * Ce chargeur PSR-4 maison résout l'espace de noms VetNutri\ vers src/.
 */

if (PHP_VERSION_ID < 80200) {
    http_response_code(500);
    exit("VetNutri exige PHP 8.2 ou plus récent.\n");
}

spl_autoload_register(static function (string $classe): void {
    $prefixe = 'VetNutri\\';
    if (!str_starts_with($classe, $prefixe)) {
        return;
    }
    $relatif = substr($classe, strlen($prefixe));
    // Les classes de test (VetNutri\Tests\) sont chargées par l'autoload de composer.
    if (str_starts_with($relatif, 'Tests\\')) {
        return;
    }
    $fichier = __DIR__ . '/src/' . str_replace('\\', '/', $relatif) . '.php';
    if (is_file($fichier)) {
        require $fichier;
    }
});

date_default_timezone_set('UTC');
mb_internal_encoding('UTF-8');
