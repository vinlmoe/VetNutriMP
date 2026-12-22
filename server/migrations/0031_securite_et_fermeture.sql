-- 0031 : double authentification exigée par une organisation, fermeture d'une organisation.
-- Écrite à la main.

ALTER TABLE workspaces
    -- Date à partir de laquelle un membre sans double authentification n'ouvre plus l'espace.
    ADD COLUMN totp_required_from DATETIME NULL,
    -- Fermeture demandée par un responsable : l'espace est effacé à cette date (tâche planifiée).
    ADD COLUMN closing_at DATETIME NULL,
    ADD COLUMN closing_requested_by CHAR(36) CHARACTER SET ascii NULL,
    ADD COLUMN closing_reminded_at DATETIME NULL,
    ADD KEY idx_workspaces_closing (closing_at),
    ADD CONSTRAINT fk_workspaces_closing_by FOREIGN KEY (closing_requested_by) REFERENCES users (id) ON DELETE SET NULL;
