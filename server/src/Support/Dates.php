<?php

declare(strict_types=1);

namespace VetNutri\Support;

use DateTimeImmutable;
use DateTimeInterface;
use DateTimeZone;

/**
 * Conversions de dates : la base stocke des DATETIME en UTC (« Y-m-d H:i:s »),
 * l'API échange de l'ISO 8601 UTC (« 2026-12-13T12:00:00Z »).
 */
final class Dates
{
    public const FORMAT_DB = 'Y-m-d H:i:s';

    public static function toDb(DateTimeInterface $date): string
    {
        return DateTimeImmutable::createFromInterface($date)
            ->setTimezone(new DateTimeZone('UTC'))
            ->format(self::FORMAT_DB);
    }

    /** Date de la base vers ISO 8601 UTC ; null reste null. */
    public static function dbToIso(?string $valeur): ?string
    {
        if ($valeur === null || $valeur === '') {
            return null;
        }
        return self::fromDb($valeur)->format('Y-m-d\TH:i:s\Z');
    }

    public static function toIso(DateTimeInterface $date): string
    {
        return DateTimeImmutable::createFromInterface($date)
            ->setTimezone(new DateTimeZone('UTC'))
            ->format('Y-m-d\TH:i:s\Z');
    }

    public static function fromDb(string $valeur): DateTimeImmutable
    {
        return new DateTimeImmutable($valeur, new DateTimeZone('UTC'));
    }

    /**
     * Lit une date ISO 8601 envoyée par un client ; null si le format est invalide.
     * Une date sans fuseau est comprise comme UTC.
     */
    public static function parseIso(string $valeur): ?DateTimeImmutable
    {
        if (!preg_match('/^\d{4}-\d{2}-\d{2}(T\d{2}:\d{2}(:\d{2}(\.\d+)?)?(Z|[+-]\d{2}:?\d{2})?)?$/', $valeur)) {
            return null;
        }
        try {
            return (new DateTimeImmutable($valeur, new DateTimeZone('UTC')))->setTimezone(new DateTimeZone('UTC'));
        } catch (\Exception) {
            return null;
        }
    }
}
