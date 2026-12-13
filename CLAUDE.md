# VetNutriMP — Guide Architecture

Application Kotlin Compose Multiplatform de nutrition vétérinaire.
Cibles : Android, iOS, Desktop (JVM ; Windows et macOS sont des paquets de la cible JVM), Web (wasmJs, en ligne).

---

## Stack technique

| Domaine | Technologie | Version |
|---------|-------------|---------|
| UI | Compose Multiplatform (Material 3 1.13.0 ; icônes étendues figées en 1.7.3) | 1.13.0 |
| Langage | Kotlin (KSP 2.3.15) | 2.5.0 |
| Build | Gradle / AGP (compileSdk 37.1) | 9.8.1 / 9.4.1 |
| Base de données | Room + BundledSQLiteDriver | 2.8.5 / 2.6.2 |
| Async | kotlinx.coroutines | 1.11.0 |
| State | StateFlow + ViewModel (lifecycle) | 2.11.0 |
| HTTP | Ktor | 3.6.2 |
| Sérialisation | Kotlin Serialization JSON | 1.13.0 |
| Dates | kotlinx-datetime (instants : `kotlin.time.Clock` / `kotlin.time.Instant`) | 0.7.1 |
| DI | Manuel via `AppContainer` | — |

AGP 9 et Kotlin Multiplatform partagent le module `composeApp` grâce à `android.newDsl=false` et
`android.builtInKotlin=false` (`gradle.properties`) ; AGP 10 retirera ces options (il faudra un module
Android à part). Room 3 (`androidx.room3`) et `androidx.sqlite` publient maintenant une cible web
(wasmJs, `sqlite-web`) : non utilisée, la version web reste entièrement en ligne.

---

## Architecture — couches

```
View/          ← Composables @Composable (99 fichiers)
  ↓
ViewModel/     ← StateFlow, coroutineScope, logique présentation (26 fichiers)
  ↓
Repository/    ← Interfaces + implémentations Room Database* (24 fichiers)
  ↓
DataBase/      ← DAO Room, Entity, Mappers (9 fichiers)
  ↓
Room/SQLite    ← 29 tables synchronisables + 5 tables SYNC_* locales, schéma v44
```

Règles à respecter :
- Toute opération DB se fait dans `withContext(AppDispatchers.IO)`.
- Les Composables ne touchent jamais les Repository directement.
- ViewModels, vues, services et navigation typent leurs dépendances avec les **interfaces** de
  repository. Hors `DataBase/`, `Repository/` et le code propre aux plateformes (`main.kt` et
  `Service/LegacyV2Migration.kt` desktop, `MainActivity.kt` et `Database/AndroidDatabase.kt` Android,
  `MainViewController.kt` iOS, outil desktop `Outils/ExportLignesCatalogue.kt`), seuls `App.kt`,
  `AppContainer.kt` et `AppWithDatabase.kt` connaissent Room (`AppDatabase`, DAO, implémentations
  `DatabaseXxxRepository`). Les dépôts Room se construisent par `RoomRepositories` (`AppContainer.kt`).
- La logique métier (calculs, équations) appartient au ViewModel, jamais au Composable.

---

## Navigation (`Navigation/`)

La navigation est manuelle (sans Voyager/Decompose). Les écrans sont décrits dans `sealed class Screen`.

| Fichier | Rôle |
|---------|------|
| `Screen.kt` | 26 destinations (sealed objects) |
| `AppNavController.kt` | État mutable de navigation (`screen`, `selectedXxxId`, etc.) |
| `AppNavHost.kt` | `when(nav.screen)` — dispatch vers les Composables d'écran |
| `AppNavModels.kt` | `AppNavModels` (ViewModels) + `AppNavRepositories` (repos directs) |
| `AppDialogs.kt` | Dialogues d'overlay transversaux (import résultats, backup) |

`App.kt` est l'orchestrateur : il crée les ViewModels, les repositories, le `AppNavController`, et appelle `AppNavHost`.

### Ajouter un écran

1. Ajouter un `object MonEcran : Screen()` dans `Screen.kt`.
2. Ajouter un `Screen.MonEcran -> { MonEcranView(...) }` dans `AppNavHost.kt`.
3. Si l'écran a besoin d'un état sélectionné (ex. un ID), l'ajouter dans `AppNavController`.
4. Si l'écran a besoin d'un ViewModel, l'ajouter dans `AppNavModels` et l'instancier dans `App.kt`.

---

## Suffixe "Ev" — convention

Les classes suffixées `Ev` (`AnimalEv`, `AlimentEv`, `ReferenceEv`, `ConsultationEv`) sont des **objets domaine agrégés** : ils combinent les données de plusieurs tables Room en un seul objet riche utilisable par les ViewModels et les Views.

Distinction avec les entités Room (`AnimalEntity`, `FoodEntity`, etc.) qui sont des représentations plate-à-plat de la BD.

Les classes sans suffixe (`Ration`, `Equation`, `BiblioRef`) sont des objets domaine simples qui correspondent à une seule table.

---

## Convention de nommage FR/EN

Le code mélange français et anglais pour des raisons historiques. La règle à suivre est :
- **Méthodes publiques de ViewModel/Repository** : anglais (`getAllFoods()`, `saveAnimal()`)
- **Méthodes privées d'import/parsing** : français (`creerReferenceDepuisJson()`, `traiterEquations()`)
- **Labels et textes UI** : français (toujours)

Ne pas tenter d'uniformiser rétrospectivement — risque de cassure élevé, valeur faible.

---

## Répertoires clés

```
composeApp/src/commonMain/kotlin/fr/vetbrain/vetnutri_mp/
├── App.kt                    # Orchestrateur principal (ViewModels + AppContainer)
├── Navigation/               # Routing manuel (Screen, NavController, NavHost)
├── View/                     # Écrans Composable
├── ViewModel/                # Logique de présentation (StateFlow)
├── Repository/               # Accès données (interfaces + implémentations DB)
├── DataBase/                 # DAO Room, Entity, Mappers.kt
├── Data/                     # Modèles domaine (Ev, JSON, API)
├── Enumer/                   # Enums (nutriments, espèces, unités...)
├── Service/                  # Services applicatifs (backup, import Excel, startup)
├── Components/               # Composants UI réutilisables (TopBar, ConfirmDialog...)
├── Utils/                    # Utilitaires (ImportUtils, EquationEvaluator, AppDispatchers)
├── Theme/                    # Couleurs, typographie, tailles
└── Export/                   # Export PDF/JSON
```

Outils JVM lancés par Gradle : `desktopMain/kotlin/fr/vetbrain/vetnutri_mp/Outils/` (`exportCatalogRows`).

---

## Points d'attention

### Caches mémoire
`DatabaseFoodRepository.searchCache` (LRU `LruMap`, 50 entrées, protégé par un `Mutex`).
Les évaluations d'équations n'ont pas de cache : `ExpressionMathematique` crée un `MathParser` par
appel (le parseur garde son état de lecture ; partagé entre threads, il donnait des résultats faux).

### Recherche textuelle
Tout filtre de liste par texte passe par `Utils/Recherche` (`Recherche.correspond(requete, champs…)`) :
insensible à la casse, aux accents et aux ligatures (« oeuf » trouve « Œuf »), chaque mot de la requête
doit figurer dans au moins un champ. Pour une longue liste, pré-calculer `Recherche.indexer(...)` par
élément et comparer avec `Recherche.mots(requete)`.

### AppContainer (DI manuel)
`AppContainer` est un data class avec 16 dépendances construit dans `rememberAppContainer(appDatabase)`. Il n'est pas lazy. Pour ajouter une dépendance, l'ajouter dans `AppContainer.kt` **et** dans `rememberAppContainer`.

### Résolveur de nutriments
`NutrientResolver.AllNutrientResolver(label)` est le point d'entrée unique pour résoudre un label textuel vers un `Nutrient`. Ne pas appeler `getByLabel()` directement sur les enums individuels depuis les couches Repository/Service — passer par `NutrientResolver`.

### Exploration multiration
Écran `Screen.MultiRation` (icône « Exploration multiration » de la barre du haut de la liste des animaux, à côté d'« Analyses croisées ») : moteur pur dans
`Data/ExplorationMultiration.kt` (ajustement successif protéines → fibres → calcium → oméga-6 → sodium →
énergie, arrondis `arrondirQuantiteSelonRegles`, conformité `calculerConformite` comme l'analyse de ration),
BEE et poids métabolique via `Data/CalculMetabolique.kt` (partagé avec `AnimalDetailViewModel`). Une ration
explorée est ouverte dans une consultation de l'animal de travail « Exploration multiration » (poids,
référentiel, K = `coefficientAjustement`) pour réutiliser analyse, édition et export existants. Toutes
espèces : l'espèce choisie filtre les référentiels généraux et les aliments proposés. Les configurations
nommées sont enregistrées dans `MULTI_RATION_EXPLORATIONS` (JSON d'identifiants, `Data/ExplorationEnregistree.kt`,
`MultiRationExplorationRepository`) ; les résultats ne sont pas stockés, ils se recalculent.
Synthèse des résultats (classement des combinaisons par cases conformes, seuils limitants les plus
fréquents, carte limitée à une combinaison) : moteur pur `Data/SyntheseExploration.kt`, calculé par le
ViewModel après chaque calcul. Écran : configuration repliable à gauche, résultats en onglets Carte /
Combinaisons / Courbes ; sous 600 dp, onglets Configuration / Résultats.

### Notation d'examen (analyses croisées)
`CrossConsultationGradingView` + `ExamGradingViewModel` : étapes Copies / Analyse / Barème / Notes (en-tête
fixe). Moteur pur `Data/NotationExamen.kt` : `criteresBareme`/`pointsBareme` (seuls les critères actifs **et**
configurés comptent), `noteAutomatique` (plafonnée, ou proportionnelle si `notationProportionnelle`),
`statistiquesNotes` (réussite par critère), `identifiantsCopies` (clé `studentId` unique par copie : la table
`EXAM_GRADES` a pour clé examen + exercice + studentId). La densité énergétique des copies est en kcal/g.
Copies : lot de JSON (`openJsonFilesContent`, expect ; le desktop accepte un dossier ; `preparerCopieJson`
rattache à l'examen les copies sans identifiant ; `importerLotJson`) ou CSV Moodle de liens jsonbin.
« Voir la copie » : `AnimalDetailViewModel.openAnimalReadOnly` (`lectureSeule` ; toutes les écritures passent
par `ecritureAutorisee()`, ignorées sans message en lecture seule ; le bouton Retour de la fiche, libellé
« Retour à la notation », revient via `detailReturnScreen = CrossAnalysisGrading`). L'état de l'écran
(examen, étape, copie dépliée) est dans `ExamGradingViewModel` pour survivre à l'aller-retour ;
`chargerExamenSiNouveau` ne recharge pas un examen déjà en mémoire. Sauvegarde / reprise : `DossierNotation`
(barème et versions, notes, dernier import, copies en export API).

### Mode troupeau
Un animal peut être un **troupeau** : à la création (ou modification), choix « Individu / Troupeau » ;
un troupeau n'a ni espèce, ni race, ni sexe propres : il a des groupes d'individus
(`AnimalEv.typesTroupeau` : nom, effectif, poids moyen, espèce, race, sexe ; colonne
`ANIMALS.herdTypesJson`, null = individu), éventuellement d'espèces différentes. La fiche garde l'espèce
du premier groupe (`avecEspeceDuTroupeau`) pour les écrans communs ; les référentiels proposés à chaque
groupe suivent son espèce (`especeDuGroupe`). Il réutilise toute la fiche animal (consultations, rations,
analyse, graphiques, export). Consultation d'un troupeau : « État du troupeau » par groupe (effectif,
poids moyen, NEC, référentiel de l'espèce du groupe, K, variables ; `ConsultationEv.parametresTroupeau`,
colonne `CONSULTATIONS.herdParamsJson`) à la place du poids, de la NEC, du référentiel, des variables et
des K de l'individu (`EditeurEtatTroupeau`, `DetailConsultationTroupeau`) ; ses rations sont en quantités
pour tout le troupeau. Onglet Rations : `PanneauTroupeauConsultation` (`View/TroupeauComponents.kt`) choisit
ce qui est analysé, sans saisie de référentiel ni de variable. « Troupeau entier » : sections de
l'individu masquées, `AnalyseApportsTroupeau` compare l'apport total aux besoins sommés
(`apportsTroupeauEntier`, exposé par le ViewModel : Σ nᵢ × seuil, groupes hors normes ; les référentiels
maladies de la consultation s'appliquent à chaque groupe, comme dans l'analyse d'un groupe). Un groupe (`selectTypeTroupeau`) : la
ration affichée devient celle d'un individu (quantités × Bᵢ / Σ nⱼBⱼ, `rationParAnimalTroupeau`,
virtuelle et en lecture seule) et la consultation d'analyse `consultationAnalysee` (`pourTypeTroupeau` :
poids, référentiel, K du groupe), pour réutiliser l'analyse de ration existante. Moteur pur dans
`Data/Troupeau.kt` (`facteursRepartitionTroupeau`, `AnalyseurTroupeau`).

### Races (catalogue hors ligne)
`Data/CatalogueRaces.kt` + `Data/CatalogueRacesDonnees.kt` (une ligne `fr|en|zh|synonymes;…` par race,
chiens FCI et chats LOOF) : suggestions du champ race via `Components/ChampRace` (création, modification,
groupes d'un troupeau), libellées dans la langue de l'interface (anglais pour une autre langue), complétées
des races déjà saisies dans la base. La recherche porte sur tous les noms et synonymes ; la saisie reste libre.
Pour ajouter une race : une ligne dans le fichier de données (`CatalogueRacesTest` refuse les doublons).
Affichage : la race enregistrée reste le texte saisi ; `traduireRace(race, espece)` (`Localization/`) l'affiche
dans la langue courante si `CatalogueRaces.trouver` la reconnaît (nom dans une des trois langues, ou synonyme
propre à une seule race), sinon telle quelle. Liste, fiche, troupeau, comptes rendus, valeur initiale des champs
de modification (le texte enregistré ne change que si l'utilisateur modifie la race) ; la recherche de la liste
compare aussi les trois noms. Les JSON partagés et les noms issus de `RaceCodeMapper` en profitent sans conversion.

### Export des lignes du catalogue (serveur)
`./gradlew :composeApp:exportCatalogRows` : outil JVM desktop `Outils/ExportLignesCatalogue.kt` qui importe
`vetnutri_export_init.json` dans une base Room en mémoire (dépôts de `RoomRepositories`, même câblage que
l'application) et relit chaque table du catalogue telle quelle (`DataBase/LecteurLignesRoom`, localMain) :
fichier `vetnutri-room-rows` importé par `server/bin/import-catalog.php`. Test : `ExportLignesCatalogueTest`.
Voir `server/README.md` (« Catalogue partagé »).

### Synchronisation (applications installées)
Moteur dans `Sync/` (décisions : `docs/SYNCHRONISATION_CLIENT.md`), compte facultatif.
Point d'entrée : `SyncManager`, typé par l'interface `SynchronisationService` (`etat: StateFlow<EtatSynchronisation>`, `definirServeur`,
`connecter` → `ResultatConnexion`, `choisirEspace`, `envoyerDonneesLocales`, `synchroniserMaintenant`,
`annuler`, `deconnecter`, `dissocier`, `conflits`, `refus`, `reessayerRefus`) ; il reçoit un
`SyncLocalStore` (`DataBase/RoomSyncLocalStore`, seul à connaître Room), un `SessionStore`
(`FichierSessionStore` : `sync_session.json` hors préférences) et un scope. Suivi local par triggers
SQLite (`DataBase/SuiviSynchronisation`, créés par la migration 43→44, `onCreate` et `onOpen`) dans
`SYNC_PENDING`, actifs seulement quand un espace est choisi ; les lignes reçues s'écrivent dans
`store.appliquer { }` (drapeau `applyingRemote`, pas de suivi). Tables `SYNC_*` : locales, jamais
envoyées, ignorées par `server/bin/generate-data-schema.php`. Liste des tables synchronisées, clés et
liens parent : `Sync/TablesSynchronisees` (vérifiée contre le schéma Room et `server/src/Schema/RoomTables.php`
par `TablesSynchroniseesTest`) : une nouvelle table Room synchronisée s'y ajoute avec ses triggers. Les lignes
échangées gardent le format du schéma 43 (`SYNC_ROOM_SCHEMA_VERSION`) tant que le serveur l'attend.
Écritures en base : toujours `INSERT … ON CONFLICT DO UPDATE` (jamais `INSERT OR REPLACE`, qui
supprimerait les lignes enfants en cascade). Tests : faux serveur `FauxServeur` (MockEngine) ; essai
réel `SyncServeurReelTest` avec `VETNUTRI_E2E_URL`, `VETNUTRI_E2E_EMAIL`, `VETNUTRI_E2E_PASSWORD`.

### Interface de synchronisation
`AppContainer.synchronisation` (`SynchronisationService`, créé dans `rememberAppContainer`), démarré par
`App.kt` après l'écran de démarrage et fourni aux vues par `Components/LocalSynchronisation` (null dans
les aperçus et les tests sans conteneur). Paramètres > « Compte et synchronisation »
(`View/SettingsSections/CompteSynchronisationSettings`, `SyncViewModel`) : serveur, connexion (code TOTP
si demandé), espace (changement confirmé), état, premier envoi (`DialoguePremierEnvoi` : lignes par table,
« Ne pas envoyer »), conflits, refus, « Mes propositions ». Fiches du catalogue partagé ou d'un groupe :
`View/FicheSynchroniseeComponents` (`rememberFicheSync` + `FicheSyncViewModel`, `BandeauFicheSynchronisee` :
« Dupliquer dans ma base », « Demander une révision » / « Proposer pour la base partagée ») ; un écran
d'édition qui l'affiche bloque l'enregistrement quand `lectureSeule` (référentiels : tous les onglets, et
`NewReferenceEvViewModel.setLectureSeule` ignore toute écriture), et chaque liste passe la suppression
par `rememberGardeSuppressionCatalogue()` (`GardeSuppressionCatalogueViewModel`). Rations : `NouvellesVersionsRation` (`VersionsRationViewModel`,
`AnimalDetailViewModel.remplacerAlimentsParNouvelleVersion`). Associé à un espace, le démarrage ne propose
plus la mise à jour du catalogue embarqué (`StartupViewModel.catalogueGereParLeServeur()`), et
`SettingsViewModel` / `ImportViewModel` refusent l'import automatique et l'effacement des tables du catalogue
(`catalogue.verrouille`). Tests : `SyncInterfaceTest`.

### Robustesse de la synchronisation
- Réception : chaque ligne reçue s'applique dans un point de reprise (`EcritureLocale.essayer`, SAVEPOINT) ;
  si elle échoue (parent pas encore reçu…), elle est gardée dans `SYNC_INBOX` et réessayée après chaque
  page et à chaque passage, sans bloquer la révision. Doublon d'un index unique : `DoublonsSync` retire la
  ligne locale (conflit `doublon`). La version du catalogue et l'empreinte des fiches de groupe ne sont
  retenues que sans échec.
- Suppression reçue d'une ligne dont des lignes rattachées sont en attente, ou d'une fiche citée : gardée
  et renvoyée (conflit `suppression`). Réception complète après un 409 : une version reçue plus ancienne
  que celle connue ne remplace pas la ligne locale.
- Changement d'espace ou dissociation (`store.reinitialiser`) : les métadonnées passent en portée
  `former_workspace` / `former_group` avec l'id de l'espace quitté (`SYNC_ROW_META.workspaceId`) ; ces
  lignes ne partent plus (`estDUnAncienEspace`), redeviennent celles de l'espace si l'appareil y est de
  nouveau associé (`reprendreAncienEspace`), et peuvent être retirées (`supprimerDonneesAnciensEspaces`).
- Refus `insufficient_role` : modification écartée (conflit `lecture_seule`) et ligne remise dans son état
  serveur. `SyncManager.lancer` : un passage par nature (synchroniser / envoi initial), le suivant attend
  le précédent ; un passage ordinaire sans espace associé ne fait rien. Tests : `SyncEngineRobustesseTest`.

### Version web (wasmJs) et source set `localMain`
Source sets : `commonMain` (sans Room, compilé aussi en wasmJs) ← `localMain` (applications installées :
Android, iOS, desktop ; `applyDefaultHierarchyTemplate` de `build.gradle.kts`) et `wasmJsMain`. `localMain`
reçoit Room et SQLite (dépendances comprises) : `App.kt`, `AppContainer.kt`, `AppWithDatabase.kt`, `DataBase/`,
`Repository/Database*Repository`, le moteur `Sync/` (`SyncApiClient`, `SyncEngine`, `SyncManager`,
`CatalogueSync`, `SessionSync`) et `Utils/Dispatchers.local.kt` (`Dispatchers.IO` ; `Default` en wasm).
Rien qui importe `androidx.room`, `androidx.sqlite`, `okio.FileSystem.SYSTEM` ou `Dispatchers.IO` en
`commonMain` (vérifié par `compileKotlinWasmJs`, que construit `siteWeb`).
La version web est entièrement en ligne (étude, « Aucune donnée sur le poste ») : `EnLigne/` (commonMain) —
`ClientApiEnLigne` (API `/api/v1` sur la même origine ; le navigateur gère le cookie `__Host-`, le jeton CSRF
reste en mémoire), `MagasinEnLigne` (espace lu en entier par `GET …/sync` au choix de l'espace, en mémoire ;
chaque enregistrement part aussitôt par `POST …/sync` puis relit les révisions ; conflit ou refus :
`SyncException` au message pour l'utilisateur), `LignesEnLigne` (lignes de l'API ↔ objets domaine, mêmes
règles que `DataBase/Mappers`, vérifié par `LignesEnLigneTest`), dépôts `AnimalRepositoryEnLigne`,
`ConsultationRepositoryEnLigne`, `FoodRepositoryEnLigne` (base partagée en lecture seule, lue dans
l'instantané : `SourceInstantane`, une ligne de table par ligne de texte ; en wasm `InstantaneNavigateur`
garde le texte côté JavaScript), `ConteneurWeb` (pendant d'`AppContainer`). Interface : `View/AppWeb.kt`
(`SessionWebViewModel` : connexion avec TOTP, choix de l'espace ; liste et saisie d'un animal et liste des
aliments réutilisées avec `importRapide = false`, `onShowCalculationTabs = null`, `lectureSeule = true` ;
fiche web `FicheAnimalWebViewModel` : identité, consultations simples, pesées). Entrée
`wasmJsMain/.../main.kt` (textes `strings_*.json` lus par `fetch`, `RessourcesWeb`), page
`wasmJsMain/resources/index.html`. Construction : `./gradlew :composeApp:siteWeb` → `composeApp/build/siteWeb/`
(les données initiales et icônes de bureau sont exclues) ; déploiement : `server/README.md`, « Version web ».
Tests : `EnLigne/DepotsEnLigneTest` (faux serveur), `LignesEnLigneTest`. Pas de stockage local en web :
`PreferencesStorage` y est en mémoire, fichiers et partage jsonbin indisponibles. Les tests qui utilisent
les entités Room ou `DataBase/Mappers` vont dans `localTest` (`commonTest` est aussi compilé en wasmJs :
`compileTestKotlinWasmJs`).

### Version web : écritures concurrentes et pannes
- Contrôle de version : `ModificationEnLigne.versionDeBase` est la version **lue à l'ouverture** de la
  fiche ou du formulaire (`AnimalEv.versionEnLigne`, `ConsultationEv.versionEnLigne`, remplies par les
  dépôts en ligne, null dans les applications installées ; `BrouillonConsultation.versionEnLigne`), jamais
  la version que `MagasinEnLigne` connaît à l'envoi (relue entre-temps, elle écraserait sans conflit ce qui
  a été écrit ailleurs). Conflit : `ConflitEnLigneException` ; `FicheAnimalWebViewModel` reprend le
  formulaire sur la version du serveur (`surConflit`), `CreateAnimalViewModel` relit l'animal.
- `AnimalRepositoryEnLigne.saveAnimal` n'envoie que la ligne ANIMALS et les consultations / pesées
  **nouvelles** de l'agrégat (inconnues du magasin et jamais vues supprimées, `estSupprimee`) ; les
  consultations s'enregistrent par `ConsultationRepositoryEnLigne`. `modificationSiChangee` garde la
  valeur exacte du serveur pour les colonnes inchangées.
- La fiche web relit sur `MagasinEnLigne.version` (« Actualiser », autre enregistrement).
- Brouillons (`BrouillonConsultation`, `BrouillonPesee`) : uuid donné à l'ouverture et gardé à chaque
  essai ; après une réponse perdue, le renvoi est « inchangé » côté serveur (pas de doublon) et le
  magasin relit l'espace avant l'envoi suivant.
- `ClientApiEnLigne.appel` attrape `Throwable` autour du transport : dans le navigateur, Ktor signale
  l'échec de fetch par un `kotlin.Error` (« Fail to fetch »), converti en `ReseauException`.
- Session : `ClientApiEnLigne.sessionPerdue` (401 hors connexion) ramène `SessionWebViewModel` à la
  connexion et vide le magasin. `deconnecter()` renvoie vrai seulement si le serveur a fermé la session
  (2xx ou 401) ; sinon la page reste dans l'espace et le signale (`web.deconnexion.impossible`).
- Serveur : un assistant peut écrire une liste de prescription vide sous n'importe quelle forme (`null`,
  `''`, `'[]'`, `SyncService::protegeeVide`). Site statique : `server/public/.htaccess` pose la CSP du
  site et le cache (`.wasm` immuables, fichiers à nom fixe en `no-cache`) hors API (condition sur
  `THE_REQUEST`, car `REQUEST_URI` vaut `/index.php` après la réécriture). Tests :
  `EnLigne/EnLigneConcurrenceTest`, `SyncTest::testAssistantEtListesDePrescriptionVides`.

### Erreurs et journalisation
- Jamais de `println` ni de `printStackTrace` : passer par `Utils/AppLog` (`d` = debug uniquement, `w`, `e`).
- Tout `catch (e: Exception)` / `catch (e: Throwable)` commence par `e.rethrowIfCancellation()` :
  sinon l'annulation d'une coroutine est avalée et la tâche continue sur un écran fermé.
- Pas de `catch` vide : journaliser au minimum avec `AppLog.d`.
- Pas de `!!` sur une donnée lue **après** un clic ou une attente asynchrone (sélection, état
  d'écran) : elle a pu changer. Utiliser `valeur.orUserError("aucune ration n'est sélectionnée") ?: return@launch`
  (`Utils/UserErrors`) : l'utilisateur voit « Action impossible : … » dans `UserErrorDialog`
  (monté dans `App.kt`) au lieu d'un plantage.

### Dépendances
Toutes les versions sont dans `gradle/libs.versions.toml` ; aucune version codée en dur dans
`build.gradle.kts`, aucune entrée de catalogue inutilisée.

### Données initiales et traductions
`commonMain/resources/data/vetnutri_export_init.json` et `commonMain/resources/strings_*.json` sont la
**source unique**. Les assets Android sont générés au build (`syncInitialDataAndroidAssets`) ; les copies
du bundle iOS (`iosApp/iosApp/` : données et `strings_fr/en/zh.json`) sont rafraîchies par
`syncInitialDataIos` (appelée avant `embedAndSignAppleFrameworkForXcode`). `InitialDataSyncTest` échoue
si elles divergent : après modification d'une source, lancer `./gradlew :composeApp:syncInitialDataIos`
et commiter les copies.

### ViewModels
Tous héritent de `androidx.lifecycle.ViewModel` et sont créés par `rememberViewModel(clés) { … }`
(`ViewModel/RememberViewModel.kt`) : un `ViewModelStore` par clé, vidé quand la clé change ou que
l'appelant quitte la composition, ce qui appelle `onCleared()`. Pas de `clear()` public à appeler
à la main ; un scope propre (dispatcher injecté pour les tests) s'annule dans `onCleared()`.
Exceptions : `ConseilsViewModel` et `LegacyMigrationViewModel` reçoivent un scope de composition.

### Préférences
Une seule instance de `PreferencesRepository` (celle d'`AppContainer`). Les vues lisent
`viewModel.preferences` (`StateFlow`, null avant la première lecture) ou appellent
`viewModel.getLoadedPreferences()` ; ne jamais construire un `PreferencesRepository` dans une vue,
sinon une modification faite dans Paramètres n'y est pas vue.

### Petits écrans
`AppSizes.breakpointCompact` (600 dp) : en dessous, une seule colonne (liste puis détail).
`AppSizes.breakpointWideScreen` (900 dp) : barre latérale permanente de la fiche animal au-dessus, tiroir
en dessous. Barres d'onglets : `AdaptiveTabRow` (défilante quand les onglets ne tiennent pas).
Vérifier une mise en page : `GuideScreenshotDriver` avec `VETNUTRI_GUIDE_SIZE=400x800`
(voir `docs/guide_utilisateur/README.md`).

### Threads
- Desktop : toute boîte modale Swing (`JFileChooser`…) passe par `runSwingDialog` (`ExcelPlatform`), qui
  quitte la coroutine appelante (IO) puis ouvre la boîte sur l'EDT. L'ouvrir directement depuis une
  coroutine Compose (déjà sur l'EDT) fait réentrer sa boucle modale dans le dispatcher Compose :
  `CoroutinesInternalError` / `ClassCastException` au retour de la boîte.
- Pas de `runBlocking` hors des tests. `getRoomDatabase` est `suspend` (sauvegarde `.bak` et
  migrations sur IO) ; Android et iOS l'ouvrent via `AppWithDatabase`, une fois par processus.
- `AppDispatchers.IO` → opérations DB et réseau
- `AppDispatchers.Main` → mise à jour UI (StateFlow)
- `withContext(AppDispatchers.IO)` **obligatoire** dans toutes les `suspend fun` de Repository

---

## Serveur web (`server/`)

API PHP de la future version web et de la synchronisation (étude : `docs/ETUDE_HEBERGEMENT_WEB_2026-12-13.tex`).
Cible : mutualisé OVH Pro, PHP 8.2+, MySQL 8 ou MariaDB, **aucune dépendance d'exécution** (PHPUnit en dev
seulement). Comptes (validation par un administrateur, TOTP obligatoire pour les administrateurs), espaces
personnels / cabinets / écoles avec rôles, clés d'invitation, données personnelles chiffrées (libsodium, une clé
par espace). `migrations/0003_donnees.sql` est **générée** depuis le schéma Room exporté
(`php bin/generate-data-schema.php`, vérifiée par `--check` et par un test) : après un changement d'entité
Room, régénérer et commiter. Tests : `cd server && composer install && vendor/bin/phpunit` (base MariaDB/MySQL,
voir `server/README.md`).

---

## Ajouter un type de nutriment

1. Ajouter l'entrée dans l'enum approprié (`NutrientMain`, `NutrientMin`, `NutrientVitam`, etc.).
2. Mettre à jour `NutrientResolver.kt` si le résolveur ne couvre pas automatiquement la nouvelle entrée.
3. Si c'est un nouveau type d'enum, l'ajouter dans `FoodEditViewModel.loadNutrients()` et dans `preloadCustomNutrientsFromRepository()`.

---

## Commandes de build

```bash
# Desktop (JVM) — le plus rapide
./gradlew :composeApp:run

# Version web (wasmJs) : site statique dans composeApp/build/siteWeb
./gradlew :composeApp:siteWeb

# Android
./gradlew :composeApp:assembleDebug

# Tests unitaires
./gradlew :composeApp:testDebugUnitTest

# Nettoyage
./gradlew clean
```

> Le build nécessite le plugin Android Gradle (AGP 9.4.1, JDK 17+) et une installation SDK Android complète
> (plateforme `android-37.1`).
> Les builds iOS/Desktop n'ont pas cette contrainte.

---

## Fichiers JSON de données initiales

| Fichier | Taille | Usage |
|---------|--------|-------|
| `commonMain/resources/data/vetnutri_export_init.json` | ~20 MB | Export init complet (refs + aliments) — source unique |
| `androidMain/assets/data/vetfood.json` | ~1.7 MB | Aliments Android spécifiques |
| `iosApp/iosApp/vetnutri_export_init.json` | ~20 MB | Copie générée de l'export init (bundle iOS) |

Ces fichiers sont chargés via `StartupService` au premier lancement, pas à chaque démarrage.
