-- 0012 : durcissement avant l'ouverture (audit de sécurité du 14 décembre 2026,
-- docs/AUDIT_SECURITE_WEB_2026-12-14.tex). Écrite à la main.
--
-- 1. Compte activé par une clé d'invitation seulement (invited_only = 1) : il n'a pas été
--    validé par un administrateur et ne peut pas créer d'espace (cabinet, école). Un
--    administrateur lève la restriction en validant le compte.
ALTER TABLE users
    ADD COLUMN invited_only TINYINT(1) NOT NULL DEFAULT 0 AFTER validated_by;

-- 2. Appareils connus d'un compte : jeton aléatoire posé en cookie après une connexion
--    réussie (seule son empreinte SHA-256 est gardée). Un appareil connu n'est pas arrêté
--    par le plafond global d'échecs du compte : un tiers ne peut plus tenir un compte hors
--    ligne en envoyant de mauvais mots de passe.
CREATE TABLE known_devices (
    token_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    created_at DATETIME NOT NULL,
    last_used_at DATETIME NOT NULL,
    PRIMARY KEY (token_hash),
    KEY idx_known_devices_user (user_id),
    KEY idx_known_devices_last_used (last_used_at),
    CONSTRAINT fk_known_devices_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
