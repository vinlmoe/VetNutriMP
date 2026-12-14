<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\HttpClient;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * Module AUTH, de bout en bout par le client HTTP : inscription,
 * confirmation d'adresse, clés d'invitation, mot de passe oublié.
 */
final class AuthInscriptionTest extends IntegrationTestCase
{
    private const MDP = 'un mot de passe solide';

    /** @return array<string, mixed> */
    private static function inscription(string $email = 'nouvelle@example.org', array $autres = []): array
    {
        return $autres + [
            'email' => $email,
            'password' => self::MDP,
            'displayName' => 'Dr Alice Durand',
            'profession' => 'veterinaire',
            'ordinalNumber' => '98765',
            'acceptTerms' => true,
            'termsVersion' => \VetNutri\Legal\Terms::VERSION,
        ];
    }

    /** Jeton du dernier courriel envoyé à l'adresse (lien « …#jeton=… »). */
    private function jetonDuCourriel(string $adresse): string
    {
        $messages = $this->mailer->sentTo($adresse);
        self::assertNotEmpty($messages, 'aucun courriel envoyé à ' . $adresse);
        $dernier = $messages[array_key_last($messages)];
        self::assertSame(1, preg_match('/#jeton=([A-Za-z0-9_%-]+)/', $dernier->body, $m), 'lien sans jeton');
        return rawurldecode($m[1]);
    }

    private function compterComptes(): int
    {
        return (int) $this->db()->fetchValue('SELECT COUNT(*) FROM users');
    }

    private function connexion(HttpClient $client, string $email, string $mdp = self::MDP): \VetNutri\Tests\Support\TestResponse
    {
        return $client->post('/auth/login', ['email' => $email, 'password' => $mdp]);
    }

    public function testParcoursCompletSansInvitation(): void
    {
        $client = $this->client();
        $r = $client->post('/auth/register', self::inscription());
        self::assertSame(201, $r->status());
        self::assertSame('pending_email', $r->json()['status']);
        self::assertArrayNotHasKey('id', $r->json(), 'pas d\'identifiant : il révélerait la création');
        $courriel = $this->mailer->last();
        self::assertNotNull($courriel);
        self::assertSame('nouvelle@example.org', $courriel->to);
        self::assertStringContainsString('https://vetnutri.test/confirmer-adresse#jeton=', $courriel->body);

        $user = $this->app->users()->findByEmail('nouvelle@example.org');
        self::assertNotNull($user);
        self::assertSame('Dr Alice Durand', $user->displayName);
        self::assertSame('98765', $user->ordinalNumber);
        self::assertSame(User::STATUS_PENDING_EMAIL, $user->status);
        // Le jeton brut n'est jamais stocké.
        $jeton = $this->jetonDuCourriel('nouvelle@example.org');
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM email_verifications WHERE token_hash = ?', [$jeton]));

        // Compte en attente : connexion possible, statut renvoyé.
        $r = $this->connexion($client, 'nouvelle@example.org');
        self::assertSame(200, $r->status());
        self::assertSame('pending_email', $r->json()['status']);
        self::assertSame([], $r->json()['workspaces']);

        $r = $client->post('/auth/verify-email', ['token' => $jeton]);
        self::assertSame(200, $r->status());
        self::assertSame('pending_admin', $r->json()['status']);
        self::assertSame('pending_admin', $client->get('/auth/me')->json()['status']);

        // Jeton à usage unique.
        $r = $this->client()->post('/auth/verify-email', ['token' => $jeton]);
        self::assertSame(400, $r->status());
        self::assertSame('invalid_token', $r->error());

        // Validation par un administrateur : espace personnel créé.
        $this->app->users()->activate($user->id, null);
        $me = $client->get('/auth/me')->json();
        self::assertSame('active', $me['status']);
        self::assertCount(1, $me['workspaces']);
        self::assertSame('personal', $me['workspaces'][0]['type']);
    }

    public function testNonEnumerationALInscription(): void
    {
        $existant = $this->createUser('deja@example.org');
        $this->mailer->clear();
        $avant = $this->compterComptes();

        $nouveau = $this->client()->post('/auth/register', self::inscription('inconnue@example.org'));
        $doublon = $this->client()->post('/auth/register', self::inscription('  DEJA@Example.org '));
        self::assertSame(201, $doublon->status());
        self::assertSame($nouveau->status(), $doublon->status());
        self::assertSame($nouveau->body(), $doublon->body(), 'réponse identique');
        self::assertSame($avant + 1, $this->compterComptes(), 'aucun compte créé pour l\'adresse existante');

        // Le titulaire est informé, sans lien de confirmation.
        $messages = $this->mailer->sentTo('deja@example.org');
        self::assertCount(1, $messages);
        self::assertStringContainsString('correspond déjà à un compte', $messages[0]->body);
        self::assertStringNotContainsString('#jeton=', $messages[0]->body);
        // Le compte existant n'est pas modifié.
        $apres = $this->app->users()->findById($existant->id);
        self::assertSame($existant->passwordHash, $apres?->passwordHash);
        self::assertSame('Dr Camille Martin', $apres?->displayName);

        // Les erreurs de validation ne dépendent pas non plus de l'existence.
        $a = $this->client()->post('/auth/register', self::inscription('deja@example.org', ['password' => 'court']));
        $b = $this->client()->post('/auth/register', self::inscription('autre@example.org', ['password' => 'court']));
        self::assertSame(422, $a->status());
        self::assertSame($a->body(), $b->body());
    }

    public function testAdresseNonConfirmeeRecoitUnNouveauLien(): void
    {
        $this->client()->post('/auth/register', self::inscription());
        $premier = $this->jetonDuCourriel('nouvelle@example.org');
        $r = $this->client()->post('/auth/register', self::inscription());
        self::assertSame(201, $r->status());
        self::assertSame(1, $this->compterComptes());
        $second = $this->jetonDuCourriel('nouvelle@example.org');
        self::assertNotSame($premier, $second);

        self::assertSame(400, $this->client()->post('/auth/verify-email', ['token' => $premier])->status(), 'ancien lien annulé');
        self::assertSame('pending_admin', $this->client()->post('/auth/verify-email', ['token' => $second])->json()['status']);
    }

    /**
     * Pré-détournement de compte : un tiers inscrit l'adresse de la victime
     * avec SON mot de passe et SA clé d'invitation ; la victime s'inscrit à
     * son tour puis confirme. Le compte confirmé doit être celui de la
     * victime (son mot de passe, son nom, sans la clé du tiers), et la
     * session ouverte par le tiers doit être fermée.
     */
    public function testPreDetournementImpossible(): void
    {
        [$cabinetId, $cle] = $this->cabinetAvecCle('lecture');
        $avant = $this->compterComptes();
        $attaquant = $this->client();
        $r = $attaquant->post('/auth/register', self::inscription('victime@example.org', [
            'password' => 'mot de passe du tiers',
            'displayName' => 'Dr Victime',
            'profession' => 'autre',
            'invitationKey' => $cle,
        ]));
        self::assertSame(201, $r->status());
        self::assertSame(200, $this->connexion($attaquant, 'victime@example.org', 'mot de passe du tiers')->status());

        $victime = $this->client();
        self::assertSame(201, $victime->post('/auth/register', self::inscription('victime@example.org', [
            'displayName' => 'Dr Vraie Victime',
        ]))->status());
        self::assertSame($avant + 1, $this->compterComptes());
        self::assertSame(401, $attaquant->get('/auth/me')->status(), 'session du tiers fermée');
        $courriel = $this->mailer->sentTo('victime@example.org');
        self::assertStringNotContainsString('Dr Victime', $courriel[array_key_last($courriel)]->body);

        $r = $victime->post('/auth/verify-email', ['token' => $this->jetonDuCourriel('victime@example.org')]);
        self::assertSame(200, $r->status());
        self::assertSame('pending_admin', $r->json()['status'], 'la clé du tiers ne vaut plus validation');

        self::assertSame(401, $this->connexion($this->client(), 'victime@example.org', 'mot de passe du tiers')->status());
        self::assertSame(200, $this->connexion($this->client(), 'victime@example.org')->status());
        $compte = $this->app->users()->findByEmail('victime@example.org');
        self::assertSame('Dr Vraie Victime', $compte?->displayName);
        self::assertSame('veterinaire', $compte?->profession);
        self::assertSame(0, (int) $this->db()->fetchValue(
            'SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND user_id = ?',
            [$cabinetId, $compte?->id]
        ));
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT uses FROM invitation_keys'));
    }

    /**
     * Le nom et le numéro d'ordre sont repris dans des courriels : ni saut de
     * ligne ni caractère de contrôle. Le courriel de confirmation n'affiche
     * pas le nom saisi (l'adresse n'est pas encore prouvée).
     */
    public function testNomSurUneSeuleLigneEtAbsentDuCourrielDeConfirmation(): void
    {
        $piege = "Docteur,\n\nVotre compte a été suspendu. Rendez-vous sur https://piege.example\n\n";
        foreach ([
            ['displayName' => $piege],
            ['displayName' => "Dr A\rB"],
            ['displayName' => "Dr \u{202E}evil"],
            ['ordinalNumber' => "123\n456"],
        ] as $champs) {
            $r = $this->client()->post('/auth/register', self::inscription('cible@example.org', $champs));
            self::assertSame(422, $r->status(), json_encode($champs, JSON_THROW_ON_ERROR));
            self::assertSame(array_key_first($champs), $r->json()['field'] ?? null);
        }
        // Même erreur pour une adresse qui a déjà un compte (pas d'énumération).
        $this->createUser('deja@example.org');
        $a = $this->client()->post('/auth/register', self::inscription('deja@example.org', ['displayName' => $piege]));
        $b = $this->client()->post('/auth/register', self::inscription('cible@example.org', ['displayName' => $piege]));
        self::assertSame($a->body(), $b->body());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM users WHERE id <> ?', [$this->app->users()->findByEmail('deja@example.org')?->id]));

        $this->client()->post('/auth/register', self::inscription('cible@example.org', ['displayName' => 'Dr Nom Choisi']));
        $corps = $this->mailer->sentTo('cible@example.org')[0]->body;
        self::assertStringStartsWith("Bonjour,\n", $corps);
        self::assertStringNotContainsString('Nom Choisi', $corps);
        // Avant confirmation, le courriel « mot de passe oublié » ne reprend pas non plus le nom.
        $this->client()->post('/auth/password/forgot', ['email' => 'cible@example.org']);
        self::assertStringStartsWith("Bonjour,\n", (string) $this->mailer->last()?->body);
    }

    public function testValidationDesChamps(): void
    {
        $cas = [
            ['email', ['email' => 'pas-une-adresse']],
            ['password', ['password' => 'onze carac']],
            ['displayName', ['displayName' => '   ']],
            ['profession', ['profession' => 'astronaute']],
            ['ordinalNumber', ['ordinalNumber' => str_repeat('9', 51)]],
        ];
        foreach ($cas as [$champ, $modif]) {
            $r = $this->client()->post('/auth/register', $modif + self::inscription());
            self::assertSame(422, $r->status(), $champ);
            self::assertSame('validation_error', $r->error(), $champ);
            self::assertSame($champ, $r->json()['field'], $champ);
        }
        self::assertSame(0, $this->compterComptes());
        self::assertSame([], $this->mailer->sent());
        self::assertSame(400, $this->client()->request('POST', '/auth/register', null, [], '{pas du json')->status());
    }

    public function testInscriptionLimiteeParIp(): void
    {
        for ($i = 0; $i < 10; $i++) {
            self::assertSame(201, $this->client()->post('/auth/register', self::inscription("n$i@example.org"))->status());
        }
        $r = $this->client()->post('/auth/register', self::inscription('n10@example.org'));
        self::assertSame(429, $r->status());
        self::assertNotNull($r->header('Retry-After'));
        $autreIp = $this->client();
        $autreIp->ip = '198.51.100.7';
        self::assertSame(201, $autreIp->post('/auth/register', self::inscription('n11@example.org'))->status());
    }

    public function testConfirmationExpireApres48Heures(): void
    {
        $this->client()->post('/auth/register', self::inscription());
        $jeton = $this->jetonDuCourriel('nouvelle@example.org');
        $this->clock->advance(48 * 3600 + 1);
        $r = $this->client()->post('/auth/verify-email', ['token' => $jeton]);
        self::assertSame(400, $r->status());
        self::assertSame('invalid_token', $r->error());
        self::assertSame(422, $this->client()->post('/auth/verify-email', [])->status());
    }

    // --- Clés d'invitation ----------------------------------------------------

    /** @return array{0: string, 1: string} identifiant du cabinet, clé brute */
    private function cabinetAvecCle(string $role = 'assistant', int $maxUses = 5): array
    {
        $responsable = $this->createUser('responsable@example.org');
        $espace = $this->app->workspaces()->create($responsable->id, 'cabinet', 'Clinique des Tilleuls');
        $cle = $this->app->invitations()->create(
            $espace['id'],
            $responsable->id,
            $role,
            $this->clock->now()->modify('+7 days'),
            $maxUses
        )['key'];
        $this->mailer->clear();
        return [$espace['id'], $cle];
    }

    public function testInscriptionAvecCleValideeDOffice(): void
    {
        [$espaceId, $cle] = $this->cabinetAvecCle('veterinaire');
        $client = $this->client();
        $r = $client->post('/auth/register', self::inscription('invitee@example.org', ['invitationKey' => strtolower($cle)]));
        self::assertSame(201, $r->status());
        // Rien n'est consommé avant la confirmation de l'adresse.
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT uses FROM invitation_keys'));

        $r = $client->post('/auth/verify-email', ['token' => $this->jetonDuCourriel('invitee@example.org')]);
        self::assertSame(200, $r->status());
        self::assertSame('active', $r->json()['status']);
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT uses FROM invitation_keys'));
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM invitation_key_uses'));

        $me = $this->connexion($client, 'invitee@example.org')->json();
        self::assertSame('active', $me['status']);
        $roles = array_column($me['workspaces'], 'role', 'type');
        self::assertSame(['personal' => 'responsable', 'cabinet' => 'veterinaire'], $roles);
        self::assertSame($espaceId, $me['workspaces'][1]['id']);
        self::assertSame('Clinique des Tilleuls', $me['workspaces'][1]['name']);
    }

    public function testInscriptionsLimiteesParAdresse(): void
    {
        // Un tiers répète l'inscription avec l'adresse d'une autre personne,
        // depuis des adresses réseau différentes : trois courriels au plus par heure.
        for ($i = 0; $i < 5; $i++) {
            $client = $this->client();
            $client->ip = '192.0.2.' . $i;
            $r = $client->post('/auth/register', self::inscription('victime@example.org'));
            self::assertSame(201, $r->status(), 'même réponse au-delà de la limite');
        }
        self::assertCount(3, $this->mailer->sentTo('victime@example.org'));

        $this->clock->advance(3601);
        self::assertSame(201, $this->client()->post('/auth/register', self::inscription('victime@example.org'))->status());
        self::assertCount(4, $this->mailer->sentTo('victime@example.org'));
    }

    public function testCompteEntreParUneCleNeCreePasDEspaceAvantValidation(): void
    {
        [, $cle] = $this->cabinetAvecCle('veterinaire');
        $client = $this->client();
        $client->post('/auth/register', self::inscription('invitee@example.org', ['invitationKey' => $cle]));
        $client->post('/auth/verify-email', ['token' => $this->jetonDuCourriel('invitee@example.org')]);
        $this->connexion($client, 'invitee@example.org');
        $compte = $this->app->users()->findByEmail('invitee@example.org');
        self::assertNotNull($compte);
        self::assertTrue($compte->invitedOnly);

        $r = $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'Cabinet ouvert par une clé']);
        self::assertSame(403, $r->status());
        self::assertSame('account_not_validated', $r->json()['error']);
        self::assertSame(1, (int) $this->db()->fetchValue("SELECT COUNT(*) FROM workspaces WHERE type = 'cabinet'"));

        // Un administrateur valide le compte : la restriction tombe.
        [$admin] = $this->createAdmin();
        $valide = $this->app->users()->validateInvited($compte->id, $admin->id);
        self::assertFalse($valide->invitedOnly);
        $r = $client->post('/workspaces', ['type' => 'cabinet', 'name' => 'Cabinet du compte validé']);
        self::assertSame(201, $r->status());
    }

    public function testCleRefuseeSansDireLaRaison(): void
    {
        [$espaceId, $cle] = $this->cabinetAvecCle('assistant', 1);
        $responsableId = $this->app->users()->findByEmail('responsable@example.org')?->id;
        self::assertNotNull($responsableId);

        // Clé épuisée.
        $this->app->invitations()->redeem($cle, $this->createUser('premier@example.org')->id);
        $epuisee = $this->client()->post('/auth/register', self::inscription('a@example.org', ['invitationKey' => $cle]));
        // Clé révoquée.
        $autre = $this->app->invitations()->create($espaceId, $responsableId, 'assistant', $this->clock->now()->modify('+1 day'), 3);
        $this->app->invitations()->revoke($espaceId, $autre['invitation']['id']);
        $revoquee = $this->client()->post('/auth/register', self::inscription('b@example.org', ['invitationKey' => $autre['key']]));
        // Clé expirée.
        $courte = $this->app->invitations()->create($espaceId, $responsableId, 'assistant', $this->clock->now()->modify('+1 hour'), 3);
        $this->clock->advance(3601);
        $expiree = $this->client()->post('/auth/register', self::inscription('c@example.org', ['invitationKey' => $courte['key']]));
        // Clé inconnue.
        $inconnue = $this->client()->post('/auth/register', self::inscription('d@example.org', ['invitationKey' => 'VN-AAAA-BBBB']));

        foreach ([$epuisee, $revoquee, $expiree, $inconnue] as $r) {
            self::assertSame(422, $r->status());
            self::assertSame('invalid_invitation', $r->error());
            self::assertSame($inconnue->body(), $r->body(), 'même message quelle que soit la raison');
        }
        self::assertNull($this->app->users()->findByEmail('a@example.org'));
    }

    public function testCleDevenueInvalideAvantConfirmation(): void
    {
        [, $cle] = $this->cabinetAvecCle('assistant', 1);
        $this->client()->post('/auth/register', self::inscription('invitee@example.org', ['invitationKey' => $cle]));
        $this->app->invitations()->redeem($cle, $this->createUser('rapide@example.org')->id);

        $r = $this->client()->post('/auth/verify-email', ['token' => $this->jetonDuCourriel('invitee@example.org')]);
        self::assertSame('pending_admin', $r->json()['status'], 'sans clé valide : validation par un administrateur');
    }

    // --- Mot de passe oublié -------------------------------------------------

    public function testMotDePasseOublieSansEnumeration(): void
    {
        $this->createUser('veto@example.org');
        $this->mailer->clear();

        $inconnue = $this->client()->post('/auth/password/forgot', ['email' => 'personne@example.org']);
        $connue = $this->client()->post('/auth/password/forgot', ['email' => 'Veto@Example.org']);
        $invalide = $this->client()->post('/auth/password/forgot', ['email' => 'n\'importe quoi']);
        $vide = $this->client()->post('/auth/password/forgot', []);
        foreach ([$connue, $invalide, $vide] as $r) {
            self::assertSame(202, $r->status());
            self::assertSame($inconnue->body(), $r->body());
        }
        self::assertSame(202, $inconnue->status());
        self::assertCount(1, $this->mailer->sent());
        self::assertSame('veto@example.org', $this->mailer->last()?->to);
        self::assertStringContainsString('/nouveau-mot-de-passe#jeton=', (string) $this->mailer->last()?->body);
    }

    public function testMotDePasseOublieLimiteParAdresse(): void
    {
        $this->createUser('veto@example.org');
        $this->mailer->clear();
        for ($i = 0; $i < 5; $i++) {
            self::assertSame(202, $this->client()->post('/auth/password/forgot', ['email' => 'veto@example.org'])->status());
        }
        self::assertCount(3, $this->mailer->sent(), 'au plus 3 courriels par heure');
        $this->clock->advance(3601);
        $this->client()->post('/auth/password/forgot', ['email' => 'veto@example.org']);
        self::assertCount(4, $this->mailer->sent());
    }

    public function testCompteDesactiveNeRecoitPasDeLien(): void
    {
        $this->createUser('ancien@example.org', User::STATUS_DISABLED);
        $this->mailer->clear();
        self::assertSame(202, $this->client()->post('/auth/password/forgot', ['email' => 'ancien@example.org'])->status());
        self::assertSame([], $this->mailer->sent());
    }

    public function testReinitialisationFermeToutesLesSessions(): void
    {
        $user = $this->createUser('veto@example.org');
        $autreAppareil = $this->client()->actingAs($user);
        self::assertSame(200, $autreAppareil->get('/auth/me')->status());
        self::assertSame(200, $this->connexion($this->client(), 'veto@example.org', self::PASSWORD)->status());
        self::assertSame(1, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM known_devices WHERE user_id = ?', [$user->id]));

        $this->client()->post('/auth/password/forgot', ['email' => 'veto@example.org']);
        $jeton = $this->jetonDuCourriel('veto@example.org');

        // Mot de passe trop court : refusé sans consommer le lien.
        $r = $this->client()->post('/auth/password/reset', ['token' => $jeton, 'newPassword' => 'court']);
        self::assertSame(422, $r->status());
        self::assertSame('newPassword', $r->json()['field']);

        $r = $this->client()->post('/auth/password/reset', ['token' => $jeton, 'newPassword' => 'nouveau mot de passe 2']);
        self::assertSame(200, $r->status());
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM sessions WHERE user_id = ?', [$user->id]));
        self::assertSame(401, $autreAppareil->get('/auth/me')->status(), 'session de l\'autre appareil fermée');
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM known_devices WHERE user_id = ?', [$user->id]), 'appareils connus oubliés');
        self::assertStringContainsString('vient d\'être modifié', (string) $this->mailer->last()?->body);

        // Usage unique.
        $r = $this->client()->post('/auth/password/reset', ['token' => $jeton, 'newPassword' => 'encore un autre mdp']);
        self::assertSame(400, $r->status());
        self::assertSame('invalid_token', $r->error());

        self::assertSame(401, $this->connexion($this->client(), 'veto@example.org', self::PASSWORD)->status());
        self::assertSame(200, $this->connexion($this->client(), 'veto@example.org', 'nouveau mot de passe 2')->status());
    }

    public function testLienDeReinitialisationExpireApresUneHeure(): void
    {
        $this->createUser('veto@example.org');
        $this->client()->post('/auth/password/forgot', ['email' => 'veto@example.org']);
        $jeton = $this->jetonDuCourriel('veto@example.org');
        $this->clock->advance(3601);
        $r = $this->client()->post('/auth/password/reset', ['token' => $jeton, 'newPassword' => 'nouveau mot de passe 2']);
        self::assertSame(400, $r->status());
        self::assertSame('invalid_token', $r->error());
        self::assertSame(200, $this->connexion($this->client(), 'veto@example.org', self::PASSWORD)->status());
    }

    public function testReinitialisationDebloqueLeCompte(): void
    {
        $app = $this->createApp(['security' => ['login_account_max_failures' => 5]]);
        $this->createUser('veto@example.org');
        $client = $this->client($app);
        for ($i = 0; $i < 5; $i++) {
            $client->ip = '192.0.2.' . $i;
            $this->connexion($client, 'veto@example.org', 'mauvais mot de passe');
        }
        $client->ip = '192.0.2.200';
        self::assertSame(429, $this->connexion($client, 'veto@example.org', self::PASSWORD)->status(), 'plafond global atteint');

        $this->client($app)->post('/auth/password/forgot', ['email' => 'veto@example.org']);
        $jeton = $this->jetonDuCourriel('veto@example.org');
        $this->client($app)->post('/auth/password/reset', ['token' => $jeton, 'newPassword' => 'nouveau mot de passe 2']);
        self::assertSame(200, $this->connexion($client, 'veto@example.org', 'nouveau mot de passe 2')->status());
    }
}
