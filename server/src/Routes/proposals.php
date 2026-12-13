<?php

declare(strict_types=1);

/*
 * Propositions pour la base partagée (compte actif exigé) et nouvelles
 * versions des fiches personnelles.
 *
 *   POST  /catalog/proposals                     nouvelle proposition (révision ou création) → 201
 *   GET   /catalog/proposals?mine=1              mes propositions (état, réponse), les plus récentes d'abord
 *   GET   /catalog/proposals/{id}                détail (auteur, ou administrateur validé par TOTP ; 404 sinon)
 *   PATCH /catalog/proposals/{id}                modification par l'auteur (pending, needs_info ; rowVersion)
 *   POST  /catalog/proposals/{id}/withdraw       retrait par l'auteur (pending, needs_info)
 *   POST  /workspaces/{id}/catalog/{table}/{rowId}/new-version {content}
 *                                                nouvelle version d'une fiche personnelle (vétérinaire,
 *                                                responsable) → 201 {id, replaces, version, revision}
 *
 * Création depuis une fiche personnelle : Access::require(espace, vétérinaire
 * ou responsable) ; le contenu est lu sur le serveur. Règles et format :
 * Catalog\Proposals, Catalog\Fiches ; README (« Base partagée : propositions
 * et publication »).
 */

use VetNutri\App;
use VetNutri\Catalog\Proposals;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Workspace\Role;

return static function (Router $r): void {
    /** Entier de la chaîne de requête, borné ; défaut si absent. */
    $entier = static function (Request $req, string $nom, int $defaut, int $min, int $max): int {
        $valeur = $req->query($nom);
        if ($valeur === null || $valeur === '') {
            return $defaut;
        }
        if (!preg_match('/^\d{1,9}$/', $valeur)) {
            throw ApiException::validation(sprintf('Le paramètre « %s » doit être un entier.', $nom), $nom);
        }
        return max($min, min((int) $valeur, $max));
    };

    $r->post('/catalog/proposals', static function (Request $req, App $app): Response {
        $proposition = $app->proposals()->create($req->requireUser(), $req->json());
        return Response::json(['proposal' => $proposition], 201);
    });

    $r->get('/catalog/proposals', static function (Request $req, App $app) use ($entier): array {
        $mine = $req->query('mine');
        if ($mine !== null && $mine !== '' && $mine !== '1') {
            throw ApiException::validation('Seul « mine=1 » est permis ici (file des administrateurs : /admin/catalog/proposals).', 'mine');
        }
        return ['proposals' => $app->proposals()->listMine(
            $req->requireUser()->id,
            $entier($req, 'limit', 100, 1, 500),
            $entier($req, 'offset', 0, 0, PHP_INT_MAX),
        )];
    });

    $r->get('/catalog/proposals/{id}', static function (Request $req, App $app): array {
        return ['proposal' => $app->proposals()->get(
            $req->param('id'),
            $req->requireUser(),
            $req->requireSession()->totpVerified,
        )];
    });

    $r->patch('/catalog/proposals/{id}', static function (Request $req, App $app): array {
        return ['proposal' => $app->proposals()->update($req->param('id'), $req->requireUser(), $req->json())];
    });

    $r->post('/catalog/proposals/{id}/withdraw', static function (Request $req, App $app): array {
        return ['proposal' => $app->proposals()->withdraw($req->param('id'), $req->requireUser())];
    });

    $r->post('/workspaces/{id}/catalog/{table}/{rowId}/new-version', static function (Request $req, App $app): Response {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::VETERINARIANS);
        $table = Proposals::tableFiche($req->param('table'), 'table');
        $corps = $req->json();
        if (!array_key_exists('content', $corps)) {
            throw ApiException::validation('Le champ « content » (fiche complète) est obligatoire.', 'content');
        }
        return Response::json($app->proposals()->newPersonalVersion($membre, $table, $req->param('rowId'), $corps['content']), 201);
    });
};
