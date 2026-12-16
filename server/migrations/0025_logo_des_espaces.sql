-- 0025 : logo d'un espace (clinique, école, espace personnel), montré en tête des comptes rendus et
-- des ordonnances avec les coordonnées de l'espace (workspaces.coordonnees_enc). Écrite à la main.
-- Image PNG ou JPEG de 300 Ko au plus, en base64, chiffrée par la clé de l'espace.
CREATE TABLE workspace_logos (
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    mime VARCHAR(20) CHARACTER SET ascii NOT NULL,
    data_enc MEDIUMTEXT NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    PRIMARY KEY (workspace_id),
    CONSTRAINT fk_workspace_logos_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
