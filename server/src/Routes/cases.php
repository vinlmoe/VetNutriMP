<?php

declare(strict_types=1);

/**
 * Cas envoyés pour avis ou correction (VetNutri\Cases\SharedCases). Session d'un compte actif.
 *
 *   GET    /cases                         {sent, received}
 *   POST   /cases {title, content, message?, anonymized?, expiresInDays?}  → 201 {case, token}
 *   POST   /cases/open {token}            ouvre un cas par son lien (ou son jeton) → {case}
 *   GET    /cases/{id}                    cas et contenu figé
 *   POST   /cases/{id}/revoke             l'auteur retire le lien → 204
 *   DELETE /cases/{id}                    l'auteur supprime ; un destinataire le retire de sa liste → 204
 *   GET    /cases/{id}/comments           {comments}
 *   POST   /cases/{id}/comments {anchorType, anchorId?, kind, body, parentId?}  → 201
 *   POST   /cases/{id}/comments/{commentId}/resolve {resolved}
 *   DELETE /cases/{id}/comments/{commentId}  → 204 (son propre commentaire)
 */

use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;

return static function (Router $r): void {
    $texte = static function (Request $req, string $champ): ?string {
        $valeur = $req->json()[$champ] ?? null;
        if ($valeur !== null && !is_string($valeur)) {
            throw ApiException::validation('Champ « ' . $champ . ' » invalide.', $champ);
        }
        return $valeur;
    };

    $r->get('/cases', static fn (Request $req, App $app): array => $app->sharedCases()->listForUser($req->requireUser()->id));

    $r->post('/cases', static function (Request $req, App $app) use ($texte): Response {
        $corps = $req->json();
        $jours = $corps['expiresInDays'] ?? null;
        if ($jours !== null && !is_int($jours)) {
            throw ApiException::validation('Durée de validité invalide.', 'expiresInDays');
        }
        // Tentatives d'envoi limitées par compte (contenu volumineux).
        $limiteur = $app->rateLimiter();
        $user = $req->requireUser();
        if ($limiteur->isLimited('shared_case_create', $user->id, 30, 3600)) {
            throw ApiException::tooManyRequests(3600, 'Trop d\'envois de cas. Réessayez plus tard.');
        }
        $limiteur->hit('shared_case_create', $user->id);
        $resultat = $app->sharedCases()->create(
            $user->id,
            (string) $texte($req, 'title'),
            $texte($req, 'message'),
            (string) $texte($req, 'content'),
            ($corps['anonymized'] ?? true) !== false,
            $jours,
        );
        return Response::json($resultat, 201);
    });

    $r->post('/cases/open', static function (Request $req, App $app) use ($texte): array {
        $user = $req->requireUser();
        // Les jetons ne se devinent pas ; les essais restent comptés par compte.
        $limiteur = $app->rateLimiter();
        if ($limiteur->isLimited('shared_case_open', $user->id, 60, 3600)) {
            throw ApiException::tooManyRequests(3600, 'Trop d\'essais. Réessayez plus tard.');
        }
        $limiteur->hit('shared_case_open', $user->id);
        return ['case' => $app->sharedCases()->open($user->id, (string) $texte($req, 'token'))];
    });

    $r->get('/cases/{id}', static fn (Request $req, App $app): array => ['case' => $app->sharedCases()->get($req->requireUser()->id, $req->param('id'))]);

    $r->post('/cases/{id}/revoke', static function (Request $req, App $app): Response {
        $app->sharedCases()->revoke($req->requireUser()->id, $req->param('id'));
        return Response::noContent();
    });

    $r->delete('/cases/{id}', static function (Request $req, App $app): Response {
        $app->sharedCases()->delete($req->requireUser()->id, $req->param('id'));
        return Response::noContent();
    });

    $r->get('/cases/{id}/comments', static fn (Request $req, App $app): array => [
        'comments' => $app->sharedCases()->comments($req->requireUser()->id, $req->param('id')),
    ]);

    $r->post('/cases/{id}/comments', static function (Request $req, App $app) use ($texte): Response {
        $commentaire = $app->sharedCases()->addComment(
            $req->requireUser()->id,
            $req->param('id'),
            $texte($req, 'anchorType') ?? 'case',
            $texte($req, 'anchorId'),
            $texte($req, 'kind') ?? 'remark',
            (string) $texte($req, 'body'),
            $texte($req, 'parentId'),
        );
        return Response::json($commentaire, 201);
    });

    $r->post('/cases/{id}/comments/{commentId}/resolve', static function (Request $req, App $app): array {
        $traite = $req->json()['resolved'] ?? true;
        if (!is_bool($traite)) {
            throw ApiException::validation('Le champ « resolved » doit être vrai ou faux.', 'resolved');
        }
        return $app->sharedCases()->resolveComment($req->requireUser()->id, $req->param('id'), $req->param('commentId'), $traite);
    });

    $r->delete('/cases/{id}/comments/{commentId}', static function (Request $req, App $app): Response {
        $app->sharedCases()->deleteComment($req->requireUser()->id, $req->param('id'), $req->param('commentId'));
        return Response::noContent();
    });
};
