-- 0003 : tables de données de l'application (schéma Room v43).
--
-- FICHIER GÉNÉRÉ par bin/generate-data-schema.php depuis
-- composeApp/schemas/fr.vetbrain.vetnutri_mp.DataBase.AppDatabase/43.json
-- (identityHash 480f3b76be994990d5415a5224267e72).
-- Ne pas le modifier à la main : changer les règles
-- (src/Schema/DataSchema.php) puis relancer le script.
-- Décisions : docs/schema-donnees.md.
--
-- Noms des tables et des colonnes Room conservés. Ajouts serveur :
-- colonnes de synchronisation (workspace_id, created_by, updated_by,
-- created_at, updated_at, row_version, deleted, server_revision),
-- workspace_scope (catalogue), colonnes chiffrées *_enc, index aveugles
-- *_bidx, versions du catalogue (version, deprecated, remplacePar) et
-- research_opt_out (ANIMALS).

-- ANIMALS : données d'un espace.
CREATE TABLE `ANIMALS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `nom_enc` TEXT NULL,
    `dead` TINYINT(1) NOT NULL,
    `id` TEXT NULL,
    `sexId` INT NOT NULL,
    `specieId` TEXT NULL,
    `ownerName_enc` TEXT NULL,
    `birthdate` TEXT NULL,
    `race` TEXT NULL,
    `summary_enc` MEDIUMTEXT NULL,
    `jsonbinId` TEXT NULL,
    `exam` TINYINT(1) NOT NULL,
    `examStudentId_enc` TEXT NULL,
    `examStudentNumber_enc` TEXT NULL,
    `examExerciseId` TEXT NULL,
    `herdTypesJson` MEDIUMTEXT NULL,
    `research_opt_out` TINYINT(1) NOT NULL DEFAULT 0,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    UNIQUE KEY `uq_ANIMALS_scope` (`uuid`, `workspace_id`),
    KEY `idx_ANIMALS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_ANIMALS_created_by` (`created_by`),
    KEY `idx_ANIMALS_updated_by` (`updated_by`),
    CONSTRAINT `fk_ANIMALS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_ANIMALS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_ANIMALS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- CONSULTATIONS : données d'un espace.
CREATE TABLE `CONSULTATIONS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `idAnim` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `date` TEXT NULL,
    `objectConsult` TEXT NULL,
    `observation_enc` MEDIUMTEXT NULL,
    `cRendu_enc` MEDIUMTEXT NULL,
    `weight` DOUBLE NOT NULL,
    `idealWeight` DOUBLE NOT NULL,
    `water` DOUBLE NOT NULL,
    `bodyFat` DOUBLE NOT NULL,
    `methodAnalysis` TEXT NULL,
    `BCS` INT NOT NULL,
    `k1Id` TEXT NULL,
    `k1Value` DOUBLE NOT NULL,
    `k2Id` TEXT NULL,
    `k2Value` DOUBLE NOT NULL,
    `k3Id` TEXT NULL,
    `k3Value` DOUBLE NOT NULL,
    `k4Id` TEXT NULL,
    `k4Value` DOUBLE NOT NULL,
    `k5Id` TEXT NULL,
    `k5Value` DOUBLE NOT NULL,
    `nLittle` INT NOT NULL,
    `pAdult` DOUBLE NOT NULL,
    `coefGes` INT NOT NULL,
    `coefLact` INT NOT NULL,
    `MCS` INT NOT NULL,
    `referenceGeneraleId` TEXT NULL,
    `referencesMaladiesJson` MEDIUMTEXT NULL,
    `keywordsJson` MEDIUMTEXT NULL,
    `coefficientAjustement` DOUBLE NOT NULL,
    `prescriptionAnamnese_enc` MEDIUMTEXT NULL,
    `prescriptionExamenClinique_enc` MEDIUMTEXT NULL,
    `prescriptionFacteurNutritionnelClef_enc` MEDIUMTEXT NULL,
    `prescriptionAdditionalText_enc` MEDIUMTEXT NULL,
    `prescriptionSelectedConseilIdsJson` MEDIUMTEXT NULL,
    `prescriptionLocalHtmlSectionsJson` MEDIUMTEXT NULL,
    `prescriptionSelectedRationIdsJson` MEDIUMTEXT NULL,
    `typeConsultation` TEXT NOT NULL,
    `profilEvolutif` TEXT NULL,
    `herdParamsJson` MEDIUMTEXT NULL,
    `weightForecastJson` MEDIUMTEXT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `index_CONSULTATIONS_idAnim` (`idAnim`, `workspace_id`),
    UNIQUE KEY `uq_CONSULTATIONS_scope` (`uuid`, `workspace_id`),
    KEY `idx_CONSULTATIONS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_CONSULTATIONS_created_by` (`created_by`),
    KEY `idx_CONSULTATIONS_updated_by` (`updated_by`),
    CONSTRAINT `fk_CONSULTATIONS_idAnim` FOREIGN KEY (`idAnim`, `workspace_id`) REFERENCES `ANIMALS` (`uuid`, `workspace_id`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_CONSULTATIONS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_CONSULTATIONS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_CONSULTATIONS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- WEIGHT : données d'un espace.
CREATE TABLE `WEIGHT` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `refAnimal` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `date` TEXT NOT NULL,
    `value` DOUBLE NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `index_WEIGHT_refAnimal` (`refAnimal`, `workspace_id`),
    KEY `idx_WEIGHT_sync` (`workspace_id`, `server_revision`),
    KEY `idx_WEIGHT_created_by` (`created_by`),
    KEY `idx_WEIGHT_updated_by` (`updated_by`),
    CONSTRAINT `fk_WEIGHT_refAnimal` FOREIGN KEY (`refAnimal`, `workspace_id`) REFERENCES `ANIMALS` (`uuid`, `workspace_id`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_WEIGHT_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_WEIGHT_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_WEIGHT_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- RATIONS : données d'un espace.
CREATE TABLE `RATIONS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `idConsult` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `name` TEXT NULL,
    `coef` DOUBLE NOT NULL,
    `actual` TINYINT(1) NOT NULL,
    `number` INT NOT NULL,
    `espece` TEXT NULL,
    `recette` TINYINT(1) NOT NULL,
    `description_enc` MEDIUMTEXT NULL,
    `etapeEvolutive` TINYINT(1) NOT NULL,
    `poids` DOUBLE NULL,
    `refRationParente` TEXT NULL,
    `nomLibre` TEXT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `index_RATIONS_idConsult` (`idConsult`, `workspace_id`),
    UNIQUE KEY `uq_RATIONS_scope` (`uuid`, `workspace_id`),
    KEY `idx_RATIONS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_RATIONS_created_by` (`created_by`),
    KEY `idx_RATIONS_updated_by` (`updated_by`),
    CONSTRAINT `fk_RATIONS_idConsult` FOREIGN KEY (`idConsult`, `workspace_id`) REFERENCES `CONSULTATIONS` (`uuid`, `workspace_id`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_RATIONS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_RATIONS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_RATIONS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- RECETTES : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `RECETTES` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `name` TEXT NULL,
    `number` INT NOT NULL,
    `espece` TEXT NULL,
    `description` TEXT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    UNIQUE KEY `uq_RECETTES_scope` (`uuid`, `workspace_scope`),
    KEY `idx_RECETTES_sync` (`workspace_id`, `server_revision`),
    KEY `idx_RECETTES_created_by` (`created_by`),
    KEY `idx_RECETTES_updated_by` (`updated_by`),
    CONSTRAINT `fk_RECETTES_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_RECETTES_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_RECETTES_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- SUPPLEMENTAL_VARIABLES : données d'un espace.
CREATE TABLE `SUPPLEMENTAL_VARIABLES` (
    `idConsult` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `variableKind` INT NOT NULL,
    `value` DOUBLE NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`idConsult`, `variableKind`),
    KEY `index_SUPPLEMENTAL_VARIABLES_idConsult` (`idConsult`, `workspace_id`),
    KEY `idx_SUPPLEMENTAL_VARIABLES_sync` (`workspace_id`, `server_revision`),
    KEY `idx_SUPPLEMENTAL_VARIABLES_created_by` (`created_by`),
    KEY `idx_SUPPLEMENTAL_VARIABLES_updated_by` (`updated_by`),
    CONSTRAINT `fk_SUPPLEMENTAL_VARIABLES_idConsult` FOREIGN KEY (`idConsult`, `workspace_id`) REFERENCES `CONSULTATIONS` (`uuid`, `workspace_id`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_SUPPLEMENTAL_VARIABLES_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_SUPPLEMENTAL_VARIABLES_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_SUPPLEMENTAL_VARIABLES_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- FOOD : catalogue (workspace_id NULL = base partagée).
-- Index Room non repris : index_FOOD_especesJson (especesJson : texte long).
CREATE TABLE `FOOD` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `groupAlim` INT NOT NULL,
    `typeAlim` INT NOT NULL,
    `ingredients` TEXT NOT NULL,
    `price` DOUBLE NOT NULL,
    `categPrice` TEXT NOT NULL,
    `brand` VARCHAR(255) NOT NULL,
    `gamme` TEXT NOT NULL,
    `cont` TEXT NOT NULL,
    `unitPres` INT NOT NULL,
    `quantityPres` DOUBLE NOT NULL,
    `version` INT NOT NULL,
    `date` TEXT NOT NULL,
    `nameDef` TEXT NOT NULL,
    `consistent` INT NOT NULL,
    `deprecated` INT NOT NULL,
    `DataB` TEXT NOT NULL,
    `RefRation` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    `RefAlimUnif` TEXT NULL,
    `especesJson` MEDIUMTEXT NULL,
    `indicationsJson` MEDIUMTEXT NULL,
    `name` VARCHAR(255) NULL,
    `quantite` DOUBLE NOT NULL,
    `lastUpdateDate` TEXT NULL,
    `imageRef` TEXT NULL,
    `remplacePar` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `index_FOOD_RefRation` (`RefRation`),
    KEY `index_FOOD_groupAlim` (`groupAlim`),
    KEY `index_FOOD_typeAlim` (`typeAlim`),
    KEY `index_FOOD_brand` (`brand`),
    KEY `index_FOOD_name` (`name`),
    KEY `index_FOOD_deprecated` (`deprecated`),
    UNIQUE KEY `uq_FOOD_scope` (`uuid`, `workspace_scope`),
    KEY `idx_FOOD_remplacePar` (`remplacePar`),
    KEY `idx_FOOD_sync` (`workspace_id`, `server_revision`),
    KEY `idx_FOOD_created_by` (`created_by`),
    KEY `idx_FOOD_updated_by` (`updated_by`),
    CONSTRAINT `fk_FOOD_RefRation` FOREIGN KEY (`RefRation`) REFERENCES `RATIONS` (`uuid`) ON DELETE SET NULL ON UPDATE RESTRICT,
    CONSTRAINT `fk_FOOD_remplacePar` FOREIGN KEY (`remplacePar`) REFERENCES `FOOD` (`uuid`) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT `fk_FOOD_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_FOOD_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_FOOD_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ALIMENTS : données d'un espace.
CREATE TABLE `ALIMENTS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `refAlimUnif` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `refRation` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `quantity` DOUBLE NOT NULL,
    `refTarget` INT NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `index_ALIMENTS_refRation` (`refRation`, `workspace_id`),
    UNIQUE KEY `index_ALIMENTS_refAlimUnif_refRation` (`refAlimUnif`, `refRation`, `workspace_id`),
    KEY `idx_ALIMENTS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_ALIMENTS_created_by` (`created_by`),
    KEY `idx_ALIMENTS_updated_by` (`updated_by`),
    CONSTRAINT `fk_ALIMENTS_refRation` FOREIGN KEY (`refRation`, `workspace_id`) REFERENCES `RATIONS` (`uuid`, `workspace_id`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_ALIMENTS_refAlimUnif` FOREIGN KEY (`refAlimUnif`) REFERENCES `FOOD` (`uuid`) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT `fk_ALIMENTS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_ALIMENTS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_ALIMENTS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ALIMENTS_RECETTES : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `ALIMENTS_RECETTES` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `refAlimUnif` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `refRecipe` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `quantity` DOUBLE NOT NULL,
    `refTarget` INT NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `index_ALIMENTS_RECETTES_refRecipe` (`refRecipe`, `workspace_scope`),
    UNIQUE KEY `index_ALIMENTS_RECETTES_refAlimUnif_refRecipe` (`refAlimUnif`, `refRecipe`, `workspace_scope`),
    KEY `idx_ALIMENTS_RECETTES_sync` (`workspace_id`, `server_revision`),
    KEY `idx_ALIMENTS_RECETTES_created_by` (`created_by`),
    KEY `idx_ALIMENTS_RECETTES_updated_by` (`updated_by`),
    CONSTRAINT `fk_ALIMENTS_RECETTES_refRecipe` FOREIGN KEY (`refRecipe`, `workspace_scope`) REFERENCES `RECETTES` (`uuid`, `workspace_scope`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_ALIMENTS_RECETTES_refAlimUnif` FOREIGN KEY (`refAlimUnif`) REFERENCES `FOOD` (`uuid`) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT `fk_ALIMENTS_RECETTES_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_ALIMENTS_RECETTES_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_ALIMENTS_RECETTES_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ESPECES_ALIMENTS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `ESPECES_ALIMENTS` (
    `id` INT NULL,
    `refAliment` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `espece` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`refAliment`, `espece`),
    KEY `index_ESPECES_ALIMENTS_refAliment` (`refAliment`, `workspace_scope`),
    KEY `idx_ESPECES_ALIMENTS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_ESPECES_ALIMENTS_created_by` (`created_by`),
    KEY `idx_ESPECES_ALIMENTS_updated_by` (`updated_by`),
    CONSTRAINT `fk_ESPECES_ALIMENTS_refAliment` FOREIGN KEY (`refAliment`, `workspace_scope`) REFERENCES `FOOD` (`uuid`, `workspace_scope`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_ESPECES_ALIMENTS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_ESPECES_ALIMENTS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_ESPECES_ALIMENTS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- INDICATIONS_ALIMENTS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `INDICATIONS_ALIMENTS` (
    `refAliment` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `indication` INT NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`refAliment`, `indication`),
    KEY `index_INDICATIONS_ALIMENTS_refAliment` (`refAliment`, `workspace_scope`),
    KEY `idx_INDICATIONS_ALIMENTS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_INDICATIONS_ALIMENTS_created_by` (`created_by`),
    KEY `idx_INDICATIONS_ALIMENTS_updated_by` (`updated_by`),
    CONSTRAINT `fk_INDICATIONS_ALIMENTS_refAliment` FOREIGN KEY (`refAliment`, `workspace_scope`) REFERENCES `FOOD` (`uuid`, `workspace_scope`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_INDICATIONS_ALIMENTS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_INDICATIONS_ALIMENTS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_INDICATIONS_ALIMENTS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- NUTRIENT_VALUES : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `NUTRIENT_VALUES` (
    `refAliment` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `nutrientLabel` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `value` DOUBLE NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`refAliment`, `nutrientLabel`),
    KEY `index_NUTRIENT_VALUES_refAliment` (`refAliment`, `workspace_scope`),
    KEY `idx_NUTRIENT_VALUES_sync` (`workspace_id`, `server_revision`),
    KEY `idx_NUTRIENT_VALUES_created_by` (`created_by`),
    KEY `idx_NUTRIENT_VALUES_updated_by` (`updated_by`),
    CONSTRAINT `fk_NUTRIENT_VALUES_refAliment` FOREIGN KEY (`refAliment`, `workspace_scope`) REFERENCES `FOOD` (`uuid`, `workspace_scope`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_NUTRIENT_VALUES_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_NUTRIENT_VALUES_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_NUTRIENT_VALUES_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- BIBLIO_REFS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `BIBLIO_REFS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `firstAuthor` TEXT NOT NULL,
    `year` INT NOT NULL,
    `completeRef` TEXT NOT NULL,
    `comments` TEXT NOT NULL,
    `bibtex` TEXT NOT NULL,
    `consistent` INT NOT NULL,
    `version` INT NOT NULL DEFAULT 1,
    `deprecated` INT NOT NULL DEFAULT 0,
    `remplacePar` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `idx_BIBLIO_REFS_remplacePar` (`remplacePar`),
    KEY `idx_BIBLIO_REFS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_BIBLIO_REFS_created_by` (`created_by`),
    KEY `idx_BIBLIO_REFS_updated_by` (`updated_by`),
    CONSTRAINT `fk_BIBLIO_REFS_remplacePar` FOREIGN KEY (`remplacePar`) REFERENCES `BIBLIO_REFS` (`uuid`) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT `fk_BIBLIO_REFS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_BIBLIO_REFS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_BIBLIO_REFS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ALIMENT_BIBLIO_REFS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `ALIMENT_BIBLIO_REFS` (
    `alimentUuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `biblioRefUuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`alimentUuid`, `biblioRefUuid`),
    KEY `index_ALIMENT_BIBLIO_REFS_alimentUuid` (`alimentUuid`, `workspace_scope`),
    KEY `index_ALIMENT_BIBLIO_REFS_biblioRefUuid` (`biblioRefUuid`),
    KEY `idx_ALIMENT_BIBLIO_REFS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_ALIMENT_BIBLIO_REFS_created_by` (`created_by`),
    KEY `idx_ALIMENT_BIBLIO_REFS_updated_by` (`updated_by`),
    CONSTRAINT `fk_ALIMENT_BIBLIO_REFS_alimentUuid` FOREIGN KEY (`alimentUuid`, `workspace_scope`) REFERENCES `FOOD` (`uuid`, `workspace_scope`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_ALIMENT_BIBLIO_REFS_biblioRefUuid` FOREIGN KEY (`biblioRefUuid`) REFERENCES `BIBLIO_REFS` (`uuid`) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT `fk_ALIMENT_BIBLIO_REFS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_ALIMENT_BIBLIO_REFS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_ALIMENT_BIBLIO_REFS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- EQUATIONS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `EQUATIONS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `name` TEXT NOT NULL,
    `description` TEXT NOT NULL,
    `equationScript` TEXT NOT NULL,
    `specie` TEXT NULL,
    `kind` TEXT NOT NULL,
    `consistent` TINYINT(1) NOT NULL,
    `bibRef` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    `variables` TEXT NOT NULL,
    `nutrient` TEXT NULL,
    `ratio` TINYINT(1) NOT NULL,
    `version` INT NOT NULL DEFAULT 1,
    `deprecated` INT NOT NULL DEFAULT 0,
    `remplacePar` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `index_EQUATIONS_bibRef` (`bibRef`),
    KEY `idx_EQUATIONS_remplacePar` (`remplacePar`),
    KEY `idx_EQUATIONS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_EQUATIONS_created_by` (`created_by`),
    KEY `idx_EQUATIONS_updated_by` (`updated_by`),
    CONSTRAINT `fk_EQUATIONS_bibRef` FOREIGN KEY (`bibRef`) REFERENCES `BIBLIO_REFS` (`uuid`) ON DELETE SET NULL ON UPDATE RESTRICT,
    CONSTRAINT `fk_EQUATIONS_remplacePar` FOREIGN KEY (`remplacePar`) REFERENCES `EQUATIONS` (`uuid`) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT `fk_EQUATIONS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_EQUATIONS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_EQUATIONS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- CONSULTATION_KEYWORDS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `CONSULTATION_KEYWORDS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `label` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    UNIQUE KEY `index_CONSULTATION_KEYWORDS_label` (`label`, `workspace_scope`),
    KEY `idx_CONSULTATION_KEYWORDS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_CONSULTATION_KEYWORDS_created_by` (`created_by`),
    KEY `idx_CONSULTATION_KEYWORDS_updated_by` (`updated_by`),
    CONSTRAINT `fk_CONSULTATION_KEYWORDS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_CONSULTATION_KEYWORDS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_CONSULTATION_KEYWORDS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- REFERENCE_EV : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `REFERENCE_EV` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `nom` TEXT NOT NULL,
    `description` TEXT NOT NULL,
    `maladie` TINYINT(1) NOT NULL,
    `nomMaladie` TEXT NOT NULL,
    `nomEnergie` TEXT NOT NULL,
    `consistent` INT NOT NULL,
    `espece` TEXT NOT NULL,
    `stadePhysio` TEXT NOT NULL,
    `nomk1` TEXT NOT NULL,
    `nomk2` TEXT NOT NULL,
    `nomk3` TEXT NOT NULL,
    `nomk4` TEXT NOT NULL,
    `nomk5` TEXT NOT NULL,
    `version` INT NOT NULL DEFAULT 1,
    `deprecated` INT NOT NULL DEFAULT 0,
    `remplacePar` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    UNIQUE KEY `uq_REFERENCE_EV_scope` (`uuid`, `workspace_scope`),
    KEY `idx_REFERENCE_EV_remplacePar` (`remplacePar`),
    KEY `idx_REFERENCE_EV_sync` (`workspace_id`, `server_revision`),
    KEY `idx_REFERENCE_EV_created_by` (`created_by`),
    KEY `idx_REFERENCE_EV_updated_by` (`updated_by`),
    CONSTRAINT `fk_REFERENCE_EV_remplacePar` FOREIGN KEY (`remplacePar`) REFERENCES `REFERENCE_EV` (`uuid`) ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT `fk_REFERENCE_EV_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_REFERENCE_EV_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_REFERENCE_EV_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- REFERENCE_EV_EQUATIONS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `REFERENCE_EV_EQUATIONS` (
    `referenceEvId` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `equationId` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `equationType` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`referenceEvId`, `equationType`),
    KEY `index_REFERENCE_EV_EQUATIONS_referenceEvId` (`referenceEvId`, `workspace_scope`),
    KEY `index_REFERENCE_EV_EQUATIONS_equationId` (`equationId`),
    KEY `idx_REFERENCE_EV_EQUATIONS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_REFERENCE_EV_EQUATIONS_created_by` (`created_by`),
    KEY `idx_REFERENCE_EV_EQUATIONS_updated_by` (`updated_by`),
    CONSTRAINT `fk_REFERENCE_EV_EQUATIONS_referenceEvId` FOREIGN KEY (`referenceEvId`, `workspace_scope`) REFERENCES `REFERENCE_EV` (`uuid`, `workspace_scope`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_REFERENCE_EV_EQUATIONS_equationId` FOREIGN KEY (`equationId`) REFERENCES `EQUATIONS` (`uuid`) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT `fk_REFERENCE_EV_EQUATIONS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_REFERENCE_EV_EQUATIONS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_REFERENCE_EV_EQUATIONS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- REFERENCE_EV_COEFFICIENTS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `REFERENCE_EV_COEFFICIENTS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `referenceEvId` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `groupType` TEXT NOT NULL,
    `description` TEXT NOT NULL,
    `coef` DOUBLE NOT NULL,
    `groupUUID` INT NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `index_REFERENCE_EV_COEFFICIENTS_referenceEvId` (`referenceEvId`, `workspace_scope`),
    KEY `idx_REFERENCE_EV_COEFFICIENTS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_REFERENCE_EV_COEFFICIENTS_created_by` (`created_by`),
    KEY `idx_REFERENCE_EV_COEFFICIENTS_updated_by` (`updated_by`),
    CONSTRAINT `fk_REFERENCE_EV_COEFFICIENTS_referenceEvId` FOREIGN KEY (`referenceEvId`, `workspace_scope`) REFERENCES `REFERENCE_EV` (`uuid`, `workspace_scope`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_REFERENCE_EV_COEFFICIENTS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_REFERENCE_EV_COEFFICIENTS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_REFERENCE_EV_COEFFICIENTS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- REFERENCE_EV_NUTRIENTS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `REFERENCE_EV_NUTRIENTS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `referenceEvId` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `nutrientCode` TEXT NOT NULL,
    `reflevel` TEXT NOT NULL,
    `quantite` DOUBLE NOT NULL,
    `uniteId` INT NOT NULL,
    `uniteReqId` INT NOT NULL,
    `biblioRefId` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `index_REFERENCE_EV_NUTRIENTS_referenceEvId` (`referenceEvId`, `workspace_scope`),
    KEY `index_REFERENCE_EV_NUTRIENTS_biblioRefId` (`biblioRefId`),
    KEY `idx_REFERENCE_EV_NUTRIENTS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_REFERENCE_EV_NUTRIENTS_created_by` (`created_by`),
    KEY `idx_REFERENCE_EV_NUTRIENTS_updated_by` (`updated_by`),
    CONSTRAINT `fk_REFERENCE_EV_NUTRIENTS_referenceEvId` FOREIGN KEY (`referenceEvId`, `workspace_scope`) REFERENCES `REFERENCE_EV` (`uuid`, `workspace_scope`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_REFERENCE_EV_NUTRIENTS_biblioRefId` FOREIGN KEY (`biblioRefId`) REFERENCES `BIBLIO_REFS` (`uuid`) ON DELETE SET NULL ON UPDATE RESTRICT,
    CONSTRAINT `fk_REFERENCE_EV_NUTRIENTS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_REFERENCE_EV_NUTRIENTS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_REFERENCE_EV_NUTRIENTS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- EXAM_GRADING_RULES : données d'un espace.
CREATE TABLE `EXAM_GRADING_RULES` (
    `examId` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `exerciseId` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `rulesJson` MEDIUMTEXT NOT NULL,
    `updatedAtEpochMs` BIGINT NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`workspace_id`, `examId`, `exerciseId`),
    KEY `idx_EXAM_GRADING_RULES_sync` (`workspace_id`, `server_revision`),
    KEY `idx_EXAM_GRADING_RULES_created_by` (`created_by`),
    KEY `idx_EXAM_GRADING_RULES_updated_by` (`updated_by`),
    CONSTRAINT `fk_EXAM_GRADING_RULES_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_EXAM_GRADING_RULES_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_EXAM_GRADING_RULES_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- EXAM_GRADES : données d'un espace.
CREATE TABLE `EXAM_GRADES` (
    `examId` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `exerciseId` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `studentId_enc` TEXT NOT NULL,
    `studentId_bidx` CHAR(64) CHARACTER SET ascii NOT NULL,
    `animalId` TEXT NULL,
    `animalName_enc` TEXT NOT NULL,
    `consultationId` TEXT NULL,
    `autoScore` DOUBLE NOT NULL,
    `manualScore` DOUBLE NULL,
    `finalScore` DOUBLE NOT NULL,
    `detailsJson` MEDIUMTEXT NOT NULL,
    `updatedAtEpochMs` BIGINT NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`workspace_id`, `examId`, `exerciseId`, `studentId_bidx`),
    KEY `idx_EXAM_GRADES_sync` (`workspace_id`, `server_revision`),
    KEY `idx_EXAM_GRADES_created_by` (`created_by`),
    KEY `idx_EXAM_GRADES_updated_by` (`updated_by`),
    CONSTRAINT `fk_EXAM_GRADES_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_EXAM_GRADES_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_EXAM_GRADES_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- HTML_SECTIONS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `HTML_SECTIONS` (
    `id` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `title` VARCHAR(255) NOT NULL,
    `contentJson` MEDIUMTEXT NOT NULL,
    `category` VARCHAR(255) NOT NULL,
    `tagsJson` MEDIUMTEXT NOT NULL,
    `createdAt` BIGINT NOT NULL,
    `updatedAt` BIGINT NOT NULL,
    `isTemplate` TINYINT(1) NOT NULL,
    `priority` INT NOT NULL,
    `isActive` TINYINT(1) NOT NULL,
    `targetSpeciesJson` MEDIUMTEXT NOT NULL,
    `targetAgeGroupsJson` MEDIUMTEXT NOT NULL,
    `usageCount` INT NOT NULL,
    `lastUsed` BIGINT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`workspace_scope`, `id`),
    KEY `index_HTML_SECTIONS_category` (`category`),
    KEY `index_HTML_SECTIONS_isTemplate` (`isTemplate`),
    KEY `index_HTML_SECTIONS_title` (`title`),
    KEY `idx_HTML_SECTIONS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_HTML_SECTIONS_created_by` (`created_by`),
    KEY `idx_HTML_SECTIONS_updated_by` (`updated_by`),
    CONSTRAINT `fk_HTML_SECTIONS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_HTML_SECTIONS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_HTML_SECTIONS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- HTML_SECTION_LIBRARIES : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `HTML_SECTION_LIBRARIES` (
    `id` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `name` TEXT NOT NULL,
    `description` TEXT NOT NULL,
    `sectionIdsJson` MEDIUMTEXT NOT NULL,
    `createdAt` BIGINT NOT NULL,
    `updatedAt` BIGINT NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`workspace_scope`, `id`),
    KEY `idx_HTML_SECTION_LIBRARIES_sync` (`workspace_id`, `server_revision`),
    KEY `idx_HTML_SECTION_LIBRARIES_created_by` (`created_by`),
    KEY `idx_HTML_SECTION_LIBRARIES_updated_by` (`updated_by`),
    CONSTRAINT `fk_HTML_SECTION_LIBRARIES_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_HTML_SECTION_LIBRARIES_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_HTML_SECTION_LIBRARIES_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- CUSTOM_NUTRIENTS : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `CUSTOM_NUTRIENTS` (
    `label` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `displayName` TEXT NOT NULL,
    `unite` TEXT NOT NULL,
    `ueCode` TEXT NOT NULL,
    `categoryCode` TEXT NOT NULL,
    `version` INT NOT NULL DEFAULT 1,
    `deprecated` INT NOT NULL DEFAULT 0,
    `remplacePar` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`workspace_scope`, `label`),
    KEY `idx_CUSTOM_NUTRIENTS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_CUSTOM_NUTRIENTS_created_by` (`created_by`),
    KEY `idx_CUSTOM_NUTRIENTS_updated_by` (`updated_by`),
    CONSTRAINT `fk_CUSTOM_NUTRIENTS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_CUSTOM_NUTRIENTS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_CUSTOM_NUTRIENTS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ENERGY_PER_SPECIES : catalogue (workspace_id NULL = base partagée).
CREATE TABLE `ENERGY_PER_SPECIES` (
    `refAliment` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `espece` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `value` DOUBLE NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NULL,
    `workspace_scope` VARCHAR(36) CHARACTER SET ascii NOT NULL DEFAULT '',
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`refAliment`, `espece`),
    KEY `index_ENERGY_PER_SPECIES_refAliment` (`refAliment`, `workspace_scope`),
    KEY `idx_ENERGY_PER_SPECIES_sync` (`workspace_id`, `server_revision`),
    KEY `idx_ENERGY_PER_SPECIES_created_by` (`created_by`),
    KEY `idx_ENERGY_PER_SPECIES_updated_by` (`updated_by`),
    CONSTRAINT `fk_ENERGY_PER_SPECIES_refAliment` FOREIGN KEY (`refAliment`, `workspace_scope`) REFERENCES `FOOD` (`uuid`, `workspace_scope`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_ENERGY_PER_SPECIES_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_ENERGY_PER_SPECIES_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_ENERGY_PER_SPECIES_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- RATION_SUPPLEMENTAL_VARIABLES : données d'un espace.
CREATE TABLE `RATION_SUPPLEMENTAL_VARIABLES` (
    `idRation` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `variableKind` INT NOT NULL,
    `value` DOUBLE NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`idRation`, `variableKind`),
    KEY `index_RATION_SUPPLEMENTAL_VARIABLES_idRation` (`idRation`, `workspace_id`),
    KEY `idx_RATION_SUPPLEMENTAL_VARIABLES_sync` (`workspace_id`, `server_revision`),
    KEY `idx_RATION_SUPPLEMENTAL_VARIABLES_created_by` (`created_by`),
    KEY `idx_RATION_SUPPLEMENTAL_VARIABLES_updated_by` (`updated_by`),
    CONSTRAINT `fk_RATION_SUPPLEMENTAL_VARIABLES_idRation` FOREIGN KEY (`idRation`, `workspace_id`) REFERENCES `RATIONS` (`uuid`, `workspace_id`) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT `fk_RATION_SUPPLEMENTAL_VARIABLES_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_RATION_SUPPLEMENTAL_VARIABLES_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_RATION_SUPPLEMENTAL_VARIABLES_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- MULTI_RATION_EXPLORATIONS : données d'un espace.
CREATE TABLE `MULTI_RATION_EXPLORATIONS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `nom` TEXT NOT NULL,
    `espece` TEXT NOT NULL,
    `configurationJson` MEDIUMTEXT NOT NULL,
    `updatedAt` BIGINT NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `idx_MULTI_RATION_EXPLORATIONS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_MULTI_RATION_EXPLORATIONS_created_by` (`created_by`),
    KEY `idx_MULTI_RATION_EXPLORATIONS_updated_by` (`updated_by`),
    CONSTRAINT `fk_MULTI_RATION_EXPLORATIONS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_MULTI_RATION_EXPLORATIONS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_MULTI_RATION_EXPLORATIONS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- WEIGHT_FORECAST_LOGS : données d'un espace.
CREATE TABLE `WEIGHT_FORECAST_LOGS` (
    `uuid` VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `animalUuid` TEXT NOT NULL,
    `createdAt` BIGINT NOT NULL,
    `modelVersion` TEXT NOT NULL,
    `moduleState` TEXT NOT NULL,
    `inputsJson` MEDIUMTEXT NOT NULL,
    `resultsJson` MEDIUMTEXT NOT NULL,
    `workspace_id` CHAR(36) CHARACTER SET ascii NOT NULL,
    `created_by` CHAR(36) CHARACTER SET ascii NULL,
    `updated_by` CHAR(36) CHARACTER SET ascii NULL,
    `created_at` DATETIME(3) NOT NULL,
    `updated_at` DATETIME(3) NOT NULL,
    `row_version` INT UNSIGNED NOT NULL DEFAULT 1,
    `deleted` TINYINT(1) NOT NULL DEFAULT 0,
    `server_revision` BIGINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (`uuid`),
    KEY `idx_WEIGHT_FORECAST_LOGS_sync` (`workspace_id`, `server_revision`),
    KEY `idx_WEIGHT_FORECAST_LOGS_created_by` (`created_by`),
    KEY `idx_WEIGHT_FORECAST_LOGS_updated_by` (`updated_by`),
    CONSTRAINT `fk_WEIGHT_FORECAST_LOGS_workspace` FOREIGN KEY (`workspace_id`) REFERENCES `workspaces` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_WEIGHT_FORECAST_LOGS_created_by` FOREIGN KEY (`created_by`) REFERENCES `users` (`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_WEIGHT_FORECAST_LOGS_updated_by` FOREIGN KEY (`updated_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- Bases partagées : versions publiées, propositions, historique.
-- ---------------------------------------------------------------------

-- Chaque publication de la base partagée. Une ligne partagée du catalogue
-- (workspace_id NULL) porte dans server_revision le numéro de la version
-- qui l'a modifiée en dernier ; l'instantané téléchargé porte ce numéro.
CREATE TABLE catalog_versions (
    version INT UNSIGNED NOT NULL AUTO_INCREMENT,
    published_at DATETIME NOT NULL,
    published_by CHAR(36) CHARACTER SET ascii NULL,
    notes TEXT NULL,
    -- Empreinte SHA-256 de l'instantané publié (contrôle de téléchargement).
    snapshot_sha256 CHAR(64) CHARACTER SET ascii NULL,
    PRIMARY KEY (version),
    KEY idx_catalog_versions_published_by (published_by),
    CONSTRAINT fk_catalog_versions_published_by FOREIGN KEY (published_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Propositions de création ou de révision d'une fiche de la base partagée.
-- content : fiche complète proposée, au format JSON de l'export de
-- l'application. target_id : fiche partagée visée (révision) ou fiche
-- personnelle proposée (création à partir d'une fiche personnelle).
CREATE TABLE catalog_proposals (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    author_id CHAR(36) CHARACTER SET ascii NULL,
    -- Espace d'origine de la fiche proposée (base personnelle).
    workspace_id CHAR(36) CHARACTER SET ascii NULL,
    kind ENUM('creation', 'revision') NOT NULL,
    target_table VARCHAR(64) CHARACTER SET ascii NOT NULL,
    target_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL,
    content LONGTEXT NOT NULL,
    justification TEXT NOT NULL,
    source TEXT NULL,
    status ENUM('pending', 'needs_info', 'accepted', 'refused', 'withdrawn') NOT NULL DEFAULT 'pending',
    response TEXT NULL,
    decided_by CHAR(36) CHARACTER SET ascii NULL,
    decided_at DATETIME NULL,
    -- Version de la base partagée qui a publié la proposition acceptée.
    catalog_version INT UNSIGNED NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    row_version INT UNSIGNED NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    KEY idx_catalog_proposals_status (status, created_at),
    KEY idx_catalog_proposals_author (author_id, created_at),
    KEY idx_catalog_proposals_target (target_table, target_id),
    KEY idx_catalog_proposals_workspace (workspace_id),
    KEY idx_catalog_proposals_decided_by (decided_by),
    KEY idx_catalog_proposals_version (catalog_version),
    CONSTRAINT chk_catalog_proposals_content CHECK (JSON_VALID(content)),
    CONSTRAINT chk_catalog_proposals_table CHECK (target_table IN ('FOOD', 'REFERENCE_EV', 'EQUATIONS', 'BIBLIO_REFS', 'CUSTOM_NUTRIENTS')),
    CONSTRAINT fk_catalog_proposals_author FOREIGN KEY (author_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_catalog_proposals_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE SET NULL,
    CONSTRAINT fk_catalog_proposals_decided_by FOREIGN KEY (decided_by) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_catalog_proposals_version FOREIGN KEY (catalog_version) REFERENCES catalog_versions (version) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Chaque modification de la base partagée (valeurs avant et après, en
-- JSON au format de l'export) : traçabilité scientifique et retour arrière.
CREATE TABLE catalog_history (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    -- NULL tant que la modification n'est pas publiée.
    catalog_version INT UNSIGNED NULL,
    proposal_id CHAR(36) CHARACTER SET ascii NULL,
    table_name VARCHAR(64) CHARACTER SET ascii NOT NULL,
    row_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    action ENUM('create', 'update', 'new_version', 'deprecate', 'accept_personal', 'import') NOT NULL,
    before_json LONGTEXT NULL,
    after_json LONGTEXT NULL,
    changed_by CHAR(36) CHARACTER SET ascii NULL,
    changed_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_catalog_history_row (table_name, row_id, changed_at),
    KEY idx_catalog_history_version (catalog_version),
    KEY idx_catalog_history_proposal (proposal_id),
    KEY idx_catalog_history_changed_by (changed_by),
    CONSTRAINT chk_catalog_history_before CHECK (before_json IS NULL OR JSON_VALID(before_json)),
    CONSTRAINT chk_catalog_history_after CHECK (after_json IS NULL OR JSON_VALID(after_json)),
    CONSTRAINT fk_catalog_history_version FOREIGN KEY (catalog_version) REFERENCES catalog_versions (version) ON DELETE RESTRICT,
    CONSTRAINT fk_catalog_history_proposal FOREIGN KEY (proposal_id) REFERENCES catalog_proposals (id) ON DELETE SET NULL,
    CONSTRAINT fk_catalog_history_changed_by FOREIGN KEY (changed_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- Partage des bases personnelles avec des groupes.
-- (« groups » est un mot réservé de MySQL 8 : tables catalog_groups.)
-- ---------------------------------------------------------------------

-- Nom chiffré avec la clé système (un groupe réunit plusieurs espaces).
CREATE TABLE catalog_groups (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    name_enc TEXT NOT NULL,
    created_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_catalog_groups_created_by (created_by),
    CONSTRAINT fk_catalog_groups_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Un membre est un espace : l'espace personnel d'un compte invité par son
-- adresse, ou un cabinet / une école (tous ses membres voient alors le partage).
CREATE TABLE catalog_group_members (
    group_id CHAR(36) CHARACTER SET ascii NOT NULL,
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    role ENUM('responsable', 'membre') NOT NULL DEFAULT 'membre',
    status ENUM('invited', 'accepted', 'declined') NOT NULL DEFAULT 'invited',
    invited_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    PRIMARY KEY (group_id, workspace_id),
    KEY idx_catalog_group_members_workspace (workspace_id, status),
    KEY idx_catalog_group_members_invited_by (invited_by),
    CONSTRAINT fk_catalog_group_members_group FOREIGN KEY (group_id) REFERENCES catalog_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_catalog_group_members_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_catalog_group_members_invited_by FOREIGN KEY (invited_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Ce qu'un espace partage avec un groupe : une fiche (table_name + row_id)
-- ou toute sa base (table_name et row_id vides). Chaînes vides plutôt que
-- NULL pour que la clé unique s'applique.
CREATE TABLE catalog_shares (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    owner_workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    group_id CHAR(36) CHARACTER SET ascii NOT NULL,
    table_name VARCHAR(64) CHARACTER SET ascii NOT NULL DEFAULT '',
    row_id VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT '',
    created_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_catalog_shares_entry (owner_workspace_id, group_id, table_name, row_id),
    KEY idx_catalog_shares_group (group_id, table_name, row_id),
    KEY idx_catalog_shares_created_by (created_by),
    CONSTRAINT chk_catalog_shares_entry CHECK ((table_name = '') = (row_id = '')),
    CONSTRAINT fk_catalog_shares_owner FOREIGN KEY (owner_workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_catalog_shares_group FOREIGN KEY (group_id) REFERENCES catalog_groups (id) ON DELETE CASCADE,
    CONSTRAINT fk_catalog_shares_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ---------------------------------------------------------------------
-- Recherche sur données anonymisées.
-- ---------------------------------------------------------------------

-- Journal des accords (et retraits) d'un espace : l'accord en vigueur est
-- la dernière ligne. Rien n'est effacé : c'est la preuve de l'accord.
CREATE TABLE research_consents (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    workspace_id CHAR(36) CHARACTER SET ascii NOT NULL,
    granted TINYINT(1) NOT NULL,
    -- Version de la règle de confidentialité acceptée.
    policy_version VARCHAR(32) CHARACTER SET ascii NOT NULL,
    decided_by CHAR(36) CHARACTER SET ascii NULL,
    decided_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_research_consents_workspace (workspace_id, decided_at),
    KEY idx_research_consents_decided_by (decided_by),
    CONSTRAINT fk_research_consents_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE,
    CONSTRAINT fk_research_consents_decided_by FOREIGN KEY (decided_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Journal des extractions (administrateur uniquement) : finalité, critères,
-- seuil k, rapport (nombres d'animaux et d'exclusions). Aucun identifiant
-- d'animal ni d'espace extrait n'y figure.
CREATE TABLE research_exports (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    created_by CHAR(36) CHARACTER SET ascii NULL,
    created_at DATETIME NOT NULL,
    purpose TEXT NOT NULL,
    criteria_json LONGTEXT NOT NULL,
    policy_version VARCHAR(32) CHARACTER SET ascii NOT NULL,
    k_threshold SMALLINT UNSIGNED NOT NULL DEFAULT 5,
    animal_count INT UNSIGNED NOT NULL DEFAULT 0,
    excluded_count INT UNSIGNED NOT NULL DEFAULT 0,
    report_json LONGTEXT NULL,
    -- Empreinte du fichier produit (le fichier n'est pas stocké en base).
    file_sha256 CHAR(64) CHARACTER SET ascii NULL,
    PRIMARY KEY (id),
    KEY idx_research_exports_date (created_at),
    KEY idx_research_exports_created_by (created_by),
    CONSTRAINT chk_research_exports_criteria CHECK (JSON_VALID(criteria_json)),
    CONSTRAINT chk_research_exports_report CHECK (report_json IS NULL OR JSON_VALID(report_json)),
    CONSTRAINT fk_research_exports_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Transmissions d'un jeu de données à un chercheur (destinataire chiffré
-- avec la clé système, référence de l'engagement signé).
CREATE TABLE research_export_transmissions (
    id CHAR(36) CHARACTER SET ascii NOT NULL,
    export_id CHAR(36) CHARACTER SET ascii NOT NULL,
    recipient_enc TEXT NOT NULL,
    commitment_ref VARCHAR(255) NOT NULL,
    commitment_signed_at DATETIME NOT NULL,
    transmitted_by CHAR(36) CHARACTER SET ascii NULL,
    transmitted_at DATETIME NOT NULL,
    PRIMARY KEY (id),
    KEY idx_research_export_transmissions_export (export_id),
    KEY idx_research_export_transmissions_by (transmitted_by),
    CONSTRAINT fk_research_export_transmissions_export FOREIGN KEY (export_id) REFERENCES research_exports (id) ON DELETE RESTRICT,
    CONSTRAINT fk_research_export_transmissions_by FOREIGN KEY (transmitted_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
