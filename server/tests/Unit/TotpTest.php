<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\TestCase;
use VetNutri\Auth\Base32;
use VetNutri\Auth\Totp;

final class TotpTest extends TestCase
{
    /** Secret SHA-1 de l'annexe B de la RFC 6238 (« 12345678901234567890 »). */
    private const SECRET_RFC = '12345678901234567890';

    /** @return list<array{int, string}> instant, code à 8 chiffres (RFC 6238, annexe B, SHA-1) */
    public static function vecteursRfc(): array
    {
        return [
            [59, '94287082'],
            [1111111109, '07081804'],
            [1111111111, '14050471'],
            [1234567890, '89005924'],
            [2000000000, '69279037'],
            [20000000000, '65353130'],
        ];
    }

    #[DataProvider('vecteursRfc')]
    public function testVecteursDeLaRfc6238(int $instant, string $attendu): void
    {
        self::assertSame($attendu, Totp::codeForStep(self::SECRET_RFC, Totp::timeStep($instant), 8));
        // À 6 chiffres : les 6 derniers chiffres du même calcul.
        self::assertSame(substr($attendu, -6), Totp::code(Base32::encode(self::SECRET_RFC), $instant));
    }

    public function testFenetreDePlusOuMoinsUnPas(): void
    {
        $secret = Base32::encode(self::SECRET_RFC);
        $t = 1234567890;
        $pas = Totp::timeStep($t);
        $codePrecedent = Totp::codeForStep(self::SECRET_RFC, $pas - 1);
        $codeSuivant = Totp::codeForStep(self::SECRET_RFC, $pas + 1);
        $codeTrop = Totp::codeForStep(self::SECRET_RFC, $pas + 2);

        self::assertSame($pas - 1, Totp::verify($secret, $codePrecedent, $t));
        self::assertSame($pas + 1, Totp::verify($secret, $codeSuivant, $t));
        self::assertNull(Totp::verify($secret, $codeTrop, $t));
    }

    public function testAntiRejeu(): void
    {
        $secret = Base32::encode(self::SECRET_RFC);
        $t = 1234567890;
        $code = Totp::code($secret, $t);
        $pas = Totp::verify($secret, $code, $t);
        self::assertSame(Totp::timeStep($t), $pas);
        self::assertNull(Totp::verify($secret, $code, $t, $pas), 'un code déjà utilisé est refusé');
        self::assertNull(Totp::verify($secret, Totp::codeForStep(self::SECRET_RFC, $pas - 1), $t, $pas));
    }

    public function testCodeMalForme(): void
    {
        $secret = Totp::generateSecret();
        self::assertNull(Totp::verify($secret, '12345', 1000));
        self::assertNull(Totp::verify($secret, 'abcdef', 1000));
        self::assertNull(Totp::verify($secret, '', 1000));
    }

    public function testSecretEtUri(): void
    {
        $secret = Totp::generateSecret();
        self::assertMatchesRegularExpression('/^[A-Z2-7]{32}$/', $secret);
        self::assertSame(20, strlen((string) Base32::decode($secret)));
        $uri = Totp::uri($secret, 'veto@example.org');
        self::assertStringStartsWith('otpauth://totp/VetNutri:veto%40example.org?secret=' . $secret, $uri);
        self::assertStringContainsString('issuer=VetNutri', $uri);
        self::assertStringContainsString('digits=6&period=30', $uri);
    }

    public function testBase32AllerRetour(): void
    {
        self::assertSame('GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', Base32::encode(self::SECRET_RFC));
        self::assertSame('MZXW6YTBOI', Base32::encode('foobar'));
        self::assertSame('foobar', Base32::decode('mzxw6ytboi'));
        self::assertNull(Base32::decode('invalide!'));
        $octets = random_bytes(37);
        self::assertSame($octets, Base32::decode(Base32::encode($octets)));
    }
}
