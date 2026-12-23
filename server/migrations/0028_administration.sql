-- 0028 : journal de chaque espace et passages de la maintenance. Écrite à la main.

-- Actions de gestion d'un espace (membres, rôles, clés d'invitation, nom, logo), lues par ses
-- responsables. Identifiants, rôles et nombres seulement : ni nom, ni adresse (relus dans les
-- comptes à l'affichage). Un compte supprimé disparaît du journal (SET NULL). Gardé deux ans.
CREATE TABLE workspace_log (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    actor_id CHAR(36) CHARACTER SET ascii NULL,
    action VARCHAR(64) CHARACTER SET ascii NOT NULL,
    target_user_id CHAR(36) CHARACTER SET ascii NULL,
    details LONGTEXT NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_workspace_log_workspace (workspace_id, id),
    KEY idx_workspace_log_date (created_at),
    CONSTRAINT chk_workspace_log_details CHECK (details IS NULL OR JSON_VALID(details)),
    CONSTRAINT fk_workspace_log_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_log_actor FOREIGN KEY (actor_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_workspace_log_target FOREIGN KEY (target_user_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Passages de la purge (tâche planifiée ou administration) : l'état du serveur dit quand elle a
-- tourné pour la dernière fois. origin : cron | admin.
CREATE TABLE maintenance_runs (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    origin VARCHAR(16) CHARACTER SET ascii NOT NULL,
    result LONGTEXT NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_maintenance_runs_date (created_at),
    CONSTRAINT chk_maintenance_runs_result CHECK (result IS NULL OR JSON_VALID(result))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
