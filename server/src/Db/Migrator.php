<?php

declare(strict_types=1);

namespace VetNutri\Db;

use RuntimeException;

/**
 * Migrations SQL numérotées (migrations/NNNN_nom.sql), appliquées dans l'ordre
 * et notées dans la table schema_migrations.
 *
 * MySQL valide implicitement chaque instruction DDL : une migration n'est donc
 * pas atomique. Une migration interrompue s'arrête sans être notée ; la corriger
 * à la main avant de relancer. Écrire des migrations courtes.
 */
final class Migrator
{
    public function __construct(
        private readonly Database $db,
        private readonly string $dossier,
    ) {
    }

    /**
     * Applique les migrations en attente.
     *
     * @param (callable(string): void)|null $journal appelé avec le nom de chaque migration appliquée
     * @return list<string> versions appliquées
     */
    public function migrate(?callable $journal = null): array
    {
        $this->creerTableSuivi();
        $appliquees = [];
        foreach ($this->pending() as $version => $fichier) {
            $sql = file_get_contents($fichier);
            if ($sql === false) {
                throw new RuntimeException('Migration illisible : ' . basename($fichier));
            }
            foreach (self::splitStatements($sql) as $instruction) {
                $this->db->pdo()->exec($instruction);
            }
            $this->db->execute(
                'INSERT INTO schema_migrations (version, applied_at) VALUES (?, UTC_TIMESTAMP())',
                [$version]
            );
            $appliquees[] = $version;
            if ($journal !== null) {
                $journal($version);
            }
        }
        return $appliquees;
    }

    /**
     * Migrations présentes dans le dossier et pas encore appliquées.
     *
     * @return array<string, string> version (nom du fichier sans .sql) => chemin
     */
    public function pending(): array
    {
        $this->creerTableSuivi();
        $faites = array_flip($this->applied());
        return array_filter($this->available(), static fn (string $v): bool => !isset($faites[$v]), ARRAY_FILTER_USE_KEY);
    }

    /** @return list<string> */
    public function applied(): array
    {
        $this->creerTableSuivi();
        return array_map('strval', array_column(
            $this->db->fetchAll('SELECT version FROM schema_migrations ORDER BY version'),
            'version'
        ));
    }

    /** @return array<string, string> */
    public function available(): array
    {
        $fichiers = glob(rtrim($this->dossier, '/') . '/*.sql') ?: [];
        sort($fichiers, SORT_STRING);
        $resultat = [];
        foreach ($fichiers as $fichier) {
            $version = basename($fichier, '.sql');
            if (!preg_match('/^\d{4}_[a-z0-9_]+$/', $version)) {
                throw new RuntimeException('Nom de migration invalide (attendu NNNN_nom.sql) : ' . basename($fichier));
            }
            $resultat[$version] = $fichier;
        }
        return $resultat;
    }

    /**
     * Supprime toutes les tables de la base (tests uniquement).
     */
    public function dropAllTables(): void
    {
        $tables = $this->db->fetchAll(
            "SELECT TABLE_NAME AS t FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'"
        );
        $pdo = $this->db->pdo();
        $pdo->exec('SET FOREIGN_KEY_CHECKS = 0');
        try {
            foreach ($tables as $ligne) {
                $pdo->exec('DROP TABLE IF EXISTS `' . str_replace('`', '``', (string) $ligne['t']) . '`');
            }
        } finally {
            $pdo->exec('SET FOREIGN_KEY_CHECKS = 1');
        }
    }

    /**
     * Découpe un script SQL en instructions (séparateur « ; » hors chaînes et
     * commentaires). Suffisant pour du DDL ; pas de DELIMITER ni de procédure.
     *
     * @return list<string>
     */
    public static function splitStatements(string $sql): array
    {
        $instructions = [];
        $courante = '';
        $longueur = strlen($sql);
        $guillemet = null;
        for ($i = 0; $i < $longueur; $i++) {
            $c = $sql[$i];
            $suivant = $sql[$i + 1] ?? '';
            if ($guillemet !== null) {
                $courante .= $c;
                if ($c === '\\' && $guillemet !== '`') {
                    $courante .= $suivant;
                    $i++;
                } elseif ($c === $guillemet) {
                    $guillemet = null;
                }
                continue;
            }
            if ($c === '-' && $suivant === '-') {
                $fin = strpos($sql, "\n", $i);
                $i = $fin === false ? $longueur : $fin;
                $courante .= "\n";
                continue;
            }
            if ($c === '#') {
                $fin = strpos($sql, "\n", $i);
                $i = $fin === false ? $longueur : $fin;
                $courante .= "\n";
                continue;
            }
            if ($c === '/' && $suivant === '*') {
                $fin = strpos($sql, '*/', $i + 2);
                $i = $fin === false ? $longueur : $fin + 1;
                $courante .= ' ';
                continue;
            }
            if ($c === "'" || $c === '"' || $c === '`') {
                $guillemet = $c;
                $courante .= $c;
                continue;
            }
            if ($c === ';') {
                if (trim($courante) !== '') {
                    $instructions[] = trim($courante);
                }
                $courante = '';
                continue;
            }
            $courante .= $c;
        }
        if (trim($courante) !== '') {
            $instructions[] = trim($courante);
        }
        return $instructions;
    }

    private function creerTableSuivi(): void
    {
        $this->db->pdo()->exec(
            'CREATE TABLE IF NOT EXISTS schema_migrations (
                version VARCHAR(191) NOT NULL PRIMARY KEY,
                applied_at DATETIME NOT NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci'
        );
    }
}
