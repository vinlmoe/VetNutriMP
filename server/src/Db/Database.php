<?php

declare(strict_types=1);

namespace VetNutri\Db;

use PDO;
use PDOStatement;
use Throwable;

/**
 * Accès MySQL/MariaDB par PDO, requêtes préparées uniquement.
 *
 * La connexion est ouverte à la première requête (la route /health ou une
 * erreur de routage n'en ouvrent pas). Session SQL en UTC et en mode strict.
 */
final class Database
{
    private ?PDO $pdo = null;
    private int $profondeur = 0;

    /** @var list<callable(): void> */
    private array $surAnnulation = [];

    public function __construct(
        private readonly string $dsn,
        private readonly string $user,
        private readonly string $password,
    ) {
    }

    public static function fromPdo(PDO $pdo): self
    {
        $db = new self('', '', '');
        $db->pdo = $pdo;
        self::configurer($pdo);
        return $db;
    }

    public function pdo(): PDO
    {
        if ($this->pdo === null) {
            $pdo = new PDO($this->dsn, $this->user, $this->password, [
                PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
                PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
                PDO::ATTR_EMULATE_PREPARES => false,
                PDO::ATTR_STRINGIFY_FETCHES => false,
            ]);
            self::configurer($pdo);
            $this->pdo = $pdo;
        }
        return $this->pdo;
    }

    /**
     * Exécute une requête préparée.
     *
     * @param array<int|string, mixed> $params
     */
    public function run(string $sql, array $params = []): PDOStatement
    {
        $stmt = $this->pdo()->prepare($sql);
        foreach ($params as $cle => $valeur) {
            $nom = is_int($cle) ? $cle + 1 : (str_starts_with($cle, ':') ? $cle : ':' . $cle);
            $type = match (true) {
                is_int($valeur) => PDO::PARAM_INT,
                is_bool($valeur) => PDO::PARAM_BOOL,
                $valeur === null => PDO::PARAM_NULL,
                default => PDO::PARAM_STR,
            };
            $stmt->bindValue($nom, is_bool($valeur) ? (int) $valeur : $valeur, $type === PDO::PARAM_BOOL ? PDO::PARAM_INT : $type);
        }
        $stmt->execute();
        return $stmt;
    }

    /**
     * Première ligne, ou null.
     *
     * @param array<int|string, mixed> $params
     * @return array<string, mixed>|null
     */
    public function fetchOne(string $sql, array $params = []): ?array
    {
        $ligne = $this->run($sql, $params)->fetch();
        return $ligne === false ? null : $ligne;
    }

    /**
     * @param array<int|string, mixed> $params
     * @return list<array<string, mixed>>
     */
    public function fetchAll(string $sql, array $params = []): array
    {
        return $this->run($sql, $params)->fetchAll();
    }

    /**
     * Première colonne de la première ligne, ou null.
     *
     * @param array<int|string, mixed> $params
     */
    public function fetchValue(string $sql, array $params = []): mixed
    {
        $valeur = $this->run($sql, $params)->fetchColumn();
        return $valeur === false ? null : $valeur;
    }

    /**
     * Requête d'écriture ; renvoie le nombre de lignes touchées.
     *
     * @param array<int|string, mixed> $params
     */
    public function execute(string $sql, array $params = []): int
    {
        return $this->run($sql, $params)->rowCount();
    }

    /**
     * Insère une ligne (colonnes => valeurs).
     *
     * @param array<string, mixed> $valeurs
     */
    public function insert(string $table, array $valeurs): void
    {
        $colonnes = array_keys($valeurs);
        foreach ($colonnes as $colonne) {
            self::verifierIdentifiant($colonne);
        }
        self::verifierIdentifiant($table);
        $sql = sprintf(
            'INSERT INTO `%s` (`%s`) VALUES (%s)',
            $table,
            implode('`, `', $colonnes),
            implode(', ', array_fill(0, count($colonnes), '?'))
        );
        $this->run($sql, array_values($valeurs));
    }

    public function lastInsertId(): string
    {
        return (string) $this->pdo()->lastInsertId();
    }

    /**
     * Exécute $travail dans une transaction ; validée s'il se termine,
     * annulée s'il lève une exception. Les appels imbriqués rejoignent la
     * transaction en cours (une seule validation, à la sortie la plus externe).
     *
     * @template T
     * @param callable(self): T $travail
     * @return T
     */
    public function transaction(callable $travail): mixed
    {
        $pdo = $this->pdo();
        if ($this->profondeur === 0) {
            $pdo->beginTransaction();
        }
        $this->profondeur++;
        try {
            $resultat = $travail($this);
            $this->profondeur--;
            if ($this->profondeur === 0) {
                $this->surAnnulation = [];
                $pdo->commit();
            }
            return $resultat;
        } catch (Throwable $e) {
            $this->profondeur--;
            if ($this->profondeur === 0) {
                if ($pdo->inTransaction()) {
                    $pdo->rollBack();
                }
                $rappels = $this->surAnnulation;
                $this->surAnnulation = [];
                foreach ($rappels as $rappel) {
                    $rappel();
                }
            }
            throw $e;
        }
    }

    /**
     * Enregistre une action à exécuter si la transaction en cours est annulée
     * (ex. vider un cache rempli avec des lignes qui n'existeront pas).
     * Hors transaction, ne fait rien.
     *
     * @param callable(): void $rappel
     */
    public function onRollback(callable $rappel): void
    {
        if ($this->profondeur > 0) {
            $this->surAnnulation[] = $rappel;
        }
    }

    /** Vrai si la table existe dans la base courante (base neuve : avant les migrations). */
    public function tableExists(string $table): bool
    {
        return (int) $this->fetchValue(
            'SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?',
            [$table]
        ) > 0;
    }

    public function inTransaction(): bool
    {
        return $this->profondeur > 0;
    }

    /** Vrai si l'exception est une violation de contrainte d'unicité (doublon). */
    public static function isDuplicateKey(Throwable $e): bool
    {
        return $e instanceof \PDOException
            && (($e->errorInfo[1] ?? null) === 1062 || $e->getCode() === '23000' && str_contains($e->getMessage(), '1062'));
    }

    private static function configurer(PDO $pdo): void
    {
        $pdo->exec("SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci");
        $pdo->exec("SET time_zone = '+00:00'");
        $pdo->exec("SET SESSION sql_mode = 'STRICT_ALL_TABLES,NO_ZERO_DATE,NO_ZERO_IN_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION'");
    }

    private static function verifierIdentifiant(string $nom): void
    {
        if (!preg_match('/^[a-zA-Z_][a-zA-Z0-9_]*$/', $nom)) {
            throw new \InvalidArgumentException('Identifiant SQL invalide.');
        }
    }
}
