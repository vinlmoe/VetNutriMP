-- 0029 : résumé quotidien des administrateurs, invitation d'une promotion. Écrite à la main.

-- Résumé quotidien (ce qui attend une décision, alertes du serveur) : chaque administrateur le
-- coupe pour lui-même. admin_digest_at : dernier envoi, un seul par jour.
ALTER TABLE users
    ADD COLUMN admin_digest ENUM('daily', 'none') NOT NULL DEFAULT 'daily',
    ADD COLUMN admin_digest_at DATETIME NULL;

-- Clés personnelles envoyées ensemble à une promotion : une clé par adresse (jamais conservée),
-- montrées et révoquées d'un bloc. Null : clé créée seule.
ALTER TABLE invitation_keys
    ADD COLUMN batch_id CHAR(36) CHARACTER SET ascii NULL,
    ADD KEY idx_invitation_keys_batch (batch_id);
