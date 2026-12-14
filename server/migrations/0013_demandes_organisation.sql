-- 0013 : demandes de création d'une organisation (cabinet / clinique ou école). Écrite à la main.
--
-- Un cabinet ou une école ne se crée plus directement : le compte dépose une demande, un
-- administrateur du site l'accepte (l'espace est alors créé, le demandeur en est responsable)
-- ou la refuse avec un motif. Nom, message et motif sont chiffrés avec la clé du site
-- (aucun espace n'existe encore).
CREATE TABLE workspace_requests (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    type ENUM('cabinet', 'ecole') NOT NULL,
    name_enc TEXT NOT NULL,
    message_enc TEXT NULL,
    status ENUM('pending', 'accepted', 'refused', 'cancelled') NOT NULL DEFAULT 'pending',
    reason_enc TEXT NULL,
    -- Espace créé à l'acceptation (NULL s'il a été supprimé depuis).
    workspace_id CHAR(36) CHARACTER SET ascii NULL,
    decided_by CHAR(36) CHARACTER SET ascii NULL,
    decided_at DATETIME NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_workspace_requests_status (status, created_at),
    KEY idx_workspace_requests_user (user_id, created_at),
    CONSTRAINT fk_workspace_requests_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_requests_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE SET NULL,
    CONSTRAINT fk_workspace_requests_decided_by FOREIGN KEY (decided_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
