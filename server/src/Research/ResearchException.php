<?php

declare(strict_types=1);

namespace VetNutri\Research;

/** Extraction ou transmission refusée ; $raison : code stable (admin_required, totp_invalid…). */
final class ResearchException extends \RuntimeException
{
    public function __construct(public readonly string $raison, string $message)
    {
        parent::__construct($message);
    }
}
