<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Http\ApiException;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\Tests\Support\PdoJournal;
use VetNutri\User\User;

/**
 * Règle « jamais zéro administrateur actif » face aux transactions
 * simultanées, et ordre de prise des verrous.
 */
final class AdminConcurrenceTest extends IntegrationTestCase
{
    /**
     * A rétrograde B pendant que B rétrograde A. Séquence rejouée avec deux
     * connexions : la transaction 1 lit d'abord la cible par une lecture
     * ordinaire (ce qui fige son instantané, REPEATABLE READ), la
     * transaction 2 rétrograde A et valide, puis la transaction 1 rétrograde
     * B. Elle doit voir qu'il ne reste que B et refuser.
     */
    public function testDeuxRetrogradationsSimultaneesLaissentUnAdministrateur(): void
    {
        [$a] = $this->createAdmin('a@example.org');
        [$b] = $this->createAdmin('b@example.org');
        $autre = $this->createApp([], $this->nouvelleConnexion());

        try {
            $this->app->db()->transaction(function () use ($a, $b, $autre): void {
                self::assertSame(User::ROLE_ADMIN, $this->app->users()->requireById($b->id)->role);
                $autre->users()->setRole($a->id, User::ROLE_USER);
                $this->app->users()->setRole($b->id, User::ROLE_USER);
            });
            self::fail('409 last_admin attendu');
        } catch (ApiException $e) {
            self::assertSame(409, $e->status());
            self::assertSame('last_admin', $e->errorCode());
        }
        self::assertSame(1, $this->app->users()->countActiveAdmins());
        self::assertSame(User::ROLE_ADMIN, $this->app->users()->requireById($b->id)->role);
    }

    /** Même scénario pour une désactivation après une rétrogradation concurrente. */
    public function testRetrogradationEtDesactivationSimultanees(): void
    {
        [$a] = $this->createAdmin('a@example.org');
        [$b] = $this->createAdmin('b@example.org');
        $autre = $this->createApp([], $this->nouvelleConnexion());

        try {
            $this->app->db()->transaction(function () use ($a, $b, $autre): void {
                $this->app->users()->countActiveAdmins();
                $autre->users()->setRole($a->id, User::ROLE_USER);
                $this->app->users()->disable($b->id);
            });
            self::fail('409 last_admin attendu');
        } catch (ApiException $e) {
            self::assertSame('last_admin', $e->errorCode());
        }
        self::assertSame(1, $this->app->users()->countActiveAdmins());
    }

    /**
     * La route de rétrogradation ne fait aucune lecture ordinaire de la
     * cible avant les verrous (elle figerait l'instantané).
     */
    public function testRouteRoleVerrouilleAvantDeLire(): void
    {
        [$a] = $this->createAdmin('a@example.org');
        [$b] = $this->createAdmin('b@example.org');
        [$journal, $app] = $this->appJournalisee();
        $client = $this->client($app)->actingAs($a, totpVerified: true);
        $journal->requetes = [];

        self::assertSame(200, $client->post("/admin/users/{$b->id}/role", ['role' => 'user'])->status());
        $dansTransaction = $this->requetesSurUsersApresSession($journal->requetes);
        self::assertNotEmpty($dansTransaction);
        self::assertStringContainsString("role = 'admin' FOR UPDATE", $dansTransaction[0], 'première lecture de users : verrou des administrateurs');
    }

    /**
     * Deux désactivations simultanées d'administrateurs : chaque transaction
     * doit verrouiller les administrateurs AVANT la cible (même ordre que la
     * rétrogradation), sinon les verrous se croisent (interblocage, 500).
     */
    public function testDesactivationVerrouilleLesAdministrateursAvantLaCible(): void
    {
        [$a] = $this->createAdmin('a@example.org');
        [$b] = $this->createAdmin('b@example.org');
        $this->createAdmin('c@example.org');
        [$journal, $app] = $this->appJournalisee();
        $client = $this->client($app)->actingAs($a, totpVerified: true);
        $journal->requetes = [];

        $r = $client->post("/admin/users/{$b->id}/disable");
        self::assertSame(200, $r->status());
        self::assertSame(User::STATUS_DISABLED, $r->json()['user']['status']);
        $verrous = array_values(array_filter($journal->requetes, static fn (string $q): bool => str_contains($q, 'FOR UPDATE')));
        self::assertNotEmpty($verrous);
        self::assertStringContainsString("role = 'admin' FOR UPDATE", $verrous[0], implode("\n", $verrous));

        $entree = $this->app->adminLog()->list()[0];
        self::assertSame('user_disable', $entree['action']);
        self::assertSame(['from' => 'active', 'to' => 'disabled'], $entree['details']);
        self::assertSame(404, $client->post('/admin/users/00000000-0000-4000-8000-000000000000/disable')->status());
    }

    /** @return array{0: PdoJournal, 1: \VetNutri\App} */
    private function appJournalisee(): array
    {
        $c = self::parametresConnexion();
        $journal = new PdoJournal($c['dsn'], $c['user'], $c['password'], self::OPTIONS_PDO);
        return [$journal, $this->createApp([], $this->nouvelleConnexion($journal))];
    }

    /**
     * Requêtes sur la table users après la reprise de session (Kernel), c'est-à-dire celles de la route.
     *
     * @param list<string> $requetes
     * @return list<string>
     */
    private function requetesSurUsersApresSession(array $requetes): array
    {
        $resultat = [];
        $session = false;
        foreach ($requetes as $q) {
            if (!$session) {
                $session = str_contains($q, 'FROM users WHERE id = ?') && !str_contains($q, 'FOR UPDATE');
                continue;
            }
            if (str_contains($q, 'FROM users')) {
                $resultat[] = $q;
            }
        }
        return $resultat;
    }
}
