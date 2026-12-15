<?php

declare(strict_types=1);

/**
 * Annuaire des référents et des enseignants (VetNutri\Cases\Directory), inscription volontaire,
 * et courriels de suivi des cas (VetNutri\Cases\CaseNotifications). Session d'un compte actif.
 *
 *   GET    /directory?q=&kind=&specialty=   {entries} (100 au plus, par nom)
 *   GET    /directory/me                    {entry|null, allowed, kind, school}
 *   PUT    /directory/me {specialties[], structure?, city?, presentation?, acceptsCases}  → {entry}
 *   DELETE /directory/me                    → 204 (retrait de l'annuaire)
 *   GET    /case-notifications              {mail: each|none}
 *   PUT    /case-notifications {mail}       {mail}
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

    $r->get('/directory', static function (Request $req, App $app): array {
        $user = $req->requireUser();
        $limiteur = $app->rateLimiter();
        if ($limiteur->isLimited('directory_search', $user->id, 300, 3600)) {
            throw ApiException::tooManyRequests(3600, 'Trop de recherches dans l\'annuaire. Réessayez plus tard.');
        }
        $limiteur->hit('directory_search', $user->id);
        $vide = static fn (?string $v): ?string => $v === null || trim($v) === '' ? null : trim($v);
        return ['entries' => $app->directory()->search($user->id, $req->query('q'), $vide($req->query('kind')), $vide($req->query('specialty')))];
    });

    $r->get('/directory/me', static fn (Request $req, App $app): array => $app->directory()->mine($req->requireUser()->id));

    $r->put('/directory/me', static function (Request $req, App $app) use ($texte): array {
        $corps = $req->json();
        $domaines = $corps['specialties'] ?? [];
        if (!is_array($domaines)) {
            throw ApiException::validation('Domaines invalides.', 'specialties');
        }
        return ['entry' => $app->directory()->save(
            $req->requireUser()->id,
            array_values($domaines),
            $texte($req, 'structure'),
            $texte($req, 'city'),
            $texte($req, 'presentation'),
            ($corps['acceptsCases'] ?? true) !== false,
        )];
    });

    $r->delete('/directory/me', static function (Request $req, App $app): Response {
        $app->directory()->remove($req->requireUser()->id);
        return Response::noContent();
    });

    $r->get('/case-notifications', static fn (Request $req, App $app): array => [
        'mail' => $app->caseNotifications()->preference($req->requireUser()->id),
    ]);

    $r->put('/case-notifications', static function (Request $req, App $app) use ($texte): array {
        return ['mail' => $app->caseNotifications()->setPreference($req->requireUser()->id, (string) $texte($req, 'mail'))];
    });
};
