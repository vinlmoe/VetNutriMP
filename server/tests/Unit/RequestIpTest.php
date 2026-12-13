<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\TestCase;
use VetNutri\Http\Request;

/**
 * IP cliente derrière un mandataire : seules les valeurs ajoutées par un
 * mandataire de confiance comptent, jamais celles écrites par le client.
 */
final class RequestIpTest extends TestCase
{
    /** @var array<string, mixed> */
    private array $serveur = [];

    protected function setUp(): void
    {
        $this->serveur = $_SERVER;
    }

    protected function tearDown(): void
    {
        $_SERVER = $this->serveur;
    }

    public function testEnTeteFalsifieParLeClientIgnore(): void
    {
        // Le client envoie « X-Forwarded-For: 203.0.113.77 » ; le mandataire
        // (10.0.0.1) ajoute l'adresse réelle en fin de liste.
        $_SERVER['REMOTE_ADDR'] = '10.0.0.1';
        $_SERVER['HTTP_X_FORWARDED_FOR'] = '203.0.113.77, 198.51.100.7';
        $_SERVER['REQUEST_URI'] = '/api/v1/health';
        $_SERVER['REQUEST_METHOD'] = 'GET';
        self::assertSame('198.51.100.7', Request::fromGlobals('X-Forwarded-For', ['10.0.0.0/8'])->ip());
    }

    public function testEnTeteIgnoreSansMandataireDeConfiance(): void
    {
        // Connexion directe (pas de mandataire) : l'en-tête vient du client.
        $_SERVER['REMOTE_ADDR'] = '198.51.100.7';
        $_SERVER['HTTP_X_FORWARDED_FOR'] = '203.0.113.77';
        $_SERVER['REQUEST_URI'] = '/api/v1/health';
        $_SERVER['REQUEST_METHOD'] = 'GET';
        self::assertSame('198.51.100.7', Request::fromGlobals('X-Forwarded-For', ['10.0.0.0/8'])->ip());
        self::assertSame('198.51.100.7', Request::fromGlobals('X-Forwarded-For')->ip(), 'en-tête sans liste de mandataires');
    }

    public function testRemonteeDeDroiteAGauche(): void
    {
        $mandataires = ['10.0.0.0/8', '2001:db8::/32', '192.0.2.10'];
        // Deux mandataires de confiance enchaînés.
        self::assertSame('198.51.100.7', Request::ipCliente('10.0.0.1', '203.0.113.1, 198.51.100.7, 192.0.2.10', $mandataires));
        self::assertSame('2001:db9::1', Request::ipCliente('2001:db8::5', '2001:db9::1, 2001:db8::7', $mandataires));
        // Valeur illisible : on garde le dernier maillon sûr.
        self::assertSame('10.0.0.2', Request::ipCliente('10.0.0.1', '198.51.100.7, n/importe, 10.0.0.2', $mandataires));
        // Liste entièrement composée de mandataires : la plus à gauche.
        self::assertSame('10.1.1.1', Request::ipCliente('10.0.0.1', '10.1.1.1, 10.2.2.2', $mandataires));
        // En-tête absent.
        self::assertSame('10.0.0.1', Request::ipCliente('10.0.0.1', null, $mandataires));
        // Plages : bornes du masque.
        self::assertSame('11.0.0.1', Request::ipCliente('11.0.0.1', '198.51.100.7', $mandataires));
        self::assertSame('198.51.100.7', Request::ipCliente('192.0.2.10', '198.51.100.7', $mandataires));
        self::assertSame('192.0.2.11', Request::ipCliente('192.0.2.11', '198.51.100.7', $mandataires));
        self::assertSame('198.51.100.7', Request::ipCliente('10.255.0.1', '198.51.100.7', ['10.128.0.0/9']));
        self::assertSame('10.1.0.1', Request::ipCliente('10.1.0.1', '198.51.100.7', ['10.128.0.0/9']));
    }
}
