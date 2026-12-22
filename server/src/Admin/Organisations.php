<?php

declare(strict_types=1);

namespace VetNutri\Admin;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Http\ApiException;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;
use VetNutri\Support\Uuid;
use VetNutri\User\UserRepository;
use VetNutri\Workspace\Role;
use VetNutri\Workspace\WorkspaceService;
use VetNutri\Workspace\WorkspaceType;

/**
 * Cabinets et écoles vus par l'administration du site : qui les gère, combien de membres, et de
 * quoi rétablir une organisation dont le responsable est parti.
 *
 * Les données de l'espace (animaux, consultations…) ne sont ni lues ni comptées. Un administrateur
 * ne peut pas s'ajouter lui-même ni changer son propre rôle : gérer le site ne donne pas accès aux
 * dossiers d'une clinique. Chaque intervention est inscrite au journal du site et à celui de
 * l'espace (bySite), et ses responsables sont prévenus par courriel (route).
 */
final class Organisations
{
    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly WorkspaceService $workspaces,
        private readonly UserRepository $users,
        private readonly AdminLog $adminLog,
        private readonly Clock $clock,
    ) {
    }

    /** @return list<array<string, mixed>> organisations, les plus récentes d'abord */
    public function list(int $limite = 200, int $decalage = 0): array
    {
        return $this->lire('', [], $limite, $decalage);
    }

    /** @return array<string, mixed> l'organisation et ses membres */
    public function get(string $workspaceId): array
    {
        $this->exigerOrganisation($workspaceId);
        $membres = $this->db->fetchAll(
            "SELECT user_id, role, created_at FROM workspace_members WHERE workspace_id = ?
             ORDER BY FIELD(role, 'responsable', 'veterinaire', 'assistant', 'lecture'), created_at, user_id",
            [$workspaceId]
        );
        return [
            'workspace' => $this->lire(' AND w.id = ?', [$workspaceId], 1, 0)[0],
            'members' => array_map(function (array $m): array {
                $u = $this->users->requireById((string) $m['user_id']);
                return [
                    'userId' => $u->id,
                    'displayName' => $u->displayName,
                    'email' => $u->email,
                    'status' => $u->status,
                    'role' => (string) $m['role'],
                    'joinedAt' => Dates::dbToIso((string) $m['created_at']),
                    'lastLoginAt' => Dates::dbToIso($u->lastLoginAt),
                ];
            }, $membres),
        ];
    }

    /** Fait entrer un compte actif, trouvé par son adresse. */
    public function addMember(string $adminId, string $workspaceId, string $email, string $role): string
    {
        $this->exigerOrganisation($workspaceId);
        $compte = $this->users->findByEmail($email)
            ?? throw ApiException::notFound('user_not_found', 'Aucun compte n\'a cette adresse.');
        $this->refuserSoiMeme($adminId, $compte->id);
        $this->db->transaction(function () use ($adminId, $workspaceId, $compte, $role): void {
            $this->workspaces->addMember($workspaceId, $compte->id, $role, $adminId, true);
            $this->adminLog->record($adminId, 'workspace_member_add', 'user', $compte->id, ['workspaceId' => $workspaceId, 'to' => $role]);
        });
        return $compte->id;
    }

    public function changeRole(string $adminId, string $workspaceId, string $userId, string $role): void
    {
        $this->exigerOrganisation($workspaceId);
        $this->refuserSoiMeme($adminId, $userId);
        $this->db->transaction(function () use ($adminId, $workspaceId, $userId, $role): void {
            $this->workspaces->changeRole($workspaceId, $userId, $role, $adminId, true);
            $this->adminLog->record($adminId, 'workspace_member_role', 'user', $userId, ['workspaceId' => $workspaceId, 'to' => $role]);
        });
    }

    public function removeMember(string $adminId, string $workspaceId, string $userId): void
    {
        $this->exigerOrganisation($workspaceId);
        $this->refuserSoiMeme($adminId, $userId);
        $this->db->transaction(function () use ($adminId, $workspaceId, $userId): void {
            $this->workspaces->removeMember($workspaceId, $userId, $adminId, true);
            $this->adminLog->record($adminId, 'workspace_member_remove', 'user', $userId, ['workspaceId' => $workspaceId]);
        });
    }

    /** @return list<string> comptes actifs responsables de l'espace */
    public function managers(string $workspaceId): array
    {
        return array_map('strval', array_column($this->db->fetchAll(
            "SELECT m.user_id FROM workspace_members m JOIN users u ON u.id = m.user_id
             WHERE m.workspace_id = ? AND m.role = 'responsable' AND u.status = 'active'",
            [$workspaceId]
        ), 'user_id'));
    }

    /** Organisations que plus aucun compte actif ne gère. */
    public function countWithoutManager(): int
    {
        return (int) $this->db->fetchValue(
            "SELECT COUNT(*) FROM workspaces w WHERE w.type <> 'personal' AND NOT EXISTS (
                 SELECT 1 FROM workspace_members m JOIN users u ON u.id = m.user_id
                 WHERE m.workspace_id = w.id AND m.role = 'responsable' AND u.status = 'active')"
        );
    }

    private function exigerOrganisation(string $workspaceId): void
    {
        $type = Uuid::isValid($workspaceId) ? $this->db->fetchValue('SELECT type FROM workspaces WHERE id = ?', [$workspaceId]) : null;
        if (!in_array($type, WorkspaceType::SHARED, true)) {
            // Un espace personnel n'est pas du ressort de l'administration : comme s'il n'existait pas.
            throw ApiException::notFound('workspace_not_found', 'Organisation introuvable.');
        }
    }

    private function refuserSoiMeme(string $adminId, string $userId): void
    {
        if ($adminId === $userId) {
            throw ApiException::forbidden(
                'self_membership_forbidden',
                'L\'administration ne permet pas d\'entrer soi-même dans une organisation ni d\'y changer son propre rôle : demandez-le à un responsable ou à un autre administrateur.'
            );
        }
    }

    /**
     * @param list<mixed> $parametres
     * @return list<array<string, mixed>>
     */
    private function lire(string $condition, array $parametres, int $limite, int $decalage): array
    {
        $lignes = $this->db->fetchAll(
            "SELECT w.id, w.type, w.name_enc, w.created_at, w.closing_at,
                    (SELECT COUNT(*) FROM workspace_members m WHERE m.workspace_id = w.id) AS members,
                    (SELECT COUNT(*) FROM workspace_members m JOIN users u ON u.id = m.user_id
                     WHERE m.workspace_id = w.id AND m.role = 'responsable' AND u.status = 'active') AS managers,
                    (SELECT COUNT(*) FROM school_students s WHERE s.workspace_id = w.id) AS students,
                    (SELECT COUNT(DISTINCT COALESCE(k.batch_id, k.id)) FROM invitation_keys k WHERE k.workspace_id = w.id AND k.revoked_at IS NULL
                     AND k.expires_at > ? AND k.uses < k.max_uses) AS active_keys,
                    (SELECT MAX(u.last_login_at) FROM workspace_members m JOIN users u ON u.id = m.user_id
                     WHERE m.workspace_id = w.id) AS last_login
             FROM workspaces w WHERE w.type <> 'personal'" . $condition . '
             ORDER BY w.created_at DESC, w.id LIMIT ? OFFSET ?',
            [Dates::toDb($this->clock->now()), ...$parametres, max(1, min($limite, 500)), max(0, $decalage)]
        );
        return array_map(fn (array $l): array => [
            'id' => (string) $l['id'],
            'type' => (string) $l['type'],
            'name' => $this->cipher->decrypt((string) $l['id'], 'workspaces', 'name_enc', (string) $l['id'], (string) $l['name_enc']),
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
            'members' => (int) $l['members'],
            'activeManagers' => (int) $l['managers'],
            'students' => (int) $l['students'],
            'activeKeys' => (int) $l['active_keys'],
            'closingAt' => Dates::dbToIso($l['closing_at'] === null ? null : (string) $l['closing_at']),
            'lastLoginAt' => Dates::dbToIso($l['last_login'] === null ? null : (string) $l['last_login']),
        ], $lignes);
    }
}
