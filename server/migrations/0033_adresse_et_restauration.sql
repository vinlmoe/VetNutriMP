-- 0033 : changement de l'adresse de connexion, essais de restauration. Écrite à la main.

-- Nouvelle adresse demandée, en attente du lien envoyé à cette adresse. Une demande par compte ;
-- effacée à la confirmation, à l'échéance (tâche planifiée) et à la réinitialisation du mot de passe.
CREATE TABLE email_changes (
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    token_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    email_enc TEXT NOT NULL,
    expires_at DATETIME NOT NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (user_id),
    UNIQUE KEY uq_email_changes_token (token_hash),
    KEY idx_email_changes_expires (expires_at),
    CONSTRAINT fk_email_changes_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Essais de restauration de la sauvegarde, notés par un administrateur (jamais purgés).
CREATE TABLE restore_tests (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    tested_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_restore_tests_created (created_at),
    CONSTRAINT fk_restore_tests_by FOREIGN KEY (tested_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
