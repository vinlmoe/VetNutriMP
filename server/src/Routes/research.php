<?php

declare(strict_types=1);

/*
 * Recherche sur données anonymisées (compte actif exigé ; membre de l'espace,
 * sinon 404). Conception : docs/RECHERCHE_DONNEES_ANONYMISEES.tex.
 *
 *   GET    /workspaces/{id}/research/consent               accord de l'espace et historique (tout membre)
 *   PUT    /workspaces/{id}/research/consent {granted, policyVersion}
 *                                                          donne ou retire l'accord (responsable ; jamais une école)
 *   GET    /workspaces/{id}/research/opt-outs              animaux exclus de la recherche (tout membre)
 *   GET    /workspaces/{id}/research/opt-outs/{animalId}   opposition d'un animal (tout membre ; canChange :
 *                                                          faux pour le rôle lecture, qui ne peut pas la modifier)
 *   PUT    /workspaces/{id}/research/opt-outs/{animalId}   « Exclure de la recherche » (responsable, vétérinaire, assistant)
 *   DELETE /workspaces/{id}/research/opt-outs/{animalId}   lève l'opposition (mêmes rôles)
 *
 * Administration (rôle admin ET session validée par TOTP) :
 *   GET    /admin/research/exports                         journal des extractions et transmissions
 *                                                          (sans les destinataires ni les fichiers)
 *
 * Aucune route ne lance une extraction ni ne sert un jeu de données : seule la
 * commande php bin/research-export.php le fait, pour un administrateur.
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Router;
use VetNutri\Workspace\Role;

return static function (Router $r): void {
    $r->get('/workspaces/{id}/research/consent', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return $app->researchConsents()->status($membre);
    });

    $r->put('/workspaces/{id}/research/consent', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        $accord = $req->json()['granted'] ?? null;
        if (!is_bool($accord)) {
            throw ApiException::validation('Le champ « granted » doit être un booléen.', 'granted');
        }
        $version = $req->json()['policyVersion'] ?? null;
        if ($version !== null && !is_string($version)) {
            throw ApiException::validation('Le champ « policyVersion » doit être un texte.', 'policyVersion');
        }
        return $app->researchConsents()->decide($membre, $accord, $version);
    });

    $r->get('/workspaces/{id}/research/opt-outs', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        return ['animals' => $app->researchOptOuts()->listFor($membre->workspaceId)];
    });

    $r->get('/workspaces/{id}/research/opt-outs/{animalId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'));
        // canChange : le rôle permet-il de modifier l'opposition (pas le rôle lecture).
        return $app->researchOptOuts()->get($membre->workspaceId, $req->param('animalId'))
            + ['canChange' => $membre->hasRole(Role::EDITORS)];
    });

    $r->put('/workspaces/{id}/research/opt-outs/{animalId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::EDITORS);
        return $app->researchOptOuts()->set($membre->workspaceId, $req->param('animalId'), $membre->userId, true) + ['canChange' => true];
    });

    $r->delete('/workspaces/{id}/research/opt-outs/{animalId}', static function (Request $req, App $app): array {
        $membre = $app->access()->requireForRequest($req, $req->param('id'), Role::EDITORS);
        return $app->researchOptOuts()->set($membre->workspaceId, $req->param('animalId'), $membre->userId, false) + ['canChange' => true];
    });

    $r->get('/admin/research/exports', static function (Request $req, App $app): array {
        return ['exports' => $app->researchExporter()->journal(false)];
    }, ['auth' => Router::AUTH_ADMIN]);
};
