<?php

declare(strict_types=1);

namespace VetNutri\Tests\Integration;

use VetNutri\Mail\MemoryMailer;
use VetNutri\Mail\Message;
use VetNutri\Tests\Support\IntegrationTestCase;

final class MailTest extends IntegrationTestCase
{
    public function testModelesEtMailerMemoire(): void
    {
        self::assertInstanceOf(MemoryMailer::class, $this->app->mailer());
        $modeles = $this->app->mailTemplates();
        $this->app->mailer()->send($modeles->emailVerification('a@example.org', 'jeton+/='));
        $this->app->mailer()->send($modeles->passwordReset('b@example.org', 'Lou', 'abc'));

        self::assertCount(2, $this->mailer->sent());
        $message = $this->mailer->sentTo('a@example.org')[0];
        self::assertStringContainsString('Confirmez', $message->subject);
        self::assertStringContainsString('https://vetnutri.test/confirmer-adresse#jeton=jeton%2B%2F%3D', $message->body);
        self::assertStringContainsString('48 heures', $message->body);
        self::assertStringStartsWith("Bonjour,\n", $message->body, 'aucun nom avant confirmation de l\'adresse');
        self::assertStringContainsString('1 heure', (string) $this->mailer->last()?->body);

        foreach ([
            $modeles->accountAlreadyExists('a@example.org', 'A'),
            $modeles->accountValidated('a@example.org', 'A'),
            $modeles->passwordChanged('a@example.org', 'A'),
            $modeles->totpEnabled('a@example.org', 'A'),
            $modeles->totpDisabled('a@example.org', null),
            $modeles->totpReset('a@example.org', 'A'),
        ] as $m) {
            self::assertNotSame('', $m->subject);
            self::assertStringContainsString('https://vetnutri.test/', $m->body);
        }
    }

    public function testRefusAvecMotif(): void
    {
        $message = $this->app->mailTemplates()->accountRefused('a@example.org', 'A', 'Numéro d\'ordre introuvable');
        self::assertStringContainsString("Motif : Numéro d'ordre introuvable", $message->body);
    }

    public function testInjectionDEnTeteRefusee(): void
    {
        $this->expectException(\InvalidArgumentException::class);
        new Message("a@example.org\r\nBcc: x@example.org", 'Sujet', 'Corps');
    }
}
