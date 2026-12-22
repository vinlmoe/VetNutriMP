<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\OneTimeTokens;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

final class AdminLogEtPurgeTest extends IntegrationTestCase
{
    public function testJournalDAdministration(): void
    {
        [$admin] = $this->createAdmin();
        $cible = $this->createUser('u@example.org');
        $journal = $this->app->adminLog();
        $journal->record($admin->id, 'account.validate', 'user', $cible->id);
        $this->clock->advance(10);
        $journal->record($admin->id, 'user.role', 'user', $cible->id, ['from' => 'user', 'to' => 'admin']);

        $entrees = $journal->list();
        self::assertCount(2, $entrees);
        self::assertSame('user.role', $entrees[0]['action']);
        self::assertSame(['from' => 'user', 'to' => 'admin'], $entrees[0]['details']);
        self::assertSame($admin->id, $entrees[0]['adminId']);
        self::assertSame('2026-12-13T12:00:10Z', $entrees[0]['createdAt']);
        self::assertSame([], $entrees[1]['details']);
        self::assertCount(1, $journal->list(10, $entrees[0]['id']));
    }

    public function testPurgePlanifiee(): void
    {
        $actif = $this->createUser('a@example.org');
        $this->createUser('p@example.org', User::STATUS_PENDING_EMAIL);
        $this->app->sessions()->start($actif->id);
        $this->app->tokens()->create(OneTimeTokens::PASSWORD_RESET, $actif->id);
        $this->app->rateLimiter()->hit('login_ip', '198.51.100.1');

        $this->clock->advance(31 * 86400);
        self::assertSame(
            ['sessions' => 1, 'tokens' => 1, 'loginAttempts' => 1, 'staleAccounts' => 1, 'catalogHistory' => 0, 'knownDevices' => 0, 'deletedRows' => 0, 'requestCounters' => 0, 'caseInvites' => 0, 'externalLogins' => 0, 'workspaceLog' => 0, 'closedWorkspaces' => 0, 'emailChanges' => 0],
            $this->app->purger()->run()
        );
        self::assertNotNull($this->app->users()->findById($actif->id));
    }
}
