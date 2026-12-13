<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\TestCase;
use VetNutri\Auth\PasswordHasher;
use VetNutri\Http\ApiException;

final class PasswordHasherTest extends TestCase
{
    public function testHachageEtVerification(): void
    {
        $hasher = new PasswordHasher(null, defined('PASSWORD_ARGON2ID') ? ['memory_cost' => 1024, 'time_cost' => 1, 'threads' => 1] : []);
        $empreinte = $hasher->hash('correct horse battery');
        if (defined('PASSWORD_ARGON2ID')) {
            self::assertStringStartsWith('$argon2id$', $empreinte);
        }
        self::assertTrue($hasher->verify('correct horse battery', $empreinte));
        self::assertFalse($hasher->verify('mauvais mot de passe', $empreinte));
        self::assertFalse($hasher->verify('correct horse battery', null), 'compte inconnu');
        self::assertFalse($hasher->needsRehash($empreinte));
    }

    public function testRehashQuandLAlgorithmeChange(): void
    {
        $bcrypt = new PasswordHasher(PASSWORD_BCRYPT, ['cost' => 4]);
        $empreinte = $bcrypt->hash('correct horse battery');
        self::assertTrue((new PasswordHasher(PASSWORD_BCRYPT, ['cost' => 5]))->needsRehash($empreinte));
    }

    /**
     * Adresse inconnue : une seule vérification, au même coût qu'un compte
     * existant. Chaque requête crée un nouveau PasswordHasher (App par
     * requête) : un hachage de l'empreinte factice doublerait la durée.
     */
    public function testCompteInconnuMemeDureeQuUnCompteExistant(): void
    {
        $options = defined('PASSWORD_ARGON2ID') ? ['memory_cost' => 16384, 'time_cost' => 2, 'threads' => 1] : ['cost' => 9];
        $empreinte = (new PasswordHasher(null, $options))->hash('le vrai mot de passe');

        $existant = PHP_FLOAT_MAX;
        $inconnu = PHP_FLOAT_MAX;
        for ($i = 0; $i < 5; $i++) {
            $hasher = new PasswordHasher(null, $options);
            $debut = hrtime(true);
            $hasher->verify('mauvais mot de passe', $empreinte);
            $existant = min($existant, hrtime(true) - $debut);

            $hasher = new PasswordHasher(null, $options);
            $debut = hrtime(true);
            $hasher->verify('mauvais mot de passe', null);
            $inconnu = min($inconnu, hrtime(true) - $debut);
        }
        self::assertLessThan(1.5, $inconnu / $existant, sprintf('inconnu %.1f ms, existant %.1f ms', $inconnu / 1e6, $existant / 1e6));
        self::assertGreaterThan(0.6, $inconnu / $existant, 'la vérification factice doit coûter une vraie vérification');
    }

    /** L'empreinte factice a l'algorithme et les paramètres configurés. */
    public function testEmpreinteFacticeAuxParametresConfigures(): void
    {
        foreach ([[null, []], [null, ['memory_cost' => 2048, 'time_cost' => 2, 'threads' => 1]], [PASSWORD_BCRYPT, ['cost' => 5]], [PASSWORD_BCRYPT, []]] as [$algo, $options]) {
            $hasher = new PasswordHasher($algo, $options);
            $factice = $hasher->empreinteFactice();
            self::assertFalse($hasher->needsRehash($factice), $factice);
            self::assertSame(password_get_info($hasher->hash('x'))['algoName'], password_get_info($factice)['algoName']);
            self::assertFalse(password_verify('', $factice));
        }
    }

    public function testDouzeCaracteresMinimum(): void
    {
        $hasher = new PasswordHasher();
        $hasher->validate('douze caract');
        $hasher->validate('éééééééééééé'); // compté en caractères, pas en octets
        $this->expectException(ApiException::class);
        $hasher->validate('onze caract');
    }
}
