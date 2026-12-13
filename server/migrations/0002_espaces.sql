-- 0002 : espaces de travail, membres, clés d'invitation, révisions.
-- (0003 est réservée au schéma des données synchronisées.)

-- Type personal : espace personnel d'un compte (un seul par titulaire,
-- non partageable) ; cabinet et ecole : espaces partagés.
-- Nom et coordonnées chiffrés avec la clé de l'espace.
CREATE TABLE workspaces (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    type ENUM('personal', 'cabinet', 'ecole') NOT NULL,
    name_enc TEXT NOT NULL,
    coordonnees_enc TEXT NULL,
    -- Titulaire de l'espace personnel (NULL pour un cabinet ou une école) ;
    -- l'unicité garantit un seul espace personnel par compte.
    personal_owner_id CHAR(36) CHARACTER SET ascii NULL,
    created_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_workspaces_personal_owner (personal_owner_id),
    CONSTRAINT fk_workspaces_personal_owner FOREIGN KEY (personal_owner_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_workspaces_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE workspace_members (
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    role ENUM('responsable', 'veterinaire', 'assistant', 'lecture') NOT NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (workspace_id, user_id),
    KEY idx_workspace_members_user (user_id),
    CONSTRAINT fk_workspace_members_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_workspace_members_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Clés d'invitation : seule l'empreinte SHA-256 de la clé normalisée est stockée.
CREATE TABLE invitation_keys (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    key_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    role ENUM('responsable', 'veterinaire', 'assistant', 'lecture') NOT NULL,
    expires_at DATETIME NOT NULL,
    max_uses INT UNSIGNED NOT NULL,
    uses INT UNSIGNED NOT NULL DEFAULT 0,
    revoked_at DATETIME NULL,
    created_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_invitation_keys_hash (key_hash),
    KEY idx_invitation_keys_workspace (workspace_id),
    CONSTRAINT fk_invitation_keys_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_invitation_keys_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Utilisations des clés (liste des administrateurs).
CREATE TABLE invitation_key_uses (
    invitation_id CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    used_at DATETIME NOT NULL,
    PRIMARY KEY (invitation_id, user_id),
    KEY idx_invitation_key_uses_user (user_id),
    CONSTRAINT fk_invitation_key_uses_key FOREIGN KEY (invitation_id) REFERENCES invitation_keys (id) ON DELETE CASCADE,
    CONSTRAINT fk_invitation_key_uses_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Révision serveur croissante par espace (synchronisation : « tout ce qui a
-- changé depuis la révision n »). Voir src/Workspace/Revisions.php.
CREATE TABLE workspace_revisions (
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    revision BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (workspace_id),
    CONSTRAINT fk_workspace_revisions_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE users
    ADD CONSTRAINT fk_users_pending_invitation FOREIGN KEY (pending_invitation_id)
        REFERENCES invitation_keys (id) ON DELETE SET NULL;

ALTER TABLE data_keys
    ADD CONSTRAINT fk_data_keys_workspace FOREIGN KEY (workspace_id)
        REFERENCES workspaces (id) ON DELETE CASCADE;
