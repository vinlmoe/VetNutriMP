-- 0024 : co-auteurs d'un cas et espace d'import des cas reçus. Écrite à la main.
--
-- shared_case_access.coauthor : compte qui a créé ou modifié une consultation de la fiche envoyée
-- (collègue d'un espace commun avec l'auteur) ; il garde l'accès au cas et à ses commentaires,
-- sans être destinataire (pas d'avis à rendre).
-- users.case_workspace_id : espace où le compte ouvre et duplique les cas reçus (NULL : l'espace
-- ouvert) ; choisi par le destinataire, par exemple sa clinique pour que ses collègues les voient.
ALTER TABLE shared_case_access
    ADD COLUMN coauthor TINYINT(1) NOT NULL DEFAULT 0 AFTER via_email;

ALTER TABLE users
    ADD COLUMN case_workspace_id CHAR(36) CHARACTER SET ascii NULL,
    ADD KEY idx_users_case_workspace (case_workspace_id),
    ADD CONSTRAINT fk_users_case_workspace FOREIGN KEY (case_workspace_id) REFERENCES workspaces (id) ON DELETE SET NULL;
