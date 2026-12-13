<?php

declare(strict_types=1);

namespace VetNutri\Mail;

interface Mailer
{
    /** Envoie un message ; lève une exception si l'envoi est refusé. */
    public function send(Message $message): void;
}
