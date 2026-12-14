-- 0004 : compléments de la synchronisation et de la base partagée.
-- Écrite à la main : 0003 reste générée depuis le schéma Room (bin/generate-data-schema.php).
-- Détail : docs/schema-donnees.md (§ 5 « Index » et § 7) et README (synchronisation, import).

-- Identifiants réservés à la base partagée : la synchronisation refuse d'y créer une fiche
-- personnelle (id_unavailable). Remplie par l'import du catalogue (fiches racines du fichier)
-- et par « bin/import-catalog.php --reserve fichier.json » avant une publication.
-- row_id : identifiant de la fiche (uuid), comme catalog_history.row_id.
CREATE TABLE catalog_reserved_ids (
    table_name VARCHAR(64) CHARACTER SET ascii NOT NULL,
    row_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    reserved_at DATETIME NOT NULL,
    PRIMARY KEY (table_name, row_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Empreinte SHA-256 du fichier importé : un réimport du même fichier s'arrête avant toute lecture
-- de la base (aucun verrou pendant la tâche planifiée).
ALTER TABLE catalog_versions
    ADD COLUMN source_sha256 CHAR(64) CHARACTER SET ascii NULL AFTER snapshot_sha256;

-- Index uniques Room : une ligne supprimée logiquement ne compte plus (Room supprime
-- physiquement). unique_live vaut 1 pour une ligne vivante, NULL pour une ligne supprimée, et
-- un index unique accepte plusieurs NULL. Colonne générée (STORED) : tenue par la base, aucune
-- écriture ne peut l'oublier.
ALTER TABLE `ALIMENTS`
    ADD COLUMN `unique_live` TINYINT(1) AS (IF(`deleted` = 0, 1, NULL)) STORED,
    DROP INDEX `index_ALIMENTS_refAlimUnif_refRation`,
    ADD UNIQUE KEY `index_ALIMENTS_refAlimUnif_refRation` (`refAlimUnif`, `refRation`, `workspace_id`, `unique_live`);

ALTER TABLE `ALIMENTS_RECETTES`
    ADD COLUMN `unique_live` TINYINT(1) AS (IF(`deleted` = 0, 1, NULL)) STORED,
    DROP INDEX `index_ALIMENTS_RECETTES_refAlimUnif_refRecipe`,
    ADD UNIQUE KEY `index_ALIMENTS_RECETTES_refAlimUnif_refRecipe` (`refAlimUnif`, `refRecipe`, `workspace_scope`, `unique_live`);

ALTER TABLE `CONSULTATION_KEYWORDS`
    ADD COLUMN `unique_live` TINYINT(1) AS (IF(`deleted` = 0, 1, NULL)) STORED,
    DROP INDEX `index_CONSULTATION_KEYWORDS_label`,
    ADD UNIQUE KEY `index_CONSULTATION_KEYWORDS_label` (`label`, `workspace_scope`, `unique_live`);
