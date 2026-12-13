<?php

declare(strict_types=1);

namespace VetNutri\Maintenance;

use VetNutri\Auth\OneTimeTokens;
use VetNutri\Auth\RateLimiter;
use VetNutri\Auth\SessionManager;
use VetNutri\User\UserRepository;

/**
 * Purges périodiques (bin/cron.php) : sessions expirées, jetons expirés ou
 * utilisés, anciennes tentatives de connexion, comptes jamais validés après
 * 30 jours (minimisation RGPD).
 */
final class Purger
{
    public const STALE_ACCOUNT_DAYS = 30;

    public function __construct(
        private readonly SessionManager $sessions,
        private readonly OneTimeTokens $tokens,
        private readonly RateLimiter $rateLimiter,
        private readonly UserRepository $users,
    ) {
    }

    /** @return array{sessions: int, tokens: int, loginAttempts: int, staleAccounts: int} */
    public function run(): array
    {
        return [
            'sessions' => $this->sessions->purgeExpired(),
            'tokens' => $this->tokens->purge(),
            'loginAttempts' => $this->rateLimiter->purge(),
            'staleAccounts' => $this->users->deleteStaleUnvalidated(self::STALE_ACCOUNT_DAYS),
        ];
    }
}
