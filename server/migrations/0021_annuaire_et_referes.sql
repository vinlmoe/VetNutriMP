-- 0021 : annuaire des référents et des enseignants, cas adressés, courriels de suivi. Écrite à la main.
--
-- 1. Annuaire (directory_entries) : un compte vétérinaire ou enseignant s'y inscrit lui-même,
--    s'il le veut (jamais d'office), et s'en retire quand il veut. Il y dit ses domaines
--    (codes d'une liste fermée), sa structure (clinique, école), sa localité et une courte
--    présentation, chiffrées par la clé du site. Les comptes actifs le consultent pour adresser
--    un cas sans échanger de lien.
-- 2. Cas adressé : le destinataire choisi dans l'annuaire reçoit le cas aussitôt
--    (shared_case_access.addressed). urgency : délai souhaité par l'auteur.
-- 3. Courriels de suivi (users.case_mail) : un cas adressé, un nouveau message, un avis rendu.
--    Ils ne disent rien du cas (ni titre, ni animal, ni contenu). Un seul courriel de message par
--    cas tant que le compte ne l'a pas relu (notified_at, sender_notified_at).
-- 4. Cas adressé à une adresse électronique (shared_case_invites) : compte actif de cette
--    adresse → reçu aussitôt (via_email) ; sinon invitation à s'inscrire, le cas lui parvient à
--    l'inscription avec cette adresse (30 jours). Adresse chiffrée + index aveugle ; ligne
--    effacée par la purge après l'échéance. L'auteur ne voit pas si l'adresse avait un compte.
-- 5. Retour de référé (reply_to_id) : cas renvoyé à l'auteur d'un cas reçu, lié à celui-ci.
--    read_only : le destinataire le lit sans pouvoir le dupliquer dans sa base.
CREATE TABLE directory_entries (
    user_id CHAR(36) CHARACTER SET ascii NOT NULL,
    kind ENUM('veterinaire', 'enseignant') NOT NULL,
    specialties VARCHAR(255) CHARACTER SET ascii NOT NULL DEFAULT '',
    structure_enc TEXT NULL,
    city_enc TEXT NULL,
    presentation_enc TEXT NULL,
    accepts_cases TINYINT(1) NOT NULL DEFAULT 1,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (user_id),
    KEY idx_directory_entries_kind (kind),
    CONSTRAINT fk_directory_entries_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE users
    ADD COLUMN case_mail ENUM('each', 'none') NOT NULL DEFAULT 'each';

ALTER TABLE shared_cases
    ADD COLUMN urgency ENUM('routine', 'soon', 'urgent') NULL AFTER live,
    ADD COLUMN sender_notified_at DATETIME NULL AFTER sender_seen_at;

ALTER TABLE shared_case_access
    ADD COLUMN addressed TINYINT(1) NOT NULL DEFAULT 0 AFTER opened_at,
    ADD COLUMN notified_at DATETIME NULL AFTER status_at;

ALTER TABLE shared_case_access
    ADD COLUMN via_email TINYINT(1) NOT NULL DEFAULT 0 AFTER addressed;

ALTER TABLE shared_cases
    ADD COLUMN reply_to_id CHAR(36) CHARACTER SET ascii NULL AFTER dropbox_id,
    ADD COLUMN read_only TINYINT(1) NOT NULL DEFAULT 0 AFTER anonymized,
    ADD KEY idx_shared_cases_reply (reply_to_id),
    ADD CONSTRAINT fk_shared_cases_reply FOREIGN KEY (reply_to_id) REFERENCES shared_cases (id) ON DELETE SET NULL;

CREATE TABLE shared_case_invites (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    case_id CHAR(36) CHARACTER SET ascii NOT NULL,
    email_bidx CHAR(64) CHARACTER SET ascii NOT NULL,
    email_enc TEXT NOT NULL,
    created_at DATETIME NOT NULL,
    expires_at DATETIME NOT NULL,
    -- Cas remis au compte de cette adresse (aussitôt, ou à son inscription)
    claimed_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_shared_case_invites (case_id, email_bidx),
    KEY idx_shared_case_invites_email (email_bidx, claimed_at),
    KEY idx_shared_case_invites_expiry (expires_at),
    CONSTRAINT fk_shared_case_invites_case FOREIGN KEY (case_id) REFERENCES shared_cases (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
