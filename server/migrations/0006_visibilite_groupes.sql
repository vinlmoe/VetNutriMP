-- 0006 : partage des bases personnelles entre espaces par des groupes.
-- Écrite à la main (0003 reste générée). Appliquée après 0005_propositions (ordre des noms).
-- Détail : docs/schema-donnees.md (§ 7) et README (« Groupes et partage des bases personnelles »).

-- Citations d'une fiche de groupe : une ligne d'un espace (ration, recette, consultation,
-- fiche personnelle) a cité une fiche personnelle d'un AUTRE espace pendant qu'elle lui était
-- visible (partage d'un groupe commun). Après l'arrêt du partage ou le départ du groupe, la
-- fiche reste lisible par cet espace tant qu'une ligne vivante de l'espace la cite encore
-- (« retirée ») : les rations déjà faites restent analysables. Sans cette trace, une colonne
-- non vérifiée (CONSULTATIONS.referenceGeneraleId) suffirait à lire la fiche de n'importe qui.
-- Une ligne par espace et par fiche ; rien n'est effacé tant que les deux espaces existent.
CREATE TABLE catalog_share_grants (
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    table_name VARCHAR(64) CHARACTER SET ascii NOT NULL,
    row_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    owner_workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (workspace_id, table_name, row_id),
    KEY idx_catalog_share_grants_owner (owner_workspace_id),
    CONSTRAINT chk_catalog_share_grants_table CHECK (table_name IN ('FOOD', 'REFERENCE_EV', 'EQUATIONS', 'BIBLIO_REFS')),
    CONSTRAINT fk_catalog_share_grants_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_catalog_share_grants_owner FOREIGN KEY (owner_workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Partages d'un propriétaire : recherche par espace propriétaire et fiche (copie des partages
-- à la nouvelle version d'une fiche, contrôle de visibilité d'une fiche citée).
CREATE INDEX idx_catalog_shares_owner_fiche ON catalog_shares (owner_workspace_id, table_name, row_id);
