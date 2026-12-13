<?php

declare(strict_types=1);

/*
 * POST /api/v1/maintenance/migrate : applique les migrations SQL en attente,
 * pour un hébergement sans accès SSH.
 *
 * DÉSACTIVÉ par défaut : la route répond 404 tant que
 * maintenance.migrate_token_sha256 est vide dans la configuration. Pour s'en
 * servir : y mettre l'empreinte SHA-256 d'un jeton long et aléatoire, appeler
 *     curl -X POST -H "X-Maintenance-Token: <jeton>" https://…/api/v1/maintenance/migrate
 * puis remettre la valeur à null. Voir README.md.
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Router;
use VetNutri\Support\Log;

return static function (Router $r): void {
    $r->post('/maintenance/migrate', static function (Request $req, App $app): array {
        $empreinte = $app->config()->get('maintenance.migrate_token_sha256');
        if (!is_string($empreinte) || !preg_match('/^[0-9a-f]{64}$/', $empreinte)) {
            throw ApiException::notFound();
        }
        // Jeton vérifié AVANT tout accès à la base : sur une installation
        // neuve, aucune table n'existe encore (pas même login_attempts).
        $jeton = (string) $req->header('X-Maintenance-Token');
        $jetonValide = $jeton !== '' && hash_equals($empreinte, hash('sha256', $jeton));
        // Limitation des essais seulement si sa table existe (base déjà migrée).
        $limiteur = $app->db()->tableExists('login_attempts') ? $app->rateLimiter() : null;
        if ($limiteur?->isLimited('maintenance', $req->ip())) {
            throw ApiException::tooManyRequests(900);
        }
        if (!$jetonValide) {
            $limiteur?->hit('maintenance', $req->ip());
            throw ApiException::forbidden('invalid_maintenance_token', 'Jeton de maintenance invalide.');
        }
        $appliquees = $app->migrator()->migrate();
        Log::info('migrations appliquées par HTTP : ' . ($appliquees === [] ? 'aucune' : implode(', ', $appliquees)));
        return ['applied' => $appliquees, 'pending' => array_keys($app->migrator()->pending())];
    }, ['auth' => Router::AUTH_NONE, 'csrf' => false]);
};
