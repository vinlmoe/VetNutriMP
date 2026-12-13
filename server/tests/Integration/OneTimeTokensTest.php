<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\OneTimeTokens;
use VetNutri\Tests\Support\IntegrationTestCase;
use VetNutri\User\User;

final class OneTimeTokensTest extends IntegrationTestCase
{
    public function testUsageUniqueEtEmpreinteSeule(): void
    {
        $user = $this->createUser('a@example.org', User::STATUS_PENDING_EMAIL);
        $jetons = $this->app->tokens();
        $jeton = $jetons->create(OneTimeTokens::EMAIL_VERIFICATION, $user->id);
        self::assertSame(0, (int) $this->db()->fetchValue('SELECT COUNT(*) FROM email_verifications WHERE token_hash = ?', [$jeton]));
        self::assertSame($user->id, $jetons->consume(OneTimeTokens::EMAIL_VERIFICATION, $jeton));
        self::assertNull($jetons->consume(OneTimeTokens::EMAIL_VERIFICATION, $jeton), 'deuxième usage refusé');
        self::assertNull($jetons->consume(OneTimeTokens::PASSWORD_RESET, $jeton), 'pas valable pour un autre usage');
    }

    public function testDurees(): void
    {
        $user = $this->createUser('a@example.org');
        $jetons = $this->app->tokens();
        $verification = $jetons->create(OneTimeTokens::EMAIL_VERIFICATION, $user->id);
        $reinitialisation = $jetons->create(OneTimeTokens::PASSWORD_RESET, $user->id);
        $this->clock->advance(3600);
        self::assertNull($jetons->consume(OneTimeTokens::PASSWORD_RESET, $reinitialisation), '1 h : expiré');
        $this->clock->advance(47 * 3600 - 1);
        self::assertSame($user->id, $jetons->consume(OneTimeTokens::EMAIL_VERIFICATION, $verification), '48 h moins 1 s : valide');
    }

    public function testUnNouveauJetonAnnuleLesPrecedents(): void
    {
        $user = $this->createUser('a@example.org');
        $jetons = $this->app->tokens();
        $premier = $jetons->create(OneTimeTokens::PASSWORD_RESET, $user->id);
        $second = $jetons->create(OneTimeTokens::PASSWORD_RESET, $user->id);
        self::assertNull($jetons->consume(OneTimeTokens::PASSWORD_RESET, $premier));
        self::assertSame($user->id, $jetons->consume(OneTimeTokens::PASSWORD_RESET, $second));
        self::assertSame(1, $jetons->purge());
    }
}
