-- 0005 : propositions, changements en attente de publication, transferts de fiches.
-- Écrite à la main (0003 reste générée). Détail : docs/schema-donnees.md (§ 7) et README
-- (« Base partagée : propositions et publication », « Versions des fiches »).

-- Justification, source et réponse : texte libre qui peut citer un cas clinique (animal,
-- propriétaire). Chiffrées avec la clé système (FieldCipher, données associées
-- catalog_proposals.<colonne>.<id>) ; colonnes renommées en _enc comme les autres colonnes
-- chiffrées. result_id : fiche partagée qui résulte de la proposition acceptée (nouvelle fiche,
-- nouvelle version, ou la fiche personnelle elle-même quand elle change de propriétaire).
ALTER TABLE catalog_proposals
    CHANGE justification justification_enc TEXT NOT NULL,
    CHANGE source source_enc TEXT NULL,
    CHANGE response response_enc TEXT NULL,
    ADD COLUMN result_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL AFTER catalog_version;

-- retire : retrait du marché décidé par un administrateur (deprecated = 1 sans remplaçant).
-- Distinct de deprecate (import) : la rétention de bin/cron.php ne purge que import et deprecate.
ALTER TABLE catalog_history
    MODIFY action ENUM('create', 'update', 'new_version', 'deprecate', 'accept_personal', 'import', 'retire') NOT NULL;

-- Changements de la base partagée décidés mais pas encore publiés (proposition acceptée ou
-- modification directe d'un administrateur). POST /admin/catalog/publish les applique tous dans
-- une transaction, puis les supprime (ils deviennent des lignes de catalog_history).
--  - create          : nouvelle fiche partagée new_id (contenu content) ;
--  - new_version     : nouvelle fiche new_id qui remplace la fiche partagée target_id ;
--  - retire          : fiche partagée target_id retirée du marché (content : {"reason": …}) ;
--  - accept_personal : fiche personnelle target_id de l'espace source_workspace_id qui passe
--                      dans la base partagée en gardant son identifiant (content : la fiche
--                      telle qu'acceptée, vérifiée à la publication).
-- fiche_key = target_id, ou new_id pour une création : un seul changement en attente par fiche.
CREATE TABLE catalog_pending_changes (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    action ENUM('create', 'new_version', 'retire', 'accept_personal') NOT NULL,
    target_table VARCHAR(64) CHARACTER SET ascii NOT NULL,
    target_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    new_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    fiche_key VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    source_workspace_id CHAR(36) CHARACTER SET ascii NULL,
    proposal_id CHAR(36) CHARACTER SET ascii NULL,
    content LONGTEXT NULL,
    created_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_catalog_pending_changes_fiche (target_table, fiche_key),
    UNIQUE KEY uq_catalog_pending_changes_proposal (proposal_id),
    KEY idx_catalog_pending_changes_source (source_workspace_id, target_table, target_id),
    KEY idx_catalog_pending_changes_created_by (created_by),
    CONSTRAINT chk_catalog_pending_changes_content CHECK (content IS NULL OR JSON_VALID(content)),
    CONSTRAINT chk_catalog_pending_changes_table CHECK (target_table IN ('FOOD', 'REFERENCE_EV', 'EQUATIONS', 'BIBLIO_REFS', 'CUSTOM_NUTRIENTS')),
    CONSTRAINT fk_catalog_pending_changes_proposal FOREIGN KEY (proposal_id) REFERENCES catalog_proposals (id) ON DELETE CASCADE,
    CONSTRAINT fk_catalog_pending_changes_workspace FOREIGN KEY (source_workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_catalog_pending_changes_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Lignes d'un espace passées dans la base partagée (fiche personnelle acceptée sans retouche) :
-- elles n'ont plus workspace_id = espace et sortiraient du pull sans un mot. Chaque ligne
-- transférée (fiche et lignes enfants) laisse ici une entrée datée d'une révision de l'espace
-- d'origine ; GET …/sync la renvoie avec « movedToShared » (le client garde la ligne, en lecture
-- seule). key_json : clé primaire serveur de la ligne après transfert (objet JSON).
CREATE TABLE catalog_transfers (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    server_revision BIGINT UNSIGNED NOT NULL,
    catalog_version INT UNSIGNED NOT NULL,
    table_name VARCHAR(64) CHARACTER SET ascii NOT NULL,
    key_json TEXT NOT NULL,
    created_at DATETIME(3) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_catalog_transfers_sync (workspace_id, server_revision),
    KEY idx_catalog_transfers_version (catalog_version),
    CONSTRAINT chk_catalog_transfers_key CHECK (JSON_VALID(key_json)),
    CONSTRAINT fk_catalog_transfers_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_catalog_transfers_version FOREIGN KEY (catalog_version) REFERENCES catalog_versions (version) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
