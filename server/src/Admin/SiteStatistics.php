<?php

declare(strict_types=1);

namespace VetNutri\Admin;

use DateTimeImmutable;
use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Pilotage du site : ce qui attend une décision d'un administrateur, et des
 * statistiques d'usage.
 *
 * Uniquement des NOMBRES et des dates : aucun nom, aucune adresse, aucun
 * identifiant de compte, d'espace ou d'animal, et aucun détail par espace
 * (l'activité d'un cabinet ne se lit pas ici). Rien n'est déchiffré.
 *
 * Les comptages parcourent les tables de données (pas d'index sur les dates) :
 * route réservée à l'administration, appelée à la demande, jamais en boucle.
 * NUTRIENT_VALUES (des centaines de milliers de lignes) n'est pas comptée.
 */
final class SiteStatistics
{
    public const MOIS_DEFAUT = 12;
    public const MOIS_MAX = 36;

    /** Séries mensuelles : nom publié => [table, colonne de date, condition]. */
    private const SERIES = [
        'signups' => ['users', 'created_at', '1 = 1'],
        'animals' => ['ANIMALS', 'created_at', 'deleted = 0'],
        'consultations' => ['CONSULTATIONS', 'created_at', 'deleted = 0'],
        'proposals' => ['catalog_proposals', 'created_at', '1 = 1'],
        'cases' => ['shared_cases', 'created_at', '1 = 1'],
        'submissions' => ['exam_submissions', 'first_submitted_at', '1 = 1'],
    ];

    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
        /** Dossier où garder les agrégats (null : toujours recalculés). */
        private readonly ?string $dossierCache = null,
        /** Secondes pendant lesquelles les agrégats gardés sont rendus (0 : jamais). */
        private readonly int $dureeCache = 0,
    ) {
    }

    /**
     * @param int $mois nombre de mois de l'évolution (mois en cours compris)
     * @return array<string, mixed>
     */
    public function summary(int $mois = self::MOIS_DEFAUT): array
    {
        $mois = max(1, min($mois, self::MOIS_MAX));
        $maintenant = $this->clock->now();
        // Les files d'attente se relisent toujours (l'administrateur vient d'agir dessus) ; le
        // reste, une dizaine de balayages complets, se garde quelques minutes : ce ne sont que
        // des nombres de tout le site, sans rien de personnel.
        return [
            'generatedAt' => Dates::toIso($maintenant),
            'months' => $mois,
            'pending' => $this->enAttente(),
        ] + $this->agregats($maintenant, $mois);
    }

    /** @return array<string, mixed> */
    private function agregats(\DateTimeImmutable $maintenant, int $mois): array
    {
        $fichier = $this->dossierCache === null || $this->dureeCache <= 0
            ? null
            : $this->dossierCache . '/stats-' . $mois . '.json';
        if ($fichier !== null && is_file($fichier) && !is_link($fichier)
            && $maintenant->getTimestamp() - (int) filemtime($fichier) < $this->dureeCache
            && $maintenant->getTimestamp() >= (int) filemtime($fichier)) {
            $garde = json_decode((string) file_get_contents($fichier), true);
            if (is_array($garde) && isset($garde['series'])) {
                return $garde;
            }
        }
        $agregats = [
            'accounts' => $this->comptes($maintenant),
            'workspaces' => $this->espaces($maintenant),
            'data' => $this->donnees(),
            'catalog' => $this->catalogue(),
            'teaching' => $this->enseignement($maintenant),
            'research' => $this->recherche(),
            'sessions' => $this->sessions($maintenant),
            'series' => $this->evolution($maintenant, $mois),
        ];
        if ($fichier !== null) {
            // Écriture atomique ; un dossier où l'on ne peut pas écrire : pas de cache, pas d'erreur.
            if (is_dir($this->dossierCache) || @mkdir($this->dossierCache, 0700, true)) {
                $tmp = $fichier . '.' . bin2hex(random_bytes(4)) . '.tmp';
                if (@file_put_contents($tmp, json_encode($agregats)) !== false) {
                    @chmod($tmp, 0600);
                    @rename($tmp, $fichier) || @unlink($tmp);
                }
            }
        }
        return $agregats;
    }

    /**
     * Files d'attente de l'administration : nombre et date du plus ancien élément.
     *
     * @return array<string, array{count: int, oldestAt: string|null}>
     */
    private function enAttente(): array
    {
        return [
            'accounts' => $this->file("SELECT COUNT(*) AS n, MIN(created_at) AS d FROM users WHERE status = 'pending_admin'"),
            'professionRequests' => $this->file('SELECT COUNT(*) AS n, MIN(profession_request_at) AS d FROM users WHERE profession_request IS NOT NULL'),
            'workspaceRequests' => $this->file("SELECT COUNT(*) AS n, MIN(created_at) AS d FROM workspace_requests WHERE status = 'pending'"),
            'proposals' => $this->file("SELECT COUNT(*) AS n, MIN(created_at) AS d FROM catalog_proposals WHERE status = 'pending'"),
            'proposalsNeedingInfo' => $this->file("SELECT COUNT(*) AS n, MIN(updated_at) AS d FROM catalog_proposals WHERE status = 'needs_info'"),
            'catalogChanges' => $this->file('SELECT COUNT(*) AS n, MIN(created_at) AS d FROM catalog_pending_changes'),
        ];
    }

    /** @return array<string, mixed> */
    private function comptes(DateTimeImmutable $maintenant): array
    {
        $parStatut = $this->repartition(
            'SELECT status AS c, COUNT(*) AS n FROM users GROUP BY status',
            ['pending_email', 'pending_admin', 'active', 'refused', 'disabled'],
        );
        $actifs = $this->db->fetchOne(
            "SELECT COALESCE(SUM(role = 'admin'), 0) AS admins, COALESCE(SUM(totp_enabled = 1), 0) AS totp,
                    COALESCE(SUM(invited_only = 1), 0) AS invites, COALESCE(SUM(last_login_at IS NULL), 0) AS jamais
             FROM users WHERE status = 'active'"
        ) ?? [];
        // Dernière activité d'un compte : sa dernière connexion ou la dernière requête
        // d'une de ses sessions (une session durable sert des semaines sans reconnexion).
        $vus = $this->db->fetchOne(
            "SELECT COALESCE(SUM(vu >= ?), 0) AS j7, COALESCE(SUM(vu >= ?), 0) AS j30, COALESCE(SUM(vu >= ?), 0) AS j90
             FROM (
                 SELECT GREATEST(
                     COALESCE(u.last_login_at, '1970-01-01 00:00:00'),
                     COALESCE((SELECT MAX(s.last_seen_at) FROM sessions s WHERE s.user_id = u.id), '1970-01-01 00:00:00')
                 ) AS vu
                 FROM users u WHERE u.status = 'active'
             ) AS t",
            [$this->ilYA($maintenant, 7), $this->ilYA($maintenant, 30), $this->ilYA($maintenant, 90)]
        ) ?? [];
        // Délai entre l'adresse confirmée et la validation par un administrateur (90 jours).
        $delai = $this->db->fetchValue(
            'SELECT AVG(TIMESTAMPDIFF(MINUTE, email_verified_at, validated_at)) FROM users
             WHERE validated_by IS NOT NULL AND email_verified_at IS NOT NULL
               AND validated_at >= ? AND validated_at >= email_verified_at',
            [$this->ilYA($maintenant, 90)]
        );
        return [
            'total' => array_sum($parStatut),
            'byStatus' => $parStatut,
            'byProfession' => $this->repartition(
                "SELECT profession AS c, COUNT(*) AS n FROM users WHERE status = 'active' GROUP BY profession",
                ['veterinaire', 'etudiant', 'enseignant', 'autre'],
            ),
            'admins' => (int) ($actifs['admins'] ?? 0),
            'totp' => (int) ($actifs['totp'] ?? 0),
            'invitedOnly' => (int) ($actifs['invites'] ?? 0),
            'neverLoggedIn' => (int) ($actifs['jamais'] ?? 0),
            'active7' => (int) ($vus['j7'] ?? 0),
            'active30' => (int) ($vus['j30'] ?? 0),
            'active90' => (int) ($vus['j90'] ?? 0),
            'validationDelayHours' => $delai === null ? null : round(((float) $delai) / 60, 1),
        ];
    }

    /** @return array<string, mixed> */
    private function espaces(DateTimeImmutable $maintenant): array
    {
        $depuis = $this->ilYA($maintenant, 30);
        return [
            'byType' => $this->repartition(
                'SELECT type AS c, COUNT(*) AS n FROM workspaces GROUP BY type',
                ['personal', 'cabinet', 'ecole'],
            ),
            'organisationMembers' => $this->nombre(
                "SELECT COUNT(*) FROM workspace_members m JOIN workspaces w ON w.id = m.workspace_id WHERE w.type <> 'personal'"
            ),
            'students' => $this->nombre('SELECT COUNT(*) FROM school_students'),
            // Espaces où un animal, une consultation ou une ration a été écrit depuis 30 jours.
            'active30' => $this->nombre(
                'SELECT COUNT(*) FROM (
                     SELECT workspace_id FROM `ANIMALS` WHERE updated_at >= ?
                     UNION SELECT workspace_id FROM `CONSULTATIONS` WHERE updated_at >= ?
                     UNION SELECT workspace_id FROM `RATIONS` WHERE updated_at >= ?
                 ) AS t',
                [$depuis, $depuis, $depuis]
            ),
        ];
    }

    /**
     * Fiches vivantes de tous les espaces confondus.
     *
     * @return array<string, int>
     */
    private function donnees(): array
    {
        return [
            'animals' => $this->nombre('SELECT COUNT(*) FROM `ANIMALS` WHERE deleted = 0'),
            'herds' => $this->nombre('SELECT COUNT(*) FROM `ANIMALS` WHERE deleted = 0 AND herdTypesJson IS NOT NULL'),
            'consultations' => $this->nombre('SELECT COUNT(*) FROM `CONSULTATIONS` WHERE deleted = 0'),
            'rations' => $this->nombre('SELECT COUNT(*) FROM `RATIONS` WHERE deleted = 0'),
            'personalFoods' => $this->nombre('SELECT COUNT(*) FROM `FOOD` WHERE workspace_id IS NOT NULL AND deleted = 0'),
            'personalReferences' => $this->nombre('SELECT COUNT(*) FROM `REFERENCE_EV` WHERE workspace_id IS NOT NULL AND deleted = 0'),
        ];
    }

    /** @return array<string, mixed> */
    private function catalogue(): array
    {
        $version = $this->db->fetchOne('SELECT version, published_at FROM catalog_versions ORDER BY version DESC LIMIT 1');
        $partagees = static fn (string $table): string =>
            'SELECT COUNT(*) FROM `' . $table . '` WHERE workspace_id IS NULL AND deleted = 0 AND deprecated = 0';
        return [
            'version' => $version === null ? null : (int) $version['version'],
            'publishedAt' => $version === null ? null : Dates::dbToIso((string) $version['published_at']),
            'foods' => $this->nombre($partagees('FOOD')),
            'references' => $this->nombre($partagees('REFERENCE_EV')),
            'equations' => $this->nombre($partagees('EQUATIONS')),
            'biblio' => $this->nombre($partagees('BIBLIO_REFS')),
            'proposalsByStatus' => $this->repartition(
                'SELECT status AS c, COUNT(*) AS n FROM catalog_proposals GROUP BY status',
                ['pending', 'needs_info', 'accepted', 'refused', 'withdrawn'],
            ),
            'groups' => $this->nombre('SELECT COUNT(*) FROM catalog_groups'),
        ];
    }

    /** @return array<string, mixed> */
    private function enseignement(DateTimeImmutable $maintenant): array
    {
        $cas = $this->db->fetchOne(
            'SELECT COUNT(*) AS total, COALESCE(SUM(live = 1), 0) AS vivants,
                    COALESCE(SUM(revoked_at IS NULL AND (expires_at IS NULL OR expires_at > ?)), 0) AS ouverts
             FROM shared_cases',
            [Dates::toDb($maintenant)]
        ) ?? [];
        return [
            'examsByStatus' => $this->repartition(
                'SELECT status AS c, COUNT(*) AS n FROM exams GROUP BY status',
                ['brouillon', 'publie', 'clos'],
            ),
            'submissions' => $this->nombre('SELECT COUNT(*) FROM exam_submissions'),
            'gradedSubmissions' => $this->nombre('SELECT COUNT(*) FROM exam_results'),
            'cases' => (int) ($cas['total'] ?? 0),
            'liveCases' => (int) ($cas['vivants'] ?? 0),
            'openCases' => (int) ($cas['ouverts'] ?? 0),
            'caseComments' => $this->nombre('SELECT COUNT(*) FROM shared_case_comments'),
            'dropboxes' => $this->nombre('SELECT COUNT(*) FROM shared_case_dropboxes'),
        ];
    }

    /** @return array<string, int> */
    private function recherche(): array
    {
        return [
            // L'accord en vigueur d'un espace est sa dernière ligne.
            'consentingWorkspaces' => $this->nombre(
                'SELECT COUNT(*) FROM research_consents c
                 WHERE c.granted = 1
                   AND c.id = (SELECT MAX(c2.id) FROM research_consents c2 WHERE c2.workspace_id = c.workspace_id)'
            ),
            'optOuts' => $this->nombre('SELECT COUNT(*) FROM research_opt_outs'),
            'exports' => $this->nombre('SELECT COUNT(*) FROM research_exports'),
        ];
    }

    /** @return array<string, int> */
    private function sessions(DateTimeImmutable $maintenant): array
    {
        $ligne = $this->db->fetchOne(
            'SELECT COUNT(*) AS ouvertes, COALESCE(SUM(persistent = 1), 0) AS durables FROM sessions WHERE expires_at > ?',
            [Dates::toDb($maintenant)]
        ) ?? [];
        return [
            'open' => (int) ($ligne['ouvertes'] ?? 0),
            'persistent' => (int) ($ligne['durables'] ?? 0),
        ];
    }

    /**
     * Une entrée par mois, du plus ancien au mois en cours ; un mois sans rien vaut zéro.
     *
     * @return list<array<string, int|string>>
     */
    private function evolution(DateTimeImmutable $maintenant, int $mois): array
    {
        $premier = $maintenant->setTimezone(new \DateTimeZone('UTC'))
            ->modify('first day of this month')->setTime(0, 0)
            ->modify('-' . ($mois - 1) . ' months');
        $lignes = [];
        for ($i = 0; $i < $mois; $i++) {
            $cle = $premier->modify('+' . $i . ' months')->format('Y-m');
            $lignes[$cle] = ['month' => $cle] + array_fill_keys(array_keys(self::SERIES), 0);
        }
        foreach (self::SERIES as $nom => [$table, $colonne, $condition]) {
            $comptes = $this->db->fetchAll(
                "SELECT DATE_FORMAT($colonne, '%Y-%m') AS m, COUNT(*) AS n FROM `$table`
                 WHERE $colonne >= ? AND $condition GROUP BY m",
                [Dates::toDb($premier)]
            );
            foreach ($comptes as $l) {
                if (isset($lignes[(string) $l['m']])) {
                    $lignes[(string) $l['m']][$nom] = (int) $l['n'];
                }
            }
        }
        return array_values($lignes);
    }

    /**
     * @param list<mixed> $params
     */
    private function nombre(string $sql, array $params = []): int
    {
        return (int) $this->db->fetchValue($sql, $params);
    }

    /** @return array{count: int, oldestAt: string|null} */
    private function file(string $sql): array
    {
        $ligne = $this->db->fetchOne($sql) ?? [];
        return [
            'count' => (int) ($ligne['n'] ?? 0),
            'oldestAt' => Dates::dbToIso(isset($ligne['d']) ? (string) $ligne['d'] : null),
        ];
    }

    /**
     * Nombre par valeur d'une colonne ; chaque valeur attendue figure, à zéro si absente.
     *
     * @param list<string> $valeurs
     * @return array<string, int>
     */
    private function repartition(string $sql, array $valeurs): array
    {
        $resultat = array_fill_keys($valeurs, 0);
        foreach ($this->db->fetchAll($sql) as $l) {
            $resultat[(string) $l['c']] = (int) $l['n'];
        }
        return $resultat;
    }

    private function ilYA(DateTimeImmutable $maintenant, int $jours): string
    {
        return Dates::toDb($maintenant->modify('-' . $jours . ' days'));
    }
}
