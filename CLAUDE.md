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
View/          ← Composables @Composable (135 fichiers)
  ↓
ViewModel/     ← StateFlow, coroutineScope, logique présentation (40 fichiers)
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
  `AppContainer.kt`, `AppContainerRoom.kt`, `AppWithDatabase.kt` et `EnLigne/` (version web)
  connaissent les DAO et les implémentations `DatabaseXxxRepository`. Les dépôts se construisent par
  `DepotsDonnees(daos)` (`AppContainer.kt`) : `RoomRepositories` (`AppContainerRoom.kt`, `AppDatabase`)
  dans les applications installées, `DaosEnLigne` dans la version web.
- La logique métier (calculs, équations) appartient au ViewModel, jamais au Composable.

---

## Navigation (`Navigation/`)

La navigation est manuelle (sans Voyager/Decompose). Les écrans sont décrits dans `sealed class Screen`.

| Fichier | Rôle |
|---------|------|
| `Screen.kt` | 22 destinations (sealed objects) |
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
5. Dire où mène son Retour dans `ecranDeRetour` (`RetourApplication.kt`).

### Retour du téléphone et du navigateur
Un seul chemin pour la flèche de l'écran, le Retour d'Android et celui du navigateur : `PileRetour`
(`Components/RetourSysteme.kt`), fournie par `AppPrincipale`. Un écran qui a une étape à lui (sous-écran, éditeur,
détail d'une liste) la déclare par `RetourSysteme { … }`, sous un `if` quand elle s'ouvre par-dessus l'écran : le
dernier déclaré répond d'abord ; `TopBar` déclare déjà sa propre flèche. Sans déclaration, `RetourApplication` va à `ecranDeRetour(screen)` ; à la liste des animaux, le
Retour quitte l'application. `EcouterRetourSysteme` (expect) : `BackHandler` sur Android, historique du navigateur en
web (`HistoriqueRetour` : une entrée par Retour possible, un dialogue ouvert compte pour une), rien ailleurs. Tests :
`RetourApplicationTest`, `HistoriqueRetourTest`, `RetourSystemeTest`.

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
├── AppPrincipale.kt          # Orchestrateur principal (ViewModels + AppContainer), commun à la version web
├── App.kt                    # Entrée des applications installées (localMain : conteneur Room)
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
élément et comparer avec `Recherche.mots(requete)`. Ordre des résultats : `Recherche.rang` (nom qui commence par le mot,
puis mot à l'intérieur du nom, puis le reste). Champ `BasicAppTextField` : `Components/EchosDeSaisie` reconnaît les textes que
le champ a émis et qui lui reviennent en retard ; ne pas y réécrire le texte affiché à chaque changement de `value`.

### AppContainer (DI manuel)
`AppContainer` est un data class avec 16 dépendances construit dans `rememberAppContainer(appDatabase)` (`AppContainerRoom.kt`) et, pour la version web, dans `ConteneurWeb.application`. Il n'est pas lazy. Pour ajouter une dépendance, l'ajouter dans `AppContainer.kt` **et** dans ces deux constructeurs (un nouveau dépôt de données : dans `DepotsDonnees` et, s'il écrit, enveloppé dans `EnLigne/DepotsEnLigne.kt`).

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

### Fabrication d'un aliment complet
Outil à part, `Screen.Fabrication` (icône « Fabrication d'un aliment » de la barre de la liste des animaux). Modèle, sources
et limites : `docs/FABRICATION_ALIMENT_COMPLET.tex` (à tenir à jour avec les constantes).
**Écran** : accueil (`View/FabricationAccueilView`, types d'aliments, fabrication en cours, fabrications enregistrées), puis
atelier en quatre étapes (`EtapeAtelier`, `FabricationAlimentViewModel.etape`, null = accueil ; gardée quand on quitte
l'écran) : `View/FabricationAlimentView` (en-tête, parcours, barre du bas), `FabricationSaisieView` (animaux, matières,
procédé), `FabricationResultatsView`. `allerA(RESULTAT)` calcule si la formule manque ou si la saisie a changé ;
`problemesParEtape` range ce qui manque sous l'étape où le compléter (un contrôle ajouté va dans la bonne étape) ;
`modifiee` compare la saisie à celle commencée, ouverte ou enregistrée, et toute action qui la remplacerait est confirmée.
La couleur d'une étape est la température du produit (`teinteChaleur`). Avec l'exploration multiration : seulement
« Reprendre animaux et aliments » et « Ajouter à l'exploration ».
Moteurs purs : `Data/ProcedeThermique.kt`
(étapes, température du produit, F0 et P70 au cœur, cinétiques D / z / perte à l'extrusion et au pressage, procédés
types, bilan de matière), `Data/FormulationAliment.kt` (seuils pour 1000 kcal, le plus exigeant de la grille ; programme
linéaire à écarts pénalisés, minimums et maximums avant les optimums ; un seuil hors de portée de tout mélange est
retiré et signalé), `Data/FabricationAliment.kt` (`FabricantAliment.fabriquer` : point fixe sur l'énergie, produit fini,
conformité, avis `fabrication.avis.<cle>`). `FabricationAlimentViewModel`, vues `View/Fabrication*.kt`. Fabrication
enregistrée : `Data/FabricationEnregistree.kt`, dans `MULTI_RATION_EXPLORATIONS` (`FabricationJson.estFabrication`).
**Publications** : `Data/SourcesThermiques.kt` relie chaque constante de `CinetiqueNutriment.PAR_DEFAUT` à sa publication
(`fabrication.source.<cle>` = ce qu'elle dit, `LectureSource` = ce qui en a été lu). Une constante changée ou ajoutée :
corriger l'appui, le texte et le document ; ne jamais deviner une donnée bibliographique (champ vide). Une valeur
modifiée par l'utilisateur perd sa source ; il cite une référence de la bibliographie (`biblioRefId`).
**Pénétration de la chaleur** : une étape a une `inertie` (τ) et un `retard` (facteur j ; 1 = produit homogène, le
calcul d'avant ; 2,04 = cœur d'une boîte en conduction). `ReponseThermique` (quatre retards en série, solution exacte)
suit la conduction complète ; les pertes sont la moyenne de huit couches (`ProfilThermique.lnRetention`), F0 et P70
restent au cœur. `Data/PenetrationChaleur.kt` : `penetrationEmballage` (dimensions, `CompositionProduit`, départ, consigne,
`MilieuEchange` = échange en surface, nombre de Biot), `lireMesures`, `calerSurMesures`, `comparerMesures` ; relevés gardés dans `ProcedeFabrication.mesures` / `etapeMesures`, retirés avec leur étape. Écran :
`View/FabricationPenetrationView.kt`.
**Chaleur** : `Data/ProprietesThermiques.kt` (Choi et Okos : conductivité, masse volumique, chaleur massique selon la
composition ; `temperatureApresDetente` : l'eau évaporée à la filière refroidit le produit, `simulerProcede` fait partir
l'étape d'après de là), `Data/BilanChaleur.kt` (`bilanChaleur` : kWh utiles par étape, null si le cœur sort d'une congélation avant d'être pris ;
`ResultatFabrication.chaleur`). Un réglage de procédé type vient de `penetrationEmballage` (vérifié par
`FabricationAlimentViewModelTest`). Avis `refroidissementLent` / `refroidissementIncomplet` : pasteurisation sans
stérilisation, `ProfilThermique.FROID_*`.
**Congélation** : `Data/Congelation.kt` (Pham 1986 ; `tempsCongelation`, `CourbeCongelation`), pour une étape `gele`
(type CONGELATION, milieu à −10 °C ou moins) ; `EtapeFabrication.tempsCongelation` null = estimé de l'inertie.
**Conservation** : `Data/Conservation.kt` (`ConservationProduit`, `VitesseConservation.PAR_DEFAUT` non modifiable à l'écran,
`ActiviteEau` GAB) ; minimums jugés à la fin du stockage, maximums sur le produit frais ; 0 mois = sortie d'usine. Plus de
20 % d'eau (`ActiviteEau.estHumide`) : `VitesseConservation.HUMIDE` d'abord (thiamine, mesurée en boîte), puis les
vitesses des croquettes ; toujours passer par `VitesseConservation.pour(nutriment, humide)`.
**Bactéries** : `Data/ReductionBacteries.kt` (`GermeCible`, `AnalyseBacteries.analyser` : au cœur, rien sous 55 °C ni sous 20 %
d'eau ; `atteint` null = on ne sait pas ; objectifs du règlement (UE) n° 142/2011, lu par extraits). `BandeauPedagogique` et le
texte `fabrication.bacteries.pedagogique` accompagnent tout affichage ou export de sécurité sanitaire. Publications de ces
calculs : `SourcesThermiques.reperes`.
**Vitamines naturelles** : l'avis `vitaminesNaturelles` nomme E, B6, B9, B12 quand plus de la moitié vient d'ingrédients chauffés
dont `typeAliment` n'est ni `COMPLET` ni `COMPLEMENTAIRE` (type d'un prémélange) : les constantes viennent de prémélanges, ces
formes se perdent plus vite (`FORMES_NATURELLES_FRAGILES`). La perte calculée ne change pas ; perte ou D choisis : plus d'avis.
**Validation** : `ValidationThermiqueTest` compare le calcul à des essais publiés (six emballages, F0 de boîtes, aliments
secs). Une constante ou une formule changée s'y vérifie ; ne pas élargir une tolérance sans mettre à jour la section
« Confrontation à des mesures publiées » du document et les textes `fabrication.source.*` qui citent ces écarts.
**Pertes saisies** : `CinetiqueNutriment.mode` (`ModePerte` : `CALCULEE`, `TOTALE` répartie comme le calcul, `PAR_ETAPE` par
identifiant d'étape) ; `retentions` et `courbeRetention` finissent sur la valeur saisie ; `perteModifiable` exclut eau,
énergie, rapports et sommes. Éditeur commun `View/FabricationPertesView.EditeurPerte` (réglages et crayon des résultats,
`appliquerPerte`). Étape retirée ou procédé changé : ses pertes saisies partent (`qualifier`).
**Export du produit fini** : `ViewModel/ExportAlimentFini.kt` (`FormatAlimentFini` : JSON `ApiEnvelope` réimportable, CSV
d'`AlimentExcelService`, PDF `DocumentType.FICHE_ALIMENT`), préparé par `preparerExport` sans écrire dans la base ; même
identifiant d'un export à l'autre. La fiche dit toujours les seuils non respectés et les teneurs partielles.
`Utils/LinearProgrammingSolver` est partagé avec `RationConstraintAdjuster` : pas de Big-M, tableau recalculé tous les
40 pivots. Tests : `ProcedeThermiqueTest`, `PenetrationChaleurTest`, `BilanChaleurTest`, `CongelationTest`, `ConservationTest`, `ReductionBacteriesTest`, `ValidationThermiqueTest`, `FabricationAlimentTest`, `FabricationEnregistreeTest`,
`SourcesThermiquesTest`, `FabricationAlimentViewModelTest`, `LinearProgrammingSolverTest`.

### Notation d'examen (analyses croisées)
`CrossConsultationGradingView` + `ExamGradingViewModel` : étapes Copies / Analyse / Barème / Notes (en-tête
fixe). Moteur pur `Data/NotationExamen.kt` : `criteresBareme`/`pointsBareme` (seuls les critères actifs **et**
configurés comptent), `noteAutomatique` (plafonnée, ou proportionnelle si `notationProportionnelle`),
`statistiquesNotes` (réussite par critère), `identifiantsCopies` (clé `studentId` unique par copie : la table
`EXAM_GRADES` a pour clé examen + exercice + studentId). La densité énergétique des copies est en kcal/g.
Copies : lot de JSON (`openJsonFilesContent`, expect ; le desktop accepte un dossier ; `preparerCopieJson`
rattache à l'examen les copies sans identifiant ; `importerLotJson`) ou CSV Moodle de liens jsonbin. Ces
copies, et celles d'un dossier de notation, s'importent par `ExportImportRepository.importerSansReecrireLesFiches` :
aliments, référentiels, équations et bibliographie déjà dans la base sont retirés du fichier (cités, jamais
réécrits), conseils, recettes et rations isolées ne sont pas repris. Ne jamais passer le fichier d'un tiers à
`importAll` directement.
« Voir la copie » : `AnimalDetailViewModel.openAnimalReadOnly` (`lectureSeule` ; toutes les écritures passent
par `ecritureAutorisee()`, ignorées sans message en lecture seule ; le bouton Retour de la fiche, libellé
« Retour à la notation », revient via `detailReturnScreen = CrossAnalysisGrading`). L'état de l'écran
(examen, étape, copie dépliée) est dans `ExamGradingViewModel` pour survivre à l'aller-retour ;
`chargerExamenSiNouveau` ne recharge pas un examen déjà en mémoire. Sauvegarde / reprise : `DossierNotation`
(barème et versions, notes, dernier import, copies en export API).

### Notation d'examen en ligne (écoles)
Conception : `docs/NOTATION_EXAMEN_EN_LIGNE.tex` ; serveur : `server/src/Exam/`, `Routes/exams.php`, migrations
0008 et 0009 (identité figée sur la remise ; aucune table Room). Client : `Examens/ServiceExamens` (`ClientExamens` sur `AppelApi`, implémenté par
`ClientApiEnLigne` et `SyncApiClient` ; fourni par `SynchronisationService.examens()`, null sans session).
Écran `Screen.ExamensEnLigne` (`ExamensEnLigneView`, `ExamensEnLigneViewModel` ; icône école de la liste des
animaux, compte connecté) : onglets Étudiant / Enseignant. Étudiant = compte inscrit par une clé `etudiant`,
jamais membre de l'école. « Rendre ma copie » (menu de la fiche animal, `DialogueRendreCopie`) :
`preparerCopieARendre` (export de l'animal réduit à la consultation, rattaché à l'examen), figée côté
serveur ; une nouvelle remise avant la clôture remplace la précédente. Notation : cartes
`CarteCopiesEnLigne` (étape Copies) et `CarteNotesEnLigne` (étape Notes) ; `ExamGradingViewModel`
`chercherExamenEnLigne` (école de l'espace ouvert d'abord ; `dansEspaceOuvert` faux : examen d'une autre
école, ni chargement ni publication) / `chargerCopiesEnLigne` (copie importée sous `prefixeCopieRemise` =
`copie-<remise>-<n°>-`, `remiseDeLAnimal`, `tentativeDeLAnimal` ; la copie, contenu libre de l'étudiant, ne
réécrit aucune fiche de l'enseignant : aliments et référentiels connus cités, inconnus renommés (K et
équations compris), bibliographie et conseils retirés ; import partiel retiré puis réessayé ; ancienne
remise retirée après l'import de la nouvelle) / `publierNotesEnLigne` (`notesAPublier` : chaque note porte
la remise notée, `attempt` ; publication après la clôture seulement, 409 `exam_still_open` avant).
`identifiantEtudiant` = « numéro (courriel) » : le numéro, déclaré librement, n'identifie jamais seul.
Moteur pur : `Data/CopieExamenEnLigne.kt`. Tests :
`Examens/ExamensEnLigneTest` (faux serveur `FauxServeurExamens`), `server/tests/Integration/ExamensTest.php`.

### Recherche sur données anonymisées
Conception : `docs/RECHERCHE_DONNEES_ANONYMISEES.tex` ; serveur : `server/src/Research/`, `Routes/research.php`,
`bin/research-export.php`, migration 0010 (table `research_opt_outs` à la place de la colonne
`ANIMALS.research_opt_out` : aucune colonne Room, format de synchronisation inchangé). Client :
`Recherche/ServiceRecherche` (`ClientRecherche` sur `AppelApi`, lié à un espace ; fourni par
`SynchronisationService.recherche()` : espace ouvert en web, espace associé dans une application, null sans
session ni espace). `ViewModel/RechercheViewModel.kt` (`AccordRechercheViewModel` : l'accord ne part qu'après
la case cochée, jamais cochée d'avance, avec la version du texte embarqué `VERSION_TEXTE_RECHERCHE`, égale à
`ResearchConsents::POLICY_VERSION` (à changer ensemble, avec les textes `recherche.info` et
`recherche.mention.texte`) ; règle du serveur plus récente : message, pas de case ; `ExclusionRechercheViewModel` :
`canChange` du serveur, faux pour le rôle lecture → case désactivée ; fiche d'un ancien espace
(`statutFiche("ANIMALS", …)` en `ANCIEN_ESPACE`) → ni lecture ni écriture, l'opposition appartient à l'espace qui
détient la fiche).
Vues `View/RechercheComponents.kt` : `SectionRechercheAnonymisee` (Paramètres > Compte et synchronisation,
colonne de droite ; Compte en web : information, accord, historique, mention à remettre aux clients) et
`CaseExclusionRecherche` (Identification de la fiche animal ; masquée en lecture seule, phrase pour un
troupeau, explication sans compte). Accord : responsable seulement (titulaire d'un espace personnel), jamais
une école. Extraction : administrateur avec code TOTP frais à chaque action, en ligne de commande ou par l'onglet
« Recherche » de l'administration (voir « Extraction pour la recherche (administration) ») ;
règles dans `Research/Anonymizer` (une par test, `AnonymizerTest`). Jeu publié (format 3 : délais à la semaine,
poids arrondis, groupes sur au moins deux espaces) : ni année ni âge par
consultation (ils redonnaient dates de visite et de naissance), seulement délais en jours, année et classe d'âge
de la première consultation ; k-anonymat sur **tout** quasi-identifiant publié (`Anonymizer::cleGroupe` : espèce,
race, sexe, stérilisé, classe d'âge, année ; un champ publié ajouté à l'animal doit y entrer), généralisé pas à pas
(année, puis race en classe, puis statut stérilisé) avant exclusion ; pesées filtrées par les mêmes années que les
consultations. Tests : `Recherche/RechercheTest`
(desktopTest), `server/tests/Integration/RechercheTest.php`.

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

### Saisies jamais perdues en silence
Étude et suivi : `docs/ETUDE_ERGONOMIE_PARCOURS_2026-12-22.tex`. L'éditeur de consultation s'enregistre lui-même
en quittant l'écran (`shouldAutoSave`, faux seulement après un enregistrement réel ou un abandon confirmé) : ne pas
enregistrer aussi `selectedConsultation` depuis la fiche, elle écraserait la saisie. Quantité tapée d'un aliment :
`View/AnalNut/SaisieQuantite`, validée quand on passe à autre chose (pas à la perte du focus). Duplication d'une
consultation : `ConsultationEv.dupliquer` (`Data/DuplicationConsultation.kt`) ; un champ ajouté qui cite une ration y
est traduit. Création d'un animal : validation dans `CreateAnimalViewModel` (nom obligatoire, date facultative).
Paramètres s'ouvre par `AppNavController.ouvrirParametres()` (son retour ramène à l'écran d'origine).
- **Brouillon** : une consultation incomplète s'enregistre toujours (coche, flèche, menu : `enregistrerEtQuitter`) ;
  seul « Abandonner », confirmé, perd la saisie ; une nouvelle consultation sans saisie n'est pas créée. Ce qui
  manque : `ConsultationEv.manques` (`Data/EtatConsultation.kt`, calcul pur), montré « À compléter » dans la liste.
- **Annuler** : tout geste qui retire ou recalcule des aliments passe par `AnimalDetailViewModel.proposerAnnulation`
  (`Data/AnnulationRation.kt` : ne défait que ce geste, garde les changements faits depuis).
- **Consultation de suivi** : `ConsultationEv.consultationDeSuivi` (reprend objectif, référentiels, K et rations ; vide
  les mesures du jour). Un champ de mesure ajouté à la consultation s'y vide aussi.
- **Énergie d'abord** : hors de 80 à 120 % du besoin (`energieLoinDuBesoin`), `BandeauEnergie` et alertes estompées
  (`alertesAttenuees`), jamais masquées.
- Champ qui ouvre une liste : `Components/ChampListe` ; actions rares ou dangereuses d'une ligne :
  `Components/MenuActions`. Sous 600 dp, commandes de 48 dp. Tests : `SaisieConsultationRationTest`,
  `EtatConsultationTest`, `AnnulationRationTest`.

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

### Textes de l'interface
Aucun texte affiché n'est écrit dans le code : `translate("cle")` (messages des ViewModels, documents imprimés et
exceptions montrées compris), clé présente en français **et** en anglais. Une clé absente d'une langue s'affiche en
anglais, puis en français (`LocalizationManager.secours`), jamais brute ; ne pas copier le français dans une autre langue.
Une erreur montrée à l'utilisateur : `e.messageLisible()` (`Utils/UserErrors`), jamais `${e.message}` (« null »). Un choix de
fichier annulé ne dit rien. Restent en français : colonnes des CSV (format du fichier) et journaux techniques.
Pourcentage et deux-points selon la langue : `pourcent(…)`, `deuxPoints()` (`Localization/`) ; une espace entre un nombre et son unité.
Nom affiché d'un nutriment : `nomTraduitNutriment(n)` (`Data/`) ; d'une autre énumération : `translateEnum()`. Jamais `.label` ni `.name`, qui sont
des codes (fichiers, clés). Catégorie de nutriments : `NutrientUtils.getCategoryDisplayName`. Journal d'un import : `Utils/LignesJournal`
(ligne d'un élément refusé marquée), montré par `Components/JournalImport`, pendant l'import puis sous son résultat.
Vocabulaire : « Enregistrer » (pas « Sauvegarder », gardé pour les sauvegardes de la base), « Modifier » (pas « Éditer »),
NEC (pas « BCS »), « Clinique » (pas « Cabinet »), « Optimum minimum / maximum ». `TraductionsTest` refuse une clé sans texte, un texte anglais resté en
français, un `\n` visible, une valeur insérée (`%1$s`) perdue dans une traduction.
Un test de `commonTest` compare à `translate("cle", valeurs…)`, jamais à une phrase française : les traductions ne se chargent
pas dans les tests unitaires Android (la clé brute y est rendue).
**Refus du serveur** : le serveur n'écrit qu'en français ; `Sync/MessagesServeur` montre son texte en français et la clé
`serveur.<code>` dans une autre langue. Un code d'`ApiException` ajouté au serveur s'ajoute à ces clés (`TraductionsTest`).
**Enregistrer un fichier** : nom proposé par `nomFichierSur` (ni « / » ni accent) ; sur ordinateur, toujours par
`FileUtils.enregistrer` (confirme un remplacement, dit un échec, qui n'est pas une annulation).
**Variables d'une équation** : `Utils/VariablesEquation` est la seule liste de ce qu'une équation peut citer (exactement ce
que `EquationEvaluator` renseigne) : éditeur, onglet Test et vérification s'en servent ; une variable ajoutée au calcul s'y
ajoute. Test : `VariablesEquationTest` (équations livrées).
**Réinitialisation d'une base illisible** : sur ordinateur, base mise de côté et application relancée ; sur téléphone et tablette,
`demanderMiseDeCote` puis mise de côté à la prochaine ouverture (`appliquerMiseDeCoteDemandee`).
**Toute commande répond** : l'écriture d'un geste de l'utilisateur qui échoue se dit (`signalerEchecEnregistrement(e)`, muet
pour une session perdue ; `lancerEcriture { }` dans `AnimalDetailViewModel`), jamais un simple `AppLog`. Un éditeur ne se ferme
que dans le `onSaved` de l'enregistrement, jamais après un délai. Suppression immédiate : `ConfirmDialog` ; copie :
`rememberCopierTexte()` et `BoutonCopierLien`. `applyRecipeToRation` cumule les quantités et se défait
(`AnnulationRation.recetteAjoutee`).

### Références bibliographiques cliquables
`Utils/LiensReference` (pur) trouve le DOI et les adresses `http(s)` d'une référence (à défaut, de sa fiche BibTeX).
Afficher une référence complète par `Components/TexteReference` ; là où elle est coupée ou dans un champ :
`IconeOuvrirReference`, `BoutonOuvrirReference`, `TexteOuvrantReference`. Ouvrir une page : `rememberOuvrirAdresse()`.
Dans une liste de choix, le clic choisit la référence. Tests : `LiensReferenceTest`, `TexteReferenceTest`.

### Import d'un fichier de l'application
Un fichier choisi par l'utilisateur s'importe par `ExportImportRepository.importerFichier` (`sansReecrire = true` pour celui
d'un tiers : « Importer des animaux »). En ligne, un identifiant appartient à l'espace qui l'a créé : le refus
`id_unavailable`, noté par `EnLigne/SuiviImport` au lieu d'être montré, fait reprendre l'import sous le préfixe
`import-<espace>-` (`Data/NouveauxIdentifiants.kt`). Test :
`DepotsEnLigneTest.ficheDUnAutreCompteImporteeSousDeNouveauxIdentifiants`.
Langue au démarrage : celle enregistrée, sinon celle du navigateur ou du système si elle est dans
`LocalizationManager.LANGUES_PROPOSEES`, sinon le français.

### Export des lignes du catalogue (serveur)
`./gradlew :composeApp:exportCatalogRows` : outil JVM desktop `Outils/ExportLignesCatalogue.kt` qui importe
`vetnutri_export_init.json` dans une base Room en mémoire (dépôts de `RoomRepositories`, même câblage que
l'application) et relit chaque table du catalogue telle quelle (`DataBase/LecteurLignesRoom`, localMain) :
fichier `vetnutri-room-rows` importé par `server/bin/import-catalog.php`. Test : `ExportLignesCatalogueTest`.
Voir `server/README.md` (« Catalogue partagé »).

### Paquet R `vetnutriR` (LaTeX, Word, PowerPoint, R)
Mode d'emploi et limites : `docs/PAQUET_R_LATEX_WORD.tex`. Paquet R à la racine (`vetnutriR/`), sans lien avec le build Gradle :
lit la base locale de l'application de bureau (`~/.vetnutri_mp/data`, SQLite ouvert en `SQLITE_RO`, jamais d'écriture).
Modules : `inst/modules/vetnutri.sty` (`\vnanimal`, `\vnvaleur`, `\vnfigure`, `\vntableau`) et macros Word et PowerPoint écrivent une
demande, lancent `vn_demande()` par `Rscript` et lisent la réponse (`R/modules.R`, `R/office.R`) ; installés par
`vn_installer_latex()` / `vn_installer_word()` / `vn_installer_powerpoint()`. Macros : `commun.bas` (échange avec R, une seule fois
pour les deux) suivi de `word.bas` ou de `powerpoint.bas`, assemblés par `ecrire_macros` ; UTF-8 dans le dépôt, CP1252 à
l'installation. Une procédure que `commun.bas` appelle existe dans les deux modules.
**Fenêtre de choix** (`R/fenetre.R`, `inst/fenetre/`, paquet `shiny`) : `fenetre(mode)`, modes `libre` (`vn_choisir`), `editeur`
(complément RStudio), `word`, `powerpoint`, `animal` ; rend un choix, que chaque module insère. Visible de l'ordinateur seulement
(mot de passe dans l'adresse).
**Noms de figures** : `couverture`, `ration2.couverture`, `couverture.CAL+PHOS`, `evolution.<clé>`, `groupes.<comparaison>.<valeurs>` ;
un nom ajouté à `vn_figure` marche partout (LaTeX, macros, repères), sa place dans la fenêtre est à ajouter.
**Comparaison par groupes** (`R/groupes.R`) : `vn_comparer`, `vn_graphique_groupes` (boîte à partir de `BOITE_MIN` rations, un point
par ration, minimum en cercle vide), `vn_tableau_groupes` ; enregistrée dans `tools::R_user_dir("vetnutriR")` (identifiants de
rations seulement, jamais dans la base). Dans une macro, code `groupes` à la place de celui d'un animal.
**Modèles à repères** : `R/word.R`, `R/powerpoint.R` (`remplacer_textes`, `lire_bloc` communs).
**Calcul** : `R/equations.R` et `R/analyse.R` refont `EquationEvaluator`, `RationNutrientAnalyzer` et le besoin de
`AnimalDetailViewModel`. Une règle de calcul, une unité ou un nutriment changé dans l'application : lancer
`./gradlew :composeApp:exportPaquetR` (outil desktop `Outils/ExportPaquetR.kt` : base d'exemple fictive, dictionnaires et résultats
attendus dans `inst/extdata/`), corriger le paquet jusqu'à ce que ses tests passent, commiter les deux. `ExportPaquetRTest` échoue si
ces fichiers ne sont plus ceux que l'application produit. Un changement de schéma Room : `VN_SCHEMA` (`R/base.R`) aussi.
`NAMESPACE` et `man/` sont générés (`roxygen2::roxygenise()`). Tests : `tests/testthat`, job CI `paquet-r` ; ni PNG ni autre format
suivi par Git LFS dans le paquet.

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
« Dupliquer dans ma base », « Demander une révision » / « Proposer pour la base partagée ») ; aliment partagé :
les champs restent modifiables et `revisionSaisie` (`FoodEditView.alimentSaisi`) joint les corrections saisies
à la demande de révision — écarts entre l'aliment ouvert et l'aliment saisi (`Sync/FicheAliment.lignes`, même
conversion des deux côtés, `Data/ComparaisonFiche`), appliqués à la fiche enregistrée
(`SynchronisationService.lireFiche`, `proposer(…, lignes)`) et résumés dans le dialogue avant l'envoi
(`FicheSyncViewModel.preparerRevision`) ; sans `lignes`, la demande ne porte que la justification ; un écran
d'édition qui l'affiche bloque l'enregistrement quand `lectureSeule` (référentiels : tous les onglets, et
`NewReferenceEvViewModel.setLectureSeule` ignore toute écriture), et chaque liste passe la suppression
par `rememberGardeSuppressionCatalogue()` (`GardeSuppressionCatalogueViewModel`). Rations : `NouvellesVersionsRation` (`VersionsRationViewModel`,
`AnimalDetailViewModel.remplacerAlimentsParNouvelleVersion`). Associé à un espace, le démarrage ne propose
plus la mise à jour du catalogue embarqué (`StartupViewModel.catalogueGereParLeServeur()`), et
`SettingsViewModel` / `ImportViewModel` refusent l'import automatique et l'effacement des tables du catalogue
(`catalogue.verrouille`). Tests : `SyncInterfaceTest`.

### Compte, confidentialité et conditions d'utilisation
`Compte/ServiceCompte.kt` (commonMain) : interface `ServiceCompte` (export, conséquences et suppression du
compte, état et acceptation des conditions), `ClientCompte` (routes `/account/…` du serveur, par `AppelApi`),
`PagesLegales` (adresses `cgu.html` / `confidentialite.html`, `terms.html` / `privacy.html` hors français, site
par défaut `SITE_PAR_DEFAUT`). Obtenu par `SynchronisationService.compte()` : `ClientCompte` en version web
(`SynchronisationEnLigne`) et dans une application connectée (`SyncManager`), null sans compte (la section
l'explique). Écran : `View/MonCompteComponents.kt` (`SectionMonCompte`, `LiensLegaux`) + `MonCompteViewModel`,
dans Paramètres > Compte (web) et > Compte et synchronisation (applications) ; liens aussi dans la fenêtre des
conditions du démarrage (`StartupScreenDialogs`, l'application n'a pas d'écran « À propos ») et sur l'écran de connexion web. Inscription depuis la version web
(`SessionWebViewModel.inscrire`, case jamais cochée d'avance) ; `rappelConditions` propose la version en
vigueur à la connexion. Après la suppression : la page web revient à la connexion, l'application installée se
dissocie (données locales gardées). Version des conditions : **même date** dans `VERSION_CONDITIONS`,
`server/src/Legal/Terms.php` (`VERSION`), les quatre pages `server/public/*.html` et
`docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex` (vérifié par `Compte/CompteTest`). Serveur : `AccountService`
(export, suppression : seul responsable d'un espace avec d'autres membres, espace effacé seul responsable d'un
groupe de partage qui garde d'autres membres (409 `sole_group_responsible`) ou dernier administrateur refusés ;
groupes sans autre membre supprimés, partages des espaces effacés retirés et annoncés (`groupsLeft`) ; anciennes
entrées `admin_log` visant le compte sans cible ; mot de passe et code TOTP si activé), tests `CompteRgpdTest`,
`CatalogGroupsTest::testSuppressionDuCompteRespecteLeDernierResponsableDuGroupe`.

### Administration du site et double authentification
`Administration/ServiceAdministration.kt` (commonMain) : interface `ServiceAdministration` et `ClientAdministration`
(routes `/admin/…` et `/admin/catalog/…` du serveur, par `AppelApi`), obtenu par
`SynchronisationService.administration()` (null sans session). Écran `Screen.AdministrationSite`
(`View/AdministrationSiteView.kt`, `AdministrationSiteViewModel`) : onglets Comptes (inscriptions à valider ou
refuser, rôle, désactivation, réinitialisation du TOTP), Base partagée (propositions comparées à la fiche
actuelle, décision avec la `rowVersion` relue ; changements en attente ; publication), Journal, Recherche (extraction de données anonymisées), Clés d'invitation, Serveur.
Une proposition s'ouvre en pleine page (`View/RevuePropositionView.kt`) : toute la fiche proposée case par case,
avant / après (`Data/RevueProposition`, moteur pur, construit de la comparaison du serveur et du contenu lu par
`contenuProposition` = `GET /catalog/proposals/{id}`) ; chaque écart se retient, s'écarte ou se retouche, et
`accepter` envoie la fiche décidée (`content`) dès qu'elle diffère de la proposition ; contenu illisible :
comparaison seule, décision d'un bloc. Noms des colonnes : `fiche.colonne.<colonne>` (à défaut, le nom brut).
Le serveur refuse (403) un compte non administrateur ou une session sans TOTP : `accesRefuse`, expliqué à
l'écran. **Correction directe d'une fiche partagée** : carte « Fiches de la base partagée » (`View/FichePartageeView.kt` ;
`fichesPartagees` = `GET /admin/catalog/fiches?table=&q=`, 404 : carte masquée), fiche en pleine page dont chaque valeur se
corrige (`RevueProposition.edition`, `CelluleRevue.editable` ; saisie au type de la colonne par `CodecLigne.saisie`) ;
`enregistrerFiche` crée une nouvelle version, `retirerFiche` un retrait, publiés avec les changements en attente ; un
changement déjà en attente : lecture seule. Non porté : création directe et ajout ou retrait d'une ligne enfant (passer par
sa propre fiche, puis la proposition). Accès : bouton de « Mon compte » (`SectionMonCompte`), montré aux administrateurs,
par `LocalOuvrirAdministrationSite` (fourni par `AppNavHost` autour de Paramètres). Double authentification :
`ServiceCompte.securite()` (`EtatSecurite` : rôle, TOTP actif, session validée), `preparerTotp` (mot de passe →
secret), `confirmerTotp` (code → codes de secours, montrés une seule fois ; `DialogueActivationTotp`). Le premier
administrateur se nomme toujours par `server/bin/make-admin.php`. Tests : `Administration/AdministrationTest`.

### Pilotage et statistiques (administration)
Premier onglet de l'administration du site, « Pilotage » (`View/PilotageSiteView.kt`, `OngletPilotage`) : files
d'attente (inscriptions, types de compte, organisations, propositions, changements à publier ; « Ouvrir » mène à
l'onglet sur l'état qui attend), chiffres clés, évolution par mois (série et période de 6, 12 ou 24 mois),
répartitions, export CSV (`Utils/Csv`). Serveur : `GET /admin/stats?months=` (`Admin/SiteStatistics`, 36 mois au
plus) ne rend que **des nombres et des dates** — ni nom, ni adresse, ni identifiant, ni détail par espace, rien
de déchiffré ; un indicateur ajouté doit rester un agrégat de tout le site. Client : `Administration/PilotageSite.kt`
(`StatistiquesSite`, `aTraiter()` : décisions d'abord, la plus ancienne en tête, ancienneté comptée jusqu'à la
date du relevé ; `csv(libelle)`), `ServiceAdministration.statistiques`, `AdministrationSiteViewModel`
(`chargerStatistiques`, `choisirPeriodeStatistiques` ; serveur sans la route, 404 : `statistiquesIndisponibles`).
Libellés : `libellePilotage` (commun à l'écran et au CSV, `admin.pilotage.…`). « Compte vu » = dernière connexion
ou dernière requête d'une session. Tests : `AdministrationTest`, `server/tests/Integration/SiteStatisticsTest.php`.

### Serveur, organisations existantes et fiche de compte (administration)
Migration 0028 (`workspace_log`, `maintenance_runs` ; aucune table Room). Serveur : `Admin/ServerStatus`,
`Admin/Organisations`, `Routes/admin_server.php`, `Routes/admin_organisations.php`. Client :
`Administration/AdministrationServeur.kt` (modèles), vues `View/AdministrationServeurView.kt`.
- **Onglet Serveur** (`OngletServeur`) : versions, migrations en attente (application avec un code TOTP frais),
  tâche planifiée et purge, essai de courriel. Alertes `AlerteServeur` (`CODES` = `ServerStatus::alertes`, à changer
  ensemble avec `admin.serveur.alerte.<code>` et `MailTemplates::ALERTES`), aussi en tête du Pilotage. Ni secret,
  ni chemin, ni nom d'hôte.
- **Essai de restauration** (migration 0033, `restore_tests`) : noté par un administrateur (`POST
  /admin/server/restore-test`, `noterEssaiRestauration`, carte de l'onglet Serveur) ; alerte `restore_test_due` après
  180 jours ou jamais fait, jointe au résumé quotidien sans le déclencher. Le site ne teste rien lui-même.
- **Résumé quotidien** (migration 0029, `Admin/AdminDigest`, appelé par `bin/cron.php` après la purge) : un courriel
  par jour et par administrateur, après 7 h à Paris, seulement si une décision attend ou si le serveur alerte
  (`single_admin` et les changements à publier ne suffisent pas) ; des nombres et des anciennetés, jamais un nom.
  Réglage du compte (`users.admin_digest`) dans la carte « Courriels » : `EtatServeur.digest`, null sur un serveur
  antérieur. Tests : `server/tests/Integration/AdminDigestTest.php`.
- **Onglet Organisations** : organisations existantes (`OrganisationsExistantes`, celles sans responsable actif en
  tête) ou demandes de création. Ajouter un compte par son adresse, changer un rôle, retirer : jamais soi-même,
  jamais un espace personnel, aucune donnée de l'espace lue ; journalisé des deux côtés, courriel aux responsables.
- **Comptes** : filtre « Tous », fiche d'un compte (`DialogueFicheCompte` : organisations, sessions à fermer,
  historique) ; **Clés** : révocation ; **Journal** : noms relus par le serveur (`adminName`, `targetName`,
  `workspaceName`), jamais enregistrés.
Serveur antérieur (404) : `serveur` et `organisations` null, ces commandes sont masquées. Tests : `AdministrationTest`
(chaque code du serveur a son libellé), `server/tests/Integration/OrganisationsAdminTest.php`.

### Extraction pour la recherche (administration)
Onglet « Recherche » de l'administration du site (`View/ExportRechercheView.kt`, `OngletRecherche`) : formulaire
d'extraction (finalité, espèces, années, consultations minimales, k), rapport de la dernière extraction, journal,
« Télécharger le jeu », « Noter une transmission ». Serveur (`Routes/research.php`) : `POST /admin/research/exports`,
`…/{id}/download`, `…/{id}/transmissions` exigent, **en plus** de la session validée par TOTP, un code de double
authentification frais dans `code` (même `ResearchExporter::authenticate` que la commande : anti-rejeu, échec
journalisé ; 5 codes faux en 15 min → 429) ; téléchargement journalisé (`research_download`), fichier intact
seulement ; aucune route `GET` ne sert un jeu, aucune réponse ne donne un chemin du serveur, le destinataire d'une
transmission ne se relit qu'en ligne de commande. `research.web_export` à faux (configuration) : 403
`research_web_disabled`, l'onglet ne montre que le journal (`JournalRecherche.webExport`). Client :
`Administration/ExportRecherche.kt` (`FormulaireExtraction.erreur()` / `demande(code)` : saisie contrôlée avant de
demander un code), `ServiceAdministration.extractionsRecherche` / `lancerExtraction` / `noterTransmission` /
`telechargerExtraction`, `AdministrationSiteViewModel` (`chargerRecherche`, `lancerExtraction`, `telechargerJeu`,
`jeuEnregistre` ; serveur sans la route, 404 : `rechercheIndisponible`). Le code ne vit que dans le dialogue
(`DialogueCodeRecherche`), jamais dans l'état de l'écran ; le jeu téléchargé est enregistré par `exportJsonToFile`
puis oublié. Textes `admin.extraction.…` (`admin.recherche.…` = champ de recherche des onglets). Tests :
`AdministrationTest`, `RechercheTest::testExtractionDepuisLAdministrationAvecUnCodeFraisAChaqueAction`,
`testVoieWebFermeeParLaConfigurationEtCodesFauxLimites`.

### Organisations, recherche de l'administration et bouton de compte
- **Organisations** (clinique = `cabinet`, enseignement = `ecole`) : leur création passe par une demande validée
  par un administrateur. Serveur : table `workspace_requests` (migration 0013), `Workspace/WorkspaceRequests`,
  routes `/workspace-requests` (déposer, lister, retirer) et `/admin/workspace-requests` (lister par état,
  `accept`, `refuse` avec motif ; courriel au demandeur) ; `POST /workspaces` répond 403
  `workspace_validation_required` hors administrateur tant que `workspaces.require_validation` est vrai (défaut ;
  faux dans la configuration des tests). Client : `Compte/Organisations.kt`, `ServiceCompte.demanderOrganisation`,
  section « Organisations » de « Mon compte » (`DialogueDemandeOrganisation`), onglet « Organisations » de
  l'administration ; `ExamensEnLigneViewModel.creerEcole` dépose une demande quand la création directe est refusée.
  Un serveur sans ces routes (404) donne une liste vide. Tests : `AdministrationTest`,
  `server/tests/Integration/WorkspaceRequestsTest.php`.
- **Membres d'un espace partagé** : section « Espaces partagés » de « Mon compte » (`View/MembresEspaceComponents.kt`,
  `SectionMembresEspaces`, `MembresEspaceViewModel`) : tout membre voit la liste ; le responsable change un rôle,
  retire un membre, crée et révoque des clés d'invitation (clé brute montrée une seule fois). Client :
  `Compte/MembresEspace.kt` (`ServiceMembres`, `ClientMembres` sur `AppelApi` : `/workspaces/{id}/members` et
  `…/invitations`), fourni par `SynchronisationService.membres()` (null sans session). Le **rôle dans l'espace**
  décide des droits, jamais le type de compte (un enseignant entré comme assistant dans une clinique y devient
  vétérinaire par ce changement de rôle) ; `RoleEspace.cleLibelle` : le rôle `veterinaire` se lit « enseignant »
  dans une école. On ne change pas son propre rôle ici.
- **Section Organisation** (`View/OrganisationView.kt`, icône de la liste des animaux, même `Screen.ExamensEnLigne`) :
  gestion en pleine page des cliniques et des écoles du compte (`OrganisationsEnPage`, `GestionEspace` partagé avec
  la fenêtre de « Mon compte », choix en tête s'il y en a plusieurs) et onglet « Examens » pour l'enseignement
  (`avecExamens`). Membre d'une école sans clinique : examens d'abord, « Établissement » en second onglet ; sans
  espace partagé (étudiant inscrit) : l'écran des examens seul. Un responsable a des sections (`SectionEspace`) : vue
  d'ensemble, membres, invitations (clé à transmettre ou envoyée à une adresse), étudiants (école), nom et en-tête,
  journal ; un autre membre ne voit que les membres. Vue d'ensemble et journal masqués sur un serveur antérieur (404).
  « Rejoindre une organisation » (`FormulaireRejoindre`, Mon compte) : clé reçue par un compte existant. Une action
  journalisée ajoutée côté serveur a son libellé `membres.journal.action.<action>`.
  Le responsable renomme l'espace (`PATCH /workspaces/{id}`) ;
  tout membre peut le quitter, sauf l'espace utilisé (ouvert dans la page ou associé à l'appareil : refus sur le
  poste) ; le serveur refuse le départ du dernier responsable. Après l'un ou l'autre : `rechargerEspaces()`. Tests : `Compte/MembresEspaceTest`,
  `server/tests/Integration/GestionEspaceTest.php`.
- **Inviter une promotion** (école, responsable ; migration 0029, `Workspace/ClassInvitations`) : liste collée ou CSV
  (`Compte/ListeCourriels`, tout séparateur, noms ignorés), envoyée par parties de `ApercuEspace.classInviteSize`
  adresses (0 : serveur antérieur, bouton masqué) ; clé `etudiant` personnelle par adresse, jamais un autre rôle,
  adresses jamais conservées, bilan par état (`EtatInvitation`, libellés `membres.promotion.bilan.<état>`), ce qui
  reste à faire gardé dans la liste. Les clés d'un envoi (`invitation_keys.batch_id`) sont **une seule** entrée
  partout (`InvitationService::LISTE`, `CleInvitation.batch`), révoquée d'un bloc. Tests : `MembresEspaceTest`,
  `server/tests/Integration/ClassInvitationsTest.php`.
- **Groupes d'étudiants** (école ; migration 0030, `Exam/StudentGroups`) : une année, un TD. Le responsable les gère dans
  la section « Étudiants » (`View/EspaceSecuriteEtudiants.kt`, `SectionEtudiants` : filtre par groupe, sélection de ce
  qui est affiché, désinscription d'une promotion en une fois). Une clé `etudiant` peut inscrire dans un groupe
  (`groupId`). Examen réservé : `groupRestricted` / `groupIds` ; `SaisieExamen.groupIds` null = inchangé, vide = toute
  l'école (`groupesAEnvoyer`) ; un groupe supprimé ne rouvre jamais l'examen aux autres.
- **Sécurité et fermeture d'une organisation** (responsable ; migration 0031, `Workspace/WorkspaceClosure`,
  `WorkspaceExport`) : section `SectionEspace.SECURITE`. Double authentification exigée des membres après 7 jours
  (`totpRequiredFrom`, 403 `workspace_totp_required` ; toujours possible de partir ; les étudiants ne sont pas
  concernés), export JSON de tout l'espace (sans les copies), fermeture : effacement 30 jours après la demande par la
  tâche planifiée, annulable, jamais sans un rappel d'au moins 6 jours (échéance repoussée), responsables retirés depuis
  30 jours prévenus, 5 demandes par jour ; une organisation dont on a retiré des membres ou des étudiants depuis moins de
  30 jours ne part pas avec le compte de son responsable (409 `organisation_to_close`) ; mêmes garanties que la suppression d'un compte ; un obstacle garde l'espace (alerte
  `closure_blocked`). Exporter, fermer et lever l'exigence redemandent le mot de passe (`ActionProtegee`,
  `confirmerIdentite` ; code seulement si le serveur répond `totp_required`). `closingAt` est montré à tous les membres,
  dans le bandeau et aux étudiants. Serveur antérieur : `totpGraceDays` absent, section masquée. Tests :
  `MembresEspaceTest`, `WorkspaceClosureTest`, `StudentGroupsTest`.
- **Transmettre une organisation** (`WorkspaceService::transfer`, `POST /workspaces/{id}/transfer`, même section) : un
  membre devient responsable et le compte prend un autre rôle ou part (`RoleEspace.DEPART`), en une transaction, mot de
  passe redemandé (`ActionProtegee.TRANSMETTRE`, `demanderTransmission`) ; partir de l'espace utilisé est refusé sur le
  poste. Journal `workspace_transfer`, courriel au nouveau responsable et aux autres responsables.
- **Archive des copies** (`Examens/ArchiveCopies`, sans route nouvelle) : « Télécharger les copies » d'un examen
  (`ExamensEnLigneViewModel.telechargerCopies`) : un JSON par copie et `copies.csv` (`Utils/Csv`) dans un ZIP.
- **Annonces du site** (migration 0032, `Admin/SiteNotices`) : écrites dans l'onglet Serveur (`CarteAnnonces`), servies
  **publiquement** par `GET /notices` pendant leur période ; texte brut, français obligatoire. Client :
  `Compte/AnnoncesSite.kt`, `AnnoncesViewModel` (relu toutes les 15 min), `View/BandeauAnnonces.kt` en tête
  d'`AppPrincipale` et texte d'information de la connexion web. Tests : `SiteNoticesTest`, `MembresEspaceTest`.
- **Recherche** : `ChampRechercheAdmin` filtre la liste chargée de chaque onglet de l'administration (sauf Pilotage et Serveur) par
  `Recherche.correspond` (aucun appel au serveur).
- **Bouton de compte** (`Components/BoutonCompte`, barre du haut de la liste des animaux) : icône discrète qui
  ouvre la connexion (applications : `SyncViewModel`) ou, connecté, espace, synchronisation et déconnexion ; en
  web, `ActionsCompteEnLigne` (`OptionsApplication.actionsCompte`, `LocalActionsCompteEnLigne`) remplace l'ancien
  bandeau de l'espace. Sans adresse enregistrée, `SyncManager.connecter` retient `PagesLegales.SITE_PAR_DEFAUT`
  (vetnutri.fr), aussi proposée dans Paramètres.

### Connexion retenue (trousseau du navigateur, applications installées)
- **Web** : pendant la connexion, le formulaire `#connexion` de `wasmJsMain/resources/index.html` (vrais champs
  `username` / `current-password` / `one-time-code`) recouvre le canevas : les champs dessinés par Compose sont
  invisibles pour le gestionnaire de mots de passe du navigateur. `Components/FormulaireConnexionNavigateur`
  (`ConnexionNavigateur.formulaire`, posé par `main`, null hors navigateur : champs Compose) ; implémentation
  `wasmJsMain/Utils/FormulaireConnexion.kt` (`navigator.credentials.store` en plus quand il existe).
  `ConnexionWebView` lui passe les textes et l'état ; l'inscription reste en Compose.
- **Applications installées** : `SyncApiClient.connecter` envoie `remember: true` → session durable du serveur
  (migration 0016, `sessions.persistent` ; `SessionManager` : 30 jours sans usage, 90 au plus ; second facteur
  valable 12 h seulement, après quoi l'administration redemande une connexion ; refusée à toute requête qui porte
  l'en-tête `Origin`, donc à une page web). Tests : `SessionManagerTest`, `AuthConnexionTest`.

### Connexion avec Google ou Apple
OpenID Connect sans secret client (serveur `Auth/External/`, migration 0026 : `user_identities`,
`external_logins` ; routes `/auth/external/*`, configuration `external_login.<google|apple>.client_id` ;
détails dans `server/README.md`, « Connexion avec un compte Google ou Apple »). Jeton d'identité RS256
vérifié par `IdTokenVerifier` (JWKS, émetteur, audience, nonce) ; la route de retour (`formPost` de
`Router`) est la seule qui admet un formulaire posté depuis un autre site. Compte retrouvé par l'identité
liée, sinon relié par l'adresse vérifiée (compte confirmé ; pour Google, seulement une adresse que Google
garantit : `gmail.com` ou domaine `hd`, `ExternalLogins::adresseGarantie`), sinon `registration_required` puis
formulaire (nom, type, école d'un enseignant, conditions) ; la double authentification reste exigée. Clés JWKS
gardées dans `server/var/jwks` (jamais le dossier temporaire partagé ; fichier vérifié avant lecture). Une
identité se délie par `POST /account/identities/unlink` (mot de passe) et à la réinitialisation du mot de passe.
Client : `Compte/ConnexionExterne.kt` (corps de `complete`, `resultat(ApiException)` qui lit
`ApiException.corps`, code de contrôle calculé comme `ExternalLogins::codeDeControle`). Web : liens
« Continuer avec … » du formulaire `#connexion` (`EtatFormulaireConnexion.adresseGoogle/Apple`), retour
`#externe=<ticket>` lu par `main` puis effacé de l'adresse, `SessionWebViewModel.terminerConnexionExterne`
(état `ConnexionExterne`). Applications : `SynchronisationService.commencerConnexionExterne` /
`terminerConnexionExterne` (`SyncManager`, secret « handoff », session durable), `SyncViewModel`
(attente toutes les 2 s, 10 min au plus), vue `View/ConnexionExterneComponents.kt`
(`ConnexionExterneApplication`, dans Paramètres et le bouton de compte). La page de confirmation du navigateur
fait **saisir** le code de contrôle montré par l'application (5 essais, `external_logins.code_attempts`) : un
lien reçu d'un tiers ne suffit pas à lui ouvrir une session. Tests :
`Compte/ConnexionExterneTest`, `server/tests/Integration/ConnexionExterneTest.php`.

### Téléchargement des applications et connexion par le navigateur
- **Téléchargement** : page publique `/telecharger` (`server/public/telecharger.html` et `.js`, sans compte, fr/en/zh,
  appareil du visiteur en premier), liée depuis le formulaire de connexion web et `LiensLegaux` (version web :
  `LocalModeEnLigne`), adresse `PagesLegales.telechargement`. Adresses par `GET /downloads` (configuration
  `downloads.*`) : GitHub, App Store et Google Play par défaut ; `null` dans la configuration masque un lien.
- **Guide d'utilisation** : `siteWeb` copie les deux PDF de `docs/guide_utilisateur/` (`/guide-utilisateur.pdf`,
  `/user-guide.pdf` hors français, `PagesLegales.guide`) ; liens : formulaire de connexion web, `LiensLegaux` (version
  web) et `/telecharger`. Recompiler le guide suffit à mettre le site à jour à la construction suivante.
- **« Se connecter avec le navigateur »** (applications installées, sans migration) : fournisseur `vetnutri`
  (`ExternalLogins::SITE`, `FournisseursIdentite.NAVIGATEUR`) dans la table `external_logins`, même mécanisme que
  Google / Apple (secret « handoff », code de contrôle, 10 minutes, 5 essais, usage unique). L'application ouvre
  `/connecter-application#h=<empreinte>` ; la personne s'y connecte (gestionnaire de mots de passe du navigateur),
  **saisit** le code affiché par l'application (`POST /auth/app-link`, session et CSRF) et reçoit un courriel. Second
  facteur : repris de la session du navigateur, redemandé à un administrateur. Serveur antérieur (`appLink` absent) :
  bouton masqué. `BoutonsConnexionExterne(avantLeFormulaire = true)` : au-dessus du formulaire dans une application.
  Tests : `ConnexionExterneTest` (serveur et client).

### Défi anti-robot de l'inscription et plafond de requêtes
- **Défi de l'inscription** (pas d'énigme visuelle : un programme les résout mieux qu'une personne) : preuve de
  calcul. Serveur : `Auth/RegistrationChallenge`, `POST /auth/register/challenge` → défi signé (HMAC, lié au
  réseau, 30 min, usage unique noté dans `login_attempts`), `difficulty` bits à zéro de SHA-256(« défi:solution »),
  `minDelay` secondes avant l'envoi ; `POST /auth/register` exige `challenge` + `solution` (422
  `challenge_required` / `challenge_invalid`), vérifiés après les champs et avant la clé d'invitation. Difficulté
  adaptative (+1 par inscription du réseau dans l'heure, +2 / +4 quand tout le site en reçoit beaucoup).
  Configuration `registration.*` (`challenge` faux dans les tests). Client : `Utils/PreuveDeTravail` (SHA-256
  écrit en commun, wasmJs compris), `ClientApiEnLigne.defiInscription` (null : serveur sans défi),
  `SessionWebViewModel` (défi demandé à l'ouverture du formulaire, résolu pendant la saisie ; refusé : un nouveau,
  un seul renvoi). Tests : `PreuveDeTravailTest`, `CompteTest.inscriptionWebResoutLeDefiAntiRobot`,
  `server/tests/Integration/DefiInscriptionTest.php`.
- **Plafond de requêtes** : serveur `Http/RequestThrottle` (migration 0018, `request_counters` ; appelé par
  `Kernel::controlerDebit`) : par compte avec une session (600 / min, tous appareils), par adresse réseau sans
  session (300 / min) ; 429 `rate_limited` + `Retry-After`, avant tout travail (table absente : la requête passe).
  `http.rate_*` (0 dans les tests). Client : `Sync/RegulateurDebit` (créneaux de `SyncApiClient` : rafale de 60
  puis 8 requêtes par seconde ; `SANS_LIMITE` pour un test) ; `ApiException.debitDepasse` : `SyncApiClient` et
  `ClientApiEnLigne` renvoient la requête après le délai annoncé, deux fois au plus. Les autres 429
  (`too_many_requests` : essais de connexion, d'inscription) ne se réessaient pas seuls. Tests :
  `RegulateurDebitTest`, `server/tests/Integration/LimiteRequetesTest.php`.

### Validation des inscriptions
`accounts.require_validation` (serveur, vrai par défaut) : un compte sans clé d'invitation passe en
`pending_admin` après la confirmation de son adresse (onglet Comptes) ; à faux, il est actif aussitôt
(`UserRepository::confirmEmail`), sans restriction `invitedOnly` pour une entrée par clé. Test :
`server/tests/Integration/InscriptionSansValidationTest.php`.
**Domaines validés automatiquement** (migration 0022, `User/AutoValidatedDomains`) : une adresse confirmée d'un
domaine de la liste ou d'un sous-domaine (`etu.vetagro-sup.fr` pour `vetagro-sup.fr`) active le compte dans
`UserRepository::confirmEmail` (journal `user_auto_validate`, sans administrateur). Messageries ouvertes à tous
refusées (`OUVERTS`). Rattachement (migration 0023, `rattacher`) : un domaine peut faire entrer le compte dans un
cabinet ou une école ; dans une école, un compte « étudiant » est **inscrit** (`SchoolStudents`, jamais membre), les
autres deviennent membres avec `member_role` (vétérinaire, assistant, lecture ; jamais responsable ; null dans une
école : étudiants seulement) ; un refus n'empêche pas la validation. Exception (audit du 20 décembre) : un compte
non étudiant d'un domaine rattaché à une **école** avec un rôle de membre n'est jamais activé seul
(`AutoValidatedDomains::membreDEcole` → `pending_admin`) : il lirait les copies et les notes ; le rattachement se
fait quand un administrateur le valide (`UserRepository::activate`, journal `user_domain_attach`). Routes `/admin/auto-domains` (GET {domains,
organisations}, POST {domain, note, workspaceId, memberRole}, DELETE `/{domain}`) ; client
`ServiceAdministration.domainesValides` / `ajouterDomaineValide` / `retirerDomaineValide`, carte repliable en tête
de l'onglet Comptes (`CarteDomainesValides`, masquée sur un serveur sans la route). Tests :
`AdministrationTest.domainesValidesAutomatiquement`, `server/tests/Integration/DomainesValidesTest.php`.
Compte resté en `pending_email` (courriel jamais reçu) : bouton « Valider sans confirmation du courriel » du
statut « Adresse à confirmer » (confirmation obligatoire), `ServiceAdministration.valider(id, sansCourriel = true)`
→ `{withoutEmail: true}`, `UserRepository::activateUnconfirmed` ; l'adresse reste non confirmée
(`emailVerifiedAt` nul, journal `emailConfirmed: false`). Sans ce champ, le serveur répond 409 comme avant.
**Pré-tri** : `Auth/SignupScreening` (serveur, calcul pur, migration 0019) relève à l'inscription des signaux
d'inscription étrange ou automatique (requête hors navigateur, agent d'un outil, saisie en moins de 12 s,
courriel jetable ou aléatoire, nom avec lien ou incohérent, réseau ou site très actif…) ; seuls les codes sont
gardés (`users.signup_flags`). Il ne refuse rien et ne change aucune réponse : `GET /admin/accounts` rend
`screening {level, score, flags}`, lu par `CompteAdmin.screening` (`PreTriInscription`) et montré sur la carte
d'un compte en attente (`admin.pretri.niveau.<level>`, `admin.pretri.signal.<code>`). Un signal ajouté : poids
dans `SignupScreening::POIDS`, cas dans `SignupScreeningTest`, libellé dans les trois langues.

### Profil, type de compte et auteur des consultations
- **Profil** (`/account/profile`, migration 0014) : nom, numéro d'ordre et école (`users.school_enc`) se modifient
  librement ; un autre type de compte (profession) devient une demande (`profession_request…`) qu'un
  administrateur décide (`/admin/profession-requests`, `POST /admin/accounts/{id}/profession {accept}`, courriel,
  journal `profession_accept` / `profession_refuse`). Un enseignant déclare son école : obligatoire à
  l'inscription (`school`, 422 sinon) et pour demander ce type ; il ne peut pas l'effacer. L'adresse de connexion
  se change par confirmation (migration 0033, `User/EmailChanges` : `POST` / `DELETE /account/email`, lien de 24 h vers
  `public/confirmer-changement.html`, `POST /auth/confirm-email-change` ; mot de passe et code redemandés, même réponse si
  l'adresse est prise, ancienne adresse prévenue, toutes les sessions fermées). Client : `ServiceCompte.changerAdresse`,
  `ProfilCompte.emailChange` / `emailModifiable` (clé `emailChange` absente : serveur antérieur, bouton masqué),
  `DialogueAdresse`. Client du profil : `ProfilCompte`, `ServiceCompte.profil` / `modifierProfil`, `DialogueProfil` dans
  « Mon compte », cartes en tête de l'onglet Comptes de l'administration. Tests : `AdministrationTest`,
  `server/tests/Integration/ProfilTest.php`.
- **Auteur d'une consultation** : le serveur pose `created_by` / `updated_by` à chaque écriture synchronisée ;
  `GET /workspaces/{id}/consultations/authors?animalId=…` (tout membre) les rend avec le nom du compte.
  Client : `Compte/AuteursConsultations.kt` (`SynchronisationService.auteurs()`, null sans session ni espace),
  `AuteursConsultationsViewModel`, ligne « Créée par … · modifiée par … » de `ConsultationCard`. Une
  consultation faite hors ligne porte le compte qui l'a envoyée.
- **Police de la version web** : `wasmJsMain/resources/polices/Roboto-Regular.ttf` (Apache 2.0), lue par `main`
  et enregistrée comme police de secours avant le premier texte : la police intégrée au moteur n'a ni exposants
  ni indices (kg⁰·⁷⁵, H₂O), et Compose ne sait pas les télécharger. Ligne 7 de `?galerie`.

### Cas envoyés pour avis ou correction (hors examen aussi)
Fiche **entière** d'un animal (toutes ses consultations, rations, pesées) envoyée à un confrère ou à un
enseignant, qui l'ouvre dans la **fiche animal habituelle** (pas de vue simplifiée) ; la fiche de l'auteur n'est
jamais modifiée par le destinataire (il commente, ou duplique). Trois façons :
- **figé** (défaut) : le contenu de l'envoi ne change plus ;
- **vivant** (`live`) : `CasViewModel.actualiserCasVivants` renvoie la fiche quand l'auteur la quitte (retour de
  `AnimalDetailView`) ou par « Mettre à jour le cas » ; un contenu inchangé ne repart pas (`preparerCasAEnvoyer`
  neutralise la date de l'export) ;
- **boîte de dépôt** : lien permanent d'un compte (`…#depot=<jeton>`, relisible par son propriétaire) ; l'étudiant
  le colle dans le dialogue d'envoi et l'enseignant reçoit le cas sans échange de lien. Il ne sert qu'à déposer.
Le lien d'un cas (`…#cas=<jeton>`, montré une seule fois, seule son empreinte est gardée) ne périme pas, sauf
« 30 jours » coché. Ouvert dans le navigateur, il est retiré de l'adresse par `main` et proposé une fois dans le
champ de l'écran des cas (`Cas/ServiceCas.kt`, `LienRecuParLAdresse`). Plafonds du serveur : 64 Mo de cas par
compte (`SharedCases::MAX_OCTETS_PAR_COMPTE`), 5 cas par jour vers un même destinataire, une invitation par
adresse et par jour, un seul courriel « avis rendu » par cas et par destinataire. La liste des cas ne lit
jamais `content_enc` (`SharedCases::colonnes`, contenu par `contenu($id)`). Serveur : migrations 0015, 0017 et 0020 (`shared_cases`, `shared_case_access`,
`shared_case_comments`, `shared_case_dropboxes` ; titre, contenu, commentaires et jeton de boîte chiffrés par la
clé du site ; aucune table Room), `Cases/SharedCases`, `Routes/cases.php` (`/cases`, `/cases/open`, `/cases/{id}`,
`…/content`, `…/revoke`, `…/comments`, `…/resolve`, `/case-dropboxes`, `…/check`). Un tiers reçoit 404 comme
pour un cas inexistant. Client : `Cas/ServiceCas.kt` (`ClientCas` sur `AppelApi`, fourni par
`SynchronisationService.cas()`, null sans session), moteur pur `Data/CasEnvoye.kt` (`preparerCasAEnvoyer`,
anonymisé par défaut, sans rattachement d'examen ; `preparerCasRecu` : mêmes garanties que
`preparerCopieRemise` ; `identifiantDansLeCas` ; `elementsDuCas`), `CasViewModel` — **un seul pour
l'application** (`AppNavModels.casViewModel`) : l'écran des cas (`View/CasView.kt`, `Screen.CasEnvoyes`, icône de
la liste des animaux) et la fiche animal partagent le cas ouvert.
Ouverture (`AppNavHost`, `Screen.CasEnvoyes`) : l'auteur retrouve sa propre fiche, modifiable
(`AnimalDetailViewModel.openAnimalIfPresent`) ; un destinataire (ou l'auteur sans la fiche dans cette base) lit
une **fiche de lecture** : `ExamGradingViewModel.importerCasRecu(lecture = true, lecteur)` l'importe sous le préfixe
`copie-<cas>-<n>-`, n propre au lecteur (`numeroDansLeCas` : compte et espace, pair en lecture, impair pour le
duplicata, 0 et 1 sans lecteur ; les identifiants sont uniques sur tout le serveur, deux destinataires ne doivent
jamais partager un numéro ; `estDuplicataDeCas`), `openAnimalReadOnly` l'ouvre, `retirerFichesDeLecture` la retire au retour (animal, aliments et
référentiels importés pour elle). Le duplicata (« Dupliquer dans ma base », numéro impair) est une
fiche ordinaire, jamais remplacée ni retirée. Dans la fiche : `BandeauCas` et `PanneauCommentairesCas` (à côté
au-delà de 960 dp, sinon en dialogue) : commentaires de l'ensemble du cas, de la consultation et de la ration
affichées et de ses aliments, puis des autres éléments (nommés par `elementsDuCas`, bouton « Afficher »).
Accroches (`AncreCas`) = identifiants de la fiche de l'auteur : toujours passer par `identifiantDansLeCas` (une
fiche importée porte des identifiants préfixés). Nature `NatureCommentaire`, réponses, « traité ».
**Boîte de réception et suivi** (migration 0020 ; `Cas/SuiviCas.kt`, moteur pur) : l'écran des cas a trois onglets
(Boîte de réception / Envoyés et suivi / Boîtes de dépôt ; onglet, filtre et recherche dans `EcranCas`). Le
serveur note la dernière lecture de chacun (`shared_case_access.seen_at`, `shared_cases.sender_seen_at`, posées
par `GET /cases/{id}`) et rend par cas `unread`, `newComments` (commentaires des autres depuis sa lecture),
`contentChanged`, `lastActivityAt` (ordre des listes), `status` du destinataire (`EtatCas` : `new`,
`in_progress` au premier commentaire, `done` ; `POST /cases/{id}/status`, `CasViewModel.changerEtat`) et, pour
l'auteur, `recipients` (`DestinataireCas` : reçu, lu, état). Filtres `FiltreReception` (un avis rendu qui reçoit
du nouveau revient dans « À traiter »). Pastille de l'icône des cas : `EcranCas.nouveautes`,
`chargerEnSilence`. Un serveur sans ces champs : tout est « à traiter », sans pastille.
**Annuaire et cas adressés** (migration 0021) : annuaire des référents et des enseignants, **inscription volontaire
seulement** (un compte vétérinaire ou enseignant s'inscrit lui-même, s'en retire quand il veut : ligne effacée ; un
étudiant consulte sans s'inscrire). Montré : nom, type (suit le type du compte), domaines (liste fermée
`Cases/Directory::DOMAINES` = `Cas/Annuaire.kt` `DomainesAnnuaire.TOUS`, à changer ensemble avec les textes
`annuaire.domaine.…`), structure, localité, présentation (chiffrées), « accepte des cas » ; jamais l'adresse ni le numéro
d'ordre. `POST /cases` accepte `recipients` (5 comptes de l'annuaire qui acceptent des cas, sinon 422) et `urgency` :
le destinataire reçoit le cas aussitôt, sans lien (`shared_case_access.addressed`). Courriels de suivi
(`Cases/CaseNotifications`, `users.case_mail`, `/case-notifications`) : cas adressé, nouveau message (un seul par cas
tant que le compte ne l'a pas relu : `notified_at`), avis rendu ; **rien du cas** (ni titre, ni animal, ni contenu).
Serveur : `Cases/Directory`, `Routes/directory.php` (`/directory`, `/directory/me`), inscription dans l'export du compte.
Client : `ServiceCas.annuaire` / `monAnnuaire` / `inscrireAnnuaire` / `courriels` (404 : `annuaireDisponible` faux),
`CasViewModel.chargerAnnuaire` (enseignants proposés d'abord à un compte qui ne peut pas s'inscrire :
`typeProposeParDefaut`), `ajouterDestinataire` ; vues `View/AnnuaireCasView.kt` (onglet « Annuaire » de l'écran des
cas ; recherche à la saisie, inscrits de l'école ou de la structure du compte d'abord) ; le dialogue d'envoi
choisit ses destinataires sans second dialogue (`ChoixDestinatairesIntegre`). Tests : `CasTest.unEtudiantAdresseSonCasAUnEnseignantDeLAnnuaire`,
`server/tests/Integration/AnnuaireTest.php`.
**Par adresse électronique** (`emails`, 5 destinataires en tout, 30 adresses par jour) : compte actif de l'adresse →
reçu aussitôt (`via_email`) et courriel ; sans compte → invitation à s'inscrire (`shared_case_invites`, adresse
chiffrée + index aveugle, 30 jours, remise au compte à sa première liste de cas : `remettreInvitations`, purge
`caseInvites`). L'auteur ne voit **jamais** si l'adresse avait un compte : `invitations` (adresses saisies) et
destinataire par adresse dans `recipients` seulement après ouverture. **Retour de référé** (`replyTo`) : depuis le
duplicata d'un cas reçu (`casRecuDOrigine`, numéro impair), le dialogue d'envoi propose le retour à son
auteur, sans passer par l'annuaire ; `replyTo` {id, titre} si le cas d'origine se lit encore, courriel « Retour de
référé ». **Lecture seule** (`readOnly`) : pas de « Dupliquer » chez le destinataire (protection de l'application,
pas technique : le contenu reste lisible). Tests : `CasTest.retourDeRefereEtEnvoiParAdresse`,
`AnnuaireTest::testCasAdresseParCourrielEtRetourDeRefere`.
**Fiche à jour à l'envoi** : `exporterFicheAJour` (`AnimalDetailView`) synchronise puis relit la fiche
(`AnimalDetailViewModel.ficheAJour`) avant d'envoyer un cas ou de renvoyer un cas vivant : une consultation faite
par un collègue depuis l'ouverture de la page part avec le cas. En lecture seule, l'onglet Consultations n'a ni
bouton +, ni crayon, dupliquer ou corbeille (`ConsultationCard.lectureSeule`).
**Second essai d'ergonomie (`docs/ETUDE_ERGONOMIE_ESSAI_2.md`, branche `claude/essai-ergonomie-2`)** : « À traiter »
garde tout cas dont l'avis n'est pas rendu (`filtres`) ; un retour de référé se classe (`cas.classer`, état `done`) ;
`otherRecipients` (nombre d'autres destinataires, sans nom) : avertissement dans le panneau, et dans le dialogue
dès deux destinataires ; fiches de lecture restées retirées à l'ouverture de l'écran des cas
(`fichesDeLectureRestees`, seulement celles du lecteur, `ExamGradingViewModel.retirerAnimaux`) ; lien replié après
un envoi adressé ; pastilles sous le titre ; `TopBar(boutonParametres)` : Paramètres dans le menu ⋮ sous 600 dp.
**Espace des cas reçus, co-auteurs, mise à jour d'un cas figé** (migration 0024) : le destinataire choisit
l'espace où ses cas reçus s'ouvrent et se dupliquent (`users.case_workspace_id`, `GET/PUT /cases/settings`
{importWorkspaceId}, espace du compte hors rôle lecture, null = l'espace ouvert ; `ServiceCas.reglage` /
`choisirEspaceDesCas`, `CasViewModel.chargerReglage`, réglage dans l'onglet Annuaire). Ouvrir ou dupliquer
depuis un autre espace : dialogue (`dansLEspaceDesCas`, `AppNavHost`) ; en web « Passer à … »
(`SessionWebViewModel.ouvrirCasDansEspace`, `ActionsCompteEnLigne.casAOuvrir`, cas rouvert à l'arrivée par
`EcranCas.aOuvrir`), dans une application « Ouvrir ici » seulement. Co-auteurs : comptes qui ont créé ou modifié
une consultation de la fiche (`coAuthors` de `POST /cases` et de `…/content`, pris dans les auteurs avant qu'on
en retire les identifiants), gardés par le serveur s'ils partagent un cabinet ou une école avec l'auteur
(`shared_case_access.coauthor`, 10 au plus, hors des 5 destinataires) : le cas paraît dans leurs reçus
(`CasEnvoye.coauthor`, pastille, ni état ni avis à rendre, « À traiter » seulement s'il y a du nouveau) et
s'ouvre sur la fiche d'origine (`animalId` rendu au co-auteur) quand elle est dans la base. Cas figé :
« Mettre à jour le cas » du bandeau (`CasViewModel.mettreAJourCas`) envoie la fiche du moment dans le même fil
(le serveur n'accepte plus seulement les cas vivants ; un cas clos : 409 `shared_case_closed`). Tests :
`CasTest.coAuteursEtMiseAJourDUnCasFigeDansLeMemeFil`, `SharedCasesTest::testCoAuteursEtEspaceDesCasRecus`.
**Déplacer un duplicata vers un autre espace** (version web seulement ; `LocalDeplacerDuplicata`, bouton de la
carte d'un cas reçu qui a un duplicata, fourni par `AppNavHost` quand le compte peut écrire dans un autre espace) :
export de la fiche telle qu'elle est (`ExamGradingViewModel.exporterFiche`), préfixe `copie-<cas>-<n>-` retiré
(`Cas/DeplacementFiche.kt`, `contenuADeplacer`), passage à l'espace d'arrivée avec le déplacement gardé par
`SessionWebViewModel` (`ArriveeCas`), import sous le numéro de cet espace (`importerCasRecu(deplacement = true)` :
un duplicata déjà là est un échec), puis seulement retrait de la fiche de départ
(`SessionWebViewModel.retirerFicheDeDepart` : suppression de la ligne ANIMALS sur la version lue au départ, le
serveur supprime le reste en cascade ; modifiée entre-temps : gardée, message). Le serveur ne laisse pas un
identifiant changer d'espace (même supprimé) : la fiche d'arrivée a d'autres identifiants, les commentaires la
suivent par `identifiantDansLeCas`. Test : `CasTest.unDuplicataSeDeplaceSousLeNumeroDuNouvelEspace`.
**Contacts et auteurs des consultations** : `GET /cases/contacts` (`Cases/CaseContacts`) rend les correspondants
récents (comptes qui m'ont envoyé un cas ; ceux à qui j'en ai adressé un seulement s'ils acceptent encore des cas
dans l'annuaire) et les collègues (responsables et vétérinaires d'une clinique ou école commune ; enseignants de
son école pour un étudiant ; jamais les étudiants ni les assistants) ; `POST /cases` accepte un contact sans
annuaire (`CaseContacts::isContact`). Client : `ContactsCas` / `ServiceCas.contacts` (404 : rien),
`CasViewModel.chargerContacts` / `ajouterContact`, boutons « Correspondants récents et collègues » du dialogue
d'envoi. Auteurs : `preparerCasAEnvoyer(…, auteurs)` joint au contenu, sous la clé `caseAuthors` (hors export,
ignorée à l'import), qui a créé et modifié chaque consultation (noms seulement, sans identifiant de compte) ;
`auteursDuCas` les relit, `LocalAuteursDuCas` (fourni par `AnimalDetailView` pour le cas ouvert) les montre dans
la fiche de lecture (`identifiantDansLeCas`). Les auteurs du serveur d'une consultation importée (`copie-…`) ne
sont jamais montrés. Tests : `CasTest.lesAuteursDesConsultationsVoyagentAvecLeCas`,
`AnnuaireTest::testContactsCollegueEtCorrespondantSansAnnuaire`.
**Envoi et réception (essai d'ergonomie, `docs/ETUDE_ERGONOMIE_ESSAI.md`)** : `DialogueEnvoyerCas` est un
`DialogueAdaptatif` (zone qui défile, boutons fixes, plein écran sous 600 dp) ; titre proposé (`titreProposeDuCas` :
espèce et motif de la dernière consultation, « Retour : … » pour un retour) ; retour de référé choisi d'office depuis
un duplicata, sinon replié ; anonymisation décochée d'office pour un retour. `anonymiserAnimal` efface les noms de
**tous** les textes de la fiche (parcours du JSON, sauf identifiants et dates : `cleNonTexte` ; `name` n'est
écarté qu'à la racine de l'animal, le nom d'une ration est donc nettoyé). Duplicata nommé
d'après le titre du cas (`preparerCasRecu(titreDuCas)`) puis ouvert ; `duplicatasDesCas` → « Ouvrir mon duplicata ».
Cas clos : gardé dans la liste du destinataire (pastille « Clos par l'auteur », rien à ouvrir) ; `readers` ne compte
que les lectures ; `viaEmail` distingue un cas reçu par adresse. Lecture seule : toutes les écritures de rations
passent par `ecritureAutorisee()`, boutons d'édition masqués (`RationItem.lectureSeule`), ni export ni partage
pour un cas `readOnly`. Liens des cas en web : origine de la page (`OptionsApplication.site`). « Rendre ma copie »
seulement pour un étudiant inscrit (`ecolesEtudiant()`). Invitation par courriel : lien `…/#inscription`
(`ConteneurWeb.inscriptionDemandee`) ; l'administration voit `caseInvite` et `autoDomain` sur chaque compte.
**Ouverture** : la fiche de lecture s'importe et se retire en un seul envoi en version web
(`ExportImportRepository.groupe`, `GroupeEcritures` : `base.ecrire` en ligne, direct ailleurs).
Tests : `Cas/CasTest`, `DepotsEnLigneTest.ficheDeLectureDUnCasEnUnSeulEnvoi`, `ExamensEnLigneTest.ficheDeLectureDUnCasImporteePuisRetiree`,
`server/tests/Integration/SharedCasesTest.php`.

### En-tête des documents : logo et coordonnées de l'espace
Chaque espace (clinique, école, espace personnel) a ses coordonnées (`workspaces.coordonnees`, existant) et un logo
(migration 0025, `workspace_logos` : PNG ou JPEG reconnu à ses octets, jamais SVG, 300 Ko, chiffré ;
`GET/PUT/DELETE /workspaces/{id}/logo`, lu par tout membre, posé par un responsable). Client :
`Compte/IdentiteEspace.kt` (`ClientIdentiteEspace`, `SynchronisationService.identiteEspaces()` ; la modification
garde les autres clés de `coordonnees`), section « En-tête des documents » de la gestion d'un espace
(`View/IdentiteEspaceComponents.kt`, `IdentiteEspaceViewModel`), image choisie par `openImageFileBase64`
(expect, quatre plateformes). `AppPrincipale` lit l'identité de l'espace ouvert dans `Export/IdentiteDocuments`
(null : rien de renseigné, pas d'espace ou serveur injoignable) ; `HtmlDocumentBuilder.buildHtml` la prend pour
tous les documents : logo et coordonnées en tête du compte rendu, à la place de l'adresse, du téléphone et du
courriel des Paramètres dans l'ordonnance (nom et numéro d'ordre restent ceux du praticien). Logo : seulement
`data:image/(png|jpeg);base64`. Tests : `Compte/IdentiteEspaceTest`, `WorkspaceRoutesTest::testLogoDeLEspace`.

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
Source sets : `commonMain` (compilé aussi en wasmJs) ← `localMain` (applications installées : Android, iOS,
desktop ; `applyDefaultHierarchyTemplate` de `build.gradle.kts`) et `wasmJsMain`. `commonMain` n'a de Room que
les annotations (`androidx.room:room-common`, publié pour wasmJs) : entités (`DataBase/Entity.kt`), interfaces
DAO (`CommonDao.kt`, `ReferenceDao.kt`), `Mappers`, `Converters` et tous les `Repository/Database*Repository`
y sont, pour être réutilisés tels quels par la version web. `localMain` reçoit Room et SQLite (runtime,
driver, KSP) : `App.kt`, `AppContainerRoom.kt` (`RoomRepositories`, `rememberAppContainer`),
`AppWithDatabase.kt`, `DataBase/AppDatabase` et les classes qui ouvrent la base, le moteur `Sync/`
(`SyncApiClient`, `SyncEngine`, `SyncManager`, `CatalogueSync`, `SessionSync`) et `Utils/Dispatchers.local.kt`
(`Dispatchers.IO` ; `Default` en wasm). Rien en `commonMain` qui importe `androidx.room` hors des annotations
et de `OnConflictStrategy`, ni `androidx.sqlite`, `okio.FileSystem.SYSTEM` ou `Dispatchers.IO` (vérifié par
`compileKotlinWasmJs`, que construit `siteWeb` ; la CI lance `compileTestKotlinWasmJs` et `siteWeb` dans le
job des tests desktop).

Application commune : `AppPrincipale(appContainer, OptionsApplication)` (`AppPrincipale.kt`, commonMain) ;
`App(appDatabase)` (localMain) l'appelle avec le conteneur Room, `View/AppWeb.kt` avec celui de l'espace
ouvert (`enLigne = true` : pas d'écran de démarrage ni d'import initial ; `changements` =
`MagasinEnLigne.version` relit les listes ; `compteEnLigne` remplace « Compte et synchronisation » dans
Paramètres). `LocalModeEnLigne` / `LocalCompteEnLigne` permettent à un écran de masquer ce qui n'a pas de sens
en ligne (sauvegardes `.bak` et reprise de VetNutri 2 dans Administration).

La version web est entièrement en ligne (étude, « Aucune donnée sur le poste ») : `EnLigne/` (commonMain) —
- `ClientApiEnLigne` : API `/api/v1` sur la même origine (le navigateur gère le cookie `__Host-`, le jeton
  CSRF reste en mémoire) ; espaces, fiches de groupe visibles, nouvelle version, duplication, propositions.
- `MagasinEnLigne` : espace lu en entier par `GET …/sync` au choix de l'espace, plus les fiches de groupe
  (`catalog/visible`, lecture seule), en mémoire ; chaque écriture part aussitôt par `POST …/sync` puis relit
  les révisions (`ConflitEnLigneException`, `RefusEnLigneException`).
- `CatalogueEnLigne` : base partagée lue une fois par page dans l'instantané (`SourceInstantane` ; en wasm
  `InstantaneNavigateur` garde le texte côté JavaScript et le passe par morceaux d'environ 1 Mo), décodée en
  entités indexées par clé et par fiche parente ; le texte est libéré après lecture. La page lit l'instantané
  **allégé** (`?light=1`, sans `NUTRIENT_VALUES`, 500 000 lignes) : les valeurs nutritionnelles partagées se
  lisent à la demande (`ValeursNutritivesPartagees`, `SourceValeursNutritives` = `ClientApiEnLigne`) : par
  aliment (fiche, ration ; un appel par lot, gardé pour la page) ou par colonne d'un nutriment (tri ou filtre
  d'une longue liste, `NutrientValueDao.getNutrientValueForAliments`). Serveur sans fichier allégé : instantané
  complet, valeurs en tableaux compacts (`ValeursNutritivesCompactes`). Ne jamais lire les valeurs de tous les
  aliments (`getNutrientValuesForAliments` sur toute la base) dans un écran : passer par le nutriment utile.
- `CodecLigne` / `CodecsEnLigne` : entité Room ↔ ligne de l'API par le descripteur de sérialisation (booléens en
  0/1 comme SQLite, colonnes ignorées de `TablesSynchronisees`) ; vérifié contre `RoomSyncLocalStore` par
  `CodecLigneTest`.
- `BaseEnLigne` + `DaosEnLigne` : les 15 DAO (`DaosApplication`) servis en mémoire (base partagée, groupe,
  espace) ; les écritures se font dans une écriture (`EcritureEnLigne`, élément du contexte de coroutine) dont
  le différentiel part en un seul envoi. Les dépôts en ligne (`DepotsEnLigne.kt`) enveloppent les dépôts
  communs pour grouper chaque opération (`base.ecrire`). Une ligne de la base partagée ou d'un groupe modifiée
  fait refuser l'écriture (« Dupliquer dans ma base ») ; `versioned_row_in_use` (fiche personnelle citée) :
  `POST …/catalog/{table}/{id}/new-version` avec le contenu saisi, l'ancienne fiche reste citée.
- `SynchronisationEnLigne` : `SynchronisationService` de la version web (portée et version des fiches,
  remplacements, dupliquer, proposer, mes propositions ; `catalogueGereParLeServeur()` vrai : imports et
  effacements du catalogue refusés comme dans un appareil associé).
- `ConteneurWeb` (pendant de `rememberAppContainer`) : dépôts créés après l'ouverture de l'espace et recréés
  au changement d'espace (les dépôts communs lisent leurs tables dès leur création).

Interface : `View/AppWeb.kt` (`SessionWebViewModel` : connexion avec TOTP, inscription avec acceptation des conditions, liste des espaces et rôle,
changement d'espace — « Changer d'espace » et « Actualiser » relisent les espaces par `/auth/me` —, puis
`AppPrincipale`). Fichiers en wasm (`Utils/FichiersNavigateur.kt`) : ouverture par
`<input type="file">` (imports JSON, lot de copies d'examen, CSV), téléchargement (JSON, CSV, ZIP), PDF par la
boîte d'impression du navigateur (`imprimerHtml`, cadre caché). Non porté : sauvegardes `.bak` et migration de
VetNutri 2 (pas de base sur le poste), partage jsonbin et QR code (les clés jsonbin seraient publiées dans le
`.wasm` : l'envoi est refusé avec un message), lecture du presse-papiers, images JPEG des graphiques.
Entrée `wasmJsMain/.../main.kt` (textes `strings_*.json` lus par `fetch`, `RessourcesWeb`), page
`wasmJsMain/resources/index.html`. Construction : `./gradlew :composeApp:siteWeb` → `composeApp/build/siteWeb/`
(les données initiales et icônes de bureau sont exclues) ; déploiement : `server/README.md`, « Version web ».
Tests (desktopTest, faux serveur) : `EnLigne/DepotsEnLigneTest`, `ApplicationEnLigneTest` (chaque dépôt :
lecture, écriture, conflit, lecture seule, nouvelle version, dupliquer / proposer), `EnLigneConcurrenceTest`,
`CodecLigneTest`. Pas de stockage local en web : `PreferencesStorage` y est en mémoire. Les tests qui
utilisent Room (`AppDatabase`, `BaseDeTest`) vont dans `localTest` ou `desktopTest` (`commonTest` est aussi
compilé en wasmJs : `compileTestKotlinWasmJs`).

### Version web : écritures concurrentes et pannes
- Contrôle de version : `ModificationEnLigne.versionDeBase` est la version **lue à l'ouverture** de la
  fiche ou du formulaire (`AnimalEv.versionEnLigne`, `ConsultationEv.versionEnLigne`, et
  `versionsLignesEnLigne` : pesées d'un animal ; rations, lignes de ration et variables d'une
  consultation ; remplies par les dépôts en ligne, null dans les applications installées ; imposées par
  `base.ecrire(versionsImposees)`). Une table imposée est **couverte** : une de ses lignes absente de la
  carte (ajoutée ailleurs après l'ouverture) n'est jamais supprimée, sauf si la page l'a créée
  (`creesIci`). Sans version imposée (aliments, référentiels, recettes, conseils, notation…) : la version
  de la **première lecture** par la page (`BaseEnLigne.versionsLues`) ; une relecture (liste,
  `forceRefresh`, « Actualiser ») ne la remplace jamais, seuls les enregistrements de la page la font
  avancer (`successeurs`, `versionSuivie` : une fiche gardée à l'écran s'enregistre plusieurs fois sans faux
  conflit) et, après un conflit, la version du serveur (la saisie suivante est faite en connaissance de
  cause). Jamais la version que `MagasinEnLigne` connaît à l'envoi. Une fiche modifiée ailleurs après la
  première lecture donne donc un conflit à sa première modification, même relue entre-temps : sûr, au prix
  d'un faux conflit. Conflit : `ConflitEnLigneException`, montrée par `UserErrorDialog` ;
  `CreateAnimalViewModel` relit l'animal.
- Envoi **tout ou rien** (`POST …/sync` avec `atomic: true`, `SyncService::push`) : un conflit ou un refus
  annule tout le lot (les autres lignes reviennent `not_applied`) ; le message dit que rien n'a été
  enregistré. Fiche citée (`versioned_row_in_use`) : nouvelle version de la fiche, puis le reste du lot
  repart. Les applications installées envoient sans `atomic` (ligne à ligne).
- `AnimalRepositoryEnLigne.saveAnimal` n'envoie que la ligne ANIMALS, les pesées modifiées et les
  consultations (avec rations) **nouvelles** de l'agrégat ; les consultations connues s'enregistrent par
  `ConsultationRepositoryEnLigne`. Une ligne jamais lue par la page (ajoutée ailleurs) n'est pas supprimée,
  une ligne vue supprimée ailleurs n'est pas recréée ; une ligne supprimée par la page (cascade comprise) peut l'être,
  sur la version de la suppression (`supprimeesIci`, `MagasinEnLigne.versionSupprimee` : fiche de lecture d'un cas rouverte) ;
  un import (`ExportImportRepository.importAll`, contexte `ImportEnCours`) recrée aussi une ligne supprimée lors d'une visite précédente. Colonnes inchangées : valeur exacte du serveur (une liste vide
  `null`, `""` ou `"[]"` d'une colonne `…Json` n'est pas une modification).
- Les listes relisent sur `MagasinEnLigne.version` (« Actualiser », autre enregistrement), ainsi que la
  liste réactive des aliments (`FoodRepository.forceRefresh`, ajout d'aliments à une ration).
- Valeurs nutritionnelles de la base partagée (index compact, hors `contenu.table`) : une réécriture
  identique (import d'une copie qui cite l'aliment) ne part pas, une valeur différente est refusée sur le
  poste. Navigateur (`wasmJsMain/Utils/Navigateur.kt`, appelés par `main`) : `corrigerSelectionDesChamps`
  (Compose suppose un seul nœud texte dans le champ caché : « There is no child at offset » bloquait la
  saisie), `garderLaFrappeRapide` (appareil lent : Compose réécrivait le champ caché avec un état en retard, une lettre
  tapée entre-temps finissait en bout de champ, mot de passe compris ; réécriture différée tant qu'une touche attend, à
  revérifier à chaque mise à jour de Compose en ralentissant le processeur) et `noterErreursDejaSignalees` (refus déjà montrés par `UserErrorDialog` : avertissement en console,
  pas d'erreur non interceptée). Écrans masqués en ligne (`LocalModeEnLigne`) : import par DOI, CSV Moodle.
- Réponse perdue : le renvoi porte les mêmes identifiants, le serveur répond « inchangé » (pas de doublon)
  et le magasin relit l'espace avant l'envoi suivant.
- `ClientApiEnLigne.appel` attrape `Throwable` autour du transport : dans le navigateur, Ktor signale
  l'échec de fetch par un `kotlin.Error` (« Fail to fetch »), converti en `ReseauException`.
- Session : `ClientApiEnLigne.sessionPerdue` (401 hors connexion) ramène `SessionWebViewModel` à la
  connexion et vide le magasin. Déconnexion, session perdue ou connexion d'un autre compte :
  `finDeSession` (`ConteneurWeb.oublierPreferences`, `PreferencesRepository.effacer`) oublie les préférences
  de la page (praticien, numéro d'ordre, coordonnées). `deconnecter()` renvoie vrai seulement si le serveur a fermé la session
  (2xx ou 401) ; sinon la page reste dans l'espace et le signale (`web.deconnexion.impossible`).
- Serveur : un assistant peut écrire une liste de prescription vide sous n'importe quelle forme (`null`,
  `''`, `'[]'`, `SyncService::protegeeVide`). Site statique : `server/public/.htaccess` pose la CSP du
  site et le cache (`.wasm` immuables, fichiers à nom fixe en `no-cache`) hors API (condition sur
  `THE_REQUEST`, car `REQUEST_URI` vaut `/index.php` après la réécriture) ; `connect-src` admet
  `https://fonts.gstatic.com`, où le moteur de Compose télécharge les polices Noto des caractères absents
  (chinois, exposants), sinon affichés en carrés. `siteWeb` pose la même CSP dans `index.html` (balise
  meta, repère `<!-- csp-site -->`) : elle reste active sans `mod_headers`. Impression / PDF
  (`imprimerHtml`) : cadre `sandbox` sans `allow-scripts` (HTML de conseils écrit par d'autres). Tests :
  `EnLigne/EnLigneConcurrenceTest`, `SyncTest::testAssistantEtListesDePrescriptionVides`,
  `SyncTest::testEnvoiToutOuRienAnnuleLeLotEnConflit`.

### Version web : dessin et planche d'essai
- Camemberts : `Components/Camembert` (`DessinsSimples.kt`, `drawArc`). Ne pas utiliser le `PieChart` de
  KoalaPlot : il ne dessine rien en wasmJs (Chromium comme Safari), sans erreur.
- QR code : `Utils/CodeQr` (calcul pur, octets, niveau M, versions 1 à 10 : 213 octets) et
  `Components/CodeQrView` ; sert à l'adresse `otpauth://` de `DialogueActivationTotp`, la clé restant
  affichée pour la saisie manuelle. Vérifié module par module contre qrcode-kotlin (`CodeQrTest`).
  `generateQrCodeBitmap` (partage jsonbin) reste sans implémentation en web.
- `https://…/?galerie` (`wasmJsMain/Essai/GalerieGraphique.kt`) : planche de dessin sans session ni
  serveur, pour comparer le rendu entre navigateurs ; y ajouter tout dessin suspect.
- Safari 27.2 : les appels de Skiko sont réécrits hors position terminale à la construction
  (`composeApp/webpack/skiko-sans-appel-terminal.cjs`), sinon la page reste blanche.

### Sécurité (audit du 14 décembre 2026)
Rapport et suivi des corrections : `docs/AUDIT_SECURITE_WEB_2026-12-14.tex`.
- **CSV** : toute cellule de texte d'un export passe par `Utils/Csv` (`Csv.champ`, `Csv.neutraliser`) : un texte
  qui commence par `=`, `+`, `-` ou `@` est précédé d'une apostrophe (les nombres restent des nombres) ;
  `AlimentExcelService` la retire à la relecture. Ne pas écrire de cellule à la main.
- **HTML brut** : un `TextBlock.RawHtml` (conseil partagé, groupe, import) n'entre dans un compte rendu que par
  `Export/AssainisseurHtml.assainir` (liste fermée de balises et d'attributs, SVG des graphiques compris ; ni
  script ni adresse externe) ; la couleur d'un texte passe par `AssainisseurHtml.couleurSure`. Une nouvelle
  balise produite par l'application s'ajoute à la liste, avec un test (`AssainisseurHtmlTest`).
- **Secrets** : `AppSecrets` et `JsonShareServiceHelper` sont dans `localMain` (les clés jsonbin générées par
  `generateSecrets` aussi) : rien de secret en `commonMain`, compilé dans le `.wasm` public. `siteWeb` échoue
  si une clé figure dans un fichier du site.
- **Serveur, constats restants** : limites réservées avant la vérification (`RateLimiter::reserve` /
  `release`) ; travail après la réponse par `Response::after` (courriel de mot de passe oublié) ; une
  suppression vide le contenu de la ligne (`Sync/DeletedRowScrubber`, aussi par la tâche planifiée ; hors
  tables du catalogue) ; plafonds par compte (espaces, groupes, propositions, oppositions sans fiche, fiches
  citées par ligne) ; suppression d'un compte refusée tant qu'un autre espace cite une de ses fiches
  (`AccountService::LIENS_ENTRE_ESPACES`, vérifiée contre le schéma par un test : une nouvelle clé étrangère
  sans espace s'y ajoute). Jeu de recherche en format 3 : groupes sur au moins deux espaces, poids arrondis,
  délais à la semaine, listes fermées.
- **Client** : le jeton d'appareil connu est gardé par `SessionStore.lireAppareil` / `ecrireAppareil`
  (fichier à côté de la session, conservé après la déconnexion) et présenté à la connexion ; en fin de session
  web, `ConteneurWeb.oublierPreferences` oublie aussi dépôts, versions lues (`BaseEnLigne.oublier`) et cadre
  d'impression (retiré dès la fin de l'impression). Actions GitHub épinglées par empreinte de commit.
- **Serveur** (migration 0012) : compte entré par une clé d'invitation (`invitedOnly`) sans création d'espace
  avant validation par un administrateur ; clés d'un membre révoquées à son retrait ; appareil connu
  (`Auth/KnownDevices`, cookie `__Host-vn_device`) qui passe le plafond global d'échecs ; IPv6 comptée par /64 ;
  copies d'examen lues par pages (`nextOffset`, `ServiceExamens.copiesRemises`) ; numéro d'étudiant restreint.

### Erreurs et journalisation
- Jamais de `println` ni de `printStackTrace` : passer par `Utils/AppLog` (`d` = debug uniquement, `w`, `e`).
- Tout `catch (e: Exception)` / `catch (e: Throwable)` commence par `e.rethrowIfCancellation()` :
  sinon l'annulation d'une coroutine est avalée et la tâche continue sur un écran fermé.
- Pas de `catch` vide : journaliser au minimum avec `AppLog.d`.
- Une équation reçue (fichier, cas, copie) est bornée : `MathParser.LONGUEUR_MAX` (2 000 caractères) et
  `PROFONDEUR_MAX` (64 niveaux), sinon `MathParserException` (plus de débordement de pile). Test :
  `MathParserLimitesTest`.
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
Teneurs livrées, pour 100 g dans l'unité de l'enum du nutriment : acides aminés en g pour 100 g de protéines, `VITA` en UI de
rétinol seul (µg / 0,3 ; carotène dans `BETACAR`), `ENA` sans les fibres (`CELLULOSE` = fibres totales pour FCEN et Ciqual),
`VITB9` = folates totaux, `O6` = `AG182` + `AG204`. Un aliment changé prend une `lastUpdateDate` postérieure à la précédente et le fichier une nouvelle `version`,
sinon les bases installées ne le reprennent pas. `ValeursAlimentsInitiauxTest` refuse une colonne qui en recopie une autre,
une vitamine hors de l'ordre de grandeur de son unité, des acides aminés pour 100 g d'aliment, une partie plus lourde que le tout.
Une valeur inconnue s'omet : jamais 0. Corrections de la 3.3.21 (livrée sous le numéro 3.4.2, aligné sur la version de l'application ; une correction de données seules ajoute un quatrième nombre : 3.4.2.1), valeurs suspectes et points à décider (vitamine E en mg dans les
aliments **et** les référentiels, à changer ensemble) : `docs/VERIFICATION_FONCTIONS_ET_BASE_2026-12-23.tex`.

### Archive iOS (Xcode Cloud)
`iosApp/ci_scripts/ci_post_clone.sh` installe Java (même version que `.github/actions/setup-build`), que la phase Gradle du
projet Xcode demande, passe le projet en signature automatique dans le seul clone de Xcode Cloud (le dépôt garde la
signature manuelle, pour publier depuis un Mac) et refuse une icône qui serait un pointeur Git LFS. Les icônes d'`iosApp/iosApp/Assets.xcassets` sont
des fichiers ordinaires (`.gitattributes`) : les y laisser. Le rapport GitHub ne montre que le code de sortie du script,
expliqué dans son en-tête.
L'archive réussit, mais l'envoi est refusé (« Preparing build for App Store Connect failed », courriel ITMS-90035). Cause
probable, hors du dépôt : l'accent du nom porté par le certificat d'Apple. Xcode l'écrit en deux caractères dans la
signature, le certificat en un seul (fil 848968 des forums d'Apple). Xcode Cloud signe toujours avec le certificat géré par
Apple : publier depuis un Mac, avec le certificat et le profil manuels, tant que le nom ou Xcode n'est pas corrigé.

### Sauvegarde automatique et exports
`BackupService` ne refait la sauvegarde périodique que si `temoinDeChangement` a bougé : compteur des écritures
suivi par Room dans `App.kt` (localMain, `invalidationTracker.createFlow` sur les tables de données sauf
`NUTRIENT_VALUES`), passé par `OptionsApplication.temoinChangementsBase` ; null : sauvegarde à chaque passage.
`ExportImportRepository.buildEnvelopeWithSelection` filtre les animaux **avant** de charger leurs consultations
et lit les aliments d'une sélection par `getFoodsByUuids` ; pour de simples identifiants, `FoodRepository.getAllFoodIds()`
(jamais `getAllFoods().map { it.uuid }`).

### ViewModels
Tous héritent de `androidx.lifecycle.ViewModel` et sont créés par `rememberViewModel(clés) { … }`
(`ViewModel/RememberViewModel.kt`) : un `ViewModelStore` par clé, vidé quand la clé change ou que
l'appelant quitte la composition, ce qui appelle `onCleared()`. Pas de `clear()` public à appeler
à la main ; un scope propre (dispatcher injecté pour les tests) s'annule dans `onCleared()`.
Exceptions : `ConseilsViewModel` et `LegacyMigrationViewModel` reçoivent un scope de composition.

### Import CSV des aliments
Paramètres > Excel (`ExcelImportExportSection`) : le choix du fichier ne fait que lire
(`ExcelFoodService.previewCsvImport` : nouveaux, déjà dans la base) ; seul « Confirmer l'import » écrit, une fois
(une ligne sans UUID crée un aliment à chaque écriture). Colonne de nutriment : `AlimentExcelRow.getNutrientFromLabel`,
libellé exact avant `NutrientResolver` (qui prend RETINOL pour VITA). Une valeur qui n'est pas un nombre (« 12 % »,
« < 0,1 ») est ignorée et signalée, un message par colonne. Tests : `AlimentExcelServiceTest`, `ImportExcelAlimentsTest`.

### Préférences
Une seule instance de `PreferencesRepository` (celle d'`AppContainer`). Les vues lisent
`viewModel.preferences` (`StateFlow`, null avant la première lecture) ou appellent
`viewModel.getLoadedPreferences()` ; ne jamais construire un `PreferencesRepository` dans une vue,
sinon une modification faite dans Paramètres n'y est pas vue.

### Échelle de l'interface
`Theme/EchelleInterface` (50 à 200 %, préférence `interface.scale`, relue au démarrage par `AppPrincipale`) s'applique une
seule fois, par la densité que `VetNutriTheme` fournit à tout l'écran : ne jamais multiplier une taille à la main,
`AppSizes` n'a que des constantes. Sur Android, `MainActivity.getResources` donne aussi cette densité aux fenêtres
(dialogues, menus). À 150 %, un écran de 1400 px n'en a plus que 933 dp : prévoir des rangées qui passent à la ligne
(`FlowRow`) plutôt que des poids fixes. Test : `EchelleInterfaceTest`.

### Écrans vides, sexe non précisé
- Une liste vide dit quoi faire, avec son bouton : `Components/EtatVide` ; tant que la première lecture n'est pas finie
  (`AnimalListViewModel.listeChargee`), un indicateur d'attente, jamais « aucun ».
- Un nouvel animal n'a pas de sexe supposé (`Sex.ID_NON_PRECISE`) : lire `AnimalEv.sexe()`, null tant qu'il n'est pas
  choisi (`getSex()` rend alors « mâle entier » : ne pas l'afficher) ; champ `Components/ChampSexe`.

### Petits écrans
`AppSizes.breakpointCompact` (600 dp) : en dessous, une seule colonne (liste puis détail).
`AppSizes.breakpointWideScreen` (900 dp) : barre latérale permanente de la fiche animal au-dessus, tiroir
en dessous. Ration : `RationItem(tactile = true)` réunit ses actions dans un menu de 48 dp. Barres d'onglets : `AdaptiveTabRow` (défilante quand les onglets ne tiennent pas).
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

### Serveur : coût par requête (audit du 20 décembre)
Rapport et suivi : `docs/AUDIT_SECURITE_EFFICACITE_2026-12-20.tex`. `Database` garde les requêtes préparées de
`fetchOne` / `fetchAll` / `fetchValue` / `execute` / `insert` (pas de `run()` ni de `stream()`, dont l'appelant
parcourt le curseur) ; `last_seen_at` d'une session s'écrit au plus une fois par minute ; `SyncService::pull` ne
lit aucune table quand `since` vaut la révision courante ; agrégats du pilotage gardés dans `var/cache`
(`admin.stats_cache_seconds`, files d'attente toujours relues) ; rattrapage des lignes supprimées une fois par
jour (`maintenance.scrub_interval_hours`) ; `GET /catalog/nutrient-values` porte un ETag de version. Coordonnées
d'un espace : objet plat de textes (30 clés au plus). Tests : `DurcissementAuditTest`.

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
