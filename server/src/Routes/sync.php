<?php

declare(strict_types=1);

/*
 * Synchronisation des données d'un espace (compte actif exigé).
 *
 *   GET  /workspaces/{id}/sync?since=N&limit=L   lignes modifiées depuis la révision N (tout membre)
 *   POST /workspaces/{id}/sync {changes: [...]}  envoi d'un lot de modifications (pas le rôle lecture)
 *
 * Access::require d'abord : un non-membre reçoit 404, un lecteur 403 pour
 * tout envoi. Les règles par table, le verrou optimiste et la cascade sont
 * dans SyncService ; format et choix : README (« API : synchronisation »).
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Router;
use VetNutri\Sync\SyncService;
use VetNutri\Workspace\Role;

return static function (Router $r): void {
    /** Entier positif de la chaîne de requête, ou la valeur par défaut. */
    $entier = static function (Request $req, string $nom, int $defaut, int $min, int $max): int {
        $valeur = $req->query($nom);
        if ($valeur === null || $valeur === '') {
            return $defaut;
        }
        if (!ctype_digit($valeur) || strlen($valeur) > 18 || (int) $valeur < $min || (int) $valeur > $max) {
            throw ApiException::validation(sprintf('Paramètre « %s » invalide (entier de %d à %d).', $nom, $min, $max), $nom);
        }
        return (int) $valeur;
    };

    $r->get('/workspaces/{id}/sync', static function (Request $req, App $app) use ($entier): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::ALL);
        $since = $entier($req, 'since', 0, 0, PHP_INT_MAX);
        $limite = $entier($req, 'limit', SyncService::DEFAULT_LIMIT, 1, SyncService::MAX_LIMIT);
        return $app->sync()->pull($membre->workspaceId, $since, $limite);
    });

    $r->post('/workspaces/{id}/sync', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::EDITORS);
        $corps = $req->json();
        if (!array_key_exists('changes', $corps)) {
            throw ApiException::validation('Le champ « changes » est obligatoire.', 'changes');
        }
        $atomique = $corps['atomic'] ?? false;
        if (!is_bool($atomique)) {
            throw ApiException::validation('« atomic » doit être un booléen.', 'atomic');
        }
        return $app->sync()->push($membre, $corps['changes'], $atomique);
    });
};
