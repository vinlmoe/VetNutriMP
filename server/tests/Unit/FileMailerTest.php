<?php

declare(strict_types=1);

namespace VetNutri\Tests\Unit;

use PHPUnit\Framework\TestCase;
use VetNutri\Mail\FileMailer;
use VetNutri\Mail\Message;

final class FileMailerTest extends TestCase
{
    public function testEcritUnFichierParCourriel(): void
    {
        $dossier = sys_get_temp_dir() . '/vetnutri-mails-' . bin2hex(random_bytes(4));
        $mailer = new FileMailer($dossier);
        $mailer->send(new Message('a@example.org', 'Sujet 1', "Lien : https://x/verifier?t=abc"));
        $mailer->send(new Message('b@example.org', 'Sujet 2', 'Corps'));

        $fichiers = glob($dossier . '/*.txt') ?: [];
        self::assertCount(2, $fichiers);
        $contenus = implode("\n", array_map('file_get_contents', $fichiers));
        self::assertStringContainsString("To: a@example.org\nSubject: Sujet 1", $contenus);
        self::assertStringContainsString('t=abc', $contenus);
        self::assertSame(0700, fileperms($dossier) & 0777);

        array_map('unlink', $fichiers);
        rmdir($dossier);
    }

    public function testDossierObligatoire(): void
    {
        $this->expectException(\InvalidArgumentException::class);
        new FileMailer('');
    }

    public function testRefuseEnProductionEtDansLaRacineWeb(): void
    {
        $racine = dirname(__DIR__, 2) . '/public';
        foreach ([[sys_get_temp_dir() . '/courriels', null, true], [$racine . '/courriels/essai', $racine, false], [$racine, $racine, false]] as [$dossier, $web, $production]) {
            try {
                new FileMailer($dossier, $web, $production);
                self::fail('refus attendu : ' . $dossier);
            } catch (\InvalidArgumentException $e) {
                self::assertStringContainsString("Transport 'file'", $e->getMessage());
            }
        }
        // Hors de la racine web, hors production : accepté.
        self::assertInstanceOf(FileMailer::class, new FileMailer(sys_get_temp_dir() . '/courriels', $racine, false));
    }
}
