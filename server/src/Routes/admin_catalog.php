<?php

declare(strict_types=1);

/*
 * Administration de la base partagée (rôle admin ET session validée par TOTP :
 * option AUTH_ADMIN, comme Routes/admin.php ; sinon 403 avant le contrôleur).
 *
 *   GET    /admin/catalog/proposals?status=pending&kind=&table=&limit=&offset=
 *                                                     file des propositions (plus anciennes d'abord ; status=all)
 *   GET    /admin/catalog/proposals/{id}/diff         comparaison avec la fiche partagée actuelle
 *   POST   /admin/catalog/proposals/{id}/accept       {rowVersion, content?, response?} → changement en attente
 *   POST   /admin/catalog/proposals/{id}/refuse       {rowVersion, response}
 *   POST   /admin/catalog/proposals/{id}/request-info {rowVersion, response}
 *
 * rowVersion : version de la proposition relue par l'administrateur (diff) ;
 * si l'auteur l'a modifiée depuis, 409 row_version_mismatch (avec la version
 * actuelle) et rien n'est décidé.
 *   GET    /admin/catalog/fiches?table=&q=&limit=    recherche dans la base partagée → {fiches, more}
 *   GET    /admin/catalog/fiches/{table}/{rowId}     fiche entière → {content, version, pending}
 *   POST   /admin/catalog/fiches                      {table, content} nouvelle fiche partagée → 201
 *   POST   /admin/catalog/fiches/{table}/{rowId}/new-version {content}           → 201
 *   POST   /admin/catalog/fiches/{table}/{rowId}/deprecate   {reason?} retrait du marché → 201
 *   GET    /admin/catalog/pending                     changements en attente de publication
 *   DELETE /admin/catalog/pending/{id}                annule un changement non publié → 204
 *   POST   /admin/catalog/publish                     {notes} publie tous les changements en attente → 201
 *
 * Accepter ou modifier ne publie rien : la décision entre dans les changements
 * en attente, publiés ensemble par /admin/catalog/publish (une version, un
 * instantané). Chaque action est inscrite dans admin_log dans sa transaction
 * (identifiants seulement, jamais la réponse ni le motif).
 */

use VetNutri\App;
use VetNutri\Catalog\Proposals;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;

return static function (Router $r): void {
    $admin = ['auth' => Router::AUTH_ADMIN];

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

    /** Paramètre facultatif de la chaîne de requête (vide = absent). */
    $filtre = static function (Request $req, string $nom): ?string {
        $valeur = $req->query($nom);
        return $valeur === null || $valeur === '' ? null : $valeur;
    };

    /** Fiche complète du corps (champ content), obligatoire. */
    $contenu = static function (Request $req): mixed {
        $corps = $req->json();
        if (!array_key_exists('content', $corps) || $corps['content'] === null) {
            throw ApiException::validation('Le champ « content » (fiche complète) est obligatoire.', 'content');
        }
        return $corps['content'];
    };

    $r->get('/admin/catalog/proposals', static function (Request $req, App $app) use ($entier, $filtre): array {
        return $app->proposals()->adminList(
            $filtre($req, 'status') ?? Proposals::STATUS_PENDING,
            $filtre($req, 'kind'),
            $filtre($req, 'table'),
            $entier($req, 'limit', 100, 1, 500),
            $entier($req, 'offset', 0, 0, PHP_INT_MAX),
        );
    }, $admin);

    $r->get('/admin/catalog/proposals/{id}/diff', static function (Request $req, App $app): array {
        return $app->proposals()->diff($req->param('id'));
    }, $admin);

    $r->post('/admin/catalog/proposals/{id}/accept', static function (Request $req, App $app): array {
        $corps = $req->json();
        return $app->proposals()->accept(
            $req->param('id'),
            $req->requireUser()->id,
            Proposals::readVersion($corps),
            $corps['content'] ?? null,
            Proposals::texte($corps, 'response', false, Proposals::RESPONSE_MAX),
        );
    }, $admin);

    foreach (['refuse' => Proposals::STATUS_REFUSED, 'request-info' => Proposals::STATUS_NEEDS_INFO] as $chemin => $statut) {
        $r->post('/admin/catalog/proposals/{id}/' . $chemin, static function (Request $req, App $app) use ($statut): array {
            $corps = $req->json();
            return $app->proposals()->decide(
                $req->param('id'),
                $req->requireUser()->id,
                Proposals::readVersion($corps),
                $statut,
                (string) Proposals::texte($corps, 'response', true, Proposals::RESPONSE_MAX),
            );
        }, $admin);
    }

    $r->get('/admin/catalog/fiches', static function (Request $req, App $app) use ($entier): array {
        $table = Proposals::tableFiche($req->query('table'), 'table');
        return $app->fiches()->searchShared($table, (string) $req->query('q'), $entier($req, 'limit', 50, 1, 200));
    }, $admin);

    $r->get('/admin/catalog/fiches/{table}/{rowId}', static function (Request $req, App $app): array {
        $table = Proposals::tableFiche($req->param('table'), 'table');
        return $app->proposals()->sharedFiche($table, $req->param('rowId'));
    }, $admin);

    $r->post('/admin/catalog/fiches', static function (Request $req, App $app) use ($contenu): Response {
        $table = Proposals::tableFiche($req->json()['table'] ?? null, 'table');
        return Response::json(['pendingChange' => $app->proposals()->adminCreate($req->requireUser()->id, $table, $contenu($req))], 201);
    }, $admin);

    $r->post('/admin/catalog/fiches/{table}/{rowId}/new-version', static function (Request $req, App $app) use ($contenu): Response {
        $table = Proposals::tableFiche($req->param('table'), 'table');
        return Response::json(['pendingChange' => $app->proposals()->adminNewVersion(
            $req->requireUser()->id,
            $table,
            $req->param('rowId'),
            $contenu($req),
        )], 201);
    }, $admin);

    $r->post('/admin/catalog/fiches/{table}/{rowId}/deprecate', static function (Request $req, App $app): Response {
        $table = Proposals::tableFiche($req->param('table'), 'table');
        return Response::json(['pendingChange' => $app->proposals()->adminRetire(
            $req->requireUser()->id,
            $table,
            $req->param('rowId'),
            Proposals::texte($req->json(), 'reason', false, 2000),
        )], 201);
    }, $admin);

    $r->get('/admin/catalog/pending', static function (Request $req, App $app): array {
        return ['changes' => $app->proposals()->pending()];
    }, $admin);

    $r->delete('/admin/catalog/pending/{id}', static function (Request $req, App $app): ?array {
        $app->proposals()->cancelPending($req->requireUser()->id, $req->param('id'));
        return null;
    }, $admin);

    $r->post('/admin/catalog/publish', static function (Request $req, App $app): Response {
        $notes = (string) Proposals::texte($req->json(), 'notes', true, 2000);
        return Response::json($app->catalogPublisher()->publish($req->requireUser()->id, $notes), 201);
    }, $admin);
};
