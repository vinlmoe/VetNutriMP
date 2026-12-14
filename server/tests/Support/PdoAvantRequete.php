<?php

declare(strict_types=1);

namespace VetNutri\Tests\Support;

use PDO;
use PDOStatement;

/**
 * PDO qui exécute une action juste avant de préparer la première requête
 * correspondant à un motif : sert à intercaler une transaction concurrente
 * entre deux requêtes d'un même envoi (tests de concurrence déterministes).
 */
final class PdoAvantRequete extends PDO
{
    /** @var (callable(): void)|null */
    private $action = null;
    private string $motif = '';

    /** @param callable(): void $action */
    public function avant(string $motif, callable $action): void
    {
        $this->motif = $motif;
        $this->action = $action;
    }

    public function prepare(string $query, array $options = []): PDOStatement|false
    {
        if ($this->action !== null && preg_match($this->motif, $query) === 1) {
            $action = $this->action;
            $this->action = null;
            $action();
        }
        return parent::prepare($query, $options);
    }
}
