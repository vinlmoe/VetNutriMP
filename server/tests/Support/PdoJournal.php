<?php

declare(strict_types=1);

namespace VetNutri\Tests\Support;

use PDO;
use PDOStatement;

/**
 * PDO qui note chaque requête préparée, dans l'ordre : sert à vérifier
 * l'ordre de prise des verrous (SELECT … FOR UPDATE).
 */
final class PdoJournal extends PDO
{
    /** @var list<string> */
    public array $requetes = [];

    public function prepare(string $query, array $options = []): PDOStatement|false
    {
        $this->requetes[] = $query;
        return parent::prepare($query, $options);
    }
}
