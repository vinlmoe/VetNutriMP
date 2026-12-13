<?php

declare(strict_types=1);

namespace VetNutri\Mail;

use RuntimeException;

/**
 * Envoi par la fonction mail() de PHP (relais SMTP de l'hébergement OVH).
 * L'expéditeur doit être une adresse du domaine hébergé.
 */
final class PhpMailer implements Mailer
{
    public function __construct(
        private readonly string $expediteur,
        private readonly string $nomExpediteur = 'VetNutri',
    ) {
        if (preg_match('/[\r\n]/', $expediteur . $nomExpediteur)) {
            throw new \InvalidArgumentException('Expéditeur invalide.');
        }
    }

    public function send(Message $message): void
    {
        $entetes = [
            'From' => sprintf('%s <%s>', mb_encode_mimeheader($this->nomExpediteur, 'UTF-8', 'Q'), $this->expediteur),
            'MIME-Version' => '1.0',
            'Content-Type' => 'text/plain; charset=UTF-8',
            'Content-Transfer-Encoding' => '8bit',
            'Auto-Submitted' => 'auto-generated',
        ];
        $ok = mail(
            $message->to,
            mb_encode_mimeheader($message->subject, 'UTF-8', 'Q'),
            str_replace("\n", "\r\n", str_replace("\r\n", "\n", $message->body)),
            $entetes,
            '-f' . $this->expediteur
        );
        if (!$ok) {
            // Pas d'adresse dans le message : le journal ne doit rien contenir de personnel.
            throw new RuntimeException('Envoi du courriel refusé par mail().');
        }
    }
}
