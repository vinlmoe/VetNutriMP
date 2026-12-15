<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

/**
 * Domaines d'adresse validés automatiquement (migration 0022, User\AutoValidatedDomains) : une
 * inscription d'un de ces domaines (ou d'un sous-domaine) est active dès la confirmation de son
 * adresse ; les autres attendent toujours un administrateur.
 */
final class DomainesValidesTest extends IntegrationTestCase
{
    public function testListeTenueParLesAdministrateursEtValidationALaConfirmation(): void
    {
        [$admin] = $this->createAdmin();
        $client = $this->client()->actingAs($admin, totpVerified: true);

        // Saisie normalisée ; domaine invalide ou messagerie ouverte à tous refusés
        $r = $client->post('/admin/auto-domains', ['domain' => ' @VetAgro-Sup.FR. ', 'note' => 'École de Lyon']);
        self::assertSame(200, $r->status());
        self::assertSame(['vetagro-sup.fr'], array_column($r->json()['domains'], 'domain'));
        self::assertSame('École de Lyon', $r->json()['domains'][0]['note']);
        self::assertSame(422, $client->post('/admin/auto-domains', ['domain' => 'pas un domaine'])->status());
        self::assertSame(422, $client->post('/admin/auto-domains', ['domain' => 'gmail.com'])->status());
        self::assertSame('auto_domain_add', $this->app->adminLog()->list()[0]['action']);

        // Un compte non administrateur n'y a pas accès
        $autre = $this->createUser('dr@example.org', User::STATUS_ACTIVE);
        self::assertSame(403, $this->client()->actingAs($autre)->get('/admin/auto-domains')->status());

        $users = $this->app->users();
        $ecole = $this->createUser('prenom.nom@vetagro-sup.fr', User::STATUS_PENDING_EMAIL);
        $etudiant = $this->createUser('e1@etu.vetagro-sup.fr', User::STATUS_PENDING_EMAIL);
        $voisin = $this->createUser('x@faux-vetagro-sup.fr', User::STATUS_PENDING_EMAIL);
        $ailleurs = $this->createUser('y@example.org', User::STATUS_PENDING_EMAIL);

        self::assertSame(User::STATUS_ACTIVE, $users->confirmEmail($ecole->id)->status);
        self::assertSame(User::STATUS_ACTIVE, $users->confirmEmail($etudiant->id)->status, 'sous-domaine');
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($voisin->id)->status, 'domaine entier seulement');
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($ailleurs->id)->status);
        self::assertNotNull($this->app->workspaces()->personalWorkspaceId($ecole->id), 'espace personnel créé');

        $journal = $this->app->adminLog()->list();
        self::assertSame('user_auto_validate', $journal[0]['action']);
        self::assertSame($etudiant->id, $journal[0]['targetId']);
        self::assertSame(['domain' => 'vetagro-sup.fr'], $journal[0]['details']);

        // Retiré : les inscriptions suivantes attendent de nouveau
        $r = $client->delete('/admin/auto-domains/vetagro-sup.fr');
        self::assertSame(200, $r->status());
        self::assertSame([], $r->json()['domains']);
        self::assertSame(404, $client->delete('/admin/auto-domains/vetagro-sup.fr')->status());
        $apres = $this->createUser('z@vetagro-sup.fr', User::STATUS_PENDING_EMAIL);
        self::assertSame(User::STATUS_PENDING_ADMIN, $users->confirmEmail($apres->id)->status);
    }
}
