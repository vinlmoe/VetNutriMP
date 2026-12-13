<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\TestCase;
use VetNutri\Http\ApiException;
use VetNutri\Http\Router;

final class RouterTest extends TestCase
{
    public function testCorrespondanceEtParametres(): void
    {
        $r = new Router();
        $r->get('/workspaces/{id}/members/{userId}', static fn (): array => []);
        [$route, $params] = $r->match('GET', '/workspaces/abc/members/x%20y');
        self::assertSame('/workspaces/{id}/members/{userId}', $route->pattern);
        self::assertSame(['id' => 'abc', 'userId' => 'x y'], $params);
        self::assertSame(Router::AUTH_ACTIVE, $route->auth, 'compte actif exigé par défaut');
        self::assertTrue($route->csrf, 'CSRF exigé par défaut');
    }

    public function testMethodeNonPermiseEtCheminInconnu(): void
    {
        $r = new Router();
        $r->get('/a', static fn (): array => []);
        $r->delete('/a', static fn (): array => []);
        try {
            $r->match('POST', '/a');
            self::fail('405 attendu');
        } catch (ApiException $e) {
            self::assertSame(405, $e->status());
            self::assertSame('GET, DELETE', $e->headers()['Allow']);
        }
        try {
            $r->match('GET', '/b');
            self::fail('404 attendu');
        } catch (ApiException $e) {
            self::assertSame(404, $e->status());
        }
        // Un paramètre ne traverse pas les « / ».
        $r->get('/x/{id}', static fn (): array => []);
        $this->expectException(ApiException::class);
        $r->match('GET', '/x/1/2');
    }

    public function testDoublonEtOptionInvalideRefuses(): void
    {
        $r = new Router();
        $r->post('/a', static fn (): array => []);
        try {
            $r->post('/a', static fn (): array => []);
            self::fail('doublon accepté');
        } catch (\InvalidArgumentException) {
            $this->addToAssertionCount(1);
        }
        $this->expectException(\InvalidArgumentException::class);
        $r->get('/b', static fn (): array => [], ['auth' => 'personne']);
    }

    public function testChargementDesFichiersDeRoutesDuProjet(): void
    {
        $r = new Router();
        $r->loadDirectory(dirname(__DIR__, 2) . '/src/Routes');
        $motifs = array_map(static fn ($route): string => $route->method . ' ' . $route->pattern, $r->routes());
        self::assertContains('GET /health', $motifs);
        self::assertContains('POST /maintenance/migrate', $motifs);
    }
}
