<?php

declare(strict_types=1);

/*
 * Annonces du site, montrées en bandeau.
 *
 *   GET    /notices                (public) annonces en cours {notices}
 *   GET    /admin/notices          toutes les annonces (administrateur)
 *   POST   /admin/notices {kind, fr, en?, zh?, startsAt?, endsAt}  publie → 201 (startsAt absent : maintenant)
 *   DELETE /admin/notices/{id}     retire
 *
 * Logique : VetNutri\Admin\SiteNotices.
 */

use VetNutri\Admin\SiteNotices;
use VetNutri\App;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Support\Dates;

return static function (Router $r): void {
    $admin = ['auth' => Router::AUTH_ADMIN];

    $r->get('/notices', static fn (Request $req, App $app): array => ['notices' => $app->siteNotices()->current()], ['auth' => Router::AUTH_NONE]);

    $r->get('/admin/notices', static fn (Request $req, App $app): array => ['notices' => $app->siteNotices()->list()], $admin);

    $r->post('/admin/notices', static function (Request $req, App $app): Response {
        $date = static function (string $champ, bool $obligatoire) use ($req, $app): DateTimeImmutable {
            $valeur = $req->string($champ, $obligatoire, 64);
            return $valeur === null ? $app->clock()->now()
                : Dates::parseIso($valeur) ?? throw ApiException::validation('Date invalide (ISO 8601 attendu).', $champ);
        };
        return Response::json($app->siteNotices()->create(
            $req->requireUser()->id,
            (string) $req->enum('kind', SiteNotices::KINDS),
            (string) $req->string('fr', true, 2000),
            $req->string('en', false, 2000),
            $req->string('zh', false, 2000),
            $date('startsAt', false),
            $date('endsAt', true),
        ), 201);
    }, $admin);

    $r->delete('/admin/notices/{id}', static function (Request $req, App $app): null {
        $app->siteNotices()->delete($req->requireUser()->id, $req->param('id'));
        return null;
    }, $admin);
};
