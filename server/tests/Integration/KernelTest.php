<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\App;
use VetNutri\Auth\SessionManager;
use VetNutri\Config;
use VetNutri\Http\ApiException;
use VetNutri\Http\Request;
use VetNutri\Http\Response;
use VetNutri\Http\Router;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * Chaîne HTTP complète : routage, session, accès, CSRF, erreurs JSON.
 */
final class KernelTest extends IntegrationTestCase
{
    protected function setUp(): void
    {
        parent::setUp();
        $r = $this->app->router();
        $r->get('/test/actif', static fn (Request $req): array => ['userId' => $req->requireUser()->id]);
        $r->get('/test/session', static fn (Request $req): array => ['status' => $req->requireUser()->status], ['auth' => Router::AUTH_SESSION]);
        $r->post('/test/ecriture', static fn (Request $req): array => ['recu' => $req->string('valeur')]);
        $r->post('/test/public', static fn (Request $req): Response => Response::json(['ok' => true], 201), ['auth' => Router::AUTH_NONE, 'csrf' => false]);
        $r->post('/test/public-csrf', static fn (): array => [], ['auth' => Router::AUTH_NONE]);
        $r->get('/test/admin', static fn (): array => ['admin' => true], ['auth' => Router::AUTH_ADMIN]);
        $r->delete('/test/vide', static fn (): ?array => null);
        $r->get('/test/panne', static function (): never {
            throw new \RuntimeException('détail interne : /chemin/secret');
        }, ['auth' => Router::AUTH_NONE]);
        $r->get('/test/limite', static function (): never {
            throw ApiException::tooManyRequests(60);
        }, ['auth' => Router::AUTH_NONE]);
    }

    public function testSante(): void
    {
        $r = $this->client()->get('/health');
        self::assertSame(200, $r->status());
        self::assertSame(['status' => 'ok', 'time' => '2026-12-13T12:00:00Z'], $r->json());
        self::assertSame('application/json; charset=utf-8', $r->header('Content-Type'));
        self::assertSame('no-store', $r->header('Cache-Control'));
        self::assertSame('nosniff', $r->header('X-Content-Type-Options'));
        self::assertSame("default-src 'none'; frame-ancestors 'none'", $r->header('Content-Security-Policy'));
        self::assertSame(200, $this->client()->get('/api/v1/health/')->status(), 'barre finale tolérée');
    }

    public function testSanteSansBase(): void
    {
        $app = new App(new Config([
            'db' => ['dsn' => 'mysql:host=127.0.0.1;port=1;dbname=absente', 'user' => 'x', 'password' => 'x'],
        ]), ['clock' => $this->clock, 'masterKeys' => [1 => random_bytes(32)]]);
        $r = $this->client($app)->get('/health');
        self::assertSame(503, $r->status());
        self::assertSame('database_unavailable', $r->error());
    }

    public function testRoutageEtErreursJson(): void
    {
        $client = $this->client();
        $r = $client->get('/inconnue');
        self::assertSame(404, $r->status());
        self::assertSame(['error' => 'not_found', 'message' => 'Ressource introuvable.'], $r->json());
        self::assertSame(404, $client->request('GET', '/autre/chose')->status(), 'hors du préfixe /api/v1');

        $r = $client->post('/health');
        self::assertSame(405, $r->status());
        self::assertSame('method_not_allowed', $r->error());
        self::assertSame('GET', $r->header('Allow'));

        $r = $client->get('/test/limite');
        self::assertSame(429, $r->status());
        self::assertSame('60', $r->header('Retry-After'));
    }

    public function testErreurInterneSansTrace(): void
    {
        $r = $this->client()->get('/test/panne');
        self::assertSame(500, $r->status());
        self::assertSame(['error' => 'internal_error', 'message' => 'Erreur interne du serveur.'], $r->json());
        self::assertStringNotContainsString('secret', $r->body());

        $debug = $this->createApp(['debug' => true]);
        $debug->router()->get('/test/panne', static function (): never {
            throw new \RuntimeException('détail');
        }, ['auth' => Router::AUTH_NONE]);
        self::assertSame('détail', $this->client($debug)->get('/test/panne')->json()['debug']['detail']);
    }

    public function testAuthentificationRequise(): void
    {
        $r = $this->client()->get('/test/actif');
        self::assertSame(401, $r->status());
        self::assertSame('unauthenticated', $r->error());

        $user = $this->createUser();
        $r = $this->client()->actingAs($user)->get('/test/actif');
        self::assertSame(200, $r->status());
        self::assertSame($user->id, $r->json()['userId']);
    }

    public function testCompteEnAttenteLimiteAuxRoutesDeSession(): void
    {
        $user = $this->createUser('p@example.org', User::STATUS_PENDING_ADMIN);
        $client = $this->client()->actingAs($user);
        $r = $client->get('/test/actif');
        self::assertSame(403, $r->status());
        self::assertSame('account_pending', $r->error());
        self::assertSame('pending_admin', $r->json()['status']);
        self::assertSame(200, $client->get('/test/session')->status());
    }

    public function testCompteDesactiveSessionFermeeEtCookieEfface(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);
        $this->db()->execute("UPDATE users SET status = 'disabled' WHERE id = ?", [$user->id]);
        $r = $client->get('/test/session');
        self::assertSame(401, $r->status());
        self::assertNull($client->cookie(SessionManager::COOKIE_NAME), 'cookie effacé');
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions'));
    }

    public function testSessionExpireeCookieEfface(): void
    {
        $client = $this->client()->actingAs($this->createUser());
        $this->clock->advance(1800);
        $r = $client->get('/test/actif');
        self::assertSame(401, $r->status());
        self::assertNull($client->cookie(SessionManager::COOKIE_NAME));
        self::assertNotEmpty(array_filter($r->response->cookies(), static fn (string $c): bool => str_contains($c, 'Max-Age=0')));
    }

    public function testCsrf(): void
    {
        $client = $this->client()->actingAs($this->createUser());
        $jeton = $client->csrfToken();

        $client->setCsrfToken(null);
        $r = $client->post('/test/ecriture', ['valeur' => 'x']);
        self::assertSame(403, $r->status());
        self::assertSame('csrf_invalid', $r->error());

        $client->setCsrfToken('faux');
        self::assertSame(403, $client->post('/test/ecriture', ['valeur' => 'x'])->status());
        self::assertSame(403, $client->delete('/test/vide')->status());

        $client->setCsrfToken($jeton);
        $r = $client->post('/test/ecriture', ['valeur' => ' bonjour ']);
        self::assertSame(200, $r->status());
        self::assertSame(['recu' => 'bonjour'], $r->json());
        $r = $client->delete('/test/vide');
        self::assertSame(204, $r->status());
        self::assertSame('', $r->body());

        // Jeton d'une autre session refusé.
        $autre = $this->client()->actingAs($this->createUser('b@example.org'));
        $client->setCsrfToken($autre->csrfToken());
        self::assertSame(403, $client->post('/test/ecriture', ['valeur' => 'x'])->status());
    }

    public function testRoutesPubliques(): void
    {
        $client = $this->client();
        self::assertSame(201, $client->post('/test/public')->status(), 'csrf => false : sans session ni jeton');
        $r = $client->post('/test/public-csrf');
        self::assertSame(403, $r->status(), 'non-GET public sans csrf => false : refusé');
        self::assertSame('csrf_invalid', $r->error());
    }

    public function testCorpsInvalide(): void
    {
        $client = $this->client()->actingAs($this->createUser());
        $r = $client->request('POST', '/test/ecriture', null, [], '{"valeur":');
        self::assertSame(400, $r->status());
        self::assertSame('invalid_json', $r->error());
        self::assertSame(400, $client->request('POST', '/test/ecriture', null, [], '[1,2]')->status());
        $r = $client->post('/test/ecriture', ['valeur' => 12]);
        self::assertSame(422, $r->status());
        self::assertSame('valeur', $r->json()['field']);
        self::assertSame(422, $client->post('/test/ecriture', [])->status());
    }

    public function testRoutesDAdministration(): void
    {
        $user = $this->createUser('u@example.org');
        self::assertSame('admin_required', $this->client()->actingAs($user)->get('/test/admin')->error());

        [$admin] = $this->createAdmin();
        $r = $this->client()->actingAs($admin, false)->get('/test/admin');
        self::assertSame(403, $r->status());
        self::assertSame('admin_totp_required', $r->error());

        $r = $this->client()->actingAs($admin, true)->get('/test/admin');
        self::assertSame(200, $r->status());
        self::assertSame(['admin' => true], $r->json());
    }

    public function testControleurFrontalReel(): void
    {
        $dossier = sys_get_temp_dir() . '/vetnutri-front-' . bin2hex(random_bytes(6));
        mkdir($dossier, 0700);
        $cle = $dossier . '/master.key';
        $config = $dossier . '/config.php';
        try {
            \VetNutri\Crypto\MasterKey::generate($cle);
            $valeurs = self::testConfig();
            $valeurs['crypto'] = ['master_keys' => [1 => $cle]];
            file_put_contents($config, '<?php return ' . var_export($valeurs, true) . ';');

            $script = '$_SERVER["REQUEST_URI"] = "/api/v1/health?x=1"; $_SERVER["REQUEST_METHOD"] = "GET"; require $argv[1];';
            $processus = proc_open(
                [PHP_BINARY, '-d', 'error_log=/dev/null', '-r', $script, App::rootDir() . '/public/index.php'],
                [1 => ['pipe', 'w'], 2 => ['pipe', 'w']],
                $tubes,
                null,
                ['VETNUTRI_CONFIG' => $config] + getenv()
            );
            self::assertIsResource($processus);
            $sortie = (string) stream_get_contents($tubes[1]);
            fclose($tubes[1]);
            fclose($tubes[2]);
            proc_close($processus);
            self::assertSame('ok', json_decode($sortie, true)['status'] ?? null, $sortie);

            // Configuration absente : 500 générique.
            $processus = proc_open(
                [PHP_BINARY, '-d', 'error_log=/dev/null', '-r', $script, App::rootDir() . '/public/index.php'],
                [1 => ['pipe', 'w'], 2 => ['pipe', 'w']],
                $tubes,
                null,
                ['VETNUTRI_CONFIG' => $dossier . '/absent.php'] + getenv()
            );
            self::assertIsResource($processus);
            $sortie = (string) stream_get_contents($tubes[1]);
            fclose($tubes[1]);
            fclose($tubes[2]);
            proc_close($processus);
            self::assertSame(['error' => 'internal_error', 'message' => 'Erreur interne du serveur.'], json_decode($sortie, true));
        } finally {
            @unlink($cle);
            @unlink($config);
            @rmdir($dossier);
        }
    }
}
