<?php

declare(strict_types=1);

/*
 * Contrôleur frontal de l'API (/api/v1/*). Le .htaccess y redirige toutes
 * les requêtes /api/ ; le reste du dossier public/ sert l'application web.
 */

// Jamais d'erreur PHP dans une réponse, quel que soit l'environnement de l'hébergement.
ini_set('display_errors', '0');

require dirname(__DIR__) . '/bootstrap.php';

use VetNutri\App;
use VetNutri\Http\Kernel;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Support\Log;

try {
    $app = App::fromConfigFile();
    $enTeteProxy = $app->config()->get('security.trusted_proxy_header');
    $mandataires = array_values(array_filter((array) $app->config()->get('security.trusted_proxies', []), 'is_string'));
    $response = $app->kernel()->handle(Request::fromGlobals(
        is_string($enTeteProxy) ? $enTeteProxy : null,
        $mandataires,
        $app->config()->int('http.max_body_bytes', Kernel::DEFAULT_MAX_BODY_BYTES),
    ));
} catch (Throwable $e) {
    // Configuration absente ou illisible : rien de plus n'est dit au client.
    Log::error('démarrage impossible : ' . $e::class . ' : ' . $e->getMessage());
    $response = Response::error(500, 'internal_error', 'Erreur interne du serveur.')
        ->withHeader('Cache-Control', 'no-store');
}
$response->send();
