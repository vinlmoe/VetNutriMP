-- 0032 : annonces du site (maintenance, nouveauté), montrées en bandeau. Écrite à la main.

-- Texte public, écrit par un administrateur : aucune donnée personnelle, rien n'est chiffré.
-- text_en, text_zh : null, le texte français s'affiche.
CREATE TABLE site_notices (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    kind ENUM('info', 'maintenance') NOT NULL,
    text_fr VARCHAR(500) NOT NULL,
    text_en VARCHAR(500) NULL,
    text_zh VARCHAR(500) NULL,
    starts_at DATETIME NOT NULL,
    ends_at DATETIME NOT NULL,
    created_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_site_notices_period (ends_at, starts_at),
    CONSTRAINT fk_site_notices_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
