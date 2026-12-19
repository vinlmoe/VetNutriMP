-- 0026 : connexion par un compte Google ou Apple (OpenID Connect). Écrite à la main.
--
-- user_identities : identité d'un fournisseur liée à un compte. Le « sub » du fournisseur
-- (identifiant stable du compte Google ou Apple) n'est gardé que sous forme d'index aveugle
-- (HMAC, comme l'adresse de connexion) ; l'adresse transmise par le fournisseur (relais
-- « Masquer mon adresse » d'Apple compris) est chiffrée, pour l'export du compte. Supprimée
-- avec le compte.
--
-- external_logins : connexion en cours (10 minutes). Elle est liée à celui qui l'a commencée :
-- cookie __Host-vn_external du navigateur (version web) ou empreinte du secret de l'application
-- installée (« handoff »), que seule l'application connaît. Le résultat (identité vérifiée) ne
-- sert qu'une fois ; aucune colonne ne garde un jeton en clair.
CREATE TABLE user_identities (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    provider VARCHAR(16) CHARACTER SET ascii NOT NULL,
    subject_bidx CHAR(64) CHARACTER SET ascii NOT NULL,
    email_enc TEXT NULL,
    created_at DATETIME NOT NULL,
    last_used_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_user_identities_subject (provider, subject_bidx),
    KEY idx_user_identities_user (user_id),
    CONSTRAINT fk_user_identities_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE external_logins (
    -- Empreinte SHA-256 du paramètre « state » envoyé au fournisseur.
    id CHAR(64) CHARACTER SET ascii NOT NULL,
    provider VARCHAR(16) CHARACTER SET ascii NOT NULL,
    mode ENUM('web', 'app') NOT NULL,
    nonce CHAR(43) CHARACTER SET ascii NOT NULL,
    -- web : empreinte du cookie du navigateur ; app : empreinte du secret de l'application.
    binding_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    -- web : empreinte du ticket rendu à la page ; app : empreinte du jeton du bouton de confirmation.
    ticket_hash CHAR(64) CHARACTER SET ascii NULL,
    status ENUM('started', 'unconfirmed', 'authenticated', 'used') NOT NULL DEFAULT 'started',
    subject_bidx CHAR(64) CHARACTER SET ascii NULL,
    -- Identité vérifiée, chiffrée (clé système) : adresse, adresse vérifiée, nom proposé.
    identity_enc TEXT NULL,
    created_at DATETIME NOT NULL,
    expires_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_external_logins_binding (binding_hash),
    UNIQUE KEY uq_external_logins_ticket (ticket_hash),
    KEY idx_external_logins_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
