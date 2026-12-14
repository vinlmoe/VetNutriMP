<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

/**
 * Import sans aucune écriture : lancée dans la transaction pour l'annuler
 * (la version préparée n'est pas publiée).
 *
 * @internal
 */
final class NothingChanged extends \RuntimeException
{
}
