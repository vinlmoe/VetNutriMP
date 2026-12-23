-- 0026 : connexion par un fournisseur d'identité (Google, Apple). Écrite à la main.
--
-- Un compte peut se connecter par Google ou Apple (OpenID Connect, flux « code » mené par le
-- serveur, voir src/Auth/External). Un compte créé ainsi n'a pas de mot de passe
-- (password_hash NULL) tant qu'il n'en définit pas un (« Mot de passe oublié ») ; une connexion
-- par mot de passe lui est refusée comme à une adresse inconnue.
ALTER TABLE users
    MODIFY password_hash VARCHAR(255) NULL;

-- Identités externes liées à un compte. Le sujet (« sub » du jeton d'identité, stable pour un
-- compte du fournisseur) n'est gardé que sous forme d'index aveugle (HMAC) ; l'adresse donnée
-- par le fournisseur, montrée dans « Mon compte », est chiffrée (clé système).
CREATE TABLE user_identities (
    provider ENUM('google', 'apple') CHARACTER SET ascii NOT NULL,
    subject_bidx CHAR(64) CHARACTER SET ascii NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    email_enc TEXT NULL,
    created_at DATETIME NOT NULL,
    last_used_at DATETIME NULL,
    PRIMARY KEY (provider, subject_bidx),
    -- Une identité par fournisseur et par compte.
    UNIQUE KEY uq_user_identities_user (user_id, provider),
    CONSTRAINT fk_user_identities_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Connexions externes en cours (10 minutes au plus). Une ligne naît au départ vers le fournisseur
-- (état, nonce, vérificateur PKCE), liée au navigateur par le cookie « __Host-vn_oauth » (seule son
-- empreinte est gardée) ; au retour du fournisseur, l'identité vérifiée y est notée (chiffrée) avec
-- l'empreinte d'un ticket remis à la page, qui termine la connexion (POST /auth/external/complete,
-- /register ou /link-login). Rien n'y est gardé au-delà : purge par bin/cron.php.
CREATE TABLE external_sign_ins (
    state_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    browser_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    provider ENUM('google', 'apple') CHARACTER SET ascii NOT NULL,
    -- 'login' : connexion ou inscription ; 'link' : liaison au compte connecté (« Mon compte »).
    intent ENUM('login', 'link') CHARACTER SET ascii NOT NULL DEFAULT 'login',
    nonce VARCHAR(64) CHARACTER SET ascii NOT NULL,
    code_verifier VARCHAR(128) CHARACTER SET ascii NOT NULL,
    ticket_hash CHAR(64) CHARACTER SET ascii NULL,
    -- Identité vérifiée (JSON chiffré : sub, email, emailVerified, name) après le retour.
    identity_enc TEXT NULL,
    created_at DATETIME NOT NULL,
    expires_at DATETIME NOT NULL,
    completed_at DATETIME NULL,
    PRIMARY KEY (state_hash),
    UNIQUE KEY uq_external_sign_ins_ticket (ticket_hash),
    KEY idx_external_sign_ins_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
