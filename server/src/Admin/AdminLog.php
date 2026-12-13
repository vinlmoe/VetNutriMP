<?php

declare(strict_types=1);

namespace VetNutri\Admin;

use VetNutri\Db\Database;
use VetNutri\Support\Clock;
use VetNutri\Support\Dates;

/**
 * Journal des actions d'administration (qui, quand, quoi, sur quoi).
 *
 * Les détails sont des identifiants techniques ou des valeurs non
 * personnelles (ancien/nouveau rôle…) : jamais d'adresse, de nom, de motif
 * de refus en clair.
 */
final class AdminLog
{
    public function __construct(
        private readonly Database $db,
        private readonly Clock $clock,
    ) {
    }

    /** @param array<string, mixed> $details */
    public function record(?string $adminId, string $action, ?string $targetType = null, ?string $targetId = null, array $details = []): void
    {
        $this->db->insert('admin_log', [
            'admin_id' => $adminId,
            'action' => $action,
            'target_type' => $targetType,
            'target_id' => $targetId,
            'details' => $details === [] ? null : json_encode($details, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR),
            'created_at' => Dates::toDb($this->clock->now()),
        ]);
    }

    /**
     * Entrées les plus récentes d'abord. $avantId : pagination (id strictement inférieur).
     *
     * @return list<array{id: int, adminId: string|null, action: string, targetType: string|null, targetId: string|null, details: array<string, mixed>, createdAt: string|null}>
     */
    public function list(int $limite = 100, ?int $avantId = null): array
    {
        $limite = max(1, min($limite, 500));
        $lignes = $avantId === null
            ? $this->db->fetchAll('SELECT * FROM admin_log ORDER BY id DESC LIMIT ?', [$limite])
            : $this->db->fetchAll('SELECT * FROM admin_log WHERE id < ? ORDER BY id DESC LIMIT ?', [$avantId, $limite]);
        return array_map(static fn (array $l): array => [
            'id' => (int) $l['id'],
            'adminId' => $l['admin_id'] === null ? null : (string) $l['admin_id'],
            'action' => (string) $l['action'],
            'targetType' => $l['target_type'] === null ? null : (string) $l['target_type'],
            'targetId' => $l['target_id'] === null ? null : (string) $l['target_id'],
            'details' => $l['details'] === null ? [] : (array) json_decode((string) $l['details'], true),
            'createdAt' => Dates::dbToIso((string) $l['created_at']),
        ], $lignes);
    }
}
