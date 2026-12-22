<?php

declare(strict_types=1);

namespace VetNutri\Catalog;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Mail\Mailer;
use VetNutri\Mail\MailTemplates;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Log;
use VetNutri\Support\Uuid;
use VetNutri\User\User;
use VetNutri\User\UserRepository;
use VetNutri\Workspace\Access;
use VetNutri\Workspace\Membership;
use VetNutri\Workspace\Role;
use VetNutri\Workspace\WorkspaceService;
use VetNutri\Workspace\WorkspaceType;

/**
 * Groupes de partage des bases personnelles et partages (étude, « Partage
 * de bases personnelles »). Tables catalog_groups, catalog_group_members,
 * catalog_shares.
 *
 * Un MEMBRE de groupe est un ESPACE : l'espace personnel d'un compte invité
 * par son adresse, ou un cabinet / une école (tous ses membres voient alors
 * les partages). Les décisions d'un espace (accepter, refuser, quitter,
 * partager) sont prises par un responsable de cet espace (partager : un
 * vétérinaire suffit). Un compte est « responsable du groupe » s'il est
 * responsable d'un espace membre accepté avec le rôle responsable.
 *
 * Règles tenues ici :
 *  - un groupe garde toujours au moins un espace responsable accepté (sinon
 *    409 last_responsable) ; le dernier membre qui part supprime le groupe ;
 *  - un groupe n'existe pas pour un compte dont aucun espace n'y est invité
 *    ou membre (404 group_not_found, comme un groupe inexistant) ;
 *  - invitation par adresse : réponse identique que l'adresse ait un compte
 *    actif ou non ; une invitation n'apparaît aux autres membres qu'une fois
 *    acceptée (sinon la liste dirait que l'adresse a un compte) ; aucune
 *    adresse n'est jamais renvoyée ;
 *  - nom du groupe chiffré avec la clé système (données associées
 *    catalog_groups.name_enc.<id>) ;
 *  - quitter ou être retiré d'un groupe supprime les partages de l'espace
 *    avec ce groupe.
 */
final class CatalogGroups
{
    public const ROLE_RESPONSABLE = 'responsable';
    public const ROLE_MEMBRE = 'membre';
    public const ROLES = [self::ROLE_RESPONSABLE, self::ROLE_MEMBRE];

    public const STATUS_INVITED = 'invited';
    public const STATUS_ACCEPTED = 'accepted';
    public const STATUS_DECLINED = 'declined';

    public const NAME_MAX = 200;
    /** Groupes qu'un compte peut avoir créés en même temps. */
    public const MAX_GROUPES_PAR_COMPTE = 20;
    /** Invitations par courriel : par compte invitant et par heure ; par adresse invitée et par jour. */
    public const INVITATIONS_PAR_HEURE = 20;
    public const INVITATIONS_PAR_ADRESSE_ET_PAR_JOUR = 3;

    /**
     * Comme Access : un espace qui exige la double authentification ne donne rien à un membre
     * qui ne l'a pas activée. Paramètre : maintenant.
     */
    private const ACCES_OUVERT = 'JOIN workspaces wo ON wo.id = wm.workspace_id JOIN users wu ON wu.id = wm.user_id
                 AND (wo.totp_required_from IS NULL OR wo.totp_required_from > ? OR wu.totp_enabled = 1)';

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly WorkspaceService $workspaces,
        private readonly UserRepository $users,
        private readonly Access $access,
        private readonly Fiches $fiches,
        private readonly Mailer $mailer,
        private readonly MailTemplates $templates,
        private readonly Clock $clock,
    ) {
    }

    // --- Groupes ----------------------------------------------------------------

    /**
     * Crée un groupe ; l'espace créateur ($workspaceId, null : espace personnel)
     * en est le responsable. L'utilisateur doit être responsable de cet espace.
     *
     * @return array<string, mixed>
     */
    public function create(User $user, ?string $workspaceId, string $nom): array
    {
        $nom = self::validerNom($nom);
        $espace = $workspaceId ?? $this->workspaces->personalWorkspaceId($user->id)
            ?? throw ApiException::notFound('workspace_not_found', 'Espace de travail introuvable.');
        $this->access->require($user->id, $espace, Role::MANAGERS);
        $id = Uuid::v4();
        $maintenant = $this->maintenant();
        $this->db->transaction(function () use ($id, $nom, $espace, $user, $maintenant): void {
            $this->db->fetchValue('SELECT id FROM users WHERE id = ? FOR UPDATE', [$user->id]);
            if ((int) $this->db->fetchValue('SELECT COUNT(*) FROM catalog_groups WHERE created_by = ?', [$user->id]) >= self::MAX_GROUPES_PAR_COMPTE) {
                throw ApiException::conflict('too_many_groups', sprintf('Vous avez déjà créé %d groupes de partage : supprimez-en un avant d\'en créer un autre.', self::MAX_GROUPES_PAR_COMPTE));
            }
            $this->db->insert('catalog_groups', [
                'id' => $id,
                'name_enc' => $this->cipher->encrypt(null, 'catalog_groups', 'name_enc', $id, $nom),
                'created_by' => $user->id,
                'created_at' => $maintenant,
                'updated_at' => $maintenant,
            ]);
            $this->db->insert('catalog_group_members', [
                'group_id' => $id,
                'workspace_id' => $espace,
                'role' => self::ROLE_RESPONSABLE,
                'status' => self::STATUS_ACCEPTED,
                'invited_by' => $user->id,
                'created_at' => $maintenant,
                'updated_at' => $maintenant,
            ]);
        });
        return $this->get($user, $id);
    }

    /**
     * Groupes où l'un des espaces du compte est invité ou membre, avec, pour
     * chacun de ces espaces, son rôle et l'état de l'invitation.
     *
     * @return list<array<string, mixed>>
     */
    public function listForUser(User $user): array
    {
        $lignes = $this->db->fetchAll(
            "SELECT gm.group_id, gm.workspace_id, gm.role, gm.status, gm.invited_by, gm.created_at, wm.role AS role_espace
             FROM catalog_group_members gm
             JOIN workspace_members wm ON wm.workspace_id = gm.workspace_id AND wm.user_id = ?
             " . self::ACCES_OUVERT . "
             WHERE gm.status IN ('invited', 'accepted')
             ORDER BY gm.group_id, gm.workspace_id",
            [$user->id, Dates::toDb($this->clock->now())]
        );
        $parGroupe = [];
        foreach ($lignes as $l) {
            $parGroupe[(string) $l['group_id']][] = $l;
        }
        $resultat = [];
        foreach ($parGroupe as $groupeId => $miennes) {
            $resultat[] = $this->resume((string) $groupeId, $miennes);
        }
        usort($resultat, static fn (array $a, array $b): int => [$a['name'], $a['id']] <=> [$b['name'], $b['id']]);
        return $resultat;
    }

    /**
     * Détail d'un groupe : mes espaces (rôle, état), et pour un membre
     * accepté la liste des membres acceptés (nom de l'espace, ou nom affiché
     * du titulaire d'un espace personnel ; jamais d'adresse).
     *
     * @return array<string, mixed>
     */
    public function get(User $user, string $groupId): array
    {
        $miennes = $this->miennes($user, $groupId);
        $groupe = $this->resume($groupId, $miennes);
        $accepte = array_filter($miennes, static fn (array $l): bool => $l['status'] === self::STATUS_ACCEPTED) !== [];
        $groupe['members'] = null;
        if ($accepte) {
            $mesEspaces = array_map(static fn (array $l): string => (string) $l['workspace_id'], $miennes);
            $membres = $this->db->fetchAll(
                "SELECT workspace_id, role, status, created_at, updated_at FROM catalog_group_members
                 WHERE group_id = ? AND status = 'accepted'
                 ORDER BY (role = 'responsable') DESC, created_at, workspace_id",
                [$groupId]
            );
            $groupe['members'] = array_map(fn (array $m): array => $this->espaceAffiche((string) $m['workspace_id']) + [
                'role' => (string) $m['role'],
                'status' => (string) $m['status'],
                'mine' => in_array((string) $m['workspace_id'], $mesEspaces, true),
                'since' => Dates::dbToIso((string) $m['updated_at']),
            ], $membres);
        }
        return $groupe;
    }

    /** @return array<string, mixed> */
    public function rename(User $user, string $groupId, string $nom): array
    {
        $nom = self::validerNom($nom);
        $this->db->transaction(function () use ($user, $groupId, $nom): void {
            $this->verrouiller($groupId);
            $this->exigerResponsable($user, $groupId);
            $this->db->execute(
                'UPDATE catalog_groups SET name_enc = ?, updated_at = ? WHERE id = ?',
                [$this->cipher->encrypt(null, 'catalog_groups', 'name_enc', $groupId, $nom), $this->maintenant(), $groupId]
            );
        });
        return $this->get($user, $groupId);
    }

    /** Supprime le groupe (membres et partages : clés étrangères en cascade). */
    public function delete(User $user, string $groupId): void
    {
        $this->db->transaction(function () use ($user, $groupId): void {
            $this->verrouiller($groupId);
            $this->exigerResponsable($user, $groupId);
            $this->db->execute('DELETE FROM catalog_groups WHERE id = ?', [$groupId]);
        });
    }

    // --- Invitations et membres -------------------------------------------------

    /**
     * Invite l'espace personnel du compte de l'adresse $email (réponse null,
     * identique que le compte existe ou non ; courriel au compte s'il existe
     * et qu'il est actif), ou l'espace $workspaceId dont l'invitant est
     * membre (réponse : le membre invité). Responsable du groupe seulement.
     *
     * @return array<string, mixed>|null
     */
    public function invite(User $user, string $groupId, ?string $email, ?string $workspaceId): ?array
    {
        if (($email === null) === ($workspaceId === null)) {
            throw ApiException::validation('Indiquez soit « email », soit « workspaceId ».', $email === null ? 'email' : 'workspaceId');
        }
        if ($workspaceId !== null) {
            $this->access->require($user->id, $workspaceId); // espace dont l'invitant est membre (404 sinon)
            return $this->db->transaction(function () use ($user, $groupId, $workspaceId): array {
                $this->verrouiller($groupId);
                $this->exigerResponsable($user, $groupId);
                $actuel = $this->membre($groupId, $workspaceId);
                if ($actuel !== null && $actuel['status'] === self::STATUS_ACCEPTED) {
                    throw ApiException::conflict('already_member', 'Cet espace est déjà membre du groupe.');
                }
                $this->inviterEspace($groupId, $workspaceId, $user->id, $actuel);
                return $this->espaceAffiche($workspaceId) + ['role' => self::ROLE_MEMBRE, 'status' => self::STATUS_INVITED];
            });
        }

        $adresse = trim((string) $email);
        if ($adresse === '' || mb_strlen($adresse) > 254 || filter_var($adresse, FILTER_VALIDATE_EMAIL) === false) {
            throw ApiException::validation('Adresse électronique invalide.', 'email');
        }
        $invite = $this->db->transaction(function () use ($user, $groupId, $adresse): ?User {
            $this->verrouiller($groupId);
            $this->exigerResponsable($user, $groupId);
            $compte = $this->users->findByEmail($adresse);
            if ($compte === null || !$compte->isActive()) {
                return null; // rien à faire, même réponse
            }
            $espace = $this->workspaces->personalWorkspaceId($compte->id);
            if ($espace === null) {
                return null;
            }
            $actuel = $this->membre($groupId, $espace);
            if ($actuel !== null && $actuel['status'] !== self::STATUS_DECLINED) {
                return null; // déjà invité ou membre : même réponse, pas de nouveau courriel
            }
            $this->inviterEspace($groupId, $espace, $user->id, $actuel);
            return $compte;
        });
        if ($invite !== null && $invite->id !== $user->id) {
            $this->envoyer(fn () => $this->templates->catalogGroupInvitation(
                $invite->email,
                $invite->displayName,
                $this->nom($groupId),
                $user->displayName
            ));
        }
        return null;
    }

    /**
     * Annule l'invitation encore en attente de l'adresse $email (aucun effet
     * si l'adresse n'a pas de compte ou n'est pas invitée : même réponse).
     */
    public function cancelInvitation(User $user, string $groupId, string $email): void
    {
        $this->db->transaction(function () use ($user, $groupId, $email): void {
            $this->verrouiller($groupId);
            $this->exigerResponsable($user, $groupId);
            $compte = $this->users->findByEmail(trim($email));
            $espace = $compte === null ? null : $this->workspaces->personalWorkspaceId($compte->id);
            if ($espace !== null) {
                $this->db->execute(
                    "DELETE FROM catalog_group_members WHERE group_id = ? AND workspace_id = ? AND status = 'invited'",
                    [$groupId, $espace]
                );
            }
        });
    }

    /**
     * Réponse d'un espace invité (responsable de l'espace). $workspaceId
     * null : le seul espace invité dont le compte est responsable.
     *
     * @return array<string, mixed>
     */
    public function respond(User $user, string $groupId, ?string $workspaceId, bool $accepter): array
    {
        $this->db->transaction(function () use ($user, $groupId, $workspaceId, $accepter): void {
            $this->verrouiller($groupId);
            $miennes = $this->miennes($user, $groupId);
            if ($workspaceId === null) {
                $invites = array_values(array_filter(
                    $miennes,
                    static fn (array $l): bool => $l['status'] === self::STATUS_INVITED && $l['role_espace'] === Role::RESPONSABLE
                ));
                if (count($invites) !== 1) {
                    throw ApiException::validation('Précisez l\'espace invité (« workspaceId »).', 'workspaceId');
                }
                $workspaceId = (string) $invites[0]['workspace_id'];
            }
            $this->access->require($user->id, $workspaceId, Role::MANAGERS);
            $actuel = $this->membre($groupId, $workspaceId) ?? throw self::introuvable();
            if ($actuel['status'] !== self::STATUS_INVITED) {
                throw ApiException::conflict('invalid_status', 'Cet espace n\'a pas d\'invitation en attente dans ce groupe.');
            }
            $this->db->execute(
                'UPDATE catalog_group_members SET status = ?, updated_at = ? WHERE group_id = ? AND workspace_id = ?',
                [$accepter ? self::STATUS_ACCEPTED : self::STATUS_DECLINED, $this->maintenant(), $groupId, $workspaceId]
            );
        });
        return $this->resume($groupId, $this->miennes($user, $groupId, true));
    }

    /**
     * Départ d'un espace (responsable de l'espace). Le dernier responsable
     * ne part pas s'il reste d'autres membres ; le dernier membre supprime le
     * groupe. Ses partages avec le groupe sont supprimés.
     */
    public function leave(User $user, string $groupId, string $workspaceId): void
    {
        $this->db->transaction(function () use ($user, $groupId, $workspaceId): void {
            $this->verrouiller($groupId);
            $this->miennes($user, $groupId); // 404 si le groupe n'existe pas pour ce compte
            $this->access->require($user->id, $workspaceId, Role::MANAGERS);
            $this->retirer($groupId, $workspaceId);
        });
    }

    /** Retire un espace du groupe (responsable du groupe), invitation en attente comprise. */
    public function removeMember(User $user, string $groupId, string $workspaceId): void
    {
        $this->db->transaction(function () use ($user, $groupId, $workspaceId): void {
            $this->verrouiller($groupId);
            $this->exigerResponsable($user, $groupId);
            $this->retirer($groupId, $workspaceId);
        });
    }

    /** Change le rôle d'un membre accepté (responsable du groupe). */
    public function changeRole(User $user, string $groupId, string $workspaceId, string $role): array
    {
        if (!in_array($role, self::ROLES, true)) {
            throw ApiException::validation('Rôle inconnu (responsable ou membre).', 'role');
        }
        return $this->db->transaction(function () use ($user, $groupId, $workspaceId, $role): array {
            $this->verrouiller($groupId);
            $this->exigerResponsable($user, $groupId);
            $actuel = $this->membre($groupId, $workspaceId);
            if ($actuel === null || $actuel['status'] !== self::STATUS_ACCEPTED) {
                throw ApiException::notFound('member_not_found', 'Cet espace n\'est pas membre du groupe.');
            }
            if ($actuel['role'] === self::ROLE_RESPONSABLE && $role !== self::ROLE_RESPONSABLE) {
                $this->exigerAutreResponsable($groupId, $workspaceId);
            }
            $this->db->execute(
                'UPDATE catalog_group_members SET role = ?, updated_at = ? WHERE group_id = ? AND workspace_id = ?',
                [$role, $this->maintenant(), $groupId, $workspaceId]
            );
            return $this->espaceAffiche($workspaceId) + ['role' => $role, 'status' => self::STATUS_ACCEPTED];
        });
    }

    // --- Partages ---------------------------------------------------------------

    /**
     * Partage une fiche personnelle de l'espace ($table, $rowId) ou toute sa
     * base (les deux null) avec un groupe dont l'espace est membre accepté.
     * Renvoie [partage, créé] (un partage existant est renvoyé tel quel).
     *
     * @return array{0: array<string, mixed>, 1: bool}
     */
    public function share(Membership $membre, string $groupId, ?string $table, ?string $rowId): array
    {
        if (($table === null) !== ($rowId === null)) {
            throw ApiException::validation('Indiquez « table » et « rowId » ensemble (fiche), ou aucun des deux (toute la base).', $table === null ? 'table' : 'rowId');
        }
        if ($table !== null && !Fiches::isVersioned($table)) {
            throw ApiException::validation('Table de fiche inconnue (FOOD, REFERENCE_EV, EQUATIONS, BIBLIO_REFS ou CUSTOM_NUTRIENTS).', 'table');
        }
        $espace = $membre->workspaceId;
        return $this->db->transaction(function () use ($membre, $espace, $groupId, $table, $rowId): array {
            $this->verrouiller($groupId);
            $actuel = $this->membre($groupId, $espace);
            if ($actuel === null || $actuel['status'] !== self::STATUS_ACCEPTED) {
                throw self::introuvable();
            }
            if ($table !== null) {
                $lue = $this->fiches->read($table, (string) $rowId, $espace);
                if ($lue === null || $lue['root']['workspace_id'] !== $espace || (int) $lue['root']['deleted'] === 1) {
                    throw ApiException::notFound('fiche_not_found', 'Fiche introuvable dans cet espace.');
                }
            }
            $existant = $this->db->fetchOne(
                'SELECT * FROM catalog_shares WHERE owner_workspace_id = ? AND group_id = ? AND table_name = ? AND row_id = ?',
                [$espace, $groupId, $table ?? '', $rowId ?? '']
            );
            if ($existant !== null) {
                return [$this->partageVersTableau($existant), false];
            }
            $id = Uuid::v4();
            $this->db->insert('catalog_shares', [
                'id' => $id,
                'owner_workspace_id' => $espace,
                'group_id' => $groupId,
                'table_name' => $table ?? '',
                'row_id' => $rowId ?? '',
                'created_by' => $membre->userId,
                'created_at' => $this->maintenant(),
            ]);
            return [$this->partageVersTableau((array) $this->db->fetchOne('SELECT * FROM catalog_shares WHERE id = ?', [$id])), true];
        });
    }

    /**
     * Partages de l'espace, avec le nom du groupe.
     *
     * @return list<array<string, mixed>>
     */
    public function shares(string $workspaceId): array
    {
        return array_map(
            fn (array $l): array => $this->partageVersTableau($l),
            $this->db->fetchAll(
                'SELECT * FROM catalog_shares WHERE owner_workspace_id = ? ORDER BY group_id, table_name, row_id',
                [$workspaceId]
            )
        );
    }

    /** Arrête un partage de l'espace (404 s'il n'est pas à cet espace). */
    public function unshare(string $workspaceId, string $shareId): void
    {
        if (!Uuid::isValid($shareId) || $this->db->execute(
            'DELETE FROM catalog_shares WHERE id = ? AND owner_workspace_id = ?',
            [$shareId, $workspaceId]
        ) === 0) {
            throw ApiException::notFound('share_not_found', 'Partage introuvable.');
        }
    }

    /**
     * Nouvelle version d'une fiche personnelle : elle reste partagée avec les
     * mêmes groupes que la fiche qu'elle remplace (l'ancienne aussi, pour les
     * rations des membres qui la citent). Dans la transaction de la nouvelle version.
     */
    public function copyShares(string $workspaceId, string $table, string $ancienId, string $nouvelId, ?string $userId): void
    {
        $maintenant = $this->maintenant();
        foreach ($this->db->fetchAll(
            'SELECT group_id FROM catalog_shares WHERE owner_workspace_id = ? AND table_name = ? AND row_id = ?',
            [$workspaceId, $table, $ancienId]
        ) as $l) {
            $this->db->execute(
                'INSERT IGNORE INTO catalog_shares (id, owner_workspace_id, group_id, table_name, row_id, created_by, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)',
                [Uuid::v4(), $workspaceId, (string) $l['group_id'], $table, $nouvelId, $userId, $maintenant]
            );
        }
    }

    // --- Lecture pour les autres services ---------------------------------------

    /** Nom déchiffré d'un groupe (« » s'il n'existe plus). */
    public function nom(string $groupId): string
    {
        $chiffre = $this->db->fetchValue('SELECT name_enc FROM catalog_groups WHERE id = ?', [$groupId]);
        return $chiffre === null ? '' : $this->cipher->decrypt(null, 'catalog_groups', 'name_enc', $groupId, (string) $chiffre);
    }

    /**
     * Espace tel que le voient les membres d'un groupe : nom du cabinet ou de
     * l'école, ou nom affiché du titulaire d'un espace personnel (le nom d'un
     * espace personnel est le plus souvent « Espace personnel »). Jamais
     * d'adresse électronique.
     *
     * @return array{workspaceId: string, type: string, name: string}
     */
    public function espaceAffiche(string $workspaceId): array
    {
        $ligne = $this->db->fetchOne('SELECT type, personal_owner_id FROM workspaces WHERE id = ?', [$workspaceId]);
        if ($ligne === null) {
            return ['workspaceId' => $workspaceId, 'type' => '', 'name' => ''];
        }
        if ($ligne['type'] === WorkspaceType::PERSONAL && $ligne['personal_owner_id'] !== null) {
            $titulaire = $this->users->findById((string) $ligne['personal_owner_id']);
            $nom = $titulaire?->displayName ?? '';
        } else {
            $nom = (string) ($this->workspaces->find($workspaceId)['name'] ?? '');
        }
        return ['workspaceId' => $workspaceId, 'type' => (string) $ligne['type'], 'name' => $nom];
    }

    // --- Outils -----------------------------------------------------------------

    /**
     * Lignes de membre des espaces du compte dans le groupe (invité ou
     * accepté ; avec $refusees, refusé aussi), avec le rôle du compte dans
     * chaque espace. 404 group_not_found s'il n'y en a aucune.
     *
     * @return list<array<string, mixed>>
     */
    private function miennes(User $user, string $groupId, bool $refusees = false): array
    {
        if (!Uuid::isValid($groupId)) {
            throw self::introuvable();
        }
        $lignes = $this->db->fetchAll(
            'SELECT gm.group_id, gm.workspace_id, gm.role, gm.status, gm.invited_by, gm.created_at, wm.role AS role_espace
             FROM catalog_group_members gm
             JOIN workspace_members wm ON wm.workspace_id = gm.workspace_id AND wm.user_id = ?
             ' . self::ACCES_OUVERT . '
             WHERE gm.group_id = ? AND gm.status IN (' . ($refusees ? "'invited', 'accepted', 'declined'" : "'invited', 'accepted'") . ')
             ORDER BY gm.workspace_id',
            [$user->id, Dates::toDb($this->clock->now()), $groupId]
        );
        if ($lignes === []) {
            throw self::introuvable();
        }
        return $lignes;
    }

    /**
     * @param list<array<string, mixed>> $miennes
     * @return array<string, mixed>
     */
    private function resume(string $groupId, array $miennes): array
    {
        $groupe = $this->db->fetchOne('SELECT * FROM catalog_groups WHERE id = ?', [$groupId]) ?? throw self::introuvable();
        $monRole = null;
        $espaces = [];
        foreach ($miennes as $l) {
            $role = (string) $l['role'];
            $statut = (string) $l['status'];
            if ($statut === self::STATUS_ACCEPTED && ($monRole === null || $role === self::ROLE_RESPONSABLE)) {
                $monRole = $role;
            }
            $invitant = null;
            if ($statut === self::STATUS_INVITED && $l['invited_by'] !== null) {
                $invitant = $this->users->findById((string) $l['invited_by'])?->displayName;
            }
            $espaces[] = [
                'workspaceId' => (string) $l['workspace_id'],
                'role' => $role,
                'status' => $statut,
                'canDecide' => $l['role_espace'] === Role::RESPONSABLE,
                'invitedBy' => $invitant,
                'invitedAt' => Dates::dbToIso((string) $l['created_at']),
            ];
        }
        return [
            'id' => $groupId,
            'name' => $this->cipher->decrypt(null, 'catalog_groups', 'name_enc', $groupId, (string) $groupe['name_enc']),
            'myRole' => $monRole,
            'myWorkspaces' => $espaces,
            'memberCount' => (int) $this->db->fetchValue(
                "SELECT COUNT(*) FROM catalog_group_members WHERE group_id = ? AND status = 'accepted'",
                [$groupId]
            ),
            'createdAt' => Dates::dbToIso((string) $groupe['created_at']),
        ];
    }

    /** Verrouille la ligne du groupe (sérialise les changements de membres). 404 si absent. */
    private function verrouiller(string $groupId): void
    {
        if (!Uuid::isValid($groupId) || $this->db->fetchValue('SELECT 1 FROM catalog_groups WHERE id = ? FOR UPDATE', [$groupId]) === null) {
            throw self::introuvable();
        }
    }

    /**
     * Le compte est responsable d'un espace membre accepté responsable du
     * groupe ; sinon 404 (aucun espace du compte dans le groupe) ou 403.
     */
    private function exigerResponsable(User $user, string $groupId): void
    {
        $miennes = $this->miennes($user, $groupId);
        foreach ($miennes as $l) {
            if ($l['status'] === self::STATUS_ACCEPTED && $l['role'] === self::ROLE_RESPONSABLE && $l['role_espace'] === Role::RESPONSABLE) {
                return;
            }
        }
        throw ApiException::forbidden('insufficient_group_role', 'Seul un responsable du groupe peut faire cette action.');
    }

    /** @return array<string, mixed>|null */
    private function membre(string $groupId, string $workspaceId): ?array
    {
        if (!Uuid::isValid($workspaceId)) {
            return null;
        }
        return $this->db->fetchOne(
            'SELECT * FROM catalog_group_members WHERE group_id = ? AND workspace_id = ?',
            [$groupId, $workspaceId]
        );
    }

    /** @param array<string, mixed>|null $actuel ligne existante (refusée) ou null */
    private function inviterEspace(string $groupId, string $workspaceId, string $invitant, ?array $actuel): void
    {
        $maintenant = $this->maintenant();
        if ($actuel !== null) {
            $this->db->execute(
                "UPDATE catalog_group_members SET status = 'invited', role = 'membre', invited_by = ?, created_at = ?, updated_at = ?
                 WHERE group_id = ? AND workspace_id = ?",
                [$invitant, $maintenant, $maintenant, $groupId, $workspaceId]
            );
            return;
        }
        $this->db->insert('catalog_group_members', [
            'group_id' => $groupId,
            'workspace_id' => $workspaceId,
            'role' => self::ROLE_MEMBRE,
            'status' => self::STATUS_INVITED,
            'invited_by' => $invitant,
            'created_at' => $maintenant,
            'updated_at' => $maintenant,
        ]);
    }

    /** Retire un espace (groupe verrouillé) ; le dernier membre accepté supprime le groupe. */
    private function retirer(string $groupId, string $workspaceId): void
    {
        $actuel = $this->membre($groupId, $workspaceId)
            ?? throw ApiException::notFound('member_not_found', 'Cet espace n\'est pas membre du groupe.');
        if ($actuel['status'] === self::STATUS_ACCEPTED) {
            $autres = (int) $this->db->fetchValue(
                "SELECT COUNT(*) FROM catalog_group_members WHERE group_id = ? AND workspace_id <> ? AND status = 'accepted'",
                [$groupId, $workspaceId]
            );
            if ($autres === 0) {
                $this->db->execute('DELETE FROM catalog_groups WHERE id = ?', [$groupId]);
                return;
            }
            if ($actuel['role'] === self::ROLE_RESPONSABLE) {
                $this->exigerAutreResponsable($groupId, $workspaceId);
            }
        }
        $this->db->execute('DELETE FROM catalog_shares WHERE group_id = ? AND owner_workspace_id = ?', [$groupId, $workspaceId]);
        $this->db->execute('DELETE FROM catalog_group_members WHERE group_id = ? AND workspace_id = ?', [$groupId, $workspaceId]);
    }

    private function exigerAutreResponsable(string $groupId, string $workspaceId): void
    {
        $autres = (int) $this->db->fetchValue(
            "SELECT COUNT(*) FROM catalog_group_members WHERE group_id = ? AND workspace_id <> ? AND status = 'accepted' AND role = 'responsable'",
            [$groupId, $workspaceId]
        );
        if ($autres === 0) {
            throw ApiException::conflict('last_responsable', 'Un groupe doit garder au moins un espace responsable : nommez-en un autre d\'abord.');
        }
    }

    /**
     * @param array<string, mixed> $l
     * @return array<string, mixed>
     */
    private function partageVersTableau(array $l): array
    {
        $table = (string) $l['table_name'];
        return [
            'id' => (string) $l['id'],
            'groupId' => (string) $l['group_id'],
            'groupName' => $this->nom((string) $l['group_id']),
            'scope' => $table === '' ? 'base' : 'fiche',
            'table' => $table === '' ? null : $table,
            'rowId' => $table === '' ? null : (string) $l['row_id'],
            'createdBy' => $l['created_by'] === null ? null : (string) $l['created_by'],
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
        ];
    }

    /** @param callable(): \VetNutri\Mail\Message $message */
    private function envoyer(callable $message): void
    {
        try {
            $this->mailer->send($message());
        } catch (\RuntimeException $e) {
            Log::warning('groupes : courriel non envoyé (' . $e::class . ')');
        }
    }

    private function maintenant(): string
    {
        return Dates::toDb($this->clock->now());
    }

    private static function validerNom(string $nom): string
    {
        $nom = trim($nom);
        if ($nom === '') {
            throw ApiException::validation('Le nom du groupe est obligatoire.', 'name');
        }
        // Repris dans un courriel d'invitation : une seule ligne, sans caractère de contrôle
        // ni de direction (même règle que le nom affiché d'un compte).
        if (preg_match('/[\p{Cc}\p{Zl}\p{Zp}\x{202A}-\x{202E}\x{2066}-\x{2069}]/u', $nom) !== 0) {
            throw ApiException::validation('Le nom du groupe doit tenir sur une ligne.', 'name');
        }
        if (mb_strlen($nom) > self::NAME_MAX) {
            throw ApiException::validation('Le nom du groupe est trop long.', 'name');
        }
        return $nom;
    }

    private static function introuvable(): ApiException
    {
        return ApiException::notFound('group_not_found', 'Groupe introuvable.');
    }
}
