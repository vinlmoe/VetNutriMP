-- 0017 : cas vivants et boîtes de dépôt. Écrite à la main.
--
-- Cas vivant (live) : le lien montre la fiche telle qu'elle est ; l'application de l'auteur
-- renvoie le contenu quand la fiche change (source_animal_id : animal d'origine, pour qu'elle
-- retrouve les cas à tenir à jour ; content_updated_at : dernier renvoi). Un cas figé garde le
-- contenu de l'envoi.
--
-- Boîte de dépôt : lien permanent d'un compte (un enseignant) ; quiconque a ce lien et un compte
-- actif y envoie ses cas, que le propriétaire de la boîte retrouve dans ses cas reçus sans
-- échanger un lien par cas. Le lien ne donne accès à aucun cas : il ne sert qu'à déposer. Il est
-- gardé chiffré (token_enc) pour que son propriétaire puisse le relire ; token_hash sert à le
-- retrouver. Boîte supprimée : les cas déjà déposés restent chez leur auteur et leur destinataire.
CREATE TABLE shared_case_dropboxes (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    token_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    token_enc TEXT NOT NULL,
    owner_id CHAR(36) CHARACTER SET ascii NOT NULL,
    title_enc TEXT NOT NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_shared_case_dropboxes_token (token_hash),
    KEY idx_shared_case_dropboxes_owner (owner_id, created_at),
    CONSTRAINT fk_shared_case_dropboxes_owner FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE shared_cases
    ADD COLUMN dropbox_id CHAR(36) CHARACTER SET ascii NULL AFTER sender_id,
    ADD COLUMN live TINYINT(1) NOT NULL DEFAULT 0 AFTER anonymized,
    ADD COLUMN source_animal_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL AFTER live,
    ADD COLUMN content_updated_at DATETIME NULL AFTER created_at,
    ADD KEY idx_shared_cases_dropbox (dropbox_id),
    ADD CONSTRAINT fk_shared_cases_dropbox FOREIGN KEY (dropbox_id) REFERENCES shared_case_dropboxes (id) ON DELETE SET NULL;
