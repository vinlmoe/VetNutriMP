# Schéma serveur des données de l'application (migrations 0003 à 0007)

Ce document explique `migrations/0003_donnees.sql` (générée), `migrations/0004_synchronisation.sql`
(écrite à la main, voir § 5 « Index » et § 7), `migrations/0005_propositions.sql` (écrite à la
main, § 6 et § 7), `migrations/0006_visibilite_groupes.sql` (écrite à la main, § 7 : partage des
bases personnelles par des groupes) et `migrations/0007_index_citations.sql` (écrite à la main,
§ 5 « Index ») : les tables des données de
l'application (animaux, consultations, rations, catalogue d'aliments et de référentiels…)
côté MySQL/MariaDB, et les tables des bases partagées et de la recherche. Étude de
référence : `docs/ETUDE_HEBERGEMENT_WEB_2026-12-13.tex` (sections « Base de données »,
« Bases partagées », « Comptes de clinique », « Chiffrement », « Recherche »,
« Synchronisation »).

## 1. Génération

La migration est **générée** à partir du schéma Room exporté par l'application :

```bash
cd server
php bin/generate-data-schema.php           # écrit migrations/0003_donnees.sql et src/Schema/RoomTables.php
php bin/generate-data-schema.php --check   # code 1 si l'un des deux n'est pas à jour
```

| Élément | Rôle |
|---------|------|
| `composeApp/schemas/fr.vetbrain.vetnutri_mp.DataBase.AppDatabase/<v>.json` | source (schéma Room exporté) |
| `src/Schema/DataSchema.php` | règles : classement des tables, colonnes chiffrées, clés préfixées… |
| `src/Schema/RoomSchemaConverter.php` | conversion Room → DDL MySQL, sortie déterministe |
| `bin/generate-data-schema.php` | script en ligne de commande (développement) |
| `src/Schema/RoomTables.php` | sortie : métadonnées des tables synchronisées (voir ci-dessous) |

Ni le fichier SQL ni `RoomTables.php` ne se modifient à la main : on change les règles puis on
relance le script.

**Métadonnées de synchronisation (`RoomTables`).** Le serveur déployé n'a pas
`composeApp/schemas` ; l'API de synchronisation lit donc une classe générée, déterministe :

| Constante | Contenu |
|-----------|---------|
| `ROOM_VERSION` | version du schéma Room source |
| `ORDER` | tables de `DataSchema::tables()` en ordre topologique (parents avant enfants, ordre de création de la migration) |
| `TABLES[t]['columns']` | colonnes Room dans l'ordre du schéma : type logique (`text`, `int`, `bigint`, `double`, `bool`), nullabilité serveur, type SQL de la colonne stockée (`VARCHAR(191)`, `TEXT`, `MEDIUMTEXT`…), nom de la colonne serveur (`<colonne>_enc` si chiffrée) |
| `primaryKey` | clé primaire Room |
| `syncKey` | colonnes Room qui identifient une ligne pour la synchronisation (clé Room, ou clé naturelle de `NATURAL_PRIMARY_KEYS`) |
| `serverPrimaryKey` | clé primaire MySQL (portée en tête pour `SCOPED_PRIMARY_KEYS`, `studentId_bidx` à la place de `studentId`) |
| `foreignKeys` | clés étrangères Room : colonnes, table et colonnes parentes, action `onDelete` Room, `ownership` (lien d'appartenance, § 5) |
| `uniqueIndices` | index uniques Room autres que la clé primaire (la portée s'y ajoute côté serveur) |

Les types logiques suivent § 4 (`BOOLEAN_COLUMNS` → `bool`, `BIGINT_COLUMNS` → `bigint`,
autre `INTEGER` → `int`, `REAL` → `double`, `TEXT` → `text`). Règles d'échange :
`server/README.md`, « API : synchronisation ».

**Version Room.** L'étude et la demande parlaient du schéma v42 (28 tables). Le dépôt
contient depuis un schéma **v43** (`DATABASE_SCHEMA_VERSION = 43`) : table
`WEIGHT_FORECAST_LOGS` et colonne `CONSULTATIONS.weightForecastJson` (prévision du poids).
Rien n'étant encore déployé, 0003 est générée depuis la v43 (29 tables), sinon la
synchronisation aurait manqué ces données dès le départ.

**Tests.**

- `tests/Unit/DataSchemaGenerationTest` : la migration et `RoomTables.php` sont exactement la
  sortie du générateur ; `RoomTables` couvre toutes les tables et colonnes Room, met les parents
  avant les enfants et reprend les clés primaires de la migration ; chaque colonne Room y figure (en clair ou en `_enc`), avec les colonnes de
  synchronisation ; une table Room non classée fait échouer la génération.
- `tests/Integration/DataSchemaTest` : la migration s'applique sur MariaDB ; **toute
  colonne du plus récent schéma Room** (`N.json` le plus grand) doit exister dans la
  base, sinon le test échoue ; cohérence des clés étrangères (voir § 5) et comportement
  des clés (cloisonnement, transfert, suppression, versions, clés naturelles).

**Évolution.** Une migration déployée ne se régénère pas. Quand Room passe en v44, le
test d'intégration échoue en nommant les colonnes manquantes : écrire la migration 0004
(à la main, ou en étendant le générateur pour produire les `ALTER TABLE`), puis faire
passer `DataSchema::ROOM_VERSION` à la nouvelle version une fois le schéma complet.

## 2. Noms

Les **noms de tables et de colonnes Room sont conservés** (`ANIMALS.idAnim`,
`FOOD.RefAlimUnif`…), casse comprise, pour que la synchronisation copie une ligne
Room colonne par colonne. Tous les identifiants sont entre accents graves dans le SQL
(`date`, `value`, `number`, `version`… sont des mots-clés). Les colonnes ajoutées par
le serveur sont en `snake_case` (`workspace_id`, `research_opt_out`), sauf celles
destinées à entrer aussi dans Room (`remplacePar`, `version`, `deprecated`), au style
Room.

## 3. Deux familles de tables

| Famille | Tables | `workspace_id` |
|---------|--------|----------------|
| **Catalogue** | `FOOD`, `NUTRIENT_VALUES`, `ENERGY_PER_SPECIES`, `ESPECES_ALIMENTS`, `INDICATIONS_ALIMENTS`, `ALIMENT_BIBLIO_REFS`, `BIBLIO_REFS`, `EQUATIONS`, `REFERENCE_EV`, `REFERENCE_EV_EQUATIONS`, `REFERENCE_EV_COEFFICIENTS`, `REFERENCE_EV_NUTRIENTS`, `CUSTOM_NUTRIENTS`, `RECETTES`, `ALIMENTS_RECETTES`, `HTML_SECTIONS`, `HTML_SECTION_LIBRARIES`, `CONSULTATION_KEYWORDS` | `NULL` = base partagée ; sinon base personnelle de l'espace |
| **Données d'un espace** | `ANIMALS`, `CONSULTATIONS`, `WEIGHT`, `RATIONS`, `ALIMENTS`, `SUPPLEMENTAL_VARIABLES`, `RATION_SUPPLEMENTAL_VARIABLES`, `EXAM_GRADING_RULES`, `EXAM_GRADES`, `MULTI_RATION_EXPLORATIONS`, `WEIGHT_FORECAST_LOGS` | toujours renseigné |

Critère du catalogue : les tables dont l'export initial (`vetnutri_export_init.json`)
contient des lignes — aliments, recettes, équations, références bibliographiques,
référentiels, conseils (`HTML_SECTIONS`) et mots-clés de consultation — plus leurs tables
liées et les nutriments personnalisés. Ces lignes forment la base partagée, et chaque
espace peut avoir les siennes.

### Colonne de portée `workspace_scope` (catalogue)

`workspace_id` nullable ne peut pas entrer dans une clé primaire, et une clé étrangère
composée contenant `NULL` n'est pas vérifiée par MySQL. Les tables du catalogue ont donc
aussi `workspace_scope VARCHAR(36) NOT NULL DEFAULT ''` : l'identifiant de l'espace, ou
`''` pour la base partagée. **Invariant tenu par le code** :
`workspace_scope = COALESCE(workspace_id, '')`. Une colonne générée l'aurait garanti,
mais MySQL refuse une colonne générée sous une clé étrangère en cascade (même choix que
`data_keys.active_scope` dans 0001), et une contrainte `CHECK` sur `workspace_id`
est refusée par MySQL 8 dès que la colonne porte une action référentielle.

Dans les règles et le générateur, la **portée** d'une table est `workspace_id` (données
d'un espace) ou `workspace_scope` (catalogue) : `DataSchema::scopeColumn()`.

## 4. Colonnes

### Colonnes de synchronisation (toutes les tables Room)

| Colonne | Type | Rôle |
|---------|------|------|
| `workspace_id` | `CHAR(36) ascii` | espace propriétaire (clé étrangère `workspaces`, `ON DELETE CASCADE`) |
| `workspace_scope` | `VARCHAR(36) ascii` | catalogue seulement, voir ci-dessus |
| `created_by`, `updated_by` | `CHAR(36) ascii NULL` | auteur et dernier modificateur (`users`, `ON DELETE SET NULL`) |
| `created_at`, `updated_at` | `DATETIME(3)` UTC | dates serveur, à la milliseconde (arbitrage « dernier enregistrement ») |
| `row_version` | `INT UNSIGNED`, défaut 1 | verrou optimiste : une écriture sur une version périmée est refusée |
| `deleted` | `TINYINT(1)`, défaut 0 | suppression logique (l'API ne supprime jamais physiquement) |
| `server_revision` | `BIGINT UNSIGNED`, défaut 0 | révision de l'espace (`Revisions::next`) ; pour une ligne partagée, numéro de la version publiée (`catalog_versions`) qui l'a modifiée en dernier |

Index `idx_<TABLE>_sync (workspace_id, server_revision)` : « tout ce qui a changé depuis
la révision n » d'un espace, ou de la base partagée (`workspace_id IS NULL`).

Les colonnes de dates propres à Room (`updatedAtEpochMs`, `HTML_SECTIONS.updatedAt`…)
sont gardées telles quelles : ce sont des données de l'application, distinctes des dates
serveur.

### Types

| Room | MySQL | Règle |
|------|-------|-------|
| `TEXT` dans une clé (primaire, étrangère, index unique) | `VARCHAR(191) utf8mb4_bin` | comparaison binaire comme SQLite : « CAL » et « Cal » restent deux clés ; 191 caractères tiennent dans les clés composées (limite InnoDB de 3072 octets). Identifiants actuels : 48 caractères au plus (« C49 », « test-1 », `conseil_…`, UUID) |
| `TEXT` dont le nom finit par `Json` | `MEDIUMTEXT` | jusqu'à 16 Mo ; pas le type `JSON` : MySQL le normalise (ordre des clés, espaces), la ligne ne reviendrait pas identique au client, et Room y range parfois une chaîne vide |
| `TEXT` d'un index Room non unique | `VARCHAR(255)` (collation `utf8mb4_unicode_ci`) | `FOOD.brand`, `FOOD.name`, `HTML_SECTIONS.category`, `title` (au plus 149 caractères dans l'export) |
| autre `TEXT` | `TEXT` | dates comprises (`date`, `birthdate`, `lastUpdateDate`) : gardées dans le format du client |
| `INTEGER` d'un `Boolean` Kotlin | `TINYINT(1)` | liste `DataSchema::BOOLEAN_COLUMNS` |
| `INTEGER` d'un `Long` Kotlin | `BIGINT` | horodatages en ms, liste `DataSchema::BIGINT_COLUMNS` |
| autre `INTEGER` | `INT` | `Int` Kotlin |
| `REAL` | `DOUBLE` | |

La nullabilité Room est reprise telle quelle, sauf `ESPECES_ALIMENTS.id` (nullable côté
serveur, voir plus bas). Aucune valeur par défaut n'est ajoutée aux colonnes Room (il n'y en
a pas dans le schéma).

### Colonnes chiffrées (`_enc`)

Stockées par `FieldCipher` (`v1:<idClé>:<base64>`), avec la **clé de l'espace**
(`workspace_id`) ; la colonne en clair n'existe pas.

| Table | Colonnes | Type |
|-------|----------|------|
| `ANIMALS` | `ownerName_enc`, `nom_enc`, `examStudentId_enc`, `examStudentNumber_enc` | `TEXT` |
| `ANIMALS` | `summary_enc` | `MEDIUMTEXT` |
| `CONSULTATIONS` | `observation_enc`, `cRendu_enc`, `prescriptionAnamnese_enc`, `prescriptionExamenClinique_enc`, `prescriptionFacteurNutritionnelClef_enc`, `prescriptionAdditionalText_enc` | `MEDIUMTEXT` |
| `RATIONS` | `description_enc` | `MEDIUMTEXT` |
| `EXAM_GRADES` | `studentId_enc`, `animalName_enc` | `TEXT` |

`MEDIUMTEXT` pour les textes libres : un compte rendu peut dépasser 64 Ko, et le
chiffré en base64 est un tiers plus long que le clair.

Données associées du chiffrement (`table.colonne.idLigne`) : la **colonne Room** (sans
`_enc`) et, pour `idLigne`, `DataSchema::cipherRowId()` — l'`uuid` de la ligne, ou pour
`EXAM_GRADES` le JSON `[examId, exerciseId, studentId_bidx]`. Une valeur copiée sur une
autre ligne ne se déchiffre donc pas. Le transfert d'un animal vers un autre espace
demande de rechiffrer ses colonnes avec la clé du nouvel espace (`FieldCipher::decrypt`
vérifie la portée de la clé).

Index aveugle `EXAM_GRADES.studentId_bidx` (`CHAR(64)`) : la clé primaire Room contient
`studentId`, qui est chiffré (nonce aléatoire : deux chiffrés d'un même identifiant
diffèrent). L'empreinte le remplace dans la clé :
`blindIndex()->compute(DataSchema::blindIndexUsage('EXAM_GRADES', 'studentId'), DataSchema::blindIndexInput($workspaceId, $studentId))`.
L'espace entre dans la valeur : le même identifiant d'étudiant donne des empreintes
différentes dans deux écoles.

Recherche : impossible en SQL sur ces colonnes ; elle reste côté client
(`Utils/Recherche`), comme prévu par l'étude.

### Autres colonnes ajoutées

- `ANIMALS.research_opt_out TINYINT(1) DEFAULT 0` : le client s'oppose à la réutilisation
  pour la recherche. **Retirée par la migration 0010** au profit de la table
  `research_opt_outs` (espace, animal, auteur, date ; gérée par l'API, hors synchronisation).
- Fiches versionnées du catalogue (`FOOD`, `REFERENCE_EV`, `EQUATIONS`, `BIBLIO_REFS`,
  `CUSTOM_NUTRIENTS`) : `remplacePar` (fiche qui la remplace), `version` (déjà dans
  `FOOD`, ajoutée ailleurs, défaut 1) et `deprecated` (déjà dans `FOOD`, `INT` comme
  elle, défaut 0). Voir § 6.

## 5. Clés

### Clés primaires

- **Identifiants générés par le client** (`uuid`, 16 tables) : gardés seuls comme clé
  primaire, **uniques sur tout le serveur**. Les clés étrangères Room (`ALIMENTS.refAlimUnif
  → FOOD.uuid`) restent ainsi valables d'un espace à l'autre (une ration vise un aliment
  partagé). Un client qui enverrait un `uuid` déjà pris par un autre espace se heurte à la
  clé primaire : l'API doit vérifier l'espace de la ligne existante avant toute mise à jour
  et ne jamais révéler qu'elle existe ailleurs.
- **Clés naturelles ou faibles préfixées par la portée** (`DataSchema::SCOPED_PRIMARY_KEYS`) :

  | Table | Clé Room | Clé serveur | Pourquoi |
  |-------|----------|-------------|----------|
  | `CUSTOM_NUTRIENTS` | `label` | `(workspace_scope, label)` | deux espaces créent la même étiquette |
  | `HTML_SECTIONS`, `HTML_SECTION_LIBRARIES` | `id` | `(workspace_scope, id)` | identifiants lisibles (`conseil_promenades_quotidiennes`) ou horodatage + `Random.nextInt(1000)` |
  | `EXAM_GRADING_RULES` | `(examId, exerciseId)` | `(workspace_id, examId, exerciseId)` | identifiants d'examen choisis par l'enseignant |
  | `EXAM_GRADES` | `(examId, exerciseId, studentId)` | `(workspace_id, examId, exerciseId, studentId_bidx)` | idem, et `studentId` chiffré |

  Les références vers ces lignes (identifiants de conseils dans les JSON de prescription)
  se résolvent d'abord dans l'espace, puis dans la base partagée.
- **Clés composées autour d'un parent `uuid`** (`NUTRIENT_VALUES (refAliment, nutrientLabel)`,
  `SUPPLEMENTAL_VARIABLES (idConsult, variableKind)`…) : gardées, le parent étant unique.
- **Index uniques Room** : la portée leur est ajoutée (`CONSULTATION_KEYWORDS.label` devient
  unique par espace ; `ALIMENTS (refAlimUnif, refRation)` n'en change pas de sens), et 0004
  y ajoute `unique_live` : seules les lignes **non supprimées** comptent (voir « Index »). Deux
  appareils d'un même espace qui créent le même mot-clé sous deux `uuid` différents
  entrent en conflit : la synchronisation fusionne par étiquette.

### `ESPECES_ALIMENTS` : clé sans collision entre appareils

Room : `id INTEGER` auto-incrémenté. Deux appareils numérotent tous les deux 1, 2, 3… : ces
numéros ne peuvent pas identifier une ligne sur le serveur. **Décision** : clé primaire
naturelle `(refAliment, espece)` — une ligne dit « cet aliment convient à cette espèce »,
elle n'a pas d'autre identité. La colonne `id` est gardée (nullable, sans
auto-incrément, ni clé ni index) pour que la ligne Room passe telle quelle ; le serveur
l'ignore : elle est stockée et renvoyée à `null`, l'application la génère à l'insertion. La liste des espèces se synchronise **avec son aliment**, remplacée en bloc. Room
n'interdit pas les doublons `(refAliment, espece)` : l'envoi les dédoublonne. Côté Room,
la migration v44 pourra adopter la même clé.

### Clés étrangères

Toutes les clés étrangères Room sont reprises, sous l'une de deux formes :

1. **Lien d'appartenance** (Room `ON DELETE CASCADE` : la ligne enfant fait partie de son
   parent — consultation d'un animal, valeur nutritionnelle d'un aliment…) : clé étrangère
   **composée avec la portée**, `(refParent, portée) → parent (uuid, portée)`, `ON DELETE
   CASCADE ON UPDATE CASCADE`, sur une clé unique `uq_<PARENT>_scope (uuid, portée)`.
   - la base **interdit** qu'une ligne enfant appartienne à un autre espace que son parent
     (une consultation de l'espace B sur un animal de l'espace A est refusée) ;
   - **transfert** d'un animal (étude : de l'espace personnel vers la clinique) :
     `UPDATE ANIMALS SET workspace_id = …` entraîne consultations, pesées, rations, lignes
     de ration et variables (puis le code attribue les révisions et rechiffre) ;
   - **fiche personnelle acceptée dans la base partagée** : `UPDATE FOOD SET workspace_id =
     NULL, workspace_scope = ''` entraîne `workspace_scope` des tables liées ; le code met
     ensuite leur `workspace_id` à `NULL` dans la même transaction.
2. **Lien de référence** (une ligne cite une fiche qui peut appartenir à une autre base :
   ration → aliment partagé, référentiel personnel → équation partagée) : clé étrangère
   simple sur l'identifiant, comme Room. Sont des références, bien qu'en CASCADE dans Room :
   `REFERENCE_EV_EQUATIONS.equationId` et `ALIMENT_BIBLIO_REFS.biblioRefUuid`
   (`DataSchema::REFERENCE_FOREIGN_KEYS`).

Actions :

- Room `SET NULL` sur une colonne `NOT NULL` (`ALIMENTS.refAlimUnif`,
  `ALIMENTS_RECETTES.refAlimUnif`) devient **`RESTRICT`** : MySQL refuse la déclaration
  telle quelle, et SQLite refuse déjà la suppression (contrainte `NOT NULL`). C'est aussi
  la règle de l'étude : une fiche utilisée par une ration n'est jamais supprimée, elle est
  marquée `deprecated`.
- Room `SET NULL` sur une colonne nullable (`FOOD.RefRation`, `EQUATIONS.bibRef`,
  `REFERENCE_EV_NUTRIENTS.biblioRefId`) : repris.
- `ON UPDATE RESTRICT` pour les liens de référence : les identifiants ne changent pas.
- `WEIGHT_FORECAST_LOGS.animalUuid` et `EXAM_GRADES.animalId` n'ont pas de clé étrangère
  dans Room : aucune n'est ajoutée (un journal ou une note survit à l'animal).
- Supprimer un espace supprime en cascade toutes ses lignes (testé, base personnelle
  comprise). Un aliment personnel utilisé par la ration d'un **autre** espace (partage par
  groupe) bloque la suppression (`RESTRICT`) : c'est voulu, la ration doit rester
  analysable ; l'aliment doit d'abord passer à la base partagée ou être copié.

Le test `testClesEtrangeresCoherentes` vérifie, pour chaque clé étrangère de la base :
colonnes visées formant une clé primaire ou unique, types, jeux de caractères et
collations identiques des deux côtés ; et pour chaque clé étrangère Room, son équivalent.

### Index

Les index Room sont repris sous leur nom (`index_CONSULTATIONS_idAnim`…). Un index sur la
seule colonne d'un lien d'appartenance est étendu à `(colonne, portée)`, ce qu'exige la clé
étrangère composée ; un index couvert par un autre plus long est retiré ; l'index unique
`index_<T>_uuid` identique à la clé primaire est omis. **Non repris** :
`index_FOOD_especesJson` (texte long non indexable ; la recherche par espèce passe par
`ESPECES_ALIMENTS`). S'ajoutent `idx_<T>_sync`, `uq_<T>_scope` et les index des clés
étrangères `created_by`, `updated_by`, `remplacePar`.

**Index uniques sur les seules lignes vivantes (0004).** Une suppression est logique
(`deleted = 1`) : sans précaution, la ligne supprimée garderait ses valeurs uniques et
empêcherait de recréer le même mot-clé ou le même aliment de ration. `0004` ajoute aux
tables à index unique Room (`ALIMENTS`, `ALIMENTS_RECETTES`, `CONSULTATION_KEYWORDS`) une
colonne générée `unique_live TINYINT AS (IF(deleted = 0, 1, NULL)) STORED`, placée en
dernier dans l'index unique : `NULL` n'entrant en conflit avec rien, seules les lignes non
supprimées sont contraintes. La colonne n'est pas une colonne Room : `RowCodec` ne la lit
ni ne l'écrit.

**Index des citations (0007).** La règle des versions compte les lignes qui citent une fiche
(`Citations`) à chaque écriture d'une fiche personnelle existante (un comptage par fiche et par
envoi) et pour chaque fiche partagée que l'import changerait. Les colonnes qui citent sont déjà
indexées par leur clé étrangère, sauf deux : `idx_NUTRIENT_VALUES_nutrientLabel
(nutrientLabel, workspace_scope)` (la clé primaire commence par `refAliment`) et
`idx_CONSULTATIONS_referenceGeneraleId (referenceGeneraleId(64))`, index sur un préfixe de la
colonne `TEXT` (identifiants uuid ; l'égalité relit la valeur complète). `referencesMaladiesJson`
(liste) reste lue par balayage, seulement quand les égalités ne suffisent pas à conclure.

## 6. Versions du catalogue

Règle de l'étude : une fiche publiée ne change jamais. La modifier crée une nouvelle fiche
(nouvel identifiant, `version + 1`, tables liées copiées sous le nouvel identifiant) ;
l'ancienne reçoit `deprecated = 1` et `remplacePar = <nouvelle>`. Les rations et
consultations passées gardent l'ancienne fiche et leurs valeurs.

- `remplacePar` : clé étrangère vers la même table, `ON DELETE RESTRICT` (une fiche qui en
  remplace une autre ne se supprime pas).
- `CUSTOM_NUTRIENTS.remplacePar` contient une étiquette de la même portée, **sans clé
  étrangère** (la clé primaire est composée et la portée y figure : une clé étrangère
  composée sur la même table rendrait le changement de portée impossible). Le code vérifie
  que l'étiquette existe.
- Un aliment retiré du marché : `deprecated = 1`, `remplacePar` vide.
- Import du catalogue (`bin/import-catalog.php`) : une fiche absente du fichier importé est
  dépréciée de la même façon (`remplacePar` vide) ; les autres lignes absentes sont supprimées
  logiquement, sauf celles qui appartiennent à une fiche dépréciée. Les décisions publiées
  tiennent : une fiche remplacée ou retirée (`catalog_history`, action `retire`) reste dépréciée,
  une fiche née d'une publication (`create`, `accept_personal`, ou désignée par un `remplacePar`)
  absente du fichier est gardée ; un fichier qui changerait en place une fiche remplacée ou citée
  par une donnée d'un espace est refusé (option `--allow-in-place-update`). L'instantané publié garde
  les fiches dépréciées et porte leurs colonnes serveur dans `_server`. Détail :
  `server/README.md`, « Catalogue partagé : import et instantané ».
- Décisions des administrateurs (0005) : propositions acceptées, créations, nouvelles versions et
  retraits directs passent par `catalog_pending_changes` puis sont publiés ensemble, en une
  version. Une fiche personnelle acceptée sans retouche change de portée (`workspace_id NULL`,
  `workspace_scope ''`, la clé étrangère `ON UPDATE CASCADE` des lignes enfants suit) et garde son
  identifiant, réservé ensuite dans `catalog_reserved_ids`.
- Fiches personnelles : même règle (`POST /workspaces/{id}/catalog/{table}/{rowId}/new-version`) ;
  une fiche citée par une ligne vivante (de son espace, ou d'un espace qui l'a lue à travers un
  groupe : `catalog_share_grants`) ne se modifie plus en place par la synchronisation
  (`versioned_row_in_use`), une fiche remplacée (`remplacePar`) non plus (`fiche_replaced`).
  Nouvelle étiquette d'un nutriment personnalisé : `<ÉTIQUETTE>_V<n>`, libre dans la base partagée
  et là où l'espace la verra (jamais déduite des bases des autres espaces).
  Détail : `server/README.md`, « Base partagée : propositions et publication ».

## 7. Tables du serveur sans équivalent Room

Écrites à la main dans le générateur (`RoomSchemaConverter::tablesAnnexes`), à la suite des
tables Room dans 0003.

| Table | Contenu |
|-------|---------|
| `catalog_versions` | publications de la base partagée : numéro (auto-incrémenté, côté serveur seulement), date, administrateur, notes, empreinte de l'instantané ; `source_sha256` (0004) : empreinte du fichier importé, réimport du même fichier sans rien écrire |
| `catalog_proposals` | proposition de création ou de révision : auteur, espace d'origine, table et fiche visées, contenu JSON complet (`CHECK JSON_VALID`) **au format des lignes Room** `{table, rowId, rows: {TABLE: [lignes]}}` (fiche racine et lignes enfants, validées par `RowCodec` ; pas le format domaine de l'export de l'application), état (`pending`, `needs_info`, `accepted`, `refused`, `withdrawn`), administrateur et date de la décision, version de publication, `row_version` (l'auteur la modifie tant qu'elle est en attente). 0005 : `justification_enc`, `source_enc`, `response_enc` (textes libres chiffrés avec la clé **système**, à la place des colonnes en clair de 0003) et `result_id` (identifiant de la fiche qui sera publiée, choisi à l'acceptation) |
| `catalog_pending_changes` (0005) | changements décidés, pas encore publiés : action (`create`, `new_version`, `retire`, `accept_personal`), table, fiche visée, nouvel identifiant, espace d'origine (fiche personnelle), proposition, contenu JSON (fiche, ou `{"reason"}` d'un retrait), administrateur, date. `fiche_key` (fiche visée, ou nouvel identifiant d'une création) unique par table : une seule décision en attente par fiche ; une seule par proposition. Annulables ; la publication les applique toutes puis les supprime, si bien que l'historique ne garde que des faits publiés |
| `catalog_transfers` (0005) | fiches personnelles passées dans la base partagée (acceptées sans retouche) : espace d'origine, révision de cet espace prise à la publication, version du catalogue, table et clé (JSON) de chaque ligne transférée. La réception de la synchronisation de l'espace d'origine les renvoie (`movedToShared`) : les lignes ont quitté l'espace sans être supprimées. `RESTRICT` sur la version |
| `catalog_history` | modifications de la base partagée : version, proposition d'origine, table, fiche, action, JSON avant et après, auteur, date ; retour arrière possible. L'import en écrit une ligne par fiche et par table (création : avant `NULL`, après `{}` ; modification : colonnes changées seulement ; suppression : ligne complète avant), les lignes enfants regroupées sous leur fiche ; gardé pour les `catalog.history_versions` dernières versions (`bin/cron.php`). La publication des décisions écrit une ligne par fiche : `create` (après = fiche), `new_version` (avant = ancienne fiche, après = nouvelle), `retire` (0005 ; avant = fiche, après = motif), `accept_personal` (avant = `{"workspaceId"}`, après = fiche) |
| `catalog_reserved_ids` (0004) | identifiants de fiches du catalogue (`table_name`, `row_id`) réservés avant leur publication (`bin/import-catalog.php --reserve`, puis chaque import) : une synchronisation ne peut plus créer une ligne personnelle sous cet identifiant |
| `catalog_groups` | groupes de partage des bases personnelles ; nom chiffré avec la clé **système** (un groupe réunit plusieurs espaces) |
| `catalog_group_members` | membres d'un groupe : des **espaces** (l'espace personnel d'un compte invité par son adresse, ou un cabinet), rôle `responsable`/`membre`, état de l'invitation |
| `catalog_shares` | ce qu'un espace partage avec un groupe : une fiche (`table_name`, `row_id`) ou toute sa base (`''`, `''` ; chaînes vides plutôt que `NULL` pour que la clé unique s'applique, `CHECK` sur la cohérence des deux). 0006 (`0006_visibilite_groupes`) : index `(owner_workspace_id, table_name, row_id)` (copie des partages à la nouvelle version d'une fiche, contrôle d'une fiche citée) |
| `catalog_share_grants` (0006) | fiches d'un autre espace citées par un espace pendant qu'elles lui étaient visibles (espace qui cite, table, fiche, espace propriétaire, date ; une ligne par espace et par fiche, `FOOD`, `REFERENCE_EV`, `EQUATIONS`, `BIBLIO_REFS`). Après l'arrêt du partage ou un départ, la fiche reste lisible tant qu'une ligne vivante de l'espace la cite (« retirée ») ; sans cette trace, une colonne non vérifiée (`CONSULTATIONS.referenceGeneraleId`) suffirait à lire la fiche de n'importe qui. La ligne est **effacée** dès que plus aucune ligne vivante de l'espace ne cite la fiche (citation supprimée ou modifiée par un envoi, sinon à la lecture suivante) : une citation ultérieure par une colonne non vérifiée ne la ranime pas (le commentaire de 0006 « rien n'est effacé » ne vaut plus). Seules les citations d'un espace qui a cette ligne comptent pour figer la fiche de son propriétaire. `CASCADE` sur les deux espaces |
| `research_consents` | journal des accords et retraits d'un espace pour la recherche (accord en vigueur = dernière ligne ; version de la règle) |
| `research_exports` | journal des extractions (administrateur) : finalité, critères JSON, seuil k, version de la règle, nombres d'animaux et d'exclusions, rapport, empreinte du fichier ; aucun identifiant d'animal ou d'espace |
| `research_export_transmissions` | transmissions d'un jeu de données : destinataire chiffré (clé système), référence et date de l'engagement signé, administrateur, date ; `RESTRICT` sur l'extraction |
| `research_opt_outs` (migration 0010) | opposition d'un client pour son animal : espace, identifiant de l'animal (sans clé étrangère : notée avant le premier envoi), auteur, date ; une ligne = animal exclu |

**Écart de nom** : la demande parlait d'une table `groups`. `GROUPS` est un **mot réservé
de MySQL 8** (fonctions de fenêtrage) : toute requête devrait le mettre entre accents
graves, piège pour chaque module. Les tables s'appellent `catalog_groups` et
`catalog_group_members` (l'étude prévoyait aussi `group_members`).

**Membres = espaces.** L'étude dit que les groupes « s'appuient sur les mêmes espaces » et
qu'une clinique peut partager avec des groupes : un membre de groupe est un espace. La
visibilité d'une fiche personnelle d'un espace O pour un espace V se calcule ainsi : fiche (ou
base entière) partagée par O avec un groupe dont O **et** V sont membres `accepted` ; plus les
fiches de O que ces fiches citent ; plus les fiches de O citées par une ligne vivante de V et
inscrites dans `catalog_share_grants` (retirées). Elle est calculée par l'API
(`Catalog\GroupVisibility`), jamais stockée. Détail : `server/README.md`, « Groupes et partage des
bases personnelles ».

## 8. Ce que l'API doit vérifier (la base ne le peut pas)

L'API de synchronisation (`src/Sync/`) applique ces règles ; détail dans `server/README.md`.

- `workspace_scope = COALESCE(workspace_id, '')` sur le catalogue.
- Écriture sur une ligne partagée (`workspace_id IS NULL`) : administrateur seulement.
- Un `uuid` reçu qui existe dans un autre espace : refus sans révéler l'existence.
- Un identifiant réservé à la base partagée (`catalog_reserved_ids`) ou porté par une ligne
  partagée vivante : création personnelle refusée (`id_unavailable`).
- Index uniques du catalogue : une ligne personnelle ne doit pas reprendre les valeurs d'une
  ligne partagée vivante (la portée diffère, l'index ne le voit pas).
- Rôle du membre (`Access::require`) avant toute écriture ; `server_revision` pris par
  `Revisions::next()` dans la transaction ; `row_version` comparé puis incrémenté.
- Colonnes `_enc` : chiffrer/déchiffrer avec `FieldCipher` et `DataSchema::cipherRowId()`.
- Suppression : `deleted = 1`, jamais `DELETE` (purge éventuelle après délai par une tâche
  planifiée).
- Les identifiants cités dans des colonnes JSON (`referencesMaladiesJson`,
  `prescriptionSelectedConseilIdsJson`…) ne sont pas des clés étrangères.

## 9. Compatibilité

Écrit pour MySQL 8.0.16+ et MariaDB 10.5+ (testé sur MariaDB 10.11) : InnoDB, utf8mb4,
`DATETIME(3)`, contraintes `CHECK` seulement sur des colonnes sans action référentielle,
ni déclencheur, ni procédure (le découpage de `Migrator` ne gère pas `DELIMITER`). Seule
colonne générée : `unique_live` (0004, `STORED`, hors de toute clé étrangère ; MySQL 8 et
MariaDB 10.5 l'acceptent dans un index unique).
