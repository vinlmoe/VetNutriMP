<?php

declare(strict_types=1);

namespace VetNutri\Workspace;

use VetNutri\Db\Database;

/**
 * Révision serveur croissante par espace (table workspace_revisions).
 *
 * Chaque écriture d'une table de données synchronisée prend next() et la range
 * dans sa colonne server_revision ; un client demande ensuite « tout ce qui a
 * changé depuis la révision n ». next() est atomique (verrou de ligne jusqu'à
 * la fin de la transaction) : l'appeler dans la transaction de l'écriture.
 */
final class Revisions
{
    public function __construct(private readonly Database $db)
    {
    }

    /** Crée le compteur d'un nouvel espace (appelé par WorkspaceService). */
    public function init(string $workspaceId): void
    {
        $this->db->execute(
            'INSERT IGNORE INTO workspace_revisions (workspace_id, revision) VALUES (?, 0)',
            [$workspaceId]
        );
    }

    /** Réserve et renvoie la révision suivante de l'espace. */
    public function next(string $workspaceId): int
    {
        $touchees = $this->db->execute(
            'UPDATE workspace_revisions SET revision = LAST_INSERT_ID(revision + 1) WHERE workspace_id = ?',
            [$workspaceId]
        );
        if ($touchees !== 1) {
            throw new \RuntimeException('Compteur de révision absent pour l\'espace ' . $workspaceId);
        }
        return (int) $this->db->fetchValue('SELECT LAST_INSERT_ID()');
    }

    /** Dernière révision attribuée (0 si aucune). */
    public function current(string $workspaceId): int
    {
        return (int) ($this->db->fetchValue(
            'SELECT revision FROM workspace_revisions WHERE workspace_id = ?',
            [$workspaceId]
        ) ?? 0);
    }
}
