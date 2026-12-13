<?php

declare(strict_types=1);

namespace VetNutri\Support;

use DateTimeImmutable;

/**
 * Source de l'heure courante (UTC). Injectée partout où une date est calculée
 * pour que les tests puissent avancer le temps (expiration de session, TOTP…).
 */
interface Clock
{
    public function now(): DateTimeImmutable;
}
