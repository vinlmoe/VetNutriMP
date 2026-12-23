<?php

declare(strict_types=1);

namespace VetNutri\Maintenance;

use VetNutri\Auth\KnownDevices;
use VetNutri\Auth\OneTimeTokens;
use VetNutri\Auth\RateLimiter;
use VetNutri\Auth\SessionManager;
use VetNutri\Db\Database;
use VetNutri\Sync\DeletedRowScrubber;
use VetNutri\User\UserRepository;

/**
 * Purges périodiques (bin/cron.php) : sessions expirées, jetons expirés ou
 * utilisés, anciennes tentatives de connexion, comptes jamais validés après
 * 30 jours (minimisation RGPD), historique des imports du catalogue au-delà
 * des $versionsHistorique dernières versions (0 : tout garder), contenu
 * des lignes supprimées d'un espace (DeletedRowScrubber).
 */
final class Purger
{
    public const STALE_ACCOUNT_DAYS = 30;

    /** Versions du catalogue dont l'historique d'import est gardé par défaut. */
    public const CATALOG_HISTORY_VERSIONS = 10;

    private const LOT_HISTORIQUE = 10000;

    public function __construct(
        private readonly SessionManager $sessions,
        private readonly OneTimeTokens $tokens,
        private readonly RateLimiter $rateLimiter,
        private readonly UserRepository $users,
        private readonly Database $db,
        private readonly int $versionsHistorique = self::CATALOG_HISTORY_VERSIONS,
        private readonly ?KnownDevices $knownDevices = null,
        private readonly ?DeletedRowScrubber $scrubber = null,
        private readonly ?\VetNutri\Http\RequestThrottle $throttle = null,
        private readonly ?\VetNutri\Cases\SharedCases $sharedCases = null,
        private readonly ?\VetNutri\Auth\External\ExternalLogins $externalLogins = null,
        /** Fichier daté du dernier rattrapage des lignes supprimées (null : à chaque passage). */
        private readonly ?string $marqueurRattrapage = null,
        private readonly int $intervalleRattrapage = 86400,
        private readonly ?\VetNutri\Workspace\WorkspaceLog $workspaceLog = null,
        private readonly ?\VetNutri\Workspace\WorkspaceClosure $closure = null,
        private readonly ?\VetNutri\User\EmailChanges $emailChanges = null,
    ) {
    }

    /** @return array{sessions: int, tokens: int, loginAttempts: int, staleAccounts: int, catalogHistory: int, knownDevices: int, deletedRows: int, requestCounters: int, caseInvites: int, externalLogins: int, workspaceLog: int, closedWorkspaces: int, emailChanges: int} */
    public function run(): array
    {
        return [
            'sessions' => $this->sessions->purgeExpired(),
            'tokens' => $this->tokens->purge(),
            'loginAttempts' => $this->rateLimiter->purge(),
            'staleAccounts' => $this->users->deleteStaleUnvalidated(self::STALE_ACCOUNT_DAYS),
            'catalogHistory' => $this->purgeCatalogHistory(),
            'knownDevices' => $this->knownDevices?->purge() ?? 0,
            // Lignes supprimées avant que la suppression ne vide leur contenu.
            'deletedRows' => $this->rattraperLignesSupprimees(),
            // Compteurs de requêtes des fenêtres passées.
            'requestCounters' => $this->throttle?->purge() ?? 0,
            // Invitations par adresse échues (adresse de tiers effacée).
            'caseInvites' => $this->sharedCases?->purgeInvites() ?? 0,
            // Connexions par Google ou Apple échues (identité vérifiée effacée).
            'externalLogins' => $this->externalLogins?->purge() ?? 0,
            // Journal des espaces au-delà de sa durée de garde.
            'workspaceLog' => $this->workspaceLog?->purge() ?? 0,
            // Cliniques et écoles fermées par un responsable, délai écoulé (rappels compris).
            'closedWorkspaces' => $this->closure?->run() ?? 0,
            // Changements d'adresse jamais confirmés (nouvelle adresse effacée).
            'emailChanges' => $this->emailChanges?->purge() ?? 0,
        ];
    }

    /**
     * Le contenu d'une ligne est vidé dès sa suppression : ce rattrapage, qui balaie chaque
     * table de données, n'est qu'un filet. Il passe une fois par jour, non à chaque heure.
     */
    private function rattraperLignesSupprimees(): int
    {
        if ($this->scrubber === null) {
            return 0;
        }
        $marqueur = $this->marqueurRattrapage;
        if ($marqueur !== null && is_file($marqueur) && time() - (int) filemtime($marqueur) < $this->intervalleRattrapage) {
            return 0;
        }
        $videes = $this->scrubber->scrubExisting();
        if ($marqueur !== null && (is_dir(dirname($marqueur)) || @mkdir(dirname($marqueur), 0700, true))) {
            @touch($marqueur);
        }
        return $videes;
    }

    /**
     * Historique des imports (actions import et deprecate) des versions
     * antérieures aux $versionsHistorique dernières : le retour arrière reste
     * possible sur ces versions. L'historique des propositions acceptées n'est
     * pas touché. Par lots, pour ne pas tenir une longue transaction.
     */
    public function purgeCatalogHistory(): int
    {
        if ($this->versionsHistorique <= 0) {
            return 0;
        }
        $derniere = (int) $this->db->fetchValue('SELECT COALESCE(MAX(version), 0) FROM catalog_versions');
        $limite = $derniere - $this->versionsHistorique;
        if ($limite < 1) {
            return 0;
        }
        $total = 0;
        do {
            $n = $this->db->execute(
                "DELETE FROM catalog_history WHERE catalog_version <= ? AND action IN ('import', 'deprecate') LIMIT " . self::LOT_HISTORIQUE,
                [$limite]
            );
            $total += $n;
        } while ($n === self::LOT_HISTORIQUE);
        return $total;
    }
}
