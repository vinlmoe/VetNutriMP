<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use VetNutri\Crypto\FieldCipher;
use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Journal d'un espace partagé : qui a changé un rôle, retiré un membre, créé ou révoqué une clé…
 * Lu par les responsables. La base ne garde que des identifiants, des rôles et des nombres (jamais
 * de nom ni d'adresse) ; les noms sont relus dans les comptes à l'affichage.
 *
 * Actions : member_join, member_role, member_remove, member_leave, key_create, key_revoke,
 * class_invite, class_revoke (promotion d'une école : nombre d'adresses, jamais lesquelles),
 * student_remove, student_unenroll (promotion désinscrite : nombre), workspace_update, logo_set, logo_remove,
 * workspace_export, workspace_closing, workspace_reopened, workspace_totp_on, workspace_totp_off. details.bySite vrai : action d'un
 * administrateur du site, pas d'un membre.
 */
final class WorkspaceLog
{
    public const RETENTION_DAYS = 730;

    public function __construct(
        private readonly Database $db,
        private readonly FieldCipher $cipher,
        private readonly Clock $clock,
    ) {
    }

    /** @param array<string, mixed> $details */
    public function record(string $workspaceId, ?string $acteurId, string $action, ?string $cibleId = null, array $details = []): void
    {
        $this->db->insert('workspace_log', [
            'workspace_id' => $workspaceId,
            'actor_id' => $acteurId,
            'action' => $action,
            'target_user_id' => $cibleId,
            'details' => $details === [] ? null : json_encode($details, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR),
            'created_at' => Dates::toDb($this->clock->now()),
        ]);
    }

    /**
     * Entrées les plus récentes d'abord ; $avantId : pagination (id strictement inférieur). L'auteur
     * d'une action du site n'est pas nommé (bySite suffit à l'espace).
     *
     * @return list<array<string, mixed>>
     */
    public function list(string $workspaceId, int $limite = 50, ?int $avantId = null): array
    {
        $limite = max(1, min($limite, 200));
        $lignes = $this->db->fetchAll(
            'SELECT l.*, a.display_name_enc AS actor_name, t.display_name_enc AS target_name
             FROM workspace_log l
             LEFT JOIN users a ON a.id = l.actor_id
             LEFT JOIN users t ON t.id = l.target_user_id
             WHERE l.workspace_id = ?' . ($avantId === null ? '' : ' AND l.id < ?') . '
             ORDER BY l.id DESC LIMIT ?',
            $avantId === null ? [$workspaceId, $limite] : [$workspaceId, $avantId, $limite]
        );
        return array_map(function (array $l): array {
            $details = $l['details'] === null ? [] : (array) json_decode((string) $l['details'], true);
            $duSite = ($details['bySite'] ?? false) === true;
            return [
                'id' => (int) $l['id'],
                'action' => (string) $l['action'],
                'actorName' => $duSite ? null : $this->nom($l['actor_id'], $l['actor_name']),
                'targetName' => $this->nom($l['target_user_id'], $l['target_name']),
                'bySite' => $duSite,
                'details' => (object) array_diff_key($details, ['bySite' => true]),
                'createdAt' => Dates::dbToIso((string) $l['created_at']),
            ];
        }, $lignes);
    }

    public function purge(): int
    {
        return $this->db->execute(
            'DELETE FROM workspace_log WHERE created_at < ?',
            [Dates::toDb($this->clock->now()->modify('-' . self::RETENTION_DAYS . ' days'))]
        );
    }

    private function nom(mixed $id, mixed $chiffre): ?string
    {
        return $id === null || $chiffre === null
            ? null
            : $this->cipher->decrypt(null, 'users', 'display_name_enc', (string) $id, (string) $chiffre);
    }
}
