<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\App;
use VetNutri\Auth\External\ExternalLogins;
use VetNutri\Auth\SessionManager;
use VetNutri\Auth\Totp;
use VetNutri\Legal\Terms;
use VetNutri\Tests\Support\FauxFournisseurIdentite;
use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Tests\Support\TestResponse;
use VetNutri\User\User;

/**
 * Connexion par un compte Google ou Apple (routes /auth/external/*), de bout en bout avec un faux
 * fournisseur d'identité : version web (ticket lié au navigateur), application installée
 * (secret, code de contrôle confirmé dans le navigateur), inscription, liaison à un compte
 * existant, double authentification, jetons refusés.
 */
final class ConnexionExterneTest extends IntegrationTestCase
{
    private const GOOGLE = 'client-test.apps.googleusercontent.com';
    private const APPLE = 'fr.vetnutri.test.web';

    private FauxFournisseurIdentite $fournisseur;

    protected function setUp(): void
    {
        parent::setUp();
        $this->fournisseur = new FauxFournisseurIdentite();
        $this->app = $this->appExterne();
    }

    /** @param array<string, mixed> $config */
    private function appExterne(array $config = []): App
    {
        return $this->createApp(array_replace_recursive([
            'external_login' => [
                'google' => ['client_id' => self::GOOGLE],
                'apple' => ['client_id' => self::APPLE],
                'jwks_cache_dir' => null,
            ],
        ], $config), null, ['httpFetcher' => $this->fournisseur]); // faux fournisseur : clés publiques
    }

    /**
     * Début de connexion : paramètres envoyés au fournisseur.
     *
     * @return array{state: string, nonce: string, location: string}
     */
    private function commencer(HttpClient $client, string $fournisseur = 'google', string $requete = 'mode=web'): array
    {
        $r = $client->get('/auth/external/' . $fournisseur . '/start?' . $requete);
        self::assertSame(303, $r->status(), $r->body());
        $location = (string) $r->header('Location');
        parse_str((string) parse_url($location, PHP_URL_QUERY), $params);
        return ['state' => (string) $params['state'], 'nonce' => (string) $params['nonce'], 'location' => $location];
    }

    /** @param array<string, mixed> $revendications */
    private function jeton(string $nonce, array $revendications = [], string $fournisseur = 'google'): string
    {
        $maintenant = $this->clock->now()->getTimestamp();
        return $this->fournisseur->jeton($revendications + [
            'iss' => $fournisseur === 'apple' ? 'https://appleid.apple.com' : 'https://accounts.google.com',
            'aud' => $fournisseur === 'apple' ? self::APPLE : self::GOOGLE,
            'sub' => '1234567890',
            'email' => 'camille@gmail.com',
            'email_verified' => true,
            'name' => 'Camille Martin',
            'nonce' => $nonce,
            'iat' => $maintenant,
            'exp' => $maintenant + 3600,
        ]);
    }

    /** @param array<string, string> $champs */
    private function retour(HttpClient $client, string $fournisseur, array $champs): TestResponse
    {
        return $client->request('POST', '/auth/external/' . $fournisseur . '/callback', null, [
            'Content-Type' => 'application/x-www-form-urlencoded',
            'Sec-Fetch-Site' => 'cross-site',
        ], http_build_query($champs));
    }

    /** Connexion web jusqu'au ticket rendu à la page. */
    private function ticketWeb(HttpClient $client, array $revendications = [], string $fournisseur = 'google'): string
    {
        $debut = $this->commencer($client, $fournisseur);
        $r = $this->retour($client, $fournisseur, ['state' => $debut['state'], 'id_token' => $this->jeton($debut['nonce'], $revendications, $fournisseur)]);
        self::assertSame(303, $r->status(), $r->body());
        $location = (string) $r->header('Location');
        self::assertStringStartsWith('https://vetnutri.test/#externe=', $location);
        return substr($location, strlen('https://vetnutri.test/#externe='));
    }

    /** @return array<string, mixed> */
    private static function formulaire(array $autres = []): array
    {
        return $autres + [
            'register' => true,
            'displayName' => 'Dr Camille Martin',
            'profession' => 'veterinaire',
            'acceptTerms' => true,
            'termsVersion' => Terms::VERSION,
        ];
    }

    public function testFournisseursConfiguresSeulement(): void
    {
        self::assertSame(['providers' => ['google', 'apple'], 'appLink' => true], $this->client()->get('/auth/external/providers')->json());
        $this->app = $this->appExterne(['external_login' => ['apple' => ['client_id' => null]]]);
        self::assertSame(['providers' => ['google'], 'appLink' => true], $this->client()->get('/auth/external/providers')->json());
        self::assertSame(404, $this->client()->get('/auth/external/apple/start?mode=web')->status());
    }

    public function testApplicationConnecteeParLaSessionDuNavigateur(): void
    {
        $veto = $this->createUser('veto@example.org');
        $secret = str_repeat('ab', 32);
        $empreinte = hash('sha256', $secret);
        $appli = $this->client();
        $r = $appli->get('/auth/external/vetnutri/start?mode=app&handoff=' . $empreinte);
        self::assertSame([303, 'https://vetnutri.test/connecter-application#h=' . $empreinte], [$r->status(), $r->header('Location')]);
        self::assertSame(404, $appli->get('/auth/external/vetnutri/start?mode=web')->status());
        $finir = fn (array $plus = []): TestResponse => $appli->post('/auth/external/complete', ['handoff' => $secret, 'remember' => true] + $plus);
        self::assertSame('external_login_pending', $finir()->error());

        $code = ExternalLogins::codeDeControle($empreinte);
        self::assertSame(401, $this->client()->post('/auth/app-link', ['handoff' => $empreinte, 'code' => $code])->status(), 'compte connecté seulement');
        $navigateur = $this->client()->actingAs($veto);
        $r = $navigateur->post('/auth/app-link', ['handoff' => $empreinte, 'code' => '0000-0000']);
        self::assertSame([422, 'invalid_code'], [$r->status(), $r->error()]);
        self::assertSame(200, $navigateur->post('/auth/app-link', ['handoff' => $empreinte, 'code' => strtolower($code)])->status());
        self::assertCount(1, $this->mailer->sentTo('veto@example.org'));

        $r = $finir();
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('veto@example.org', $r->json()['user']['email']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions WHERE persistent = 1'));
        self::assertSame(410, $finir()->status(), 'une seule fois');
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM user_identities'), 'rien n\'est lié au compte');
    }

    public function testApplicationConnecteeEssaisLimitesEtSecondFacteur(): void
    {
        [$admin] = $this->createAdmin();
        $secret = str_repeat('cd', 32);
        $empreinte = hash('sha256', $secret);
        $debut = fn () => $this->client()->get('/auth/external/vetnutri/start?mode=app&handoff=' . $empreinte);
        $debut();
        $navigateur = $this->client()->actingAs($admin, true);
        $code = ExternalLogins::codeDeControle($empreinte);
        self::assertSame(200, $navigateur->post('/auth/app-link', ['handoff' => $empreinte, 'code' => $code])->status());
        $r = $this->client()->post('/auth/external/complete', ['handoff' => $secret]);
        self::assertSame([401, 'totp_required'], [$r->status(), $r->error()], 'un administrateur redonne son code');
        // Mot de passe réinitialisé entre-temps : l'accord ne vaut plus
        $this->app->externalLogins()->unlink($admin->id);
        self::assertSame(410, $this->client()->post('/auth/external/complete', ['handoff' => $secret])->status());

        $debut();
        foreach ([422, 422, 422, 422, 410] as $attendu) {
            self::assertSame($attendu, $navigateur->post('/auth/app-link', ['handoff' => $empreinte, 'code' => 'FFFF-FFFF'])->status());
        }
        self::assertSame(410, $navigateur->post('/auth/app-link', ['handoff' => $empreinte, 'code' => $code])->status(), 'demande close');
    }

    public function testTelechargementsPublics(): void
    {
        $d = $this->client()->get('/downloads')->json();
        self::assertStringStartsWith('https://github.com/', $d['latest']);
        self::assertNull($d['appStore']);
        $this->app = $this->appExterne(['downloads' => ['app_store' => 'https://apps.apple.com/app/id1', 'google_play' => 'javascript:alert(1)']]);
        $d = $this->client()->get('/downloads')->json();
        self::assertSame(['https://apps.apple.com/app/id1', null], [$d['appStore'], $d['googlePlay']]);
    }

    public function testDemandeEnvoyeeAuFournisseur(): void
    {
        $client = $this->client();
        $debut = $this->commencer($client);
        self::assertStringStartsWith('https://accounts.google.com/o/oauth2/v2/auth?', $debut['location']);
        parse_str((string) parse_url($debut['location'], PHP_URL_QUERY), $p);
        self::assertSame(self::GOOGLE, $p['client_id']);
        self::assertSame('https://vetnutri.test/api/v1/auth/external/google/callback', $p['redirect_uri']);
        self::assertSame('form_post', $p['response_mode']);
        self::assertSame('id_token', $p['response_type']);
        self::assertNotNull($client->cookie(ExternalLogins::COOKIE_NAME), 'cookie qui lie la connexion au navigateur');
        // Seules des empreintes sont gardées
        $ligne = $this->db()->fetchOne('SELECT * FROM external_logins');
        self::assertSame(hash('sha256', $debut['state']), $ligne['id']);
        self::assertSame(hash('sha256', (string) $client->cookie(ExternalLogins::COOKIE_NAME)), $ligne['binding_hash']);

        $apple = $this->commencer($this->client(), 'apple');
        parse_str((string) parse_url($apple['location'], PHP_URL_QUERY), $p);
        self::assertSame('code id_token', $p['response_type']);
        self::assertSame('name email', $p['scope']);
    }

    public function testInscriptionPuisConnexionWeb(): void
    {
        $client = $this->client();
        $ticket = $this->ticketWeb($client);

        $r = $client->post('/auth/external/complete', ['ticket' => $ticket]);
        self::assertSame(409, $r->status());
        self::assertSame('registration_required', $r->error());
        self::assertSame('camille@gmail.com', $r->json()['email']);
        self::assertSame('Camille Martin', $r->json()['displayName']);

        // Formulaire incomplet : la connexion reste utilisable
        self::assertSame(422, $client->post('/auth/external/complete', ['ticket' => $ticket] + self::formulaire(['acceptTerms' => false]))->status());

        $r = $client->post('/auth/external/complete', ['ticket' => $ticket] + self::formulaire());
        self::assertSame(200, $r->status(), $r->body());
        self::assertTrue($r->json()['created']);
        self::assertSame(User::STATUS_PENDING_ADMIN, $r->json()['status'], 'adresse confirmée, validation par un administrateur');
        $user = $this->app->users()->findByEmail('camille@gmail.com');
        self::assertNotNull($user);
        self::assertNotNull($user->emailVerifiedAt);
        self::assertSame(Terms::VERSION, $user->termsVersion);
        self::assertNotNull($client->cookie(SessionManager::COOKIE_NAME));
        self::assertNull($client->cookie(ExternalLogins::COOKIE_NAME), 'cookie de la connexion effacé');
        self::assertCount(0, $this->mailer->sent(), 'aucun courriel de confirmation');
        // Le sujet du fournisseur n'est gardé qu'en index aveugle
        $identite = $this->db()->fetchOne('SELECT * FROM user_identities');
        self::assertSame($user->id, $identite['user_id']);
        self::assertStringNotContainsString('1234567890', (string) json_encode($identite));

        // Ticket à usage unique
        self::assertSame(410, $client->post('/auth/external/complete', ['ticket' => $ticket])->status());

        // Connexion suivante : même compte, sans formulaire
        $autre = $this->client();
        $r = $autre->post('/auth/external/complete', ['ticket' => $this->ticketWeb($autre)]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertFalse($r->json()['created']);
        self::assertSame($user->id, $r->json()['user']['id']);

        $export = $this->app->accounts()->export($this->app->users()->requireById($user->id));
        self::assertSame('google', $export['externalIdentities'][0]['provider']);
        self::assertSame('camille@gmail.com', $export['externalIdentities'][0]['email']);
    }

    public function testTicketInutilisableDansUnAutreNavigateur(): void
    {
        $this->createUser('camille@gmail.com');
        $ticket = $this->ticketWeb($this->client());
        // Lien de retour transmis à quelqu'un d'autre : il ne le connecte pas au compte de son auteur
        $r = $this->client()->post('/auth/external/complete', ['ticket' => $ticket]);
        self::assertSame(410, $r->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions'));
    }

    public function testCompteExistantRelieEtDoubleAuthentification(): void
    {
        $user = $this->createUser('camille@gmail.com');
        $client = $this->client();
        $r = $client->post('/auth/external/complete', ['ticket' => $this->ticketWeb($client)]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame($user->id, $r->json()['user']['id']);
        self::assertSame('active', $r->json()['status']);
        $courriel = $this->mailer->last();
        self::assertNotNull($courriel);
        self::assertSame('camille@gmail.com', $courriel->to);
        self::assertStringContainsString('Google', $courriel->subject);

        // Double authentification activée : le code reste exigé
        $secret = $this->app->twoFactor()->setup($user->id, $user->email)['secret'];
        $this->app->twoFactor()->confirm($user->id, Totp::code($secret, $this->clock->now()->getTimestamp()));
        $client = $this->client();
        $ticket = $this->ticketWeb($client);
        self::assertSame('totp_required', $client->post('/auth/external/complete', ['ticket' => $ticket])->error());
        self::assertSame('invalid_totp', $client->post('/auth/external/complete', ['ticket' => $ticket, 'totp' => '000000'])->error());
        $this->clock->advance(31);
        $r = $client->post('/auth/external/complete', ['ticket' => $ticket, 'totp' => Totp::code($secret, $this->clock->now()->getTimestamp())]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertTrue($r->json()['session']['totpVerified']);
    }

    public function testCompteDesactiveRefuse(): void
    {
        $this->createUser('camille@gmail.com', User::STATUS_DISABLED);
        $client = $this->client();
        self::assertSame('account_disabled', $client->post('/auth/external/complete', ['ticket' => $this->ticketWeb($client)])->error());
    }

    public function testInscriptionJamaisConfirmeeRemplacee(): void
    {
        // Un tiers a saisi l'adresse sans pouvoir la confirmer
        $pirate = $this->createUser('camille@gmail.com', User::STATUS_PENDING_EMAIL, 'Usurpateur');
        $client = $this->client();
        $ticket = $this->ticketWeb($client);
        self::assertSame('registration_required', $client->post('/auth/external/complete', ['ticket' => $ticket])->error());
        $r = $client->post('/auth/external/complete', ['ticket' => $ticket] + self::formulaire());
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame($pirate->id, $r->json()['user']['id']);
        $user = $this->app->users()->requireById($pirate->id);
        self::assertSame('Dr Camille Martin', $user->displayName);
        self::assertFalse($this->app->passwords()->verify(self::PASSWORD, $user->passwordHash), 'mot de passe du tiers remplacé');
    }

    public function testAdresseNonVerifieeRefusee(): void
    {
        $client = $this->client();
        $r = $client->post('/auth/external/complete', ['ticket' => $this->ticketWeb($client, ['email_verified' => false])]);
        self::assertSame(422, $r->status());
        self::assertSame('external_email_unverified', $r->error());
    }

    public function testApplicationInstalleeAvecConfirmationDansLeNavigateur(): void
    {
        $secret = bin2hex(random_bytes(32));
        $empreinte = hash('sha256', $secret);
        $navigateur = $this->client();
        $application = $this->client();
        $debut = $this->commencer($navigateur, 'apple', 'mode=app&handoff=' . $empreinte);
        self::assertNull($navigateur->cookie(ExternalLogins::COOKIE_NAME));

        $attente = $application->post('/auth/external/complete', ['handoff' => $secret, 'remember' => true]);
        self::assertSame(409, $attente->status());
        self::assertSame('external_login_pending', $attente->error());

        // Apple : nom transmis à part, à la première autorisation
        $page = $this->retour($navigateur, 'apple', [
            'state' => $debut['state'],
            'id_token' => $this->jeton($debut['nonce'], ['name' => null, 'email' => 'x7@privaterelay.appleid.com', 'email_verified' => 'true'], 'apple'),
            'code' => 'ignoré',
            'user' => '{"name":{"firstName":"Camille","lastName":"Martin"},"email":"x7@privaterelay.appleid.com"}',
        ]);
        self::assertSame(200, $page->status());
        self::assertStringStartsWith('text/html', (string) $page->header('Content-Type'));
        self::assertStringNotContainsString(ExternalLogins::codeDeControle($empreinte), $page->body(), 'le code ne se lit que dans l\'application');
        self::assertStringNotContainsString('<script', $page->body());
        preg_match('/name="token" value="([^"]+)"/', $page->body(), $m);

        // Pas encore confirmé dans le navigateur : l'application attend toujours
        self::assertSame('external_login_pending', $application->post('/auth/external/complete', ['handoff' => $secret])->error());
        $poster = fn (string $code) => $navigateur->request('POST', '/auth/external/confirm', null, ['Content-Type' => 'application/x-www-form-urlencoded', 'Sec-Fetch-Site' => 'same-origin'], http_build_query(['token' => $m[1], 'code' => $code]));
        // Le code se saisit : sans l'application devant soi (lien reçu d'un tiers), rien à confirmer
        self::assertSame(422, $poster('')->status());
        self::assertSame(422, $poster('0000-0000')->status());
        self::assertSame('external_login_pending', $application->post('/auth/external/complete', ['handoff' => $secret])->error());
        $confirme = $poster(strtolower(ExternalLogins::codeDeControle($empreinte)));
        self::assertSame(200, $confirme->status());
        self::assertSame(410, $poster(ExternalLogins::codeDeControle($empreinte))->status());

        $r = $application->post('/auth/external/complete', ['handoff' => $secret, 'remember' => true]);
        self::assertSame('registration_required', $r->error());
        self::assertSame('Camille Martin', $r->json()['displayName']);
        $r = $application->post('/auth/external/complete', ['handoff' => $secret, 'remember' => true] + self::formulaire());
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame('x7@privaterelay.appleid.com', $r->json()['user']['email']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT persistent FROM sessions'), 'session durable de l\'application');
        self::assertSame(410, $application->post('/auth/external/complete', ['handoff' => $secret])->status());
    }

    public function testCodeFauxTropDeFoisFermeLaDemande(): void
    {
        $secret = bin2hex(random_bytes(32));
        $empreinte = hash('sha256', $secret);
        $navigateur = $this->client();
        $debut = $this->commencer($navigateur, 'google', 'mode=app&handoff=' . $empreinte);
        $page = $this->retour($navigateur, 'google', ['state' => $debut['state'], 'id_token' => $this->jeton($debut['nonce'])]);
        preg_match('/name="token" value="([^"]+)"/', $page->body(), $m);
        $poster = fn (string $code) => $navigateur->request('POST', '/auth/external/confirm', null, ['Content-Type' => 'application/x-www-form-urlencoded'], http_build_query(['token' => $m[1], 'code' => $code]));
        for ($i = 1; $i < ExternalLogins::ESSAIS_CODE; $i++) {
            self::assertSame(422, $poster('AAAA-AAAA')->status());
        }
        self::assertSame(410, $poster('AAAA-AAAA')->status());
        self::assertSame(410, $poster(ExternalLogins::codeDeControle($empreinte))->status(), 'le bon code arrive trop tard');
        self::assertSame(410, $this->client()->post('/auth/external/complete', ['handoff' => $secret])->status());
    }

    public function testAdresseGoogleTierceSansDomaineAdministre(): void
    {
        // Compte Google créé sur une adresse d'école : Google ne la garantit pas (ni gmail, ni hd)
        $this->createUser('ancien@ecole.example');
        $client = $this->client();
        $r = $client->post('/auth/external/complete', ['ticket' => $this->ticketWeb($client, ['email' => 'ancien@ecole.example'])]);
        self::assertSame(422, $r->status());
        self::assertSame('external_email_unverified', $r->error());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM user_identities'));
        // Domaine administré par Google (hd) : l'adresse fait foi
        $client = $this->client();
        $r = $client->post('/auth/external/complete', ['ticket' => $this->ticketWeb($client, ['email' => 'ancien@ecole.example', 'hd' => 'ecole.example', 'sub' => 'autre-sujet'])]);
        self::assertSame(200, $r->status(), $r->body());
    }

    public function testIdentiteLieeRetireeParLeTitulaireOuLeChangementDeMotDePasse(): void
    {
        $user = $this->createUser('camille@gmail.com');
        $client = $this->client();
        self::assertSame(200, $client->post('/auth/external/complete', ['ticket' => $this->ticketWeb($client)])->status());
        self::assertSame(['google'], array_column($client->get('/account/identities')->json()['identities'], 'provider'));
        self::assertSame(403, $client->post('/account/identities/unlink', ['provider' => 'google', 'password' => 'faux mot de passe'])->status());
        $r = $client->post('/account/identities/unlink', ['provider' => 'google', 'password' => self::PASSWORD]);
        self::assertSame(200, $r->status(), $r->body());
        self::assertSame(1, $r->json()['unlinked']);
        self::assertSame([], $client->get('/account/identities')->json()['identities']);

        // Reliée de nouveau, puis retirée par « mot de passe oublié »
        $client = $this->client();
        self::assertSame(200, $client->post('/auth/external/complete', ['ticket' => $this->ticketWeb($client)])->status());
        $jeton = $this->app->tokens()->create(\VetNutri\Auth\OneTimeTokens::PASSWORD_RESET, $user->id);
        self::assertSame(200, $this->client()->post('/auth/password/reset', ['token' => $jeton, 'newPassword' => 'Un-Autre-Mot-De-Passe-42'])->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM user_identities'));
    }

    public function testJetonsRefuses(): void
    {
        $cas = [
            'audience' => ['aud' => 'autre-client'],
            'émetteur' => ['iss' => 'https://faux.example'],
            'nonce' => ['nonce' => 'autre-nonce'],
            'expiré' => ['exp' => $this->clock->now()->getTimestamp() - 600],
        ];
        foreach ($cas as $nom => $revendications) {
            $client = $this->client();
            $debut = $this->commencer($client);
            $r = $this->retour($client, 'google', ['state' => $debut['state'], 'id_token' => $this->jeton($debut['nonce'], $revendications)]);
            self::assertSame(401, $r->status(), $nom);
            self::assertStringContainsString('#externe-erreur=external_login_invalid', $r->body(), $nom);
        }
        // Signature d'une autre clé
        $client = $this->client();
        $debut = $this->commencer($client);
        $autreCle = openssl_pkey_new(['private_key_bits' => 2048, 'private_key_type' => OPENSSL_KEYTYPE_RSA]);
        $maintenant = $this->clock->now()->getTimestamp();
        $faux = $this->fournisseur->jeton(['iss' => 'https://accounts.google.com', 'aud' => self::GOOGLE, 'sub' => '1', 'nonce' => $debut['nonce'], 'exp' => $maintenant + 60], [], $autreCle);
        self::assertSame(401, $this->retour($client, 'google', ['state' => $debut['state'], 'id_token' => $faux])->status());
        // Algorithme « none »
        $client = $this->client();
        $debut = $this->commencer($client);
        $sansSignature = FauxFournisseurIdentite::b64('{"alg":"none","kid":"cle-de-test"}') . '.' . FauxFournisseurIdentite::b64((string) json_encode(['iss' => 'https://accounts.google.com', 'aud' => self::GOOGLE, 'sub' => '1', 'nonce' => $debut['nonce'], 'exp' => $maintenant + 60])) . '.';
        self::assertSame(401, $this->retour($client, 'google', ['state' => $debut['state'], 'id_token' => $sansSignature])->status());
        // State inconnu, annulation
        self::assertSame(410, $this->retour($this->client(), 'google', ['state' => 'inconnu', 'id_token' => 'x.y.z'])->status());
        self::assertSame(400, $this->retour($this->client(), 'google', ['error' => 'access_denied', 'state' => 'x'])->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM user_identities'));
    }

    public function testConnexionExpireeEtPurgee(): void
    {
        $client = $this->client();
        $debut = $this->commencer($client);
        $this->clock->advance(ExternalLogins::DUREE + 1);
        self::assertSame(410, $this->retour($client, 'google', ['state' => $debut['state'], 'id_token' => $this->jeton($debut['nonce'])])->status());
        self::assertSame(1, $this->app->purger()->run()['externalLogins']);
    }

    public function testAdressesDeTelechargementPubliques(): void
    {
        $r = $this->client()->get('/downloads');
        self::assertSame(200, $r->status(), 'lisible sans compte');
        self::assertSame(['latest', 'releases', 'appStore', 'googlePlay'], array_keys($r->json()));
        foreach ($r->json() as $adresse) {
            self::assertStringStartsWith('https://', (string) $adresse);
        }
    }

    public function testRetourRefuseSansFormulaire(): void
    {
        // Le corps JSON reste refusé ailleurs : seule la route de retour accepte un formulaire
        $r = $this->client()->request('POST', '/auth/login', null, ['Content-Type' => 'application/x-www-form-urlencoded'], 'email=a&password=b');
        self::assertSame(415, $r->status());
    }
}
