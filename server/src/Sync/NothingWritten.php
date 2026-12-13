<?php

declare(strict_types=1);

namespace VetNutri\Sync;

use RuntimeException;

/**
 * Levée en fin d'envoi quand aucune modification n'a été écrite : la
 * transaction est annulée, la révision prise au début n'est donc pas
 * consommée. Porte les résultats à renvoyer au client.
 */
final class NothingWritten extends RuntimeException
{
    /** @param list<array<string, mixed>> $results */
    public function __construct(public readonly array $results)
    {
        parent::__construct('Aucune écriture dans cet envoi.');
    }
}
