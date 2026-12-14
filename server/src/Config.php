<?php

declare(strict_types=1);

namespace VetNutri;

use RuntimeException;

/**
 * Configuration (tableau PHP de config/config.php, voir config/config.sample.php).
 * Accès par chemin pointé : $config->get('db.dsn').
 */
final class Config
{
    /** Valeurs par défaut, complétées (et non remplacées) par le fichier de configuration. */
    private const DEFAUTS = [
        'env' => 'production',
        'debug' => false,
        'base_url' => 'http://localhost',
        'api_prefix' => '/api/v1',
        'db' => ['dsn' => '', 'user' => '', 'password' => ''],
        'crypto' => [
            'master_keys' => [],
            'master_key_version' => 1,
            'blind_index_version' => 1,
        ],
        'mail' => ['transport' => 'mail', 'from' => 'no-reply@localhost', 'from_name' => 'VetNutri'],
        'session' => [
            'idle_timeout' => 1800,
            'absolute_timeout' => 43200,
            // Applications installées qui restent connectées (« remember » à la connexion)
            'persistent_idle_timeout' => 2592000,
            'persistent_absolute_timeout' => 7776000,
        ],
        'security' => [
            'trusted_proxy_header' => null,
            'trusted_proxies' => [],
            'login_max_failures' => 5,
            'login_account_max_failures' => 50,
            'login_ip_max_failures' => 30,
            'login_window' => 900,
            'password_algo' => null,
            'password_options' => [],
        ],
        'maintenance' => ['migrate_token_sha256' => null],
        'catalog' => ['snapshot_dir' => null, 'import_file' => null, 'history_versions' => 10],
        'sync' => ['max_row_bytes' => 8388608],
        // Cabinet ou école : demande validée par un administrateur (faux : création directe).
        'workspaces' => ['require_validation' => true],
        'http' => ['max_body_bytes' => 16777216],
    ];

    /** @var array<string, mixed> */
    private array $valeurs;

    /** @param array<string, mixed> $valeurs */
    public function __construct(array $valeurs)
    {
        $this->valeurs = self::fusionner(self::DEFAUTS, $valeurs);
    }

    /**
     * Charge le fichier de configuration : chemin explicite, sinon variable
     * d'environnement VETNUTRI_CONFIG, sinon config/config.php.
     */
    public static function fromFile(?string $chemin = null): self
    {
        $chemin ??= getenv('VETNUTRI_CONFIG') ?: dirname(__DIR__) . '/config/config.php';
        if (!is_file($chemin)) {
            throw new RuntimeException('Fichier de configuration introuvable : ' . $chemin);
        }
        $valeurs = require $chemin;
        if (!is_array($valeurs)) {
            throw new RuntimeException('Le fichier de configuration doit renvoyer un tableau.');
        }
        return new self($valeurs);
    }

    public function get(string $cle, mixed $defaut = null): mixed
    {
        $valeur = $this->valeurs;
        foreach (explode('.', $cle) as $partie) {
            if (!is_array($valeur) || !array_key_exists($partie, $valeur)) {
                return $defaut;
            }
            $valeur = $valeur[$partie];
        }
        return $valeur;
    }

    public function string(string $cle, string $defaut = ''): string
    {
        $valeur = $this->get($cle, $defaut);
        return is_scalar($valeur) ? (string) $valeur : $defaut;
    }

    public function int(string $cle, int $defaut = 0): int
    {
        $valeur = $this->get($cle, $defaut);
        return is_numeric($valeur) ? (int) $valeur : $defaut;
    }

    public function bool(string $cle, bool $defaut = false): bool
    {
        return (bool) $this->get($cle, $defaut);
    }

    /**
     * Mode debug (détail des erreurs 500 dans la réponse) : jamais en
     * production, même si « debug » y est resté à true par erreur.
     */
    public function isDebug(): bool
    {
        return $this->bool('debug') && !$this->isProduction();
    }

    public function isProduction(): bool
    {
        return $this->string('env', 'production') === 'production';
    }

    /** URL de base du site, sans barre finale (liens des courriels). */
    public function baseUrl(): string
    {
        return rtrim($this->string('base_url'), '/');
    }

    /**
     * @param array<string, mixed> $base
     * @param array<string, mixed> $ajout
     * @return array<string, mixed>
     */
    private static function fusionner(array $base, array $ajout): array
    {
        foreach ($ajout as $cle => $valeur) {
            // Fusion récursive des sections associatives seulement : une liste
            // (ex. crypto.master_keys) remplace la valeur par défaut.
            if (is_array($valeur) && isset($base[$cle]) && is_array($base[$cle]) && $base[$cle] !== [] && !array_is_list($base[$cle])) {
                $base[$cle] = self::fusionner($base[$cle], $valeur);
            } else {
                $base[$cle] = $valeur;
            }
        }
        return $base;
    }
}
