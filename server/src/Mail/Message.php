<?php

declare(strict_types=1);

namespace VetNutri\Mail;

/**
 * Courriel texte brut (UTF-8).
 */
final class Message
{
    public function __construct(
        public readonly string $to,
        public readonly string $subject,
        public readonly string $body,
    ) {
        if (preg_match('/[\r\n]/', $to . $subject)) {
            throw new \InvalidArgumentException('Destinataire ou sujet invalide.');
        }
    }
}
