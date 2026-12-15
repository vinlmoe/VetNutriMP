<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\App;
use VetNutri\Auth\RegistrationChallenge;
use VetNutri\Legal\Terms;
use VetNutri\Tests\Support\IntegrationTestCase;

/**
 * Défi anti-robot de l'inscription : preuve de calcul signée, usage unique,
 * délai minimal, liée au réseau, difficulté adaptative.
 */
final class DefiInscriptionTest extends IntegrationTestCase
{
    private function appAvecDefi(array $registration = []): App
    {
        return $this->createApp(['registration' => $registration + [
            'challenge' => true,
            'challenge_bits' => 8,
            'challenge_max_bits' => 12,
            'challenge_min_delay' => 4,
            'busy_threshold' => 3,
        ]]);
    }

    /** @return array<string, mixed> */
    private static function inscription(string $email, array $autres = []): array
    {
        return $autres + [
            'email' => $email,
            'password' => 'un mot de passe solide',
            'displayName' => 'Dr Alice Durand',
            'profession' => 'veterinaire',
            'acceptTerms' => true,
            'termsVersion' => Terms::VERSION,
        ];
    }

    private static function resoudre(string $defi, int $bits): string
    {
        for ($n = 0; $n < 5_000_000; $n++) {
            if (RegistrationChallenge::aAssezDeZeros(hash('sha256', $defi . ':' . $n, true), $bits)) {
                return (string) $n;
            }
        }
        self::fail('aucune solution trouvée');
    }

    public function testInscriptionAvecDefiResolu(): void
    {
        $client = $this->client($this->appAvecDefi());
        $d = $client->post('/auth/register/challenge', [])->json();
        self::assertTrue($d['required']);
        self::assertSame(8, $d['difficulty']);
        self::assertSame(4, $d['minDelay']);
        $solution = self::resoudre($d['challenge'], $d['difficulty']);

        // Sans défi, ou trop tôt : refusé, aucun compte.
        $r = $client->post('/auth/register', self::inscription('a@example.org'));
        self::assertSame(422, $r->status());
        self::assertSame('challenge_required', $r->error());
        $r = $client->post('/auth/register', self::inscription('a@example.org', ['challenge' => $d['challenge'], 'solution' => $solution]));
        self::assertSame('challenge_invalid', $r->error(), 'avant le délai minimal');
        self::assertNull($this->app->users()->findByEmail('a@example.org'));

        $this->clock->advance(5);
        // Une faute de saisie ne consomme pas le défi.
        $r = $client->post('/auth/register', self::inscription('pas une adresse', ['challenge' => $d['challenge'], 'solution' => $solution]));
        self::assertSame(422, $r->status());
        self::assertNotSame('challenge_invalid', $r->error());

        $r = $client->post('/auth/register', self::inscription('a@example.org', ['challenge' => $d['challenge'], 'solution' => $solution]));
        self::assertSame(201, $r->status());
        self::assertNotNull($this->app->users()->findByEmail('a@example.org'));

        // Usage unique.
        $r = $client->post('/auth/register', self::inscription('b@example.org', ['challenge' => $d['challenge'], 'solution' => $solution]));
        self::assertSame('challenge_invalid', $r->error());
        self::assertNull($this->app->users()->findByEmail('b@example.org'));
    }

    public function testDefiFauxExpireOuDUnAutreReseauRefuse(): void
    {
        $app = $this->appAvecDefi();
        $client = $this->client($app);
        $d = $client->post('/auth/register/challenge', [])->json();
        $solution = self::resoudre($d['challenge'], $d['difficulty']);
        $this->clock->advance(5);

        // Mauvaise solution.
        $fausse = (string) ((int) $solution + 1);
        while (RegistrationChallenge::aAssezDeZeros(hash('sha256', $d['challenge'] . ':' . $fausse, true), $d['difficulty'])) {
            $fausse = (string) ((int) $fausse + 1);
        }
        $r = $client->post('/auth/register', self::inscription('a@example.org', ['challenge' => $d['challenge'], 'solution' => $fausse]));
        self::assertSame('challenge_invalid', $r->error());

        // Difficulté abaissée dans le défi : la signature ne correspond plus.
        $parties = explode('.', $d['challenge']);
        $parties[2] = '1';
        $r = $client->post('/auth/register', self::inscription('a@example.org', ['challenge' => implode('.', $parties), 'solution' => '0']));
        self::assertSame('challenge_invalid', $r->error());

        // Autre adresse réseau.
        $autre = $this->client($app);
        $autre->ip = '198.51.100.77';
        $r = $autre->post('/auth/register', self::inscription('a@example.org', ['challenge' => $d['challenge'], 'solution' => $solution]));
        self::assertSame('challenge_invalid', $r->error());

        // Expiré.
        $this->clock->advance(RegistrationChallenge::TTL + 1);
        $r = $client->post('/auth/register', self::inscription('a@example.org', ['challenge' => $d['challenge'], 'solution' => $solution]));
        self::assertSame('challenge_invalid', $r->error());
        self::assertNull($this->app->users()->findByEmail('a@example.org'));
    }

    public function testDifficulteMonteAvecLesInscriptions(): void
    {
        $app = $this->appAvecDefi();
        $client = $this->client($app);
        $difficultes = [];
        foreach (['a', 'b', 'c'] as $nom) {
            $d = $client->post('/auth/register/challenge', [])->json();
            $difficultes[] = $d['difficulty'];
            $solution = self::resoudre($d['challenge'], $d['difficulty']);
            $this->clock->advance(5);
            $r = $client->post('/auth/register', self::inscription($nom . '@example.org', ['challenge' => $d['challenge'], 'solution' => $solution]));
            self::assertSame(201, $r->status());
        }
        self::assertSame([8, 9, 10], $difficultes, '+1 par inscription de la même adresse réseau');

        // Site très sollicité (3 inscriptions dans l'heure) : un autre réseau paie aussi plus cher.
        $autre = $this->client($app);
        $autre->ip = '198.51.100.77';
        self::assertSame(10, $autre->post('/auth/register/challenge', [])->json()['difficulty']);
        // Jamais au-delà du plafond.
        self::assertSame(12, $client->post('/auth/register/challenge', [])->json()['difficulty']);

        $this->clock->advance(3601);
        self::assertSame(8, $client->post('/auth/register/challenge', [])->json()['difficulty']);
    }

    public function testDefisLimitesParReseauEtDesactivables(): void
    {
        $client = $this->client($this->appAvecDefi());
        for ($i = 0; $i < RegistrationChallenge::MAX_PAR_IP; $i++) {
            self::assertSame(200, $client->post('/auth/register/challenge', [])->status());
        }
        $r = $client->post('/auth/register/challenge', []);
        self::assertSame(429, $r->status());
        self::assertNotNull($r->header('Retry-After'));

        // Désactivé (configuration des tests) : pas de défi, inscription directe.
        $sans = $this->client();
        self::assertSame(['required' => false], $sans->post('/auth/register/challenge', [])->json());
        self::assertSame(201, $sans->post('/auth/register', self::inscription('c@example.org'))->status());
    }

    public function testBitsAZero(): void
    {
        self::assertTrue(RegistrationChallenge::aAssezDeZeros("\x00\x0f\xff", 12));
        self::assertFalse(RegistrationChallenge::aAssezDeZeros("\x00\x1f\xff", 12));
        self::assertTrue(RegistrationChallenge::aAssezDeZeros("\x00\x00\xff", 16));
        self::assertFalse(RegistrationChallenge::aAssezDeZeros("\x00\x80\xff", 9));
        self::assertTrue(RegistrationChallenge::aAssezDeZeros("\x00\x7f\xff", 9));
    }
}
