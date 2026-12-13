<?php

declare(strict_types=1);

/*
 * GET /api/v1/health : état du service (supervision, test de la chaîne).
 * Public ; ne révèle ni version ni configuration.
 */

use VetNutri\App;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;

return static function (Router $r): void {
    $r->get('/health', static function (Request $req, App $app): Response {
        try {
            $app->db()->fetchValue('SELECT 1');
        } catch (\PDOException $e) {
            Log::error('health : base inaccessible, SQLSTATE ' . (string) $e->getCode());
            return Response::error(503, 'database_unavailable', 'Base de données indisponible.');
        }
        return Response::json([
            'status' => 'ok',
            'time' => Dates::toIso($app->clock()->now()),
        ]);
    }, ['auth' => Router::AUTH_NONE]);
};
