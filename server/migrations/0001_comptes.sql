-- 0001 : comptes, sessions, jetons, double authentification, journal
-- d'administration et clés de données.
--
-- Conventions : InnoDB, utf8mb4, identifiants UUID v4 en CHAR(36), dates
-- DATETIME en UTC. Les champs *_enc contiennent une valeur chiffrée
-- « v1:<idClé>:<base64> » (voir src/Crypto/FieldCipher.php).

CREATE TABLE users (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    -- Adresse de connexion chiffrée + index aveugle HMAC-SHA256 (hex) de
    -- l'adresse normalisée (trim + minuscules) pour la retrouver.
    email_enc TEXT NOT NULL,
    email_bidx CHAR(64) CHARACTER SET ascii NOT NULL,
    display_name_enc TEXT NOT NULL,
    ordinal_number_enc TEXT NULL,
    profession ENUM('veterinaire', 'etudiant', 'enseignant', 'autre') NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    status ENUM('pending_email', 'pending_admin', 'active', 'refused', 'disabled') NOT NULL DEFAULT 'pending_email',
    role ENUM('user', 'admin') NOT NULL DEFAULT 'user',
    -- Motif de refus (texte libre, peut contenir des données personnelles).
    status_reason_enc TEXT NULL,
    -- Clé d'invitation fournie à l'inscription (clé étrangère posée en 0002).
    pending_invitation_id CHAR(36) CHARACTER SET ascii NULL,
    totp_secret_enc TEXT NULL,
    totp_enabled TINYINT(1) NOT NULL DEFAULT 0,
    -- Dernier pas de temps TOTP accepté (anti-rejeu).
    totp_last_step BIGINT NULL,
    email_verified_at DATETIME NULL,
    validated_at DATETIME NULL,
    validated_by CHAR(36) CHARACTER SET ascii NULL,
    last_login_at DATETIME NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_users_email_bidx (email_bidx),
    KEY idx_users_status (status, created_at),
    KEY idx_users_role (role, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Sessions : l'identifiant est l'empreinte SHA-256 du jeton du cookie ;
-- le jeton brut n'est jamais stocké.
CREATE TABLE sessions (
    id CHAR(64) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    csrf_token CHAR(64) CHARACTER SET ascii NOT NULL,
    totp_verified TINYINT(1) NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL,
    last_seen_at DATETIME NOT NULL,
    -- Expiration absolue (création + 12 h) ; l'inactivité se mesure sur last_seen_at.
    expires_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_sessions_user (user_id),
    KEY idx_sessions_expires (expires_at),
    CONSTRAINT fk_sessions_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Jetons à usage unique : seule l'empreinte SHA-256 est stockée.
CREATE TABLE email_verifications (
    token_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    expires_at DATETIME NOT NULL,
    used_at DATETIME NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (token_hash),
    KEY idx_email_verifications_user (user_id),
    KEY idx_email_verifications_expires (expires_at),
    CONSTRAINT fk_email_verifications_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE password_resets (
    token_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    expires_at DATETIME NOT NULL,
    used_at DATETIME NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (token_hash),
    KEY idx_password_resets_user (user_id),
    KEY idx_password_resets_expires (expires_at),
    CONSTRAINT fk_password_resets_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Échecs comptés par le limiteur (connexion, et tout autre usage nommé par
-- « bucket »). Le sujet (adresse, IP) est stocké sous forme d'empreinte HMAC.
CREATE TABLE login_attempts (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    bucket VARCHAR(32) CHARACTER SET ascii NOT NULL,
    subject_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    attempted_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_login_attempts_subject (bucket, subject_hash, attempted_at),
    KEY idx_login_attempts_date (attempted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Codes de secours de la double authentification (empreinte HMAC, usage unique).
CREATE TABLE recovery_codes (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    code_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    used_at DATETIME NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_recovery_codes_user_hash (user_id, code_hash),
    CONSTRAINT fk_recovery_codes_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Journal des actions d'administration. Les détails ne contiennent jamais de
-- donnée personnelle en clair (identifiants techniques seulement).
CREATE TABLE admin_log (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    admin_id CHAR(36) CHARACTER SET ascii NULL,
    action VARCHAR(64) CHARACTER SET ascii NOT NULL,
    target_type VARCHAR(32) CHARACTER SET ascii NULL,
    target_id CHAR(36) CHARACTER SET ascii NULL,
    details LONGTEXT NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_admin_log_date (created_at),
    KEY idx_admin_log_target (target_type, target_id),
    CONSTRAINT chk_admin_log_details CHECK (details IS NULL OR JSON_VALID(details)),
    CONSTRAINT fk_admin_log_admin FOREIGN KEY (admin_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Clés de données enveloppées par la clé maîtresse (crypto_secretbox).
-- workspace_id NULL : clé « système » (données des comptes). Une seule clé
-- active par portée : active_scope vaut l'id de l'espace (ou « system ») pour
-- la clé active et NULL pour une clé retirée ; l'unicité l'impose. Colonne
-- ordinaire tenue par KeyRing : MySQL refuse ON DELETE CASCADE sur la base
-- d'une colonne générée.
CREATE TABLE data_keys (
    id INT UNSIGNED NOT NULL AUTO_INCREMENT,
    workspace_id CHAR(36) CHARACTER SET ascii NULL,
    master_key_version SMALLINT UNSIGNED NOT NULL,
    wrapped_key VARCHAR(255) CHARACTER SET ascii NOT NULL,
    active TINYINT(1) NOT NULL DEFAULT 1,
    active_scope VARCHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_data_keys_active_scope (active_scope),
    KEY idx_data_keys_workspace (workspace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
