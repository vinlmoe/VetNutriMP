<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\TestCase;
use VetNutri\Config;
use VetNutri\Crypto\BlindIndex;
use VetNutri\Support\Dates;
use VetNutri\Support\Tokens;
use VetNutri\Support\Uuid;
use VetNutri\Workspace\InvitationService;

final class ConfigEtSupportTest extends TestCase
{
    public function testConfigFusionneLesDefauts(): void
    {
        $config = new Config(['db' => ['dsn' => 'mysql:x'], 'crypto' => ['master_keys' => [2 => '/k']]]);
        self::assertSame('mysql:x', $config->string('db.dsn'));
        self::assertSame('', $config->string('db.user'), 'défaut conservé dans la même section');
        self::assertSame(1800, $config->int('session.idle_timeout'));
        self::assertSame([2 => '/k'], $config->get('crypto.master_keys'));
        self::assertFalse($config->isDebug());
        self::assertNull($config->get('absent.cle'));
    }

    public function testDebugIgnoreEnProduction(): void
    {
        self::assertFalse((new Config(['env' => 'production', 'debug' => true]))->isDebug());
        self::assertFalse((new Config(['debug' => true]))->isDebug(), 'production par défaut');
        self::assertTrue((new Config(['env' => 'development', 'debug' => true]))->isDebug());
    }

    public function testModeleDeConfigurationValide(): void
    {
        $config = Config::fromFile(dirname(__DIR__, 2) . '/config/config.sample.php');
        self::assertFalse($config->isDebug());
        self::assertNull($config->get('maintenance.migrate_token_sha256'), 'migrations HTTP désactivées par défaut');
        self::assertSame('/api/v1', $config->string('api_prefix'));
    }

    public function testUuidEtJetons(): void
    {
        $uuid = Uuid::v4();
        self::assertMatchesRegularExpression('/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/', $uuid);
        self::assertFalse(Uuid::isValid('1 OR 1=1'));
        $jeton = Tokens::random();
        self::assertSame(43, strlen($jeton));
        self::assertMatchesRegularExpression('/^[A-Za-z0-9_-]+$/', $jeton);
        self::assertSame(hash('sha256', $jeton), Tokens::hash($jeton));
    }

    public function testDates(): void
    {
        self::assertSame('2026-12-13T08:30:00Z', Dates::dbToIso('2026-12-13 08:30:00'));
        self::assertNull(Dates::dbToIso(null));
        $d = Dates::parseIso('2026-12-13T10:30:00+02:00');
        self::assertNotNull($d);
        self::assertSame('2026-12-13 08:30:00', Dates::toDb($d));
        self::assertNull(Dates::parseIso('demain'));
    }

    public function testIndexAveugle(): void
    {
        $index = new BlindIndex(random_bytes(32));
        self::assertSame($index->email('Veto@Example.org '), $index->email('veto@example.org'));
        self::assertNotSame($index->email('a@example.org'), $index->email('b@example.org'));
        self::assertNotSame($index->compute('email', 'x'), $index->compute('ratelimit', 'x'), 'usages séparés');
        self::assertMatchesRegularExpression('/^[0-9a-f]{64}$/', $index->email('a@example.org'));
        $autre = new BlindIndex(random_bytes(32));
        self::assertNotSame($index->email('a@example.org'), $autre->email('a@example.org'), 'dépend de la clé maîtresse');
    }

    public function testNormalisationDesClesDInvitation(): void
    {
        $brute = 'VN-ABCD-EFGH-IJKL-MNOP-QRST-UVWX-YZ23-4567';
        self::assertSame('ABCDEFGHIJKLMNOPQRSTUVWXYZ234567', InvitationService::normaliser($brute));
        self::assertSame(InvitationService::hash($brute), InvitationService::hash(' vn abcd efgh ijkl mnop qrst uvwx yz23 4567 '));
        self::assertNull(InvitationService::normaliser('VN-COURTE'));
        self::assertNull(InvitationService::normaliser("VN-ABCD-EFGH-IJKL-MNOP-QRST-UVWX-YZ23-456'"));
    }
}
