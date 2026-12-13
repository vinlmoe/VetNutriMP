<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Auth\Totp;
use VetNutri\Http\ApiException;
use VetNutri\Tests\Support\IntegrationTestCase;

final class TwoFactorTest extends IntegrationTestCase
{
    public function testActivationVerificationEtAntiRejeu(): void
    {
        $user = $this->createUser();
        $deuxFacteurs = $this->app->twoFactor();
        $config = $deuxFacteurs->setup($user->id, $user->email);
        self::assertStringStartsWith('otpauth://totp/', $config['uri']);
        self::assertFalse($deuxFacteurs->isEnabled($user->id), 'pas actif avant confirmation');

        $secretStocke = (string) $this->db()->fetchValue('SELECT totp_secret_enc FROM users WHERE id = ?', [$user->id]);
        self::assertStringStartsWith('v1:', $secretStocke);
        self::assertStringNotContainsString($config['secret'], $secretStocke);

        try {
            $deuxFacteurs->confirm($user->id, '000000');
            self::fail('code faux accepté');
        } catch (ApiException $e) {
            self::assertSame(422, $e->status());
        }
        $maintenant = $this->clock->now()->getTimestamp();
        $codes = $deuxFacteurs->confirm($user->id, Totp::code($config['secret'], $maintenant));
        self::assertCount(10, $codes);
        self::assertTrue($deuxFacteurs->isEnabled($user->id));

        // Le code qui a servi à la confirmation ne resert pas.
        self::assertFalse($deuxFacteurs->verify($user->id, Totp::code($config['secret'], $maintenant)));
        $this->clock->advance(30);
        $code = Totp::code($config['secret'], $this->clock->now()->getTimestamp());
        self::assertTrue($deuxFacteurs->verify($user->id, $code));
        self::assertFalse($deuxFacteurs->verify($user->id, $code), 'rejeu refusé');
        self::assertFalse($deuxFacteurs->verify($user->id, '123456'));
    }

    public function testCodesDeSecoursAUsageUnique(): void
    {
        $user = $this->createUser();
        $deuxFacteurs = $this->app->twoFactor();
        $secret = $deuxFacteurs->setup($user->id, $user->email)['secret'];
        $codes = $deuxFacteurs->confirm($user->id, Totp::code($secret, $this->clock->now()->getTimestamp()));
        self::assertSame(10, count(array_unique($codes)));
        self::assertMatchesRegularExpression('/^[A-Z2-7]{5}-[A-Z2-7]{5}$/', $codes[0]);

        $stockes = array_column($this->db()->fetchAll('SELECT code_hash FROM recovery_codes WHERE user_id = ?', [$user->id]), 'code_hash');
        self::assertNotContains($codes[0], $stockes, 'codes stockés hachés');

        self::assertTrue($deuxFacteurs->verify($user->id, strtolower(str_replace('-', ' ', $codes[0]))));
        self::assertFalse($deuxFacteurs->verify($user->id, $codes[0]), 'usage unique');
        self::assertSame(9, $deuxFacteurs->remainingRecoveryCodes($user->id));
        self::assertFalse($deuxFacteurs->verify($user->id, 'AAAAA-AAAAA'));
    }

    public function testDesactivationRefuseePourUnAdministrateur(): void
    {
        [$admin] = $this->createAdmin();
        try {
            $this->app->twoFactor()->disable($admin->id);
            self::fail('désactivation acceptée pour un administrateur');
        } catch (ApiException $e) {
            self::assertSame(403, $e->status());
            self::assertSame('totp_required_for_admin', $e->errorCode());
        }

        $user = $this->createUser('u@example.org');
        $secret = $this->app->twoFactor()->setup($user->id, $user->email)['secret'];
        $this->app->twoFactor()->confirm($user->id, Totp::code($secret, $this->clock->now()->getTimestamp()));
        $this->app->twoFactor()->disable($user->id);
        self::assertFalse($this->app->twoFactor()->isEnabled($user->id));
        self::assertSame(0, $this->app->twoFactor()->remainingRecoveryCodes($user->id));
    }

    public function testSetupRefuseSiDejaActif(): void
    {
        [$admin] = $this->createAdmin();
        $this->expectException(ApiException::class);
        $this->app->twoFactor()->setup($admin->id, $admin->email);
    }
}
