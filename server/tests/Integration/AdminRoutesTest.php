<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\Totp;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * Routes /admin/* : validation et refus des comptes, rôles de site,
 * désactivation, journal, accès réservé aux administrateurs validés par TOTP.
 */
final class AdminRoutesTest extends IntegrationTestCase
{
    public function testValidationDUnCompteEnAttente(): void
    {
        [$admin] = $this->createAdmin();
        $enAttente = $this->createUser('attente@example.org', User::STATUS_PENDING_ADMIN, 'Dr Alix Durand');
        $client = $this->client()->actingAs($admin, totpVerified: true);

        $r = $client->get('/admin/accounts?status=pending_admin');
        self::assertSame(200, $r->status());
        self::assertSame([$enAttente->id], array_column($r->json()['accounts'], 'id'));
        self::assertSame('attente@example.org', $r->json()['accounts'][0]['email'], 'adresse déchiffrée pour l\'administrateur');
        self::assertArrayNotHasKey('passwordHash', $r->json()['accounts'][0]);
        self::assertSame(200, $client->get('/admin/accounts')->status(), 'pending_admin par défaut');
        self::assertSame(422, $client->get('/admin/accounts?status=inconnu')->status());

        $this->mailer->clear();
        $r = $client->post("/admin/accounts/{$enAttente->id}/validate");
        self::assertSame(200, $r->status());
        self::assertSame(User::STATUS_ACTIVE, $r->json()['account']['status']);
        self::assertNotNull($this->app->workspaces()->personalWorkspaceId($enAttente->id), 'espace personnel créé');

        $courriels = $this->mailer->sentTo('attente@example.org');
        self::assertCount(1, $courriels);
        self::assertStringContainsString('validé', $courriels[0]->subject);
        self::assertStringContainsString('Dr Alix Durand', $courriels[0]->body);

        $journal = $this->app->adminLog()->list();
        self::assertSame('account_validate', $journal[0]['action']);
        self::assertSame($admin->id, $journal[0]['adminId']);
        self::assertSame($enAttente->id, $journal[0]['targetId']);
        self::assertSame(['from' => 'pending_admin', 'to' => 'active'], $journal[0]['details']);

        // Déjà actif : rien à valider.
        $r = $client->post("/admin/accounts/{$enAttente->id}/validate");
        self::assertSame(409, $r->status());
        self::assertSame('invalid_status_transition', $r->error());
    }

    /**
     * Double authentification activée par un tiers (session volée) ou
     * application perdue : un administrateur la réinitialise, action tracée.
     */
    public function testReinitialisationDeLaDoubleAuthentification(): void
    {
        [$admin] = $this->createAdmin();
        $user = $this->createUser('veto@example.org');
        $secret = $this->app->twoFactor()->setup($user->id, 'veto@example.org')['secret'];
        $this->app->twoFactor()->confirm($user->id, Totp::code($secret, $this->clock->now()->getTimestamp()));
        $session = $this->client()->actingAs($user);
        $client = $this->client()->actingAs($admin, totpVerified: true);
        $this->mailer->clear();

        $r = $client->post("/admin/users/{$user->id}/totp/reset");
        self::assertSame(200, $r->status());
        self::assertFalse($r->json()['user']['totpEnabled']);
        self::assertFalse($this->app->twoFactor()->isEnabled($user->id));
        self::assertSame(401, $session->get('/auth/me')->status(), 'sessions du compte fermées');
        self::assertSame(200, $this->client()->post('/auth/login', ['email' => 'veto@example.org', 'password' => self::PASSWORD])->status());
        self::assertStringContainsString('réinitialisée', $this->mailer->sentTo('veto@example.org')[0]->subject);
        $entree = $this->app->adminLog()->list()[0];
        self::assertSame('user_totp_reset', $entree['action']);
        self::assertSame($user->id, $entree['targetId']);

        $r = $client->post("/admin/users/{$user->id}/totp/reset");
        self::assertSame(409, $r->status());
        self::assertSame('totp_not_enabled', $r->error());
        $r = $client->post("/admin/users/{$admin->id}/totp/reset");
        self::assertSame(403, $r->status());
        self::assertSame('totp_required_for_admin', $r->error());
        self::assertSame(404, $client->post('/admin/users/00000000-0000-4000-8000-000000000000/totp/reset')->status());
        self::assertSame(403, $this->client()->actingAs($user)->post("/admin/users/{$user->id}/totp/reset")->status());
    }

    public function testCompteSansAdresseConfirmeeOuInconnuNonValidable(): void
    {
        [$admin] = $this->createAdmin();
        $nonConfirme = $this->createUser('nc@example.org', User::STATUS_PENDING_EMAIL);
        $client = $this->client()->actingAs($admin, totpVerified: true);

        $r = $client->post("/admin/accounts/{$nonConfirme->id}/validate");
        self::assertSame(409, $r->status());
        self::assertSame(User::STATUS_PENDING_EMAIL, $this->app->users()->requireById($nonConfirme->id)->status);

        // À la demande expresse de l'administrateur (courriel jamais reçu) : compte actif, avec
        // son espace personnel ; l'adresse reste notée non confirmée et le courriel ne nomme personne.
        $r = $client->post("/admin/accounts/{$nonConfirme->id}/validate", ['withoutEmail' => true]);
        self::assertSame(200, $r->status());
        self::assertSame(User::STATUS_ACTIVE, $r->json()['account']['status']);
        self::assertNull($r->json()['account']['emailVerifiedAt']);
        $valide = $this->app->users()->requireById($nonConfirme->id);
        self::assertTrue($valide->isActive());
        self::assertFalse($valide->invitedOnly);
        $courriel = $this->mailer->last();
        self::assertNotNull($courriel);
        self::assertSame('nc@example.org', $courriel->to);
        self::assertStringNotContainsString($valide->displayName, $courriel->body);
        $journal = $this->app->adminLog()->list()[0];
        self::assertSame('account_validate', $journal['action']);
        self::assertSame(['from' => 'pending_email', 'to' => 'active', 'emailConfirmed' => false], $journal['details']);
        // Une seconde fois : rien à valider.
        self::assertSame(409, $client->post("/admin/accounts/{$nonConfirme->id}/validate", ['withoutEmail' => true])->status());

        $r = $client->post('/admin/accounts/00000000-0000-4000-8000-000000000000/validate');
        self::assertSame(404, $r->status());
        self::assertSame('user_not_found', $r->error());
        self::assertSame(404, $client->post('/admin/accounts/pas-un-uuid/validate')->status());
        self::assertCount(1, $this->app->adminLog()->list(), 'aucune trace pour une action refusée : seule la validation faite est au journal');
    }

    public function testReactivationDUnCompteDesactive(): void
    {
        [$admin] = $this->createAdmin();
        $desactive = $this->createUser('d@example.org', User::STATUS_DISABLED);
        $r = $this->client()->actingAs($admin, totpVerified: true)->post("/admin/accounts/{$desactive->id}/validate");
        self::assertSame(200, $r->status());
        self::assertSame(User::STATUS_ACTIVE, $r->json()['account']['status']);
        self::assertSame(['from' => 'disabled', 'to' => 'active'], $this->app->adminLog()->list()[0]['details']);
    }

    public function testRefusAvecMotifEnvoyeParCourriel(): void
    {
        [$admin] = $this->createAdmin();
        $enAttente = $this->createUser('refus@example.org', User::STATUS_PENDING_ADMIN);
        $sonClient = $this->client()->actingAs($enAttente);
        $client = $this->client()->actingAs($admin, totpVerified: true);

        $r = $client->post("/admin/accounts/{$enAttente->id}/refuse", []);
        self::assertSame(422, $r->status());
        self::assertSame('reason', $r->json()['field']);

        $this->mailer->clear();
        $motif = 'Numéro d\'ordre introuvable au tableau';
        $r = $client->post("/admin/accounts/{$enAttente->id}/refuse", ['reason' => $motif]);
        self::assertSame(200, $r->status());
        self::assertSame(User::STATUS_REFUSED, $r->json()['account']['status']);
        self::assertSame($motif, $this->app->users()->statusReason($enAttente->id));

        $courriels = $this->mailer->sentTo('refus@example.org');
        self::assertCount(1, $courriels);
        self::assertStringContainsString($motif, $courriels[0]->body);

        $journal = $this->app->adminLog()->list();
        self::assertSame('account_refuse', $journal[0]['action']);
        $brut = (string) $this->db()->fetchValue('SELECT details FROM admin_log WHERE id = ?', [$journal[0]['id']]);
        self::assertStringNotContainsString('tableau', $brut, 'le motif n\'est pas journalisé');
        self::assertStringNotContainsString('refus@example.org', $brut);

        // Les sessions du compte refusé sont fermées.
        self::assertSame(401, $sonClient->get('/workspaces')->status());

        // Un compte actif ne se « refuse » pas.
        $actif = $this->createUser('actif@example.org');
        self::assertSame(409, $client->post("/admin/accounts/{$actif->id}/refuse", ['reason' => 'x'])->status());
    }

    public function testRoleAdminExigeLaDoubleAuthentification(): void
    {
        [$admin] = $this->createAdmin();
        $sansTotp = $this->createUser('u@example.org');
        $client = $this->client()->actingAs($admin, totpVerified: true);

        $r = $client->post("/admin/users/{$sansTotp->id}/role", ['role' => 'admin']);
        self::assertSame(409, $r->status());
        self::assertSame('totp_required', $r->error());
        self::assertSame(User::ROLE_USER, $this->app->users()->requireById($sansTotp->id)->role);

        $secret = $this->app->twoFactor()->setup($sansTotp->id, 'u@example.org')['secret'];
        $this->app->twoFactor()->confirm($sansTotp->id, Totp::code($secret, $this->clock->now()->getTimestamp()));
        $r = $client->post("/admin/users/{$sansTotp->id}/role", ['role' => 'admin']);
        self::assertSame(200, $r->status());
        self::assertSame('admin', $r->json()['user']['role']);
        self::assertSame(['from' => 'user', 'to' => 'admin'], $this->app->adminLog()->list()[0]['details']);

        self::assertSame(422, $client->post("/admin/users/{$sansTotp->id}/role", ['role' => 'superadmin'])->status());

        // Rôle inchangé : pas de nouvelle entrée au journal.
        $client->post("/admin/users/{$sansTotp->id}/role", ['role' => 'admin']);
        self::assertCount(1, $this->app->adminLog()->list());
    }

    public function testDernierAdministrateurConserve(): void
    {
        [$admin] = $this->createAdmin();
        $client = $this->client()->actingAs($admin, totpVerified: true);

        $r = $client->post("/admin/users/{$admin->id}/role", ['role' => 'user']);
        self::assertSame(409, $r->status());
        self::assertSame('last_admin', $r->error());

        $r = $client->post("/admin/users/{$admin->id}/disable");
        self::assertSame(409, $r->status());
        self::assertSame('last_admin', $r->error());
        self::assertSame([], $this->app->adminLog()->list());

        // Avec un second administrateur, le premier peut redevenir utilisateur.
        [$second] = $this->createAdmin('second@example.org');
        $r = $client->post("/admin/users/{$second->id}/role", ['role' => 'user']);
        self::assertSame(200, $r->status());
        self::assertSame('user', $r->json()['user']['role']);
    }

    public function testDesactivationFermeLesSessions(): void
    {
        [$admin] = $this->createAdmin();
        $cible = $this->createUser('cible@example.org');
        $sonClient = $this->client()->actingAs($cible);
        self::assertSame(200, $sonClient->get('/workspaces')->status());

        $r = $this->client()->actingAs($admin, totpVerified: true)->post("/admin/users/{$cible->id}/disable");
        self::assertSame(200, $r->status());
        self::assertSame(User::STATUS_DISABLED, $r->json()['user']['status']);
        self::assertSame(401, $sonClient->get('/workspaces')->status());
        self::assertSame('user_disable', $this->app->adminLog()->list()[0]['action']);
    }

    public function testAccesReserveAuxAdministrateursValidesParTotp(): void
    {
        [$admin] = $this->createAdmin();
        $utilisateur = $this->createUser('u@example.org');
        $enAttente = $this->createUser('p@example.org', User::STATUS_PENDING_ADMIN);
        $routes = [
            ['GET', '/admin/accounts', null],
            ['POST', "/admin/accounts/{$enAttente->id}/validate", null],
            ['POST', "/admin/accounts/{$enAttente->id}/refuse", ['reason' => 'non']],
            ['POST', "/admin/users/{$utilisateur->id}/role", ['role' => 'admin']],
            ['POST', "/admin/users/{$utilisateur->id}/disable", null],
            ['GET', '/admin/log', null],
            ['GET', '/admin/invitations', null],
        ];
        $sansTotp = $this->client()->actingAs($admin, totpVerified: false);
        $simple = $this->client()->actingAs($utilisateur, totpVerified: true);
        $anonyme = $this->client();
        foreach ($routes as [$methode, $chemin, $corps]) {
            $r = $sansTotp->request($methode, $chemin, $corps);
            self::assertSame(403, $r->status(), "$methode $chemin sans TOTP");
            self::assertSame('admin_totp_required', $r->error());
            $r = $simple->request($methode, $chemin, $corps);
            self::assertSame(403, $r->status(), "$methode $chemin non admin");
            self::assertSame('admin_required', $r->error());
            self::assertSame(401, $anonyme->request($methode, $chemin, $corps)->status());
        }
        self::assertSame(User::STATUS_PENDING_ADMIN, $this->app->users()->requireById($enAttente->id)->status);
        self::assertSame(User::STATUS_ACTIVE, $this->app->users()->requireById($utilisateur->id)->status);
        self::assertSame([], $this->app->adminLog()->list());

        // Jeton anti-CSRF exigé même pour un administrateur.
        $r = $this->client()->actingAs($admin, totpVerified: true)->setCsrfToken(null)
            ->post("/admin/accounts/{$enAttente->id}/validate");
        self::assertSame(403, $r->status());
        self::assertSame('csrf_invalid', $r->error());
    }

    public function testJournalEtClesDInvitation(): void
    {
        [$admin] = $this->createAdmin();
        $responsable = $this->createUser('r@example.org');
        $invite = $this->createUser('i@example.org');
        $espace = $this->app->workspaces()->create($responsable->id, 'ecole', 'École vétérinaire');
        $cle = $this->app->invitations()->create(
            $espace['id'],
            $responsable->id,
            'lecture',
            $this->clock->now()->modify('+7 days'),
            30,
        );
        $this->app->invitations()->redeem($cle['key'], $invite->id);
        $client = $this->client()->actingAs($admin, totpVerified: true);

        $r = $client->get('/admin/invitations');
        self::assertSame(200, $r->status());
        $cles = $r->json()['invitations'];
        self::assertCount(1, $cles);
        self::assertSame(1, $cles[0]['uses']);
        self::assertSame([$invite->id], array_column($cles[0]['usedBy'], 'userId'));
        self::assertSame('École vétérinaire', $cles[0]['workspace']['name']);
        self::assertStringNotContainsString($cle['key'], $r->body(), 'la clé brute n\'est jamais relue');

        $enAttente = $this->createUser('p1@example.org', User::STATUS_PENDING_ADMIN);
        $autre = $this->createUser('p2@example.org', User::STATUS_PENDING_ADMIN);
        $client->post("/admin/accounts/{$enAttente->id}/validate");
        $client->post("/admin/accounts/{$autre->id}/refuse", ['reason' => 'Doublon']);

        $r = $client->get('/admin/log');
        self::assertSame(200, $r->status());
        self::assertSame(['account_refuse', 'account_validate'], array_column($r->json()['entries'], 'action'));
        $r = $client->get('/admin/log?limit=1');
        self::assertCount(1, $r->json()['entries']);
        $r = $client->get('/admin/log?before=' . $r->json()['entries'][0]['id']);
        self::assertSame(['account_validate'], array_column($r->json()['entries'], 'action'));
        self::assertSame(422, $client->get('/admin/log?limit=abc')->status());
    }
}
