<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\KnownDevices;
use VetNutri\Auth\SessionManager;
use VetNutri\Auth\Totp;
use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Tests\Support\TestResponse;
use VetNutri\User\User;

/**
 * Module AUTH, de bout en bout par le client HTTP : connexion, session,
 * CSRF, expiration, limitation des tentatives, double authentification.
 */
final class AuthConnexionTest extends IntegrationTestCase
{
    /** @param array<string, mixed> $autres */
    private function connexion(HttpClient $client, string $email = 'veto@example.org', string $mdp = self::PASSWORD, array $autres = []): TestResponse
    {
        return $client->post('/auth/login', ['email' => $email, 'password' => $mdp] + $autres);
    }

    private function codeTotp(string $secret): string
    {
        return Totp::code($secret, $this->clock->now()->getTimestamp());
    }

    public function testConnexionEtSession(): void
    {
        $user = $this->createUser();
        $client = $this->client();
        $r = $this->connexion($client, '  VETO@example.org ');
        self::assertSame(200, $r->status());
        $json = $r->json();
        self::assertSame($user->id, $json['user']['id']);
        self::assertSame('veto@example.org', $json['user']['email']);
        self::assertArrayNotHasKey('passwordHash', $json['user']);
        self::assertSame('active', $json['status']);
        self::assertSame('user', $json['role']);
        self::assertFalse($json['session']['totpVerified']);
        self::assertSame('2026-12-14T00:00:00Z', $json['session']['expiresAt']);
        self::assertSame('personal', $json['workspaces'][0]['type']);
        self::assertMatchesRegularExpression('/^[0-9a-f]{64}$/', $json['csrfToken']);
        self::assertStringNotContainsString(self::PASSWORD, $r->body());

        $cookies = $r->response->cookies();
        self::assertCount(2, $cookies, 'session et appareil connu');
        self::assertStringStartsWith(SessionManager::COOKIE_NAME . '=', $cookies[0]);
        self::assertStringStartsWith(KnownDevices::COOKIE_NAME . '=', $cookies[1]);
        foreach ($cookies as $cookie) {
            foreach (['Path=/', 'Secure', 'HttpOnly', 'SameSite=Strict'] as $attribut) {
                self::assertStringContainsString($attribut, $cookie);
            }
        }
        // Seule l'empreinte du jeton d'appareil est stockée.
        $appareil = (string) $client->cookie(KnownDevices::COOKIE_NAME);
        self::assertSame(hash('sha256', $appareil), $this->db()->fetchValue('SELECT token_hash FROM known_devices'));
        $jeton = (string) $client->cookie(SessionManager::COOKIE_NAME);
        // Seule l'empreinte du jeton est stockée.
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions WHERE id = ?', [$jeton]));
        self::assertNotNull($this->app->users()->findById($user->id)?->lastLoginAt);

        $me = $client->get('/auth/me');
        self::assertSame(200, $me->status());
        self::assertSame($json['csrfToken'], $me->json()['csrfToken']);
        self::assertSame('Dr Camille Martin', $me->json()['user']['displayName']);
    }

    public function testRegenerationDeLaSessionALaConnexion(): void
    {
        $this->createUser();
        $client = $this->client();
        $this->connexion($client);
        $ancien = (string) $client->cookie(SessionManager::COOKIE_NAME);
        $this->connexion($client);
        $nouveau = (string) $client->cookie(SessionManager::COOKIE_NAME);
        self::assertNotSame($ancien, $nouveau);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions'), 'l\'ancienne session est détruite');

        $vole = $this->client()->setCookie(SessionManager::COOKIE_NAME, $ancien);
        self::assertSame(401, $vole->get('/auth/me')->status());
    }

    public function testIdentifiantsIncorrectsSansEnumeration(): void
    {
        $this->createUser();
        $client = $this->client();
        $inconnu = $this->connexion($client, 'personne@example.org');
        $faux = $this->connexion($client, 'veto@example.org', 'mauvais mot de passe');
        self::assertSame(401, $inconnu->status());
        self::assertSame('invalid_credentials', $inconnu->error());
        self::assertSame($inconnu->body(), $faux->body());
        self::assertSame([], $faux->response->cookies());
        self::assertSame(422, $client->post('/auth/login', ['email' => 'veto@example.org'])->status());
    }

    /**
     * Login CSRF : un formulaire intersite « enctype=text/plain » dont le
     * corps forme un JSON valide ne doit pas ouvrir de session.
     */
    public function testCorpsNonJsonRefuse(): void
    {
        $this->createUser();
        $corps = json_encode(['email' => 'veto@example.org', 'password' => self::PASSWORD, 'a' => '='], JSON_THROW_ON_ERROR);
        foreach (['text/plain', 'application/x-www-form-urlencoded', 'multipart/form-data; boundary=x', ''] as $type) {
            $r = $this->client()->request('POST', '/auth/login', null, $type === '' ? ['Content-Type' => ''] : ['Content-Type' => $type], $corps);
            self::assertSame(415, $r->status(), $type);
            self::assertSame('unsupported_media_type', $r->error());
            self::assertSame([], $r->response->cookies(), 'aucune session');
        }
        $r = $this->client()->request('POST', '/auth/login', null, ['Content-Type' => 'Application/JSON; charset=utf-8'], $corps);
        self::assertSame(200, $r->status());

        // Navigateur récent : une écriture intersite est refusée d'emblée.
        $r = $this->client()->request('POST', '/auth/login', null, ['Sec-Fetch-Site' => 'cross-site'], $corps);
        self::assertSame(403, $r->status());
        self::assertSame('cross_site_request', $r->error());
        self::assertSame(200, $this->client()->request('POST', '/auth/login', null, ['Sec-Fetch-Site' => 'same-origin'], $corps)->status());
        // Lecture : pas de contrôle.
        self::assertSame(200, $this->client()->request('GET', '/health', null, ['Sec-Fetch-Site' => 'cross-site'])->status());
    }

    public function testLimitationParCompteEtParIp(): void
    {
        $this->createUser();
        $client = $this->client();
        $client->ip = '192.0.2.1';
        for ($i = 0; $i < 5; $i++) {
            self::assertSame(401, $this->connexion($client, 'veto@example.org', 'mauvais ' . $i)->status());
        }
        $r = $this->connexion($client);
        self::assertSame(429, $r->status(), 'même IP : bloquée même avec le bon mot de passe');
        self::assertSame('too_many_requests', $r->error());
        self::assertSame('900', $r->header('Retry-After'));

        // Le titulaire, depuis une autre IP, n'est pas bloqué.
        $titulaire = $this->client();
        $titulaire->ip = '198.51.100.50';
        self::assertSame(200, $this->connexion($titulaire)->status());

        $this->clock->advance(901);
        self::assertSame(200, $this->connexion($client)->status(), 'débloqué après 15 min');
    }

    /**
     * Quelques échecs depuis des IP différentes ne bloquent plus le titulaire
     * (autrefois : 5 échecs suffisaient à tenir n'importe quel compte hors ligne).
     */
    public function testEchecsRepartisNeBloquentPasLeTitulaire(): void
    {
        $this->createUser();
        [, $secret] = $this->createAdmin();
        $attaquant = $this->client();
        for ($i = 0; $i < 10; $i++) {
            $attaquant->ip = '192.0.2.' . $i;
            self::assertSame(401, $this->connexion($attaquant, 'veto@example.org', 'x')->status());
            self::assertSame(401, $this->connexion($attaquant, 'admin@example.org', 'x')->status());
        }
        $titulaire = $this->client();
        $titulaire->ip = '198.51.100.50';
        self::assertSame(200, $this->connexion($titulaire)->status());
        $this->clock->advance(30);
        self::assertSame(200, $this->connexion($titulaire, 'admin@example.org', self::PASSWORD, ['totp' => $this->codeTotp($secret)])->status());
    }

    /**
     * Plafond global par compte (attaque répartie sur de nombreuses IP) :
     * 429 que le mot de passe soit juste ou non ; un compte à double
     * authentification passe encore avec le bon mot de passe et le bon code,
     * depuis une IP sans échec récent.
     */
    public function testPlafondGlobalParCompte(): void
    {
        $app = $this->createApp(['security' => ['login_account_max_failures' => 10]]);
        $this->createUser();
        [, $secret] = $this->createAdmin();
        $attaquant = $this->client($app);
        for ($i = 0; $i < 10; $i++) {
            $attaquant->ip = '192.0.2.' . $i;
            self::assertSame(401, $this->connexion($attaquant, 'veto@example.org', 'x')->status());
            self::assertSame(401, $this->connexion($attaquant, 'admin@example.org', 'x')->status());
        }
        $attaquant->ip = '192.0.2.100';
        $faux = $this->connexion($attaquant, 'veto@example.org', 'x');
        self::assertSame(429, $faux->status(), 'plafond atteint : aucun indice sur le mot de passe');
        $juste = $this->connexion($this->client($app));
        self::assertSame(429, $juste->status(), 'compte sans double authentification : bloqué');
        self::assertSame($faux->body(), $juste->body());

        // Administrateur : bon mot de passe et bon code depuis une IP propre.
        $this->clock->advance(30);
        $admin = $this->client($app);
        $admin->ip = '198.51.100.60';
        // Mauvais mot de passe depuis une IP propre : même réponse qu'un bon (aucun indice).
        self::assertSame('totp_required', $this->connexion($admin, 'admin@example.org', 'x')->error());
        $admin->ip = '198.51.100.61';
        $r = $this->connexion($admin, 'admin@example.org', self::PASSWORD, ['totp' => $this->codeTotp($secret)]);
        self::assertSame(200, $r->status());
        self::assertTrue($r->json()['session']['totpVerified']);
        // Depuis une IP qui vient d'échouer : bloqué.
        $this->clock->advance(30);
        $attaquant->ip = '192.0.2.3';
        self::assertSame(429, $this->connexion($attaquant, 'admin@example.org', self::PASSWORD, ['totp' => $this->codeTotp($secret)])->status());

        $this->clock->advance(901);
        self::assertSame(200, $this->connexion($this->client($app))->status(), 'débloqué après 15 min');
    }

    /**
     * Un appareil qui s'est déjà connecté au compte passe le plafond global
     * avec le bon mot de passe : un tiers ne tient pas le compte hors ligne.
     */
    public function testAppareilConnuPasseLePlafondGlobal(): void
    {
        $app = $this->createApp(['security' => ['login_account_max_failures' => 10]]);
        $this->createUser();
        $autre = $this->createUser('autre@example.org');
        $titulaire = $this->client($app);
        $titulaire->ip = '198.51.100.70';
        self::assertSame(200, $this->connexion($titulaire)->status());
        $appareil = (string) $titulaire->cookie(KnownDevices::COOKIE_NAME);
        self::assertSame(204, $titulaire->post('/auth/logout')->status());
        self::assertSame($appareil, $titulaire->cookie(KnownDevices::COOKIE_NAME), 'gardé après la déconnexion');

        $attaquant = $this->client($app);
        for ($i = 0; $i < 10; $i++) {
            $attaquant->ip = '192.0.2.' . $i;
            self::assertSame(401, $this->connexion($attaquant, 'veto@example.org', 'x')->status());
        }
        self::assertSame(429, $this->connexion($this->client($app))->status(), 'appareil inconnu : bloqué');
        // Appareil connu : le bon mot de passe passe, un mauvais non.
        self::assertSame(429, $this->connexion($titulaire, 'veto@example.org', 'x')->status());
        $r = $this->connexion($titulaire);
        self::assertSame(200, $r->status());
        self::assertSame($appareil, $titulaire->cookie(KnownDevices::COOKIE_NAME), 'même appareil, pas de nouveau jeton');
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM known_devices'));

        // Le jeton d'un appareil ne vaut que pour son compte, et ne donne aucun accès seul.
        self::assertFalse($app->knownDevices()->isKnown($autre->id, $appareil));
        self::assertSame(401, $this->client($app)->setCookie(KnownDevices::COOKIE_NAME, $appareil)->get('/auth/me')->status());
    }

    /** Compte à double authentification sous attaque : la réponse ne dit pas si le mot de passe est bon. */
    public function testCompteADoubleAuthentificationSousAttaqueSansOracle(): void
    {
        $app = $this->createApp(['security' => ['login_account_max_failures' => 10]]);
        [, $secret] = $this->createAdmin();
        $attaquant = $this->client($app);
        for ($i = 0; $i < 10; $i++) {
            $attaquant->ip = '192.0.2.' . $i;
            self::assertSame('invalid_credentials', $this->connexion($attaquant, 'admin@example.org', 'x')->error());
        }
        // IP neuve à chaque essai : bon et mauvais mot de passe reçoivent la même réponse.
        $bon = $this->client($app);
        $bon->ip = '198.51.100.1';
        $mauvais = $this->client($app);
        $mauvais->ip = '198.51.100.2';
        $rBon = $this->connexion($bon, 'admin@example.org');
        $rMauvais = $this->connexion($mauvais, 'admin@example.org', 'x');
        self::assertSame([401, 'totp_required'], [$rBon->status(), $rBon->error()]);
        self::assertSame([401, 'totp_required'], [$rMauvais->status(), $rMauvais->error()]);
        // Avec un code : pareil (code faux, ou mot de passe faux).
        $faux = '000000' === $this->codeTotp($secret) ? '111111' : '000000';
        $mauvais2 = $this->client($app);
        $mauvais2->ip = '198.51.100.3';
        $r = $this->connexion($mauvais2, 'admin@example.org', 'x', ['totp' => $this->codeTotp($secret)]);
        self::assertSame([401, 'invalid_totp'], [$r->status(), $r->error()]);
        $bon2 = $this->client($app);
        $bon2->ip = '198.51.100.4';
        $r = $this->connexion($bon2, 'admin@example.org', self::PASSWORD, ['totp' => $faux]);
        self::assertSame([401, 'invalid_totp'], [$r->status(), $r->error()]);
        // Le titulaire, bon mot de passe et bon code depuis une IP sans échec, entre toujours.
        $titulaire = $this->client($app);
        $titulaire->ip = '198.51.100.5';
        $this->clock->advance(30); // le code de l'activation ne se rejoue pas
        $r = $this->connexion($titulaire, 'admin@example.org', self::PASSWORD, ['totp' => $this->codeTotp($secret)]);
        self::assertSame(200, $r->status(), $r->body());
    }

    public function testLimitationParIp(): void
    {
        $this->createUser();
        $client = $this->client();
        for ($i = 0; $i < 29; $i++) {
            $this->connexion($client, "inconnu$i@example.org", 'mauvais mot de passe');
        }
        // Adresse partagée (école, cabinet) : 29 échecs sur d'autres comptes ne la ferment pas.
        self::assertSame(200, $this->connexion($this->client())->status());
        $this->connexion($client, 'inconnu29@example.org', 'mauvais mot de passe');
        self::assertSame(429, $this->connexion($client)->status(), 'IP bloquée pour tous les comptes');
        $autre = $this->client();
        $autre->ip = '198.51.100.9';
        self::assertSame(200, $this->connexion($autre)->status());
    }

    public function testSuccesRemetLeCompteurDuCompteAZero(): void
    {
        $this->createUser();
        $client = $this->client();
        for ($i = 0; $i < 4; $i++) {
            $client->ip = '192.0.2.' . $i;
            $this->connexion($client, 'veto@example.org', 'mauvais');
        }
        self::assertSame(200, $this->connexion($client)->status());
        $client->ip = '192.0.2.50';
        $this->connexion($client, 'veto@example.org', 'mauvais');
        self::assertSame(200, $this->connexion($client)->status());
    }

    public function testCompteRefuseOuDesactive(): void
    {
        $this->createUser('refuse@example.org', User::STATUS_REFUSED);
        $this->createUser('desactive@example.org', User::STATUS_DISABLED);
        $r = $this->connexion($this->client(), 'refuse@example.org');
        self::assertSame(403, $r->status());
        self::assertSame('account_refused', $r->error());
        self::assertSame([], $r->response->cookies());
        $r = $this->connexion($this->client(), 'desactive@example.org');
        self::assertSame(403, $r->status());
        self::assertSame('account_disabled', $r->error());
        // Mot de passe faux : rien n'est révélé sur le statut.
        self::assertSame('invalid_credentials', $this->connexion($this->client(), 'refuse@example.org', 'mauvais')->error());
    }

    public function testCompteEnAttenteLimiteAMeEtLogout(): void
    {
        foreach ([User::STATUS_PENDING_EMAIL, User::STATUS_PENDING_ADMIN] as $statut) {
            $email = $statut . '@example.org';
            $this->createUser($email, $statut);
            $client = $this->client();
            $r = $this->connexion($client, $email);
            self::assertSame(200, $r->status(), $statut);
            self::assertSame($statut, $r->json()['status']);

            self::assertSame(200, $client->get('/auth/me')->status());
            $refus = $client->post('/auth/totp/setup');
            self::assertSame(403, $refus->status());
            self::assertSame('account_pending', $refus->error());
            self::assertSame($statut, $refus->json()['status']);

            self::assertSame(204, $client->post('/auth/logout')->status());
            self::assertSame(401, $client->get('/auth/me')->status());
        }
    }

    public function testDeconnexion(): void
    {
        $this->createUser();
        $client = $this->client();
        $this->connexion($client);
        $jeton = (string) $client->cookie(SessionManager::COOKIE_NAME);

        $r = $client->post('/auth/logout');
        self::assertSame(204, $r->status());
        self::assertStringContainsString('Max-Age=0', $r->response->cookies()[0]);
        self::assertNull($client->cookie(SessionManager::COOKIE_NAME));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions'));
        self::assertSame(401, $this->client()->setCookie(SessionManager::COOKIE_NAME, $jeton)->get('/auth/me')->status());
        self::assertSame(401, $this->client()->post('/auth/logout')->status());
    }

    public function testCsrf(): void
    {
        $user = $this->createUser();
        $client = $this->client();
        $this->connexion($client);
        $bon = (string) $client->csrfToken();

        foreach ([null, 'faux-jeton'] as $jeton) {
            $client->setCsrfToken($jeton);
            foreach (['/auth/logout', '/auth/totp/setup', '/auth/totp/confirm', '/auth/totp/disable'] as $chemin) {
                $r = $client->post($chemin, []);
                self::assertSame(403, $r->status(), $chemin);
                self::assertSame('csrf_invalid', $r->error(), $chemin);
            }
        }
        // Le jeton d'une autre session ne vaut pas.
        $autre = $this->client()->actingAs($user);
        $client->setCsrfToken($autre->csrfToken());
        self::assertSame(403, $client->post('/auth/logout')->status());
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions WHERE id = ?', [hash('sha256', (string) $client->cookie(SessionManager::COOKIE_NAME))]));

        $client->setCsrfToken($bon);
        self::assertSame(204, $client->post('/auth/logout')->status());
    }

    public function testExpirationParInactivite(): void
    {
        $this->createUser();
        $client = $this->client();
        $this->connexion($client);
        $this->clock->advance(29 * 60);
        self::assertSame(200, $client->get('/auth/me')->status(), 'activité : prolonge');
        $this->clock->advance(29 * 60);
        self::assertSame(200, $client->get('/auth/me')->status());
        $this->clock->advance(30 * 60);
        $r = $client->get('/auth/me');
        self::assertSame(401, $r->status());
        self::assertSame('unauthenticated', $r->error());
        self::assertNull($client->cookie(SessionManager::COOKIE_NAME), 'cookie effacé');
    }

    public function testExpirationAbsolueApres12Heures(): void
    {
        $this->createUser();
        $client = $this->client();
        $this->connexion($client);
        for ($i = 0; $i < 35; $i++) {   // 35 × 20 min = 11 h 40
            $this->clock->advance(20 * 60);
            self::assertSame(200, $client->get('/auth/me')->status());
        }
        $this->clock->advance(20 * 60);
        self::assertSame(401, $client->get('/auth/me')->status());
    }

    // --- Double authentification ----------------------------------------------

    public function testAdministrateurDoitFournirUnCode(): void
    {
        [$admin, $secret] = $this->createAdmin();
        $client = $this->client();

        $r = $this->connexion($client, 'admin@example.org');
        self::assertSame(401, $r->status());
        self::assertSame('totp_required', $r->error());
        self::assertSame([], $r->response->cookies());

        $r = $this->connexion($client, 'admin@example.org', self::PASSWORD, ['totp' => '000000' === $this->codeTotp($secret) ? '111111' : '000000']);
        self::assertSame(401, $r->status());
        self::assertSame('invalid_totp', $r->error());

        // Le code du pas où la double authentification a été confirmée est déjà consommé.
        $r = $this->connexion($client, 'admin@example.org', self::PASSWORD, ['totp' => $this->codeTotp($secret)]);
        self::assertSame('invalid_totp', $r->error(), 'anti-rejeu');

        $this->clock->advance(30);
        $code = $this->codeTotp($secret);
        $r = $this->connexion($client, 'admin@example.org', self::PASSWORD, ['totp' => $code]);
        self::assertSame(200, $r->status());
        self::assertSame('admin', $r->json()['role']);
        self::assertTrue($r->json()['session']['totpVerified']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT totp_verified FROM sessions WHERE user_id = ?', [$admin->id]));

        // Même code rejoué depuis un autre navigateur : refusé.
        $r = $this->connexion($this->client(), 'admin@example.org', self::PASSWORD, ['totp' => $code]);
        self::assertSame(401, $r->status());
        self::assertSame('invalid_totp', $r->error());
        // Le mot de passe faux reste la première erreur (pas d'indice sur le code).
        self::assertSame('invalid_credentials', $this->connexion($this->client(), 'admin@example.org', 'mauvais', ['totp' => $code])->error());
    }

    public function testCodesTotpFauxLimites(): void
    {
        [, $secret] = $this->createAdmin();
        $client = $this->client();
        $this->clock->advance(30);
        $faux = $this->codeTotp($secret) === '123456' ? '654321' : '123456';
        for ($i = 0; $i < 5; $i++) {
            $client->ip = '192.0.2.' . $i;
            self::assertSame('invalid_totp', $this->connexion($client, 'admin@example.org', self::PASSWORD, ['totp' => $faux])->error());
        }
        $client->ip = '192.0.2.99';
        self::assertSame(429, $this->connexion($client, 'admin@example.org', self::PASSWORD, ['totp' => $this->codeTotp($secret)])->status());
    }

    public function testCodeDeSecoursAUsageUnique(): void
    {
        [$admin] = $this->createAdmin();
        $codes = $this->app->twoFactor()->regenerateRecoveryCodes($admin->id);
        self::assertCount(10, $codes);

        $r = $this->connexion($this->client(), 'admin@example.org', self::PASSWORD, ['totp' => strtolower($codes[3])]);
        self::assertSame(200, $r->status());
        self::assertTrue($r->json()['session']['totpVerified']);
        self::assertSame(9, $this->app->twoFactor()->remainingRecoveryCodes($admin->id));

        $r = $this->connexion($this->client(), 'admin@example.org', self::PASSWORD, ['totp' => $codes[3]]);
        self::assertSame(401, $r->status());
        self::assertSame('invalid_totp', $r->error());
        self::assertSame(200, $this->connexion($this->client(), 'admin@example.org', self::PASSWORD, ['totp' => $codes[4]])->status());
    }

    public function testConfirmationDuCodeLimiteeEtAutresSessionsFermees(): void
    {
        $user = $this->createUser();
        $client = $this->client();
        $this->connexion($client);
        $autre = $this->client();
        $this->connexion($autre);
        self::assertSame(2, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions'));

        $secret = $client->post('/auth/totp/setup', ['password' => self::PASSWORD])->json()['secret'];
        $faux = '000000' === $this->codeTotp($secret) ? '111111' : '000000';
        for ($i = 0; $i < 5; $i++) {
            self::assertSame(422, $client->post('/auth/totp/confirm', ['code' => $faux])->status());
        }
        // Cinq codes faux : même le bon code est refusé pendant la fenêtre.
        self::assertSame(429, $client->post('/auth/totp/confirm', ['code' => $this->codeTotp($secret)])->status());
        self::assertFalse($this->app->twoFactor()->isEnabled($user->id));

        $this->clock->advance(901);
        $this->connexion($client);
        $this->connexion($autre);
        self::assertSame(200, $client->post('/auth/totp/confirm', ['code' => $this->codeTotp($secret)])->status());
        // La session qui a activé reste ; les autres sessions du compte sont fermées.
        self::assertSame(200, $client->get('/auth/me')->status());
        self::assertSame(401, $autre->get('/auth/me')->status());
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions'));
    }

    public function testActivationEtDesactivationParLUtilisateur(): void
    {
        $user = $this->createUser();
        $client = $this->client();
        $this->connexion($client);

        // Nouvelle preuve d'identité exigée (session volée ou laissée ouverte).
        self::assertSame(422, $client->post('/auth/totp/setup')->status());
        $r = $client->post('/auth/totp/setup', ['password' => 'mauvais mot de passe']);
        self::assertSame(403, $r->status());
        self::assertSame('invalid_password', $r->error());
        self::assertNull($this->db()->fetchValue('SELECT totp_secret_enc FROM users WHERE id = ?', [$user->id]));

        $r = $client->post('/auth/totp/setup', ['password' => self::PASSWORD]);
        self::assertSame(200, $r->status());
        $secret = $r->json()['secret'];
        self::assertMatchesRegularExpression('/^[A-Z2-7]+$/', $secret);
        self::assertStringStartsWith('otpauth://totp/', $r->json()['uri']);
        self::assertFalse($r->json()['enabled']);
        self::assertFalse($this->app->twoFactor()->isEnabled($user->id), 'pas encore actif');
        // Le secret est chiffré en base.
        $stocke = (string) $this->db()->fetchValue('SELECT totp_secret_enc FROM users WHERE id = ?', [$user->id]);
        self::assertStringStartsWith('v1:', $stocke);
        self::assertStringNotContainsString($secret, $stocke);
        // Pas encore actif : la connexion n'exige pas de code.
        self::assertSame(200, $this->connexion($this->client())->status());

        $r = $client->post('/auth/totp/confirm', ['code' => '000000' === $this->codeTotp($secret) ? '111111' : '000000']);
        self::assertSame(422, $r->status());
        $r = $client->post('/auth/totp/confirm', ['code' => $this->codeTotp($secret)]);
        self::assertSame(200, $r->status());
        $codes = $r->json()['recoveryCodes'];
        self::assertCount(10, $codes);
        self::assertCount(10, array_unique($codes));
        self::assertTrue($client->get('/auth/me')->json()['session']['totpVerified']);
        self::assertTrue($client->get('/auth/me')->json()['user']['totpEnabled']);
        // Codes de secours stockés hachés.
        foreach ($this->db()->fetchAll('SELECT code_hash FROM recovery_codes WHERE user_id = ?', [$user->id]) as $ligne) {
            self::assertNotContains($ligne['code_hash'], $codes);
        }
        self::assertSame(409, $client->post('/auth/totp/setup', ['password' => self::PASSWORD])->status(), 'déjà active');
        // Le titulaire est prévenu par courriel.
        self::assertStringContainsString('activée', (string) $this->mailer->last()?->subject);

        // Désormais la connexion exige un code.
        self::assertSame('totp_required', $this->connexion($this->client())->error());
        $this->clock->advance(30);
        self::assertSame(200, $this->connexion($this->client(), 'veto@example.org', self::PASSWORD, ['totp' => $this->codeTotp($secret)])->status());

        // Désactivation : mot de passe exigé.
        $r = $client->post('/auth/totp/disable', ['password' => 'mauvais mot de passe']);
        self::assertSame(403, $r->status());
        self::assertSame('invalid_password', $r->error());
        self::assertSame(422, $client->post('/auth/totp/disable', [])->status());
        self::assertSame(204, $client->post('/auth/totp/disable', ['password' => self::PASSWORD])->status());
        self::assertFalse($this->app->twoFactor()->isEnabled($user->id));
        self::assertStringContainsString('désactivée', (string) $this->mailer->last()?->subject);
        self::assertSame(0, $this->app->twoFactor()->remainingRecoveryCodes($user->id));
        self::assertSame(200, $this->connexion($this->client())->status());
    }

    public function testDesactivationLimitee(): void
    {
        $user = $this->createUser();
        $client = $this->client()->actingAs($user);
        for ($i = 0; $i < 5; $i++) {
            self::assertSame(403, $client->post('/auth/totp/disable', ['password' => 'mauvais ' . $i])->status());
        }
        self::assertSame(429, $client->post('/auth/totp/disable', ['password' => self::PASSWORD])->status());
    }

    public function testAdministrateurNePeutPasDesactiver(): void
    {
        [$admin] = $this->createAdmin();
        $client = $this->client()->actingAs($admin, totpVerified: true);
        $r = $client->post('/auth/totp/disable', ['password' => self::PASSWORD]);
        self::assertSame(403, $r->status());
        self::assertSame('totp_required_for_admin', $r->error());
        self::assertTrue($this->app->twoFactor()->isEnabled($admin->id));
    }

    public function testConfirmationSansConfiguration(): void
    {
        $client = $this->client()->actingAs($this->createUser());
        $r = $client->post('/auth/totp/confirm', ['code' => '123456']);
        self::assertSame(409, $r->status());
        self::assertSame('totp_not_setup', $r->error());
    }

    public function testRoutesProtegees(): void
    {
        $anonyme = $this->client();
        self::assertSame(401, $anonyme->get('/auth/me')->status());
        self::assertSame(401, $anonyme->post('/auth/totp/setup')->status());
        self::assertSame(405, $anonyme->get('/auth/login')->status());
    }

    public function testApplicationInstalleeResteConnectee(): void
    {
        $this->createUser();
        // Application installée (pas d'en-tête Origin) : session durable.
        $application = $this->client();
        self::assertSame(200, $this->connexion($application, autres: ['remember' => true])->status());
        // Page web : « remember » est ignoré, la session reste ordinaire.
        $page = $this->client();
        self::assertSame(200, $page->post(
            '/auth/login',
            ['email' => 'veto@example.org', 'password' => self::PASSWORD, 'remember' => true],
            ['Origin' => 'https://vetnutri.example']
        )->status());
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions WHERE persistent = 1'));

        $this->clock->advance(3 * 86400);
        self::assertSame(200, $application->get('/auth/me')->status(), 'application : encore connectée après 3 jours');
        self::assertSame(401, $page->get('/auth/me')->status(), 'page web : session expirée');
    }
}
