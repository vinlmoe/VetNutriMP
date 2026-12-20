<?php

declare(strict_types=1);

/**
 * Cas envoyés pour avis ou correction (VetNutri\Cases\SharedCases). Session d'un compte actif.
 *
 *   GET    /cases                         {sent, received}, dernière activité d'abord ; chaque cas porte son suivi :
 *          unread, newComments, contentChanged, lastActivityAt, status (destinataire), recipients (auteur)
 *   POST   /cases {title, content, message?, anonymized?, expiresInDays?, live?, animalId?, dropbox?}  → 201 {case, token}
 *          live : cas vivant (l'auteur renvoie le contenu) ; dropbox : lien d'une boîte de dépôt ;
 *          recipients : comptes de l'annuaire (5 au plus), qui reçoivent le cas aussitôt ; urgency : routine, soon, urgent ;
 *          emails : adresses (compte actif : reçu aussitôt ; sinon invitation à s'inscrire, 30 jours ; 30 adresses par jour) ;
 *          replyTo : retour de référé à l'auteur d'un cas reçu ; readOnly : le destinataire ne le duplique pas
 *   POST   /cases/{id}/content {content}  l'auteur d'un cas vivant renvoie sa fiche → {case}
 *   GET    /case-dropboxes                boîtes de dépôt du compte, avec leur lien → {dropboxes}
 *   POST   /case-dropboxes {title}        → 201 {dropbox}
 *   POST   /case-dropboxes/check {token}  nom et propriétaire d'une boîte, avant d'y déposer
 *   DELETE /case-dropboxes/{id}           → 204 (les cas déposés restent)
 *   POST   /cases/open {token}            ouvre un cas par son lien (ou son jeton) → {case}
 *   GET    /cases/{id}                    cas et contenu
 *   POST   /cases/{id}/status {status}    le destinataire dit où il en est : new, in_progress, done → {case}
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

    // Contacts à qui adresser un cas sans passer par l'annuaire (avant /cases/{id} : premier motif reconnu)
    // Espace où s'ouvrent et se dupliquent les cas reçus (null : l'espace ouvert), choisi par le destinataire
    $r->get('/cases/settings', static fn (Request $req, App $app): array => [
        'importWorkspaceId' => $app->sharedCases()->importWorkspace($req->requireUser()->id),
    ]);
    $r->put('/cases/settings', static function (Request $req, App $app) use ($texte): array {
        $espace = $texte($req, 'importWorkspaceId');
        return ['importWorkspaceId' => $app->sharedCases()->setImportWorkspace($req->requireUser()->id, $espace === '' ? null : $espace)];
    });
    $r->get('/cases/contacts', static fn (Request $req, App $app): array => $app->caseContacts()->forUser($req->requireUser()->id));

    $r->post('/cases', static function (Request $req, App $app) use ($texte): Response {
        $corps = $req->json();
        $jours = $corps['expiresInDays'] ?? null;
        if ($jours !== null && !is_int($jours)) {
            throw ApiException::validation('Durée de validité invalide.', 'expiresInDays');
        }
        // Tentatives d'envoi limitées par compte (contenu volumineux).
        $limiteur = $app->rateLimiter();
        $user = $req->requireUser();
        if (!$limiteur->reserve('shared_case_create', $user->id, 30, 3600)) {
            throw ApiException::tooManyRequests(3600, 'Trop d\'envois de cas. Réessayez plus tard.');
        }
        // Adresses électroniques : courriels vers des tiers, comptés un par un (30 par jour)
        $courriels = is_array($corps['emails'] ?? null) ? array_values($corps['emails']) : [];
        foreach ($courriels as $_) {
            if (!$limiteur->reserve('shared_case_email', $user->id, 30, 86400)) {
                throw ApiException::tooManyRequests(86400, 'Trop de cas adressés par courriel aujourd\'hui. Réessayez demain.');
            }
        }
        // Cas adressés à un compte : plafonds par jour, au total et par destinataire. Ils ne
        // redescendent pas quand le cas est supprimé : une boîte de réception ne se remplit
        // pas en boucle, ni les courriels « cas adressé » d'un même référent.
        $destinataires = is_array($corps['recipients'] ?? null) ? array_values(array_unique(array_filter($corps['recipients'], 'is_string'))) : [];
        foreach (array_slice($destinataires, 0, 10) as $destinataire) {
            if (!$limiteur->reserve('shared_case_addressed', $user->id, 40, 86400)
                || !$limiteur->reserve('shared_case_pair', $user->id . '>' . $destinataire, 5, 86400)) {
                throw ApiException::tooManyRequests(86400, 'Trop de cas adressés à ce destinataire aujourd\'hui. Réessayez demain.');
            }
        }
        $resultat = $app->sharedCases()->create(
            $user->id,
            (string) $texte($req, 'title'),
            $texte($req, 'message'),
            (string) $texte($req, 'content'),
            ($corps['anonymized'] ?? true) !== false,
            $jours,
            ($corps['live'] ?? false) === true,
            $texte($req, 'animalId'),
            $texte($req, 'dropbox'),
            is_array($corps['recipients'] ?? null) ? array_values($corps['recipients']) : [],
            $texte($req, 'urgency'),
            $courriels,
            $texte($req, 'replyTo'),
            ($corps['readOnly'] ?? false) === true,
            is_array($corps['coAuthors'] ?? null) ? array_values($corps['coAuthors']) : [],
        );
        return Response::json($resultat, 201);
    });

    $r->post('/cases/{id}/content', static function (Request $req, App $app) use ($texte): array {
        $user = $req->requireUser();
        $limiteur = $app->rateLimiter();
        if ($limiteur->isLimited('shared_case_update', $user->id, 240, 3600)) {
            throw ApiException::tooManyRequests(3600, 'Trop de mises à jour de cas. Réessayez plus tard.');
        }
        $limiteur->hit('shared_case_update', $user->id);
        $corps = $req->json();
        return ['case' => $app->sharedCases()->updateContent(
            $user->id, $req->param('id'), (string) $texte($req, 'content'),
            is_array($corps['coAuthors'] ?? null) ? array_values($corps['coAuthors']) : [],
        )];
    });

    $r->get('/case-dropboxes', static fn (Request $req, App $app): array => [
        'dropboxes' => $app->sharedCases()->dropboxes($req->requireUser()->id),
    ]);

    $r->post('/case-dropboxes', static function (Request $req, App $app) use ($texte): Response {
        $boite = $app->sharedCases()->createDropbox($req->requireUser()->id, (string) $texte($req, 'title'));
        return Response::json(['dropbox' => $boite], 201);
    });

    $r->post('/case-dropboxes/check', static function (Request $req, App $app) use ($texte): array {
        $user = $req->requireUser();
        // Même compteur que l'ouverture d'un cas : les jetons ne se devinent pas.
        $limiteur = $app->rateLimiter();
        if ($limiteur->isLimited('shared_case_open', $user->id, 60, 3600)) {
            throw ApiException::tooManyRequests(3600, 'Trop d\'essais. Réessayez plus tard.');
        }
        $limiteur->hit('shared_case_open', $user->id);
        return $app->sharedCases()->checkDropbox((string) $texte($req, 'token'));
    });

    $r->delete('/case-dropboxes/{id}', static function (Request $req, App $app): Response {
        $app->sharedCases()->deleteDropbox($req->requireUser()->id, $req->param('id'));
        return Response::noContent();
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

    $r->post('/cases/{id}/status', static function (Request $req, App $app) use ($texte): array {
        return ['case' => $app->sharedCases()->setStatus($req->requireUser()->id, $req->param('id'), (string) $texte($req, 'status'))];
    });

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
