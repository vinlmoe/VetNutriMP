<?php

declare(strict_types=1);

namespace VetNutri\Support;

use DateTimeImmutable;
use DateTimeZone;

/**
 * Horloge figée, réglable à la main (tests).
 */
final class FixedClock implements Clock
{
    private DateTimeImmutable $maintenant;

    public function __construct(string|DateTimeImmutable $instant = '2026-12-13 12:00:00')
    {
        $this->set($instant);
    }

    public function now(): DateTimeImmutable
    {
        return $this->maintenant;
    }

    public function set(string|DateTimeImmutable $instant): void
    {
        $utc = new DateTimeZone('UTC');
        $this->maintenant = is_string($instant)
            ? new DateTimeImmutable($instant, $utc)
            : $instant->setTimezone($utc);
    }

    /** Avance l'horloge d'un nombre de secondes (négatif pour reculer). */
    public function advance(int $secondes): void
    {
        $this->maintenant = $this->maintenant->modify(sprintf('%+d seconds', $secondes));
    }
}
