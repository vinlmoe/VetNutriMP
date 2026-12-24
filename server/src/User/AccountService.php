<?php

declare(strict_types=1);

namespace VetNutri\User;

use VetNutri\Admin\AdminLog;
use VetNutri\Catalog\Proposals;
use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Exam\ExamService;
use VetNutri\Exam\SchoolStudents;
use VetNutri\Http\ApiException;
use VetNutri\Legal\Terms;
use VetNutri\Schema\RoomTables;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Sync\SyncService;
use VetNutri\Workspace\Revisions;
use VetNutri\Workspace\Role;
use VetNutri\Workspace\WorkspaceClosure;
use VetNutri\Workspace\WorkspaceService;
use VetNutri\Workspace\WorkspaceType;

/**
 * Droits RGPD du titulaire d'un compte : export de toutes ses données et suppression du compte.
 *
 * Espaces « détenus » : l'espace personnel et tout cabinet ou école dont le compte est le seul
 * membre (sans étudiant inscrit). Ils sont exportés avec leurs lignes déchiffrées et effacés
 * avec le compte. Les autres espaces appartiennent au cabinet ou à l'école (responsable du
 * traitement) : le compte en sort, leurs données restent, et ses traces d'auteur
 * (created_by / updated_by) y sont effacées.
 *
 * Suppression refusée (409) tant que le compte est le seul responsable actif d'un cabinet ou
 * d'une école qui a d'autres membres ou des étudiants (transférer d'abord le rôle de
 * responsable), ou s'il est le dernier administrateur actif. Même règle pour les groupes de
 * partage du catalogue : un espace effacé qui est le seul responsable d'un groupe ayant d'autres
 * membres acceptés bloque la suppression (409 sole_group_responsible, comme
 * CatalogGroups::quitter) ; un groupe dont il est le seul membre accepté est supprimé ; dans les
 * autres groupes, l'espace en sort et ses partages disparaissent (annoncés par deletionImpact).
 * Le journal (admin_log, action account_deleted) ne garde aucune donnée personnelle : ni
 * identifiant, ni adresse, ni nom, seulement des nombres ; les entrées antérieures qui visaient
 * le compte (target_type 'user') perdent leur cible (target_id effacé).
 */
final class AccountService
{
    /** Format du fichier d'export (champ « format »). */
    public const EXPORT_FORMAT = 'vetnutri-account-export';
    public const EXPORT_VERSION = 1;

    private const MESSAGE_FICHES_CITEES = 'Des fiches que vous avez partagées (aliments, équations ou références) sont encore citées par d\'autres espaces : %s ne peut pas être supprimé%s tant que ces citations existent. Demandez aux espaces concernés de les remplacer, ou écrivez à l\'administrateur.';

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly UserRepository $users,
        private readonly WorkspaceService $workspaces,
        private readonly SyncService $sync,
        private readonly Proposals $proposals,
        private readonly AdminLog $adminLog,
        private readonly Clock $clock,
        private readonly ?Revisions $revisions = null,
        private readonly ?\VetNutri\Cases\Directory $directory = null,
        private readonly ?EmailChanges $emailChanges = null,
    ) {
    }

    /**
     * Liens d'une ligne vers une fiche qui peut appartenir à un AUTRE espace (fiche partagée
     * dans un groupe, puis citée) : [table qui cite, colonne, table citée, action de la clé
     * étrangère à la suppression]. Ce sont les clés étrangères à une colonne, sans portée, de
     * migrations/0003_donnees.sql (vérifié par un test).
     */
    public const LIENS_ENTRE_ESPACES = [
        ['FOOD', 'RefRation', 'RATIONS', 'SET NULL'],
        ['FOOD', 'remplacePar', 'FOOD', 'RESTRICT'],
        ['ALIMENTS', 'refAlimUnif', 'FOOD', 'RESTRICT'],
        ['ALIMENTS_RECETTES', 'refAlimUnif', 'FOOD', 'RESTRICT'],
        ['BIBLIO_REFS', 'remplacePar', 'BIBLIO_REFS', 'RESTRICT'],
        ['ALIMENT_BIBLIO_REFS', 'biblioRefUuid', 'BIBLIO_REFS', 'CASCADE'],
        ['EQUATIONS', 'bibRef', 'BIBLIO_REFS', 'SET NULL'],
        ['EQUATIONS', 'remplacePar', 'EQUATIONS', 'RESTRICT'],
        ['REFERENCE_EV', 'remplacePar', 'REFERENCE_EV', 'RESTRICT'],
        ['REFERENCE_EV_EQUATIONS', 'equationId', 'EQUATIONS', 'CASCADE'],
        ['REFERENCE_EV_NUTRIENTS', 'biblioRefId', 'BIBLIO_REFS', 'SET NULL'],
    ];

    /**
     * Fiches des espaces à effacer que des lignes VIVANTES d'autres espaces citent par un lien
     * que l'effacement casserait (refus de la base, ou lignes de l'autre espace effacées sans
     * que ses appareils l'apprennent) : nombre de lignes qui citent, par table citée.
     *
     * @param list<string> $espaces espaces qui seraient effacés
     * @return array<string, int> table citée => lignes d'autres espaces qui la citent
     */
    private function citationsDAutresEspaces(array $espaces): array
    {
        if ($espaces === []) {
            return [];
        }
        $dedans = implode(', ', array_fill(0, count($espaces), '?'));
        $resultat = [];
        foreach (self::LIENS_ENTRE_ESPACES as [$citante, $colonne, $citee, $action]) {
            if ($action === 'SET NULL') {
                continue; // traité à l'effacement (lien vidé, avec une révision)
            }
            $n = (int) $this->db->fetchValue(
                'SELECT COUNT(*) FROM `' . $citante . '` c JOIN `' . $citee . '` p ON p.`uuid` = c.`' . $colonne . '`'
                . ' WHERE p.`workspace_id` IN (' . $dedans . ') AND c.`deleted` = 0'
                . ' AND (c.`workspace_id` IS NULL OR c.`workspace_id` NOT IN (' . $dedans . '))',
                [...$espaces, ...$espaces]
            );
            if ($n > 0) {
                $resultat[$citee] = ($resultat[$citee] ?? 0) + $n;
            }
        }
        return $resultat;
    }

    /**
     * Juste avant l'effacement des espaces : les liens d'autres espaces qui peuvent être vidés
     * le sont ici, avec une nouvelle version et une révision de l'espace touché (ses appareils
     * l'apprennent), au lieu d'être vidés en silence par la base ; les marques de suppression
     * d'autres espaces qui retiendraient encore une fiche sont retirées.
     *
     * @param list<string> $espaces
     */
    private function detacherLesAutresEspaces(array $espaces): void
    {
        if ($espaces === []) {
            return;
        }
        $dedans = implode(', ', array_fill(0, count($espaces), '?'));
        $ailleurs = '(c.`workspace_id` IS NULL OR c.`workspace_id` NOT IN (' . $dedans . '))';
        $maintenant = $this->clock->now()->setTimezone(new \DateTimeZone('UTC'))->format('Y-m-d H:i:s.v');
        foreach (self::LIENS_ENTRE_ESPACES as [$citante, $colonne, $citee, $action]) {
            $jointure = '`' . $citante . '` c JOIN `' . $citee . '` p ON p.`uuid` = c.`' . $colonne . '`';
            if ($action === 'SET NULL') {
                $touches = $this->db->fetchAll(
                    'SELECT DISTINCT c.`workspace_id` AS w FROM ' . $jointure . ' WHERE p.`workspace_id` IN (' . $dedans . ') AND ' . $ailleurs . ' AND c.`workspace_id` IS NOT NULL',
                    [...$espaces, ...$espaces]
                );
                foreach ($touches as $l) {
                    $espace = (string) $l['w'];
                    $revision = $this->revisions?->next($espace) ?? 0;
                    $this->db->execute(
                        'UPDATE ' . $jointure . ' SET c.`' . $colonne . '` = NULL, c.`row_version` = c.`row_version` + 1, c.`updated_by` = NULL, c.`updated_at` = ?, c.`server_revision` = ?'
                        . ' WHERE p.`workspace_id` IN (' . $dedans . ') AND c.`workspace_id` = ?',
                        [$maintenant, $revision, ...$espaces, $espace]
                    );
                }
            } elseif ($action === 'RESTRICT') {
                // Marques de suppression d'autres espaces : elles n'ont plus de contenu, mais
                // leur lien empêcherait l'effacement de la fiche.
                $this->db->execute(
                    'DELETE c FROM ' . $jointure . ' WHERE p.`workspace_id` IN (' . $dedans . ') AND c.`deleted` = 1 AND ' . $ailleurs,
                    [...$espaces, ...$espaces]
                );
            }
        }
    }

    // --- Ce que la suppression ferait -----------------------------------------

    /**
     * Conséquences d'une suppression, montrées avant la confirmation (GET /account/deletion).
     *
     * @return array<string, mixed>
     */
    public function deletionImpact(User $user): array
    {
        $detenus = [];
        $quittes = [];
        $obstacles = [];
        foreach ($this->appartenances($user->id) as $a) {
            $resume = ['id' => $a['id'], 'type' => $a['type'], 'name' => $a['name'], 'role' => $a['role']];
            if ($a['obstacle']) {
                $obstacles[] = $resume + ['otherMembers' => $a['autresMembres'], 'students' => $a['etudiants'], 'mustClose' => $a['aFermer']];
            } elseif ($a['detenu']) {
                $detenus[] = $resume;
            } else {
                $quittes[] = $resume;
            }
        }
        $groupes = $this->groupesCatalogue(array_column($detenus, 'id'));
        $groupesObstacles = [];
        $groupesSupprimes = [];
        $groupesQuittes = [];
        foreach ($groupes as $g) {
            $resume = ['id' => $g['id'], 'name' => $g['name']];
            if ($g['obstacle']) {
                $groupesObstacles[] = $resume + ['otherMembers' => $g['autresMembres']];
            } elseif ($g['supprime']) {
                $groupesSupprimes[] = $resume;
            } else {
                $groupesQuittes[] = $resume + ['sharesRemoved' => $g['partages']];
            }
        }
        $dernierAdmin = $this->estDernierAdministrateur($user);
        $cites = $this->citationsDAutresEspaces(array_column($detenus, 'id'));
        $remises = (int) $this->db->fetchValue('SELECT COUNT(*) FROM exam_submissions WHERE student_user_id = ?', [$user->id]);
        $cas = $this->db->tableExists('shared_cases')
            ? (int) $this->db->fetchValue('SELECT COUNT(*) FROM shared_cases WHERE sender_id = ?', [$user->id])
            : 0;
        return [
            // Cas envoyés pour avis, effacés avec le compte (leurs commentaires aussi).
            'sharedCasesDeleted' => $cas,
            'canDelete' => $obstacles === [] && $groupesObstacles === [] && !$dernierAdmin && $cites === [],
            // Fiches partagées que d'autres espaces citent encore (table citée => lignes qui citent).
            'citedByOtherWorkspaces' => $cites,
            'blockers' => $obstacles,
            'groupBlockers' => $groupesObstacles,
            'groupsDeleted' => $groupesSupprimes,
            'groupsLeft' => $groupesQuittes,
            'lastAdmin' => $dernierAdmin,
            'workspacesDeleted' => $detenus,
            'workspacesLeft' => $quittes,
            'examSubmissionsDeleted' => $remises,
            'totpRequired' => $user->totpEnabled || $user->isAdmin(),
        ];
    }

    // --- Export ----------------------------------------------------------------

    /**
     * Toutes les données du compte, déchiffrées (GET /account/export).
     *
     * @return array<string, mixed>
     */
    public function export(User $user): array
    {
        $appartenances = $this->appartenances($user->id);
        $espaces = [];
        foreach ($appartenances as $a) {
            if (!$a['detenu']) {
                continue;
            }
            $espace = $this->workspaces->get($a['id']);
            $espaces[] = $espace + ['role' => $a['role'], 'rows' => $this->workspaceRows($a['id'])];
        }
        return [
            'format' => self::EXPORT_FORMAT,
            'formatVersion' => self::EXPORT_VERSION,
            'exportedAt' => Dates::toIso($this->clock->now()),
            'roomSchemaVersion' => RoomTables::ROOM_VERSION,
            'profile' => $user->toArray(),
            // Nouvelle adresse de connexion demandée, pas encore confirmée
            'emailChange' => $this->emailChanges?->pending($user->id),
            'terms' => Terms::status($user->termsVersion, Dates::dbToIso($user->termsAcceptedAt)),
            // Inscription à l'annuaire des référents (null : pas inscrit)
            'directory' => $this->directory?->export($user->id),
            'security' => [
                'totpEnabled' => $user->totpEnabled,
                'recoveryCodesLeft' => (int) $this->db->fetchValue(
                    'SELECT COUNT(*) FROM recovery_codes WHERE user_id = ? AND used_at IS NULL',
                    [$user->id]
                ),
                'sessions' => array_map(static fn (array $l): array => [
                    'createdAt' => Dates::dbToIso((string) $l['created_at']),
                    'lastSeenAt' => Dates::dbToIso((string) $l['last_seen_at']),
                    'expiresAt' => Dates::dbToIso((string) $l['expires_at']),
                ], $this->db->fetchAll('SELECT created_at, last_seen_at, expires_at FROM sessions WHERE user_id = ? ORDER BY created_at', [$user->id])),
            ],
            'memberships' => array_map(static fn (array $a): array => [
                'workspaceId' => $a['id'],
                'type' => $a['type'],
                'name' => $a['name'],
                'role' => $a['role'],
                'joinedAt' => $a['joinedAt'],
                'exportedBelow' => $a['detenu'],
            ], $appartenances),
            'workspaces' => $espaces,
            'proposals' => $this->proposals->allForAuthor($user->id),
            'researchDecisions' => $this->decisionsRecherche($user->id),
            'schools' => $this->ecoles($user->id),
            'examSubmissions' => $this->remises($user->id),
            // Comptes Google ou Apple liés (connexion par un fournisseur d'identité)
            'externalIdentities' => $this->identitesExternes($user->id),
            // Cas envoyés pour avis (titre, message, dates ; le contenu est la fiche de l'espace,
            // exportée plus haut), commentaires écrits, boîtes de dépôt, demandes d'organisation.
            'sharedCases' => $this->casEnvoyes($user->id),
            'caseComments' => $this->commentairesDeCas($user->id),
            'caseDropboxes' => $this->boitesDeDepot($user->id),
            'workspaceRequests' => $this->demandesDOrganisation($user->id),
            // Journaux des espaces : actions du compte, ou qui le concernent (l'autre personne n'est pas nommée)
            'workspaceLog' => $this->journauxDesEspaces($user->id),
        ];
    }

    /** @return list<array<string, mixed>> */
    private function casEnvoyes(string $userId): array
    {
        if (!$this->db->tableExists('shared_cases')) {
            return [];
        }
        return array_map(fn (array $l): array => [
            'id' => (string) $l['id'],
            'title' => $this->cipher->decrypt(null, 'shared_cases', 'title_enc', (string) $l['id'], (string) $l['title_enc']),
            'message' => $this->cipher->decryptNullable(null, 'shared_cases', 'message_enc', (string) $l['id'], $l['message_enc'] === null ? null : (string) $l['message_enc']),
            'bytes' => (int) $l['content_bytes'],
            'anonymized' => (bool) $l['anonymized'],
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'expiresAt' => $l['expires_at'] === null ? null : Dates::dbToIso((string) $l['expires_at']),
            'revokedAt' => $l['revoked_at'] === null ? null : Dates::dbToIso((string) $l['revoked_at']),
        ], $this->db->fetchAll(
            'SELECT id, title_enc, message_enc, content_bytes, anonymized, created_at, expires_at, revoked_at
             FROM shared_cases WHERE sender_id = ? ORDER BY created_at, id',
            [$userId]
        ));
    }

    /** @return list<array<string, mixed>> */
    private function commentairesDeCas(string $userId): array
    {
        if (!$this->db->tableExists('shared_case_comments')) {
            return [];
        }
        return array_map(fn (array $l): array => [
            'id' => (string) $l['id'],
            'caseId' => (string) $l['case_id'],
            'kind' => (string) $l['kind'],
            'body' => $this->cipher->decrypt(null, 'shared_case_comments', 'body_enc', (string) $l['id'], (string) $l['body_enc']),
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
        ], $this->db->fetchAll(
            'SELECT id, case_id, kind, body_enc, created_at FROM shared_case_comments WHERE author_id = ? ORDER BY created_at, id',
            [$userId]
        ));
    }

    /** @return list<array<string, mixed>> */
    private function boitesDeDepot(string $userId): array
    {
        if (!$this->db->tableExists('shared_case_dropboxes')) {
            return [];
        }
        return array_map(fn (array $l): array => [
            'id' => (string) $l['id'],
            'title' => $this->cipher->decrypt(null, 'shared_case_dropboxes', 'title_enc', (string) $l['id'], (string) $l['title_enc']),
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
        ], $this->db->fetchAll('SELECT id, title_enc, created_at FROM shared_case_dropboxes WHERE owner_id = ? ORDER BY created_at, id', [$userId]));
    }

    /** @return list<array<string, mixed>> */
    private function journauxDesEspaces(string $userId): array
    {
        if (!$this->db->tableExists('workspace_log')) {
            return [];
        }
        return array_map(static fn (array $l): array => [
            'workspaceId' => (string) $l['workspace_id'],
            'action' => (string) $l['action'],
            'isAuthor' => $l['actor_id'] === $userId,
            'isTarget' => $l['target_user_id'] === $userId,
            'details' => $l['details'] === null ? null : json_decode((string) $l['details'], true),
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
        ], $this->db->fetchAll(
            'SELECT workspace_id, action, actor_id, target_user_id, details, created_at
             FROM workspace_log WHERE actor_id = ? OR target_user_id = ? ORDER BY id',
            [$userId, $userId]
        ));
    }

    /** @return list<array<string, mixed>> */
    private function demandesDOrganisation(string $userId): array
    {
        if (!$this->db->tableExists('workspace_requests')) {
            return [];
        }
        return array_map(fn (array $l): array => [
            'id' => (string) $l['id'],
            'type' => (string) $l['type'],
            'name' => $this->cipher->decrypt(null, 'workspace_requests', 'name_enc', (string) $l['id'], (string) $l['name_enc']),
            'message' => $this->cipher->decryptNullable(null, 'workspace_requests', 'message_enc', (string) $l['id'], $l['message_enc'] === null ? null : (string) $l['message_enc']),
            'status' => (string) $l['status'],
            'reason' => $this->cipher->decryptNullable(null, 'workspace_requests', 'reason_enc', (string) $l['id'], $l['reason_enc'] === null ? null : (string) $l['reason_enc']),
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'decidedAt' => $l['decided_at'] === null ? null : Dates::dbToIso((string) $l['decided_at']),
        ], $this->db->fetchAll(
            'SELECT id, type, name_enc, message_enc, status, reason_enc, created_at, decided_at
             FROM workspace_requests WHERE user_id = ? ORDER BY created_at, id',
            [$userId]
        ));
    }

    /**
     * Comptes Google ou Apple liés : fournisseur, adresse transmise, dates (table absente : aucun).
     *
     * @return list<array<string, mixed>>
     */
    private function identitesExternes(string $userId): array
    {
        if (!$this->db->tableExists('user_identities')) {
            return [];
        }
        return array_map(fn (array $l): array => [
            'provider' => (string) $l['provider'],
            'email' => $this->cipher->decryptNullable(null, 'user_identities', 'email_enc', (string) $l['id'], $l['email_enc'] === null ? null : (string) $l['email_enc']),
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'lastUsedAt' => Dates::dbToIso($l['last_used_at'] === null ? null : (string) $l['last_used_at']),
        ], $this->db->fetchAll('SELECT id, provider, email_enc, created_at, last_used_at FROM user_identities WHERE user_id = ? ORDER BY created_at', [$userId]));
    }

    /**
     * Lignes non supprimées d'un espace, par table, au format des lignes Room (déchiffrées).
     *
     * @return array<string, list<array<string, mixed>>>
     */
    public function workspaceRows(string $workspaceId): array
    {
        $resultat = [];
        foreach (RoomTables::ORDER as $table) {
            $lignes = $this->db->fetchAll(
                'SELECT * FROM `' . $table . '` WHERE workspace_id = ? AND deleted = 0',
                [$workspaceId]
            );
            if ($lignes === []) {
                continue;
            }
            $resultat[$table] = array_map(fn (array $l): array => $this->sync->changeOf($table, $l)['row'], $lignes);
        }
        return $resultat;
    }

    /** Accords de recherche donnés ou retirés, oppositions notées par le compte. */
    private function decisionsRecherche(string $userId): array
    {
        $accords = $this->db->fetchAll(
            'SELECT workspace_id, granted, policy_version, decided_at FROM research_consents WHERE decided_by = ? ORDER BY decided_at, id',
            [$userId]
        );
        $oppositions = $this->db->fetchAll(
            'SELECT workspace_id, animal_uuid, decided_at FROM research_opt_outs WHERE decided_by = ? ORDER BY decided_at',
            [$userId]
        );
        return [
            'consents' => array_map(static fn (array $l): array => [
                'workspaceId' => (string) $l['workspace_id'],
                'granted' => (int) $l['granted'] === 1,
                'policyVersion' => (string) $l['policy_version'],
                'decidedAt' => Dates::dbToIso((string) $l['decided_at']),
            ], $accords),
            'optOuts' => array_map(static fn (array $l): array => [
                'workspaceId' => (string) $l['workspace_id'],
                'animalId' => (string) $l['animal_uuid'],
                'decidedAt' => Dates::dbToIso((string) $l['decided_at']),
            ], $oppositions),
        ];
    }

    /** @return list<array<string, mixed>> écoles où le compte est inscrit comme étudiant */
    private function ecoles(string $userId): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT s.workspace_id, s.display_name_enc, s.email_enc, s.student_number_enc, s.created_at, w.name_enc
             FROM school_students s JOIN workspaces w ON w.id = s.workspace_id
             WHERE s.user_id = ? ORDER BY s.created_at',
            [$userId]
        );
        return array_map(function (array $l) use ($userId): array {
            $ecole = (string) $l['workspace_id'];
            $cle = SchoolStudents::idLigne($ecole, $userId);
            return [
                'schoolId' => $ecole,
                'schoolName' => $this->cipher->decrypt($ecole, 'workspaces', 'name_enc', $ecole, (string) $l['name_enc']),
                'displayName' => $this->dechiffrerNullable($ecole, 'school_students', 'display_name_enc', $cle, $l['display_name_enc']),
                'email' => $this->dechiffrerNullable($ecole, 'school_students', 'email_enc', $cle, $l['email_enc']),
                'studentNumber' => $this->dechiffrerNullable($ecole, 'school_students', 'student_number_enc', $cle, $l['student_number_enc']),
                'groups' => array_map(
                    fn (array $g): string => $this->cipher->decrypt($ecole, 'student_groups', 'name_enc', (string) $g['id'], (string) $g['name_enc']),
                    $this->db->fetchAll(
                        'SELECT g.id, g.name_enc FROM student_group_members m JOIN student_groups g ON g.id = m.group_id WHERE m.workspace_id = ? AND m.user_id = ?',
                        [$ecole, $userId]
                    )
                ),
                'enrolledAt' => Dates::dbToIso((string) $l['created_at']),
            ];
        }, $lignes);
    }

    /** @return list<array<string, mixed>> copies remises (et notes publiées) */
    private function remises(string $userId): array
    {
        $lignes = $this->db->fetchAll(
            'SELECT s.*, e.title, e.exam_code, e.exercise_code, e.grades_published_at, e.status, e.opens_at, e.closes_at, w.name_enc,
                    r.result_enc, r.graded_attempt
             FROM exam_submissions s
             JOIN exams e ON e.id = s.exam_id
             JOIN workspaces w ON w.id = s.workspace_id
             LEFT JOIN exam_results r ON r.submission_id = s.id
             WHERE s.student_user_id = ? ORDER BY s.submitted_at, s.id',
            [$userId]
        );
        return array_map(function (array $l): array {
            $ecole = (string) $l['workspace_id'];
            $id = (string) $l['id'];
            $copie = $this->cipher->decrypt($ecole, 'exam_submissions', 'copy_enc', $id, (string) $l['copy_enc']);
            $note = null;
            if ($l['result_enc'] !== null && ExamService::notesVisiblesDeLEtudiant($l, $this->clock->now())) {
                $note = json_decode($this->cipher->decrypt($ecole, 'exam_results', 'result_enc', $id, (string) $l['result_enc']), true);
            }
            return [
                'id' => $id,
                'schoolId' => $ecole,
                'schoolName' => $this->cipher->decrypt($ecole, 'workspaces', 'name_enc', $ecole, (string) $l['name_enc']),
                'examTitle' => (string) $l['title'],
                'examCode' => (string) $l['exam_code'],
                'exerciseCode' => (string) $l['exercise_code'],
                'attempt' => (int) $l['attempt'],
                'firstSubmittedAt' => Dates::dbToIso((string) $l['first_submitted_at']),
                'submittedAt' => Dates::dbToIso((string) $l['submitted_at']),
                'copy' => json_decode($copie, true) ?? $copie,
                'result' => $note,
            ];
        }, $lignes);
    }

    private function dechiffrerNullable(string $espace, string $table, string $colonne, string $ligne, mixed $valeur): ?string
    {
        return $this->cipher->decryptNullable($espace, $table, $colonne, $ligne, $valeur === null ? null : (string) $valeur);
    }

    // --- Suppression -------------------------------------------------------------

    /**
     * Supprime le compte (identité déjà vérifiée par le contrôleur). Une transaction : espaces
     * détenus effacés (leurs lignes suivent par les clés étrangères), traces d'auteur effacées
     * dans les espaces quittés, compte effacé (sessions, appartenances, jetons, codes de secours,
     * inscriptions et copies d'examen suivent).
     *
     * @return array{workspacesDeleted: int, workspacesLeft: int}
     */
    public function delete(User $user): array
    {
        $resultat = $this->db->transaction(function () use ($user): array {
            // Verrou du compte : deux suppressions simultanées ne se croisent pas.
            $this->db->fetchOne('SELECT id FROM users WHERE id = ? FOR UPDATE', [$user->id])
                ?? throw ApiException::notFound('account_not_found', 'Compte introuvable.');
            if ($this->estDernierAdministrateur($user, true)) {
                throw ApiException::conflict('last_admin', 'Vous êtes le dernier administrateur actif : nommez-en un autre avant de supprimer votre compte.');
            }
            $appartenances = $this->appartenances($user->id, true);
            $obstacles = array_values(array_filter($appartenances, static fn (array $a): bool => $a['obstacle']));
            if ($obstacles !== []) {
                if (array_filter($obstacles, static fn (array $a): bool => !$a['aFermer']) === []) {
                    throw new ApiException(409, 'organisation_to_close', 'Des membres ou des étudiants ont été retirés récemment de votre organisation : fermez-la d\'abord (« Organisation », « Sécurité »), ou attendez ' . WorkspaceClosure::DELAI_JOURS . ' jours après le dernier retrait.', [
                        'workspaces' => array_map(static fn (array $a): array => ['id' => $a['id'], 'type' => $a['type'], 'name' => $a['name']], $obstacles),
                    ]);
                }
                throw new ApiException(409, 'sole_responsible', 'Vous êtes le seul responsable d\'une clinique ou d\'une école qui a d\'autres membres : confiez ce rôle à un autre membre (ou retirez les membres) avant de supprimer votre compte.', [
                    'workspaces' => array_map(static fn (array $a): array => ['id' => $a['id'], 'type' => $a['type'], 'name' => $a['name']], $obstacles),
                ]);
            }
            $detenus = array_values(array_filter($appartenances, static fn (array $a): bool => $a['detenu']));
            $this->effacerEspaces(array_column($detenus, 'id'), true);
            // Traces d'auteur dans les espaces quittés et la base partagée.
            foreach (RoomTables::ORDER as $table) {
                foreach (['created_by', 'updated_by'] as $colonne) {
                    $this->db->execute(
                        'UPDATE `' . $table . '` SET `' . $colonne . '` = NULL WHERE `' . $colonne . '` = ?',
                        [$user->id]
                    );
                }
            }
            $this->db->execute('UPDATE users SET validated_by = NULL WHERE validated_by = ?', [$user->id]);
            // Anciennes entrées du journal qui visaient le compte : l'action reste, la cible part.
            $this->db->execute("UPDATE admin_log SET target_id = NULL WHERE target_type = 'user' AND target_id = ?", [$user->id]);
            $this->db->execute('DELETE FROM users WHERE id = ?', [$user->id]);
            $compte = [
                'workspacesDeleted' => count($detenus),
                'workspacesLeft' => count($appartenances) - count($detenus),
            ];
            $this->adminLog->record(null, 'account_deleted', null, null, ['source' => 'self'] + $compte);
            return $compte;
        });
        return $resultat;
    }

    /**
     * 409 si l'effacement de ces espaces (fermeture d'une organisation) rencontre un obstacle :
     * groupe de partage sans autre responsable, fiches citées par d'autres espaces.
     *
     * @param list<string> $espaces
     */
    public function assertErasable(array $espaces): void
    {
        $this->exigerEffacables($espaces, false);
    }

    /**
     * Efface des espaces et tout leur contenu (fermeture d'une organisation), avec les mêmes
     * garanties pour les autres espaces que la suppression d'un compte. Dans une transaction.
     *
     * @param list<string> $espaces
     */
    public function eraseWorkspaces(array $espaces): void
    {
        $this->effacerEspaces($espaces, false);
    }

    /** @param list<string> $espaces */
    private function effacerEspaces(array $espaces, bool $avecLeCompte): void
    {
        foreach ($this->exigerEffacables($espaces, $avecLeCompte) as $g) {
            if ($g['supprime']) {
                $this->db->execute('DELETE FROM catalog_groups WHERE id = ?', [$g['id']]);
            }
        }
        $this->detacherLesAutresEspaces($espaces);
        foreach ($espaces as $id) {
            // Demande de création : elle garderait le nom de l'organisation effacée.
            $this->db->execute('DELETE FROM workspace_requests WHERE workspace_id = ?', [$id]);
            $this->db->execute('DELETE FROM workspaces WHERE id = ?', [$id]);
        }
    }

    /**
     * @param list<string> $espaces
     * @return list<array{id: string, name: string, autresMembres: int, partages: int, supprime: bool, obstacle: bool}>
     *         groupes de partage touchés
     */
    private function exigerEffacables(array $espaces, bool $avecLeCompte): array
    {
        $groupes = $this->groupesCatalogue($espaces, true);
        $obstacles = array_values(array_filter($groupes, static fn (array $g): bool => $g['obstacle']));
        if ($obstacles !== []) {
            throw new ApiException(409, 'sole_group_responsible', ($avecLeCompte ? 'Un de vos espaces' : 'Cette organisation')
                . ' est le seul responsable d\'un groupe de partage qui a d\'autres membres : nommez un autre espace responsable avant de '
                . ($avecLeCompte ? 'supprimer votre compte.' : 'la fermer.'), [
                'groups' => array_map(static fn (array $g): array => ['id' => $g['id'], 'name' => $g['name']], $obstacles),
            ]);
        }
        $cites = $this->citationsDAutresEspaces($espaces);
        if ($cites !== []) {
            throw new ApiException(409, 'cited_by_other_workspaces',
                $avecLeCompte ? sprintf(self::MESSAGE_FICHES_CITEES, 'votre compte', '') : sprintf(self::MESSAGE_FICHES_CITEES, 'l\'organisation', 'e'),
                ['citedRows' => $cites]);
        }
        return $groupes;
    }

    // --- Outils ------------------------------------------------------------------

    /**
     * Espaces du compte, avec ce que la suppression en ferait.
     *
     * @return list<array{id: string, type: string, name: string, role: string, joinedAt: string|null,
     *                    autresMembres: int, etudiants: int, detenu: bool, obstacle: bool, aFermer: bool}>
     */
    private function appartenances(string $userId, bool $verrouiller = false): array
    {
        $resultat = [];
        foreach ($this->workspaces->listForUser($userId) as $espace) {
            $id = (string) $espace['id'];
            $type = (string) $espace['type'];
            $role = (string) $espace['role'];
            $autres = (int) $this->db->fetchValue(
                'SELECT COUNT(*) FROM workspace_members WHERE workspace_id = ? AND user_id <> ?' . ($verrouiller ? ' FOR UPDATE' : ''),
                [$id, $userId]
            );
            $etudiants = $type === WorkspaceType::PERSONAL ? 0 : (int) $this->db->fetchValue(
                'SELECT COUNT(*) FROM school_students WHERE workspace_id = ? AND user_id <> ?',
                [$id, $userId]
            );
            $autresResponsables = (int) $this->db->fetchValue(
                "SELECT COUNT(*) FROM workspace_members m JOIN users u ON u.id = m.user_id
                 WHERE m.workspace_id = ? AND m.user_id <> ? AND m.role = 'responsable' AND u.status = 'active'",
                [$id, $userId]
            );
            $detenu = $type === WorkspaceType::PERSONAL || ($autres === 0 && $etudiants === 0);
            // Vidée de ses membres ou de ses étudiants depuis peu : elle passe par la fermeture
            // (délai, personnes prévenues), sinon un responsable effacerait aussitôt le travail
            // de ceux qu'il vient de retirer.
            $aFermer = $detenu && $type !== WorkspaceType::PERSONAL && $this->videeDepuisPeu($id);
            $detenu = $detenu && !$aFermer;
            $obstacle = $aFermer || (!$detenu && $role === Role::RESPONSABLE && $autresResponsables === 0);
            $resultat[] = [
                'id' => $id,
                'type' => $type,
                'name' => (string) $espace['name'],
                'role' => $role,
                'joinedAt' => $this->dateAdhesion($id, $userId),
                'autresMembres' => $autres,
                'etudiants' => $etudiants,
                'detenu' => $detenu,
                'obstacle' => $obstacle,
                'aFermer' => $aFermer,
            ];
        }
        return $resultat;
    }

    /** Des membres ou des étudiants ont été retirés pendant la durée du délai de fermeture. */
    private function videeDepuisPeu(string $workspaceId): bool
    {
        return $this->db->fetchValue(
            "SELECT 1 FROM workspace_log WHERE workspace_id = ? AND created_at > ?
             AND action IN ('member_remove', 'student_remove', 'student_unenroll') LIMIT 1",
            [$workspaceId, Dates::toDb($this->clock->now()->modify('-' . WorkspaceClosure::DELAI_JOURS . ' days'))]
        ) !== null;
    }

    /**
     * Groupes de partage du catalogue où un des espaces effacés est membre accepté, avec ce que
     * la suppression en ferait : groupe supprimé (aucun autre membre accepté), obstacle (seul
     * responsable alors que d'autres membres restent) ou groupe quitté (partages retirés).
     *
     * @param list<string> $espaces
     * @return list<array{id: string, name: string, autresMembres: int, partages: int, supprime: bool, obstacle: bool}>
     */
    private function groupesCatalogue(array $espaces, bool $verrouiller = false): array
    {
        if ($espaces === []) {
            return [];
        }
        $marques = implode(',', array_fill(0, count($espaces), '?'));
        $lignes = $this->db->fetchAll(
            "SELECT group_id, MAX(role = 'responsable') AS responsable FROM catalog_group_members
             WHERE workspace_id IN ($marques) AND status = 'accepted' GROUP BY group_id ORDER BY group_id",
            $espaces
        );
        $resultat = [];
        foreach ($lignes as $l) {
            $groupe = (string) $l['group_id'];
            $autres = (int) $this->db->fetchValue(
                "SELECT COUNT(*) FROM catalog_group_members WHERE group_id = ? AND status = 'accepted' AND workspace_id NOT IN ($marques)"
                    . ($verrouiller ? ' FOR UPDATE' : ''),
                array_merge([$groupe], $espaces)
            );
            $autresResponsables = (int) $this->db->fetchValue(
                "SELECT COUNT(*) FROM catalog_group_members WHERE group_id = ? AND status = 'accepted' AND role = 'responsable' AND workspace_id NOT IN ($marques)",
                array_merge([$groupe], $espaces)
            );
            $partages = (int) $this->db->fetchValue(
                "SELECT COUNT(*) FROM catalog_shares WHERE group_id = ? AND owner_workspace_id IN ($marques)",
                array_merge([$groupe], $espaces)
            );
            $chiffre = $this->db->fetchValue('SELECT name_enc FROM catalog_groups WHERE id = ?', [$groupe]);
            $supprime = $autres === 0;
            $resultat[] = [
                'id' => $groupe,
                'name' => $chiffre === null ? '' : $this->cipher->decrypt(null, 'catalog_groups', 'name_enc', $groupe, (string) $chiffre),
                'autresMembres' => $autres,
                'partages' => $partages,
                'supprime' => $supprime,
                'obstacle' => !$supprime && (int) $l['responsable'] === 1 && $autresResponsables === 0,
            ];
        }
        return $resultat;
    }

    private function dateAdhesion(string $workspaceId, string $userId): ?string
    {
        $date = $this->db->fetchValue('SELECT created_at FROM workspace_members WHERE workspace_id = ? AND user_id = ?', [$workspaceId, $userId]);
        return $date === null ? null : Dates::dbToIso((string) $date);
    }

    private function estDernierAdministrateur(User $user, bool $verrouiller = false): bool
    {
        if (!$user->isAdmin() || $user->status !== User::STATUS_ACTIVE) {
            return false;
        }
        $autres = (int) $this->db->fetchValue(
            "SELECT COUNT(*) FROM users WHERE role = 'admin' AND status = 'active' AND id <> ?" . ($verrouiller ? ' FOR UPDATE' : ''),
            [$user->id]
        );
        return $autres === 0;
    }
}
