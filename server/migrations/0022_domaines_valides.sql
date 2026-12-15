-- 0022 : domaines d'adresse validés automatiquement. Écrite à la main.
--
-- Une inscription dont l'adresse confirmée est d'un de ces domaines (ou d'un sous-domaine :
-- etu.vetagro-sup.fr pour vetagro-sup.fr) devient active sans attendre un administrateur.
-- Liste tenue par les administrateurs (/admin/auto-domains). Un domaine n'est pas une donnée
-- personnelle : il est gardé en clair.
CREATE TABLE auto_validated_domains (
    domain VARCHAR(253) CHARACTER SET ascii NOT NULL,
    note VARCHAR(200) NULL,
    created_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (domain),
    CONSTRAINT fk_auto_domains_user FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
