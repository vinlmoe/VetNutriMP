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
    public const READ_COMMITTED = 'READ COMMITTED';
    public const REPEATABLE_READ = 'REPEATABLE READ';
    private const NIVEAUX_ISOLATION = [self::READ_COMMITTED, self::REPEATABLE_READ];

    /** Nombre de requêtes préparées gardées par connexion. */
    private const CACHE_MAX = 256;

    private ?PDO $pdo = null;
    private int $profondeur = 0;

    /**
     * Requêtes préparées gardées pour la durée de la connexion : un passage de synchronisation
     * rejoue les mêmes textes des centaines de fois, et chaque préparation est un aller-retour.
     *
     * @var array<string, PDOStatement>
     */
    private array $preparees = [];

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
        return $this->lancer($this->pdo()->prepare($sql), $params);
    }

    /**
     * Comme run(), avec une requête préparée réutilisée : réservé aux appels qui lisent tout le
     * résultat avant de rendre la main (fetchOne, fetchAll, fetchValue, execute). run() et
     * stream() rendent un curseur que l'appelant parcourt : relancer le même texte pendant ce
     * parcours le fermerait, ils préparent donc toujours une requête à eux.
     *
     * @param array<int|string, mixed> $params
     */
    private function lancerGardee(string $sql, array $params): PDOStatement
    {
        $stmt = $this->preparees[$sql] ?? null;
        if ($stmt === null) {
            $stmt = $this->pdo()->prepare($sql);
            // Seules les lectures et écritures de lignes se gardent (pas les changements de schéma).
            if (preg_match('/^\s*(SELECT|INSERT|UPDATE|DELETE)\b/i', $sql) === 1) {
                if (count($this->preparees) >= self::CACHE_MAX) {
                    array_shift($this->preparees);
                }
                $this->preparees[$sql] = $stmt;
            }
        }
        try {
            return $this->lancer($stmt, $params);
        } catch (\PDOException $e) {
            // Requête à préparer de nouveau (schéma changé depuis) : une requête neuve la prochaine fois.
            unset($this->preparees[$sql]);
            throw $e;
        }
    }

    /** @param array<int|string, mixed> $params */
    private function lancer(PDOStatement $stmt, array $params): PDOStatement
    {
        foreach ($params as $cle => $valeur) {
            $nom = is_int($cle) ? $cle + 1 : (str_starts_with($cle, ':') ? $cle : ':' . $cle);
            $type = match (true) {
                is_int($valeur) => PDO::PARAM_INT,
                is_bool($valeur) => PDO::PARAM_BOOL,
                $valeur === null => PDO::PARAM_NULL,
                default => PDO::PARAM_STR,
            };
            // Un nombre à virgule est transmis sous sa forme la plus courte qui le
            // relit exactement (var_export suit serialize_precision = -1) : la
            // conversion implicite de PDO suit « precision » (14 chiffres) et
            // arrondirait 104.60000000000001 en 104.6.
            $valeur = match (true) {
                is_bool($valeur) => (int) $valeur,
                is_float($valeur) => var_export($valeur, true),
                default => $valeur,
            };
            $stmt->bindValue($nom, $valeur, $type === PDO::PARAM_BOOL ? PDO::PARAM_INT : $type);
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
        $stmt = $this->lancerGardee($sql, $params);
        $ligne = $stmt->fetch();
        $stmt->closeCursor();
        return $ligne === false ? null : $ligne;
    }

    /**
     * @param array<int|string, mixed> $params
     * @return list<array<string, mixed>>
     */
    public function fetchAll(string $sql, array $params = []): array
    {
        return $this->lancerGardee($sql, $params)->fetchAll();
    }

    /**
     * Lignes lues une à une, sans les garder en mémoire côté PHP (requête non
     * tamponnée de MySQL) : pour parcourir de grosses tables (catalogue).
     * Aucune autre requête ne doit passer sur la connexion tant que le
     * générateur n'est pas épuisé ou détruit.
     *
     * @param array<int|string, mixed> $params
     * @return \Generator<int, array<string, mixed>>
     */
    public function stream(string $sql, array $params = []): \Generator
    {
        $pdo = $this->pdo();
        $attribut = self::attributTampon();
        $avant = $pdo->getAttribute($attribut);
        $pdo->setAttribute($attribut, false);
        try {
            $stmt = $this->run($sql, $params);
            try {
                while (($ligne = $stmt->fetch(PDO::FETCH_ASSOC)) !== false) {
                    yield $ligne;
                }
            } finally {
                $stmt->closeCursor();
            }
        } finally {
            $pdo->setAttribute($attribut, $avant);
        }
    }

    /**
     * Première colonne de la première ligne, ou null.
     *
     * @param array<int|string, mixed> $params
     */
    public function fetchValue(string $sql, array $params = []): mixed
    {
        $stmt = $this->lancerGardee($sql, $params);
        $valeur = $stmt->fetchColumn();
        $stmt->closeCursor();
        return $valeur === false ? null : $valeur;
    }

    /**
     * Requête d'écriture ; renvoie le nombre de lignes touchées.
     *
     * @param array<int|string, mixed> $params
     */
    public function execute(string $sql, array $params = []): int
    {
        return $this->lancerGardee($sql, $params)->rowCount();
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
        $this->lancerGardee($sql, array_values($valeurs));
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
     * $isolation (READ COMMITTED…) : niveau de la transaction la plus externe
     * seulement (ignoré pour un appel imbriqué) ; null : niveau de la session
     * (REPEATABLE READ par défaut).
     *
     * @template T
     * @param callable(self): T $travail
     * @return T
     */
    public function transaction(callable $travail, ?string $isolation = null): mixed
    {
        $pdo = $this->pdo();
        if ($this->profondeur === 0) {
            if ($isolation !== null) {
                if (!in_array($isolation, self::NIVEAUX_ISOLATION, true)) {
                    throw new \InvalidArgumentException('Niveau d\'isolation inconnu : ' . $isolation);
                }
                // Sans SESSION : ne vaut que pour la prochaine transaction.
                $pdo->exec('SET TRANSACTION ISOLATION LEVEL ' . $isolation);
            }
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

    /**
     * Exécute $travail dans une transaction, relancée entière (au plus
     * $tentatives fois, après une courte pause aléatoire) si InnoDB l'annule
     * pour un interblocage (1213, SQLSTATE 40001) : la transaction annulée n'a
     * rien laissé, la relance est sûre. Pas de relance sur un dépassement du
     * délai d'attente d'un verrou (1205) : l'attente a déjà duré
     * innodb_lock_wait_timeout. Dans une transaction déjà ouverte : une seule
     * exécution (seule la transaction externe peut être relancée).
     *
     * @template T
     * @param callable(self): T $travail
     * @return T
     */
    public function transactionWithRetry(callable $travail, ?string $isolation = null, int $tentatives = 3): mixed
    {
        for ($essai = 1; ; $essai++) {
            try {
                return $this->transaction($travail, $isolation);
            } catch (\PDOException $e) {
                if (!self::isDeadlock($e) || $essai >= $tentatives || $this->profondeur > 0) {
                    throw $e;
                }
                usleep(random_int(10_000, 50_000) * $essai);
            }
        }
    }

    /** Vrai si InnoDB a annulé la transaction pour un interblocage. */
    public static function isDeadlock(Throwable $e): bool
    {
        return $e instanceof \PDOException
            && (($e->errorInfo[1] ?? null) === 1213 || ($e->errorInfo[0] ?? $e->getCode()) === '40001');
    }

    /** Vrai si l'attente d'un verrou a dépassé innodb_lock_wait_timeout. */
    public static function isLockWaitTimeout(Throwable $e): bool
    {
        return $e instanceof \PDOException && ($e->errorInfo[1] ?? null) === 1205;
    }

    /** Vrai si l'exception est une violation de contrainte d'unicité (doublon). */
    public static function isDuplicateKey(Throwable $e): bool
    {
        return $e instanceof \PDOException
            && (($e->errorInfo[1] ?? null) === 1062 || $e->getCode() === '23000' && str_contains($e->getMessage(), '1062'));
    }

    private static function configurer(PDO $pdo): void
    {
        // Une seule instruction : trois allers-retours de moins à chaque requête HTTP.
        $pdo->exec(
            "SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci, time_zone = '+00:00', "
            . "SESSION sql_mode = 'STRICT_ALL_TABLES,NO_ZERO_DATE,NO_ZERO_IN_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION'"
        );
    }

    /** Attribut « requêtes tamponnées » du pilote MySQL (nom de PHP 8.4+ si disponible). */
    private static function attributTampon(): int
    {
        return defined('Pdo\\Mysql::ATTR_USE_BUFFERED_QUERY')
            ? (int) constant('Pdo\\Mysql::ATTR_USE_BUFFERED_QUERY')
            : (int) constant('PDO::MYSQL_ATTR_USE_BUFFERED_QUERY');
    }

    private static function verifierIdentifiant(string $nom): void
    {
        if (!preg_match('/^[a-zA-Z_][a-zA-Z0-9_]*$/', $nom)) {
            throw new \InvalidArgumentException('Identifiant SQL invalide.');
        }
    }
}
