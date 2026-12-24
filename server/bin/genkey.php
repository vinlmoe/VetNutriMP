<?php

declare(strict_types=1);

/*
 * Crée un fichier de clé maîtresse (32 octets aléatoires, base64, droits 0600).
 *
 *   php bin/genkey.php /chemin/hors/www/master-1.key
 *
 * Refuse d'écraser un fichier existant. La clé n'est jamais affichée.
 * Faire immédiatement une copie hors ligne du fichier (coffre, support
 * chiffré) : sans elle, une perte du serveur rend les données illisibles.
 */

if (PHP_SAPI !== 'cli') {
    http_response_code(404);
    exit;
}

require dirname(__DIR__) . '/bootstrap.php';

use VetNutri\Crypto\MasterKey;

$chemin = $argv[1] ?? null;
if ($chemin === null || $chemin === '' || str_starts_with($chemin, '-')) {
    fwrite(STDERR, "Usage : php bin/genkey.php /chemin/hors/www/master-1.key\n");
    exit(2);
}
$racineWeb = realpath(dirname(__DIR__) . '/public');
$dossier = realpath(dirname($chemin));
if ($racineWeb !== false && $dossier !== false && str_starts_with($dossier . '/', $racineWeb . '/')) {
    fwrite(STDERR, "Refusé : la clé ne doit pas être dans la racine web (public/).\n");
    exit(2);
}
try {
    MasterKey::generate($chemin);
} catch (Throwable $e) {
    fwrite(STDERR, $e->getMessage() . "\n");
    exit(1);
}
echo "Clé maîtresse créée : $chemin (droits 0600).\n";
echo "Faites-en maintenant une copie hors ligne en lieu sûr ; ne la mettez jamais dans Git.\n";
