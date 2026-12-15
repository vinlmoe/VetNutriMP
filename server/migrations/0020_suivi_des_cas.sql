-- 0020 : boîte de réception et suivi des cas envoyés. Écrite à la main.
--
-- Destinataire (shared_case_access) : seen_at = dernière lecture du cas (NULL : reçu, jamais
-- ouvert — un cas déposé dans une boîte arrive ainsi) ; status = où il en est (new : à traiter,
-- in_progress : en cours, done : avis rendu), que l'auteur lit dans son suivi.
-- Auteur (shared_cases.sender_seen_at) : sa dernière lecture, pour compter les commentaires reçus
-- depuis. Rien de tout cela ne touche au contenu du cas.
ALTER TABLE shared_case_access
    ADD COLUMN seen_at DATETIME NULL AFTER opened_at,
    ADD COLUMN status ENUM('new', 'in_progress', 'done') NOT NULL DEFAULT 'new' AFTER seen_at,
    ADD COLUMN status_at DATETIME NULL AFTER status;

ALTER TABLE shared_cases
    ADD COLUMN sender_seen_at DATETIME NULL AFTER content_updated_at;

-- Cas déjà ouverts par leur lien : lus à l'ouverture. Cas déposés dans une boîte : on ne sait
-- pas, ils restent « jamais ouverts ».
UPDATE shared_case_access a JOIN shared_cases c ON c.id = a.case_id
    SET a.seen_at = a.opened_at
    WHERE c.dropbox_id IS NULL;
