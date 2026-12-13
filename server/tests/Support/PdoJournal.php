<?php

declare(strict_types=1);

namespace VetNutri\Tests\Support;

use PDO;
use PDOStatement;

/**
 * PDO qui note chaque requête préparée, dans l'ordre, ainsi que les débuts et
 * validations de transaction (« BEGIN », « COMMIT ») : sert à vérifier l'ordre
 * de prise des verrous (SELECT … FOR UPDATE) et ce qui se passe hors
 * transaction.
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

    public function beginTransaction(): bool
    {
        $this->requetes[] = 'BEGIN';
        return parent::beginTransaction();
    }

    public function commit(): bool
    {
        $this->requetes[] = 'COMMIT';
        return parent::commit();
    }
}
