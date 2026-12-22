<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Vue d'ensemble d'un espace partagé, pour ses responsables : des nombres et des dates seulement,
 * sans détail par membre (ce n'est pas un suivi de l'activité de chacun). Rien n'est déchiffré.
 */
final class WorkspaceOverview
{
    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
    ) {
    }

    /** @return array<string, mixed> */
    public function of(string $workspaceId): array
    {
        $maintenant = $this->clock->now();
        $depuis30 = Dates::toDb($maintenant->modify('-30 days'));
        $roles = array_fill_keys(Role::ALL, 0);
        foreach ($this->db->fetchAll('SELECT role, COUNT(*) AS n FROM workspace_members WHERE workspace_id = ? GROUP BY role', [$workspaceId]) as $l) {
            $roles[(string) $l['role']] = (int) $l['n'];
        }
        $derniere = $this->db->fetchValue(
            'SELECT GREATEST(
                 COALESCE((SELECT MAX(updated_at) FROM `ANIMALS` WHERE workspace_id = ? AND deleted = 0), \'1970-01-01\'),
                 COALESCE((SELECT MAX(updated_at) FROM `CONSULTATIONS` WHERE workspace_id = ? AND deleted = 0), \'1970-01-01\'))',
            [$workspaceId, $workspaceId]
        );
        $derniere = substr((string) $derniere, 0, 19);
        return [
            'membersByRole' => $roles,
            // Un responsable désactivé ne peut plus gérer l'espace.
            'activeManagers' => $this->nombre(
                "SELECT COUNT(*) FROM workspace_members m JOIN users u ON u.id = m.user_id
                 WHERE m.workspace_id = ? AND m.role = 'responsable' AND u.status = 'active'",
                [$workspaceId]
            ),
            'students' => $this->nombre('SELECT COUNT(*) FROM school_students WHERE workspace_id = ?', [$workspaceId]),
            'activeKeys' => $this->nombre(
                'SELECT COUNT(DISTINCT COALESCE(batch_id, id)) FROM invitation_keys WHERE workspace_id = ? AND revoked_at IS NULL AND expires_at > ? AND uses < max_uses',
                [$workspaceId, Dates::toDb($maintenant)]
            ),
            'animals' => $this->nombre('SELECT COUNT(*) FROM `ANIMALS` WHERE workspace_id = ? AND deleted = 0', [$workspaceId]),
            'consultations' => $this->nombre('SELECT COUNT(*) FROM `CONSULTATIONS` WHERE workspace_id = ? AND deleted = 0', [$workspaceId]),
            'consultations30' => $this->nombre(
                'SELECT COUNT(*) FROM `CONSULTATIONS` WHERE workspace_id = ? AND deleted = 0 AND created_at >= ?',
                [$workspaceId, $depuis30]
            ),
            // Adresses acceptées par appel de …/invitations/batch (école) ; absent : serveur antérieur.
            'classInviteSize' => ClassInvitations::PAR_APPEL,
            // Membres sans double authentification, et délai laissé quand elle devient exigée ;
            // absents : serveur antérieur, sans ce réglage ni la fermeture d'une organisation.
            'withoutTotp' => $this->nombre(
                "SELECT COUNT(*) FROM workspace_members m JOIN users u ON u.id = m.user_id
                 WHERE m.workspace_id = ? AND u.status = 'active' AND u.totp_enabled = 0",
                [$workspaceId]
            ),
            'totpGraceDays' => WorkspaceService::DELAI_TOTP_JOURS,
            'closureDelayDays' => WorkspaceClosure::DELAI_JOURS,
            // Groupes d'étudiants de l'école ; absent : serveur antérieur.
            'studentGroups' => $this->nombre('SELECT COUNT(*) FROM student_groups WHERE workspace_id = ?', [$workspaceId]),
            'exams' => $this->nombre('SELECT COUNT(*) FROM exams WHERE workspace_id = ?', [$workspaceId]),
            'lastActivityAt' => str_starts_with($derniere, '1970') ? null : Dates::dbToIso($derniere),
        ];
    }

    /** @param list<mixed> $parametres */
    private function nombre(string $sql, array $parametres): int
    {
        return (int) $this->db->fetchValue($sql, $parametres);
    }
}
