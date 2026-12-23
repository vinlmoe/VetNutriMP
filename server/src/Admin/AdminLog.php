<?php

declare(strict_types=1);

namespace VetNutri\Admin;

use VetNutri\Crypto\FieldCipher;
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
        private readonly ?FieldCipher $cipher = null,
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
     * Entrées les plus récentes d'abord. $avantId : pagination (id strictement inférieur) ;
     * $cibleId : seulement les entrées qui visent cet élément.
     *
     * @return list<array{id: int, adminId: string|null, action: string, targetType: string|null, targetId: string|null, details: array<string, mixed>, createdAt: string|null}>
     */
    public function list(int $limite = 100, ?int $avantId = null, ?string $cibleId = null): array
    {
        $limite = max(1, min($limite, 500));
        $conditions = [];
        $parametres = [];
        if ($avantId !== null) {
            $conditions[] = 'id < ?';
            $parametres[] = $avantId;
        }
        if ($cibleId !== null) {
            $conditions[] = 'target_id = ?';
            $parametres[] = $cibleId;
        }
        $lignes = $this->db->fetchAll(
            'SELECT * FROM admin_log' . ($conditions === [] ? '' : ' WHERE ' . implode(' AND ', $conditions)) . ' ORDER BY id DESC LIMIT ?',
            [...$parametres, $limite]
        );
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

    /**
     * Entrées avec les noms, pour l'écran d'administration : adminName, targetName (compte visé) et
     * workspaceName (details.workspaceId). Relus au moment de l'affichage : le journal lui-même ne
     * garde que des identifiants, et un compte ou un espace supprimé n'a plus de nom.
     *
     * @param list<array<string, mixed>> $entrees
     * @return list<array<string, mixed>>
     */
    public function withNames(array $entrees): array
    {
        $comptes = [];
        $espaces = [];
        foreach ($entrees as $e) {
            $comptes[] = $e['adminId'];
            $comptes[] = $e['targetType'] === 'user' ? $e['targetId'] : null;
            $espaces[] = $e['details']['workspaceId'] ?? null;
        }
        $comptes = $this->noms('users', 'display_name_enc', $comptes, false);
        $espaces = $this->noms('workspaces', 'name_enc', $espaces, true);
        return array_map(static fn (array $e): array => $e + [
            'adminName' => $comptes[$e['adminId'] ?? ''] ?? null,
            'targetName' => $e['targetType'] === 'user' ? $comptes[$e['targetId'] ?? ''] ?? null : null,
            'workspaceName' => $espaces[$e['details']['workspaceId'] ?? ''] ?? null,
        ], $entrees);
    }

    /**
     * @param list<mixed> $ids
     * @return array<string, string> identifiant => nom déchiffré
     */
    private function noms(string $table, string $colonne, array $ids, bool $cleDeLEspace): array
    {
        $ids = array_values(array_unique(array_filter($ids, static fn (mixed $id): bool => is_string($id) && $id !== '')));
        if ($ids === [] || $this->cipher === null) {
            return [];
        }
        $noms = [];
        foreach ($this->db->fetchAll(
            "SELECT id, $colonne AS nom FROM $table WHERE id IN (" . implode(', ', array_fill(0, count($ids), '?')) . ')',
            $ids
        ) as $l) {
            $id = (string) $l['id'];
            $noms[$id] = $this->cipher->decrypt($cleDeLEspace ? $id : null, $table, $colonne, $id, (string) $l['nom']);
        }
        return $noms;
    }
}
