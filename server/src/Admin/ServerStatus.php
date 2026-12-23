<?php

declare(strict_types=1);

namespace VetNutri\Admin;

use VetNutri\App;
use VetNutri\Config;
use VetNutri\Db\Database;
use VetNutri\Db\Migrator;
use VetNutri\Maintenance\Purger;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * État technique du serveur pour l'administration du site : versions, base, migrations, tâche
 * planifiée, courriels, et ce qui demande une intervention ({@see alertes()}).
 *
 * Ni secret, ni chemin, ni nom d'hôte, ni identifiant de base ne sort d'ici. L'état se lit aussi
 * quand des migrations manquent : c'est là qu'il sert le plus.
 */
final class ServerStatus
{
    /** La purge tourne chaque heure : au-delà, la tâche planifiée est considérée comme arrêtée. */
    public const PURGE_EN_RETARD_HEURES = 48;

    /** Au-delà (ou jamais fait), un essai de restauration de la sauvegarde est rappelé. */
    public const ESSAI_RESTAURATION_JOURS = 180;

    private const PASSAGES_GARDES_JOURS = 90;
    private const DISQUE_BAS_OCTETS = 500_000_000;

    public function __construct(
        private readonly Database $db,
        private readonly Migrator $migrator,
        private readonly Purger $purger,
        private readonly Organisations $organisations,
        private readonly Config $config,
        private readonly Clock $clock,
    ) {
    }

    /** @return array<string, mixed> */
    public function summary(): array
    {
        $enAttente = array_map('strval', array_keys($this->migrator->pending()));
        $appliquees = $this->migrator->applied();
        $purge = $this->dernierePurge();
        $disque = $this->disqueLibre();
        $transport = $this->config->string('mail.transport', 'mail');
        return [
            'generatedAt' => Dates::toIso($this->clock->now()),
            'environment' => $this->config->isProduction() ? 'production' : $this->config->string('env', 'production'),
            'phpVersion' => PHP_VERSION,
            'databaseVersion' => (string) $this->db->fetchValue('SELECT VERSION()'),
            'databaseBytes' => (int) $this->db->fetchValue(
                'SELECT COALESCE(SUM(DATA_LENGTH + INDEX_LENGTH), 0) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()'
            ),
            'diskFreeBytes' => $disque,
            'migrations' => ['applied' => count($appliquees), 'last' => $appliquees === [] ? null : end($appliquees), 'pending' => $enAttente],
            'purge' => $purge,
            'restoreTest' => $this->essaiRestauration(),
            'mail' => ['transport' => $transport, 'from' => $this->config->string('mail.from')],
            'accountValidation' => $this->config->bool('accounts.require_validation', true),
            'workspaceValidation' => $this->config->bool('workspaces.require_validation', true),
            'alerts' => $this->alertes($enAttente, $purge, $transport, $disque),
        ];
    }

    /**
     * Ce qui demande une intervention, sans le reste de l'état (résumé quotidien).
     *
     * @return list<array{code: string, count: int|null}>
     */
    public function alerts(): array
    {
        return $this->alertes(
            array_map('strval', array_keys($this->migrator->pending())),
            $this->dernierePurge(),
            $this->config->string('mail.transport', 'mail'),
            $this->disqueLibre(),
        );
    }

    /**
     * Purge (voir Purger) dont le passage est noté. $origine : cron | admin.
     *
     * @return array<string, int>
     */
    public function purge(string $origine): array
    {
        $resultat = $this->purger->run();
        if ($this->db->tableExists('maintenance_runs')) {
            $maintenant = $this->clock->now();
            $this->db->insert('maintenance_runs', [
                'origin' => $origine,
                'result' => json_encode($resultat, JSON_THROW_ON_ERROR),
                'created_at' => Dates::toDb($maintenant),
            ]);
            $this->db->execute(
                'DELETE FROM maintenance_runs WHERE created_at < ?',
                [Dates::toDb($maintenant->modify('-' . self::PASSAGES_GARDES_JOURS . ' days'))]
            );
        }
        return $resultat;
    }

    /**
     * @param list<string> $migrations
     * @param array<string, mixed>|null $purge
     * @return list<array{code: string, count: int|null}>
     */
    private function alertes(array $migrations, ?array $purge, string $transport, ?int $disque): array
    {
        $alertes = [];
        $ajouter = static function (string $code, ?int $nombre = null) use (&$alertes): void {
            $alertes[] = ['code' => $code, 'count' => $nombre];
        };
        if ($migrations !== []) {
            $ajouter('migrations_pending', count($migrations));
        }
        // La tâche planifiée seule compte : une purge lancée à la main ne la remplace pas.
        $cron = $purge['lastCronAt'] ?? null;
        if ($cron === null) {
            $ajouter('cron_never');
        } else {
            $heures = intdiv($this->clock->now()->getTimestamp() - (new \DateTimeImmutable($cron))->getTimestamp(), 3600);
            if ($heures >= self::PURGE_EN_RETARD_HEURES) {
                $ajouter('cron_late', $heures);
            }
        }
        if ($this->config->isProduction()) {
            if ($this->config->isDebug()) {
                $ajouter('debug_on');
            }
            if ($transport !== 'mail') {
                $ajouter('mail_not_sent');
            }
        }
        if ((int) $this->db->fetchValue("SELECT COUNT(*) FROM users WHERE role = 'admin' AND status = 'active'") < 2) {
            $ajouter('single_admin');
        }
        $sansResponsable = $this->organisations->countWithoutManager();
        if ($sansResponsable > 0) {
            $ajouter('organisations_without_manager', $sansResponsable);
        }
        // Colonne de la migration 0031 : absente tant que les migrations attendent.
        $fermeturesBloquees = $migrations !== [] ? 0 : (int) $this->db->fetchValue(
            'SELECT COUNT(*) FROM workspaces WHERE closing_at < ?',
            [Dates::toDb($this->clock->now()->modify('-1 day'))]
        );
        $fermeturesAVenir = $migrations !== [] ? 0 : (int) $this->db->fetchValue(
            'SELECT COUNT(*) FROM workspaces WHERE closing_at >= ?',
            [Dates::toDb($this->clock->now()->modify('-1 day'))]
        );
        if ($fermeturesAVenir > 0) {
            $ajouter('closure_requested', $fermeturesAVenir);
        }
        if ($fermeturesBloquees > 0) {
            $ajouter('closure_blocked', $fermeturesBloquees);
        }
        $essai = $this->essaiRestauration();
        if ($essai !== null && $essai['due']) {
            $ajouter('restore_test_due', $essai['days']);
        }
        if ($disque !== null && $disque < self::DISQUE_BAS_OCTETS) {
            $ajouter('disk_low', (int) round($disque / 1_000_000));
        }
        return $alertes;
    }

    /** Note qu'un administrateur vient de restaurer une sauvegarde pour l'essayer. */
    public function recordRestoreTest(string $adminId): void
    {
        $this->db->insert('restore_tests', ['tested_by' => $adminId, 'created_at' => Dates::toDb($this->clock->now())]);
    }

    /**
     * Dernier essai de restauration (days : son ancienneté) ; null avant la migration 0033.
     *
     * @return array{lastAt: string|null, days: int|null, due: bool, everyDays: int}|null
     */
    private function essaiRestauration(): ?array
    {
        if (!$this->db->tableExists('restore_tests')) {
            return null;
        }
        $dernier = $this->db->fetchValue('SELECT MAX(created_at) FROM restore_tests');
        $jours = $dernier === null ? null
            : intdiv($this->clock->now()->getTimestamp() - Dates::fromDb((string) $dernier)->getTimestamp(), 86400);
        return [
            'lastAt' => Dates::dbToIso($dernier === null ? null : (string) $dernier),
            'days' => $jours,
            'due' => $jours === null || $jours >= self::ESSAI_RESTAURATION_JOURS,
            'everyDays' => self::ESSAI_RESTAURATION_JOURS,
        ];
    }

    /** @return array{at: string|null, origin: string, result: mixed, lastCronAt: string|null}|null */
    private function dernierePurge(): ?array
    {
        if (!$this->db->tableExists('maintenance_runs')) {
            return null;
        }
        $l = $this->db->fetchOne('SELECT origin, result, created_at FROM maintenance_runs ORDER BY id DESC LIMIT 1');
        if ($l === null) {
            return null;
        }
        $cron = $this->db->fetchValue("SELECT MAX(created_at) FROM maintenance_runs WHERE origin = 'cron'");
        return [
            'at' => Dates::dbToIso((string) $l['created_at']),
            'origin' => (string) $l['origin'],
            'result' => (object) ($l['result'] === null ? [] : (array) json_decode((string) $l['result'], true)),
            'lastCronAt' => Dates::dbToIso($cron === null ? null : (string) $cron),
        ];
    }

    /** Octets libres, ou null (fonction interdite par l'hébergeur). */
    private function disqueLibre(): ?int
    {
        if (!function_exists('disk_free_space')) {
            return null;
        }
        $libre = @disk_free_space(App::rootDir());
        return $libre === false ? null : (int) $libre;
    }
}
