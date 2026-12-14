-- 0010 : recherche sur données anonymisées (jalon 7).
-- Conception : docs/RECHERCHE_DONNEES_ANONYMISEES.tex.
--
-- Opposition d'un client à la réutilisation des données de son animal :
-- table serveur gérée par l'API (/workspaces/{id}/research/opt-outs/{animalId})
-- au lieu de la colonne ANIMALS.research_opt_out de la migration 0003, que
-- le schéma Room n'a jamais eue et que la synchronisation n'échangeait pas.
-- Le schéma Room (v44) et le format des lignes synchronisées (v43) restent
-- inchangés. Pas de clé étrangère vers ANIMALS : l'opposition peut être
-- notée avant le premier envoi de l'animal par une application installée.

CREATE TABLE research_opt_outs (
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    animal_uuid VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    decided_by CHAR(36) CHARACTER SET ascii NULL,
    decided_at DATETIME NOT NULL,
    PRIMARY KEY (workspace_id, animal_uuid),
    KEY idx_research_opt_outs_decided_by (decided_by),
    CONSTRAINT fk_research_opt_outs_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_research_opt_outs_decided_by FOREIGN KEY (decided_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Oppositions déjà notées dans l'ancienne colonne (aucune en pratique : aucune
-- route ne l'écrivait), puis retrait de la colonne.
INSERT INTO research_opt_outs (workspace_id, animal_uuid, decided_by, decided_at)
SELECT workspace_id, uuid, updated_by, UTC_TIMESTAMP() FROM `ANIMALS` WHERE research_opt_out = 1;

ALTER TABLE `ANIMALS` DROP COLUMN research_opt_out;

-- Nom du fichier produit par l'extraction (dans research.export_dir, hors de
-- la racine web), pour retrouver le jeu de données d'une transmission.
ALTER TABLE research_exports ADD COLUMN file_name VARCHAR(255) NULL AFTER file_sha256;
