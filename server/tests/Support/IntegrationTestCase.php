<?php

declare(strict_types=1);

namespace VetNutri\Tests\Support;

use PDO;
use PHPUnit\Framework\TestCase;
use VetNutri\App;
use VetNutri\Auth\Totp;
use VetNutri\Config;
use VetNutri\Db\Database;
use VetNutri\Mail\MemoryMailer;
use VetNutri\Support\FixedClock;
use VetNutri\User\User;

/**
 * Base des tests d'intégration (base MariaDB/MySQL réelle).
 *
 * Au premier test du processus : toutes les tables de la base de test sont
 * supprimées puis recréées par les migrations. Avant chaque test : toutes
 * les tables sont vidées (sauf schema_migrations).
 *
 * Chaque test dispose de :
 *  - $this->app    : App avec horloge figée, courriels en mémoire, clé maîtresse de test ;
 *  - $this->clock  : FixedClock (advance() pour faire passer le temps) ;
 *  - $this->mailer : MemoryMailer (messages envoyés) ;
 *  - $this->client() : client HTTP interne (HttpClient) ;
 *  - createUser(), createAdmin() : comptes prêts à l'emploi.
 */
abstract class IntegrationTestCase extends TestCase
{
    private static ?Database $db = null;
    private static ?string $cleMaitresse = null;
    private static bool $schemaPret = false;

    protected App $app;
    protected FixedClock $clock;
    protected MemoryMailer $mailer;

    protected const OPTIONS_PDO = [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_EMULATE_PREPARES => false,
    ];

    /** Mot de passe des comptes créés par createUser(). */
    protected const PASSWORD = 'mot de passe de test 1';

    protected function setUp(): void
    {
        parent::setUp();
        $db = self::database();
        if (!self::$schemaPret) {
            $migrator = new \VetNutri\Db\Migrator($db, App::rootDir() . '/migrations');
            $migrator->dropAllTables();
            $migrator->migrate();
            self::$schemaPret = true;
        }
        self::viderTables($db);

        $this->clock = new FixedClock('2026-12-13 12:00:00');
        $this->mailer = new MemoryMailer();
        $this->app = $this->createApp();
    }

    /**
     * Nouvelle App sur la même base (simule une nouvelle requête : caches vides).
     *
     * @param array<string, mixed> $config surcharge de configuration
     * @param Database|null $db autre connexion (tests de concurrence, voir nouvelleConnexion())
     * @param array<string, object> $services services remplacés (ex. httpFetcher : faux fournisseur d'identité)
     */
    protected function createApp(array $config = [], ?Database $db = null, array $services = []): App
    {
        self::$cleMaitresse ??= sodium_crypto_secretbox_keygen();
        return new App(new Config(array_replace_recursive(self::testConfig(), $config)), [
            'db' => $db ?? self::database(),
            'clock' => $this->clock,
            'mailer' => $this->mailer,
            'masterKeys' => [1 => self::$cleMaitresse],
        ] + $services);
    }

    protected function client(?App $app = null): HttpClient
    {
        return new HttpClient($app ?? $this->app);
    }

    protected function db(): Database
    {
        return self::database();
    }

    /**
     * Seconde connexion à la base de test (transaction concurrente), ou
     * connexion par un PDO fourni (ex. PdoJournal, qui note les requêtes).
     */
    protected function nouvelleConnexion(?PDO $pdo = null): Database
    {
        $config = self::testConfig()['db'];
        return Database::fromPdo($pdo ?? new PDO($config['dsn'], $config['user'], $config['password'], self::OPTIONS_PDO));
    }

    /** @return array{dsn: string, user: string, password: string} */
    protected static function parametresConnexion(): array
    {
        return self::testConfig()['db'];
    }

    /**
     * Crée un compte dans le statut voulu (active : avec espace personnel).
     */
    protected function createUser(
        string $email = 'veto@example.org',
        string $status = User::STATUS_ACTIVE,
        string $displayName = 'Dr Camille Martin',
        string $profession = 'veterinaire',
    ): User {
        $users = $this->app->users();
        $user = $users->create($email, self::PASSWORD, $displayName, $profession, '12345');
        if ($status === User::STATUS_PENDING_EMAIL) {
            return $user;
        }
        $user = $users->confirmEmail($user->id);
        if ($status === User::STATUS_PENDING_ADMIN) {
            return $user;
        }
        if ($status === User::STATUS_REFUSED) {
            return $users->refuse($user->id, 'Motif de test');
        }
        $user = $users->activate($user->id, null);
        if ($status === User::STATUS_DISABLED) {
            return $users->disable($user->id);
        }
        return $user;
    }

    /**
     * Crée un administrateur actif avec la double authentification activée.
     *
     * @return array{0: User, 1: string} le compte et son secret TOTP (base32)
     */
    protected function createAdmin(string $email = 'admin@example.org'): array
    {
        $user = $this->createUser($email, User::STATUS_ACTIVE, 'Admin Test', 'autre');
        $secret = $this->app->twoFactor()->setup($user->id, $email)['secret'];
        $this->app->twoFactor()->confirm($user->id, Totp::code($secret, $this->clock->now()->getTimestamp()));
        $user = $this->app->users()->setRole($user->id, User::ROLE_ADMIN);
        return [$user, $secret];
    }

    /** @return array<string, mixed> */
    protected static function testConfig(): array
    {
        return [
            'env' => 'test',
            'debug' => false,
            'base_url' => 'https://vetnutri.test',
            'db' => [
                'dsn' => self::env('VETNUTRI_TEST_DSN', 'mysql:host=127.0.0.1;port=3306;dbname=vetnutri_test;charset=utf8mb4'),
                'user' => self::env('VETNUTRI_TEST_USER', 'vetnutri'),
                'password' => self::env('VETNUTRI_TEST_PASSWORD', 'vetnutri'),
            ],
            'mail' => ['transport' => 'memory', 'from' => 'no-reply@vetnutri.test'],
            // Création directe d'un cabinet ou d'une école : les tests des espaces n'ont pas à passer
            // par une demande (WorkspaceRequestsTest crée une application avec la validation).
            'workspaces' => ['require_validation' => false],
            // Inscription sans défi anti-robot et requêtes sans plafond : DefiInscriptionTest et
            // LimiteRequetesTest créent une application qui les exige.
            'registration' => ['challenge' => false],
            'http' => ['rate_account_max' => 0, 'rate_ip_max' => 0],
            // Ni statistiques gardées ni rattrapage espacé : chaque test repart de zéro.
            'admin' => ['stats_cache_seconds' => 0],
            'maintenance' => ['scrub_interval_hours' => 0],
            'security' => [
                // Argon2id au coût minimal : les tests hachent beaucoup.
                'password_options' => defined('PASSWORD_ARGON2ID')
                    ? ['memory_cost' => 1024, 'time_cost' => 1, 'threads' => 1]
                    : ['cost' => 4],
            ],
        ];
    }

    private static function database(): Database
    {
        if (self::$db === null) {
            $config = self::testConfig()['db'];
            try {
                $pdo = new PDO($config['dsn'], $config['user'], $config['password'], self::OPTIONS_PDO);
            } catch (\PDOException $e) {
                self::fail('Base de test inaccessible (' . $config['dsn'] . ') : ' . $e->getMessage());
            }
            self::$db = Database::fromPdo($pdo);
        }
        return self::$db;
    }

    private static function viderTables(Database $db): void
    {
        $tables = $db->fetchAll(
            "SELECT TABLE_NAME AS t FROM information_schema.TABLES
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME <> 'schema_migrations'"
        );
        $pdo = $db->pdo();
        $pdo->exec('SET FOREIGN_KEY_CHECKS = 0');
        try {
            foreach ($tables as $ligne) {
                $pdo->exec('DELETE FROM `' . $ligne['t'] . '`');
            }
        } finally {
            $pdo->exec('SET FOREIGN_KEY_CHECKS = 1');
        }
    }

    private static function env(string $nom, string $defaut): string
    {
        $valeur = getenv($nom);
        return $valeur === false || $valeur === '' ? $defaut : $valeur;
    }
}
