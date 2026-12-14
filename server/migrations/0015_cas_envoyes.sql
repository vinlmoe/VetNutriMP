-- 0015 : cas envoyés pour avis ou correction (hors examen aussi). Écrite à la main.
--
-- Un cas est une copie FIGÉE de la fiche d'un animal (export JSON, une consultation et ses
-- rations), envoyée par un compte. Il s'ouvre par un lien (jeton aléatoire, seule son empreinte
-- est gardée) avec un compte actif ; l'ouverture est notée (shared_case_access), ce qui donne
-- à chacun la liste des cas reçus. Les commentaires de correction s'accrochent au cas, à la
-- consultation, à une ration, à une ligne de ration ou à un nutriment : la fiche de l'auteur
-- n'est jamais modifiée. Titre, contenu et commentaires chiffrés par la clé du site.
CREATE TABLE shared_cases (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    token_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    sender_id CHAR(36) CHARACTER SET ascii NOT NULL,
    title_enc TEXT NOT NULL,
    message_enc TEXT NULL,
    content_enc MEDIUMTEXT NOT NULL,
    content_bytes INT UNSIGNED NOT NULL,
    anonymized TINYINT(1) NOT NULL DEFAULT 1,
    created_at DATETIME NOT NULL,
    expires_at DATETIME NULL,
    revoked_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_shared_cases_token (token_hash),
    KEY idx_shared_cases_sender (sender_id, created_at),
    CONSTRAINT fk_shared_cases_sender FOREIGN KEY (sender_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE shared_case_access (
    case_id CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    opened_at DATETIME NOT NULL,
    PRIMARY KEY (case_id, user_id),
    KEY idx_shared_case_access_user (user_id, opened_at),
    CONSTRAINT fk_shared_case_access_case FOREIGN KEY (case_id) REFERENCES shared_cases (id) ON DELETE CASCADE,
    CONSTRAINT fk_shared_case_access_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE shared_case_comments (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    case_id CHAR(36) CHARACTER SET ascii NOT NULL,
    -- NULL : compte supprimé (le commentaire reste, sans nom).
    author_id CHAR(36) CHARACTER SET ascii NULL,
    parent_id CHAR(36) CHARACTER SET ascii NULL,
    anchor_type ENUM('case', 'consultation', 'ration', 'ration_line', 'nutrient') NOT NULL DEFAULT 'case',
    anchor_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    kind ENUM('remark', 'error', 'to_fix', 'ok') NOT NULL DEFAULT 'remark',
    body_enc TEXT NOT NULL,
    resolved TINYINT(1) NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_shared_case_comments_case (case_id, created_at),
    CONSTRAINT fk_shared_case_comments_case FOREIGN KEY (case_id) REFERENCES shared_cases (id) ON DELETE CASCADE,
    CONSTRAINT fk_shared_case_comments_author FOREIGN KEY (author_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_shared_case_comments_parent FOREIGN KEY (parent_id) REFERENCES shared_case_comments (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
