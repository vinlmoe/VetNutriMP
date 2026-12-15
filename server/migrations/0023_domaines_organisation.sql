-- 0023 : un domaine validé automatiquement peut rattacher le compte à une organisation. Écrite à
-- la main.
--
-- workspace_id : cabinet ou école où le compte entre à sa validation automatique (NULL : aucune).
-- member_role : rôle des comptes qui y deviennent membres (jamais responsable). Dans une école, un
-- compte « étudiant » n'est jamais membre : il est inscrit comme étudiant (school_students), quel
-- que soit member_role ; member_role NULL dans une école : seuls les étudiants y entrent.
ALTER TABLE auto_validated_domains
    ADD COLUMN workspace_id CHAR(36) CHARACTER SET ascii NULL AFTER note,
    ADD COLUMN member_role ENUM('veterinaire', 'assistant', 'lecture') NULL AFTER workspace_id,
    ADD KEY idx_auto_domains_workspace (workspace_id),
    ADD CONSTRAINT fk_auto_domains_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE SET NULL;
