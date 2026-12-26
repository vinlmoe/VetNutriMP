package fr.vetbrain.vetnutri_mp

import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.ExamSession
import fr.vetbrain.vetnutri_mp.Utils.DatabaseChangeNotifier
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Navigation.*
import fr.vetbrain.vetnutri_mp.Repository.*
import fr.vetbrain.vetnutri_mp.Service.*
import fr.vetbrain.vetnutri_mp.Theme.VetNutriTheme
import fr.vetbrain.vetnutri_mp.Utils.PlatformDispatcher
import fr.vetbrain.vetnutri_mp.View.StartupScreen
import fr.vetbrain.vetnutri_mp.ViewModel.*
import fr.vetbrain.vetnutri_mp.Export.DocumentType
import fr.vetbrain.vetnutri_mp.Export.ExportData

private suspend fun ensureDefaultConsultationKeywords(
    consultationRepository: ConsultationRepository
) {
    val defaultLabels = listOf(
        "MRC", "IPE", "Entéropathie chronique", "Urolithiases", "Insuffisance hépatique",
        "Shunt portosystémique", "Cardiomyopathie dilatée", "Maladie valvulaire dégénérative",
        "Cardiomyopathie hypertrophique", "Hypothyroïdie", "Hyperthyroïdie", "Diabète sucré",
        "Diabète insipide", "Obésité", "Cachexie", "Travaux dirigés", "Animal théorique"
    )
    val existingLabels = consultationRepository.getAllKeywords().map { it.label.lowercase() }.toSet()
    defaultLabels
        .filter { label -> !existingLabels.contains(label.lowercase()) }
        .forEach { label ->
            try {
                consultationRepository.saveKeyword(
                    fr.vetbrain.vetnutri_mp.Data.ConsultationKeyword(label = label)
                )
            } catch (ignored: Exception) { ignored.rethrowIfCancellation(); AppLog.d("App", "Exception ignorée : ${ignored.message}") }
        }
}

private suspend fun ensureDefaultBiblioRef(biblioRefRepository: BiblioRefRepository) {
    try {
        val defaultUuid = "default-biblio"
        if (biblioRefRepository.getBiblioRefById(defaultUuid) == null) {
            biblioRefRepository.insertBiblioRef(
                fr.vetbrain.vetnutri_mp.Data.BiblioRef(
                    uuid = defaultUuid,
                    firstAuthor = "Système VetNutri",
                    year = 2024,
                    completeRef = "Référence par défaut générée automatiquement",
                    comments = "Créée automatiquement pour éviter les erreurs de clé étrangère",
                    consistent = 1
                )
            )
        }
    } catch (ignored: Exception) { ignored.rethrowIfCancellation(); AppLog.d("App", "Exception ignorée : ${ignored.message}") }
}

/**
 * Ce qui distingue les plateformes autour de l'application commune.
 *
 * @property enLigne version web : données de l'espace en ligne, pas d'écran de démarrage (import
 *   du catalogue embarqué, sauvegardes, migration), pas de données par défaut écrites dans l'espace.
 * @property verifierIntegrite contrôle de la base locale au démarrage (applications installées).
 * @property compteEnLigne section « Compte » de Paramètres dans la version web (espace, déconnexion).
 * @property changements change quand les données ont été relues (version web : « Actualiser ») ;
 *   les listes affichées sont alors rechargées.
 */
data class OptionsApplication(
    val enLigne: Boolean = false,
    val verifierIntegrite: (suspend () -> Boolean)? = null,
    val compteEnLigne: (@Composable () -> Unit)? = null,
    val changements: kotlinx.coroutines.flow.StateFlow<Long>? = null,
    /** Version web : compte, espace et déconnexion du bouton de compte de la page principale. */
    val actionsCompte: fr.vetbrain.vetnutri_mp.Components.ActionsCompteEnLigne? = null,
    /** Version web : adresse de la page (liens des cas et des boîtes de dépôt), plutôt que le site par défaut. */
    val site: String? = null,
    /**
     * Applications installées : compteur des écritures de la base (null s'il n'est pas fiable) ;
     * la sauvegarde automatique ne repasse que s'il a bougé ([BackupService.temoinDeChangement]).
     */
    val temoinChangementsBase: (suspend () -> Long?)? = null
)

/** Version web : les écrans masquent ce qui n'a pas de sens en ligne (fichiers locaux, base embarquée). */
val LocalModeEnLigne = staticCompositionLocalOf { false }

/** Section « Compte » de Paramètres de la version web (null dans les applications installées). */
val LocalCompteEnLigne = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

/** Version web : actions du bouton de compte de la page principale (null dans les applications installées). */
val LocalActionsCompteEnLigne = staticCompositionLocalOf<fr.vetbrain.vetnutri_mp.Components.ActionsCompteEnLigne?> { null }

/**
 * Application commune (navigation, ViewModels, écrans) sur un [AppContainer] : base Room dans les
 * applications installées (`App`, localMain), espace en ligne dans la version web (`AppWeb`).
 */
@Composable
fun AppPrincipale(appContainer: AppContainer, options: OptionsApplication = OptionsApplication()) {
    LaunchedEffect(Unit) { LocalizationManager.loadLocale() }
    val animalRepository = appContainer.animalRepository
    val foodRepository = appContainer.foodRepository
    val consultationRepository = appContainer.consultationRepository
    val examGradingRepository = appContainer.examGradingRepository
    val recipeRepository = appContainer.recipeRepository
    val biblioRefRepository = appContainer.biblioRefRepository
    val equationRepository = appContainer.equationRepository
    val conseilRepository = appContainer.conseilRepository
    val referenceRepository = appContainer.referenceRepository
    val exportImportRepository = appContainer.exportImportRepository
    val fileService = appContainer.fileService
    val startupService = appContainer.startupService
    val preferencesRepository = appContainer.preferencesRepository
    val multiRationExplorationRepository = appContainer.multiRationExplorationRepository

    val platformDispatcher = remember { PlatformDispatcher() }
    val nav = remember { AppNavController() }

    var examSession by remember { mutableStateOf<ExamSession?>(null) }
    var backupService by remember { mutableStateOf<BackupService?>(null) }
    var showStartupBackupDialog by remember { mutableStateOf(false) }
    var showStartupScreen by remember { mutableStateOf(!options.enLigne) }
    var showAnimalImportResult by remember { mutableStateOf(false) }
    var showFoodImportResult by remember { mutableStateOf(false) }

    // ViewModels
    val animalListViewModel = rememberViewModel {
        AnimalListViewModel(
            animalRepository = animalRepository,
            foodRepository = foodRepository,
            recipeRepository = recipeRepository,
            referenceEvRepository = referenceRepository,
            equationRepository = equationRepository,
            biblioRefRepository = biblioRefRepository,
            consultationRepository = consultationRepository,
            conseilRepository = conseilRepository
        )
    }
    val examGradingViewModel = rememberViewModel {
        ExamGradingViewModel(
            repository = examGradingRepository,
            exportImportRepository = exportImportRepository,
            fileService = fileService,
            foodRepository = foodRepository,
            referenceRepository = referenceRepository,
            animalRepository = animalRepository
        )
    }
    val animalDetailViewModel = rememberViewModel {
        AnimalDetailViewModel(
            consultationRepository,
            animalRepository,
            referenceRepository,
            preferencesRepository,
            foodRepository,
            equationRepository,
            recipeRepository,
            conseilRepository
        )
    }
    val createAnimalViewModel = rememberViewModel { CreateAnimalViewModel(animalRepository) }
    val settingsViewModel = rememberViewModel {
        SettingsViewModel(
            animalRepository = animalRepository,
            foodRepository = foodRepository,
            recipeRepository = recipeRepository,
            referenceEvRepository = referenceRepository,
            equationRepository = equationRepository,
            biblioRefRepository = biblioRefRepository,
            consultationRepository = consultationRepository,
            conseilRepository = conseilRepository,
            preferencesRepository = preferencesRepository,
            synchronisation = appContainer.synchronisation
        )
    }
    val foodListViewModel = rememberViewModel { FoodListViewModel(foodRepository) }
    val biblioRefViewModel = rememberViewModel { BiblioRefViewModel(biblioRefRepository) }
    val referenceEvViewModel = rememberViewModel {
        ReferenceEvViewModel(referenceRepository)
    }
    val equationViewModel = rememberViewModel {
        EquationViewModel(
            equationRepository = equationRepository,
            biblioRepository = biblioRefRepository,
            referenceRepository = referenceRepository
        )
    }
    val foodEditViewModel = rememberViewModel(nav.selectedFoodUuid) {
        FoodEditViewModel(
            foodRepository = foodRepository,
            alimentUuid = nav.selectedFoodUuid,
            biblioRefRepository = biblioRefRepository
        )
    }

    val newReferenceEvViewModel = rememberViewModel {
        NewReferenceEvViewModel(
            repository = referenceRepository,
            equationRepository = equationRepository,
            biblioRefRepository = biblioRefRepository
        )
    }
    val backupRestoreViewModel =
        backupService?.let { service -> rememberViewModel(service) { BackupRestoreViewModel(service, platformDispatcher) } }
    val bulkReferenceEditorViewModel = rememberViewModel {
        BulkReferenceEditorViewModel(
            referenceEvRepository = referenceRepository,
            biblioRefRepository = biblioRefRepository,
            platformDispatcher = platformDispatcher
        )
    }
    val importViewModel = rememberViewModel {
        ImportViewModel(
            animalListViewModel = animalListViewModel,
            referenceRepository = referenceRepository,
            equationRepository = equationRepository,
            biblioRefRepository = biblioRefRepository,
            synchronisation = appContainer.synchronisation
        )
    }
    val legacyMigrationScope = rememberCoroutineScope()
    val legacyMigrationViewModel = remember(legacyMigrationScope) {
        LegacyMigrationViewModel(scope = legacyMigrationScope)
    }
    val bulkAddBiblioToFoodsViewModel = rememberViewModel {
        BulkAddBiblioToFoodsViewModel(
            foodRepository = foodRepository,
            biblioRefRepository = biblioRefRepository,
            platformDispatcher = platformDispatcher
        )
    }
    val previsionPoidsViewModel = rememberViewModel {
        fr.vetbrain.vetnutri_mp.ViewModel.PrevisionPoidsViewModel(
            lireReference = { id -> referenceRepository.getReferenceEvById(id) },
            equationRepository = equationRepository,
            depot = appContainer.previsionPoidsRepository
        )
    }
    val multiRationViewModel = rememberViewModel {
        MultiRationViewModel(
            foodRepository = foodRepository,
            referenceEvRepository = referenceRepository,
            equationRepository = equationRepository,
            explorationRepository = multiRationExplorationRepository,
            preferencesRepository = preferencesRepository
        )
    }
    val fabricationAlimentViewModel = rememberViewModel {
        FabricationAlimentViewModel(
            foodRepository = foodRepository,
            referenceEvRepository = referenceRepository,
            equationRepository = equationRepository,
            explorationRepository = multiRationExplorationRepository,
            biblioRefRepository = biblioRefRepository
        )
    }
    val crossAnalysisViewModel = rememberViewModel {
        CrossConsultationAnalysisViewModel(
            animalRepository = animalRepository,
            consultationRepository = consultationRepository,
            referenceEvRepository = referenceRepository,
            equationRepository = equationRepository
        )
    }

    // Les ViewModels sont détruits par leur ViewModelStore (rememberViewModel) quand App quitte la
    // composition : onCleared() annule leurs coroutines, plus de clear() à appeler ici.

    // Résultats d'importation (déclarés après les ViewModels)
    val animalImportResult = animalListViewModel.importResult.collectAsState().value
    val foodImportResult = settingsViewModel.importResult.collectAsState().value

    // Effets d'initialisation (applications installées : en ligne, rien n'est écrit dans
    // l'espace sans action de l'utilisateur, et il n'y a ni sauvegarde ni base locale)
    if (!options.enLigne) {
        LaunchedEffect(consultationRepository) {
            try { ensureDefaultConsultationKeywords(consultationRepository) } catch (ignored: Exception) { ignored.rethrowIfCancellation(); AppLog.d("App", "Exception ignorée : ${ignored.message}") }
        }
        LaunchedEffect(biblioRefRepository) {
            try { ensureDefaultBiblioRef(biblioRefRepository) } catch (ignored: Exception) { ignored.rethrowIfCancellation(); AppLog.d("App", "Exception ignorée : ${ignored.message}") }
        }
        LaunchedEffect(Unit) {
            startupService.getBackupService()?.temoinDeChangement = options.temoinChangementsBase
            startupService.initialize()
            backupService = startupService.getBackupService()
        }
    }
    val verifierIntegrite = options.verifierIntegrite
    if (verifierIntegrite != null) {
        LaunchedEffect(Unit) {
            if (!verifierIntegrite()) {
                DatabaseChangeNotifier.notifyChange(
                    DatabaseChangeNotifier.ChangeType.DATABASE_CORRUPTION_DETECTED,
                    "PRAGMA integrity_check a échoué au démarrage"
                )
            }
        }
    }
    LaunchedEffect(Unit) { fr.vetbrain.vetnutri_mp.Theme.EchelleInterface.charger() }
    LaunchedEffect(examSession) {
        animalListViewModel.setExamSession(examSession)
        if (examSession != null && nav.selectedCalculationTab == 3) nav.selectedCalculationTab = 0
    }
    LaunchedEffect(animalImportResult) { if (animalImportResult != null) showAnimalImportResult = true }
    LaunchedEffect(foodImportResult) { if (foodImportResult != null) showFoodImportResult = true }
    LaunchedEffect(nav.screen) {
        when (nav.screen) {
            Screen.List -> animalListViewModel.loadAnimals()
            Screen.FoodList -> foodListViewModel.loadFoods()
            else -> {}
        }
    }
    options.changements?.let { flux ->
        val version by flux.collectAsState()
        val versionInitiale = remember(flux) { flux.value }
        LaunchedEffect(version) {
            // Liste réactive des aliments (ajout d'un aliment à une ration) : relue quand les
            // données ont changé ailleurs, sinon un aliment créé sur un autre poste n'y figure pas.
            // Première composition : l'écran vient d'être chargé par LaunchedEffect(nav.screen).
            if (version != versionInitiale) {
                foodRepository.forceRefresh()
                when (nav.screen) {
                    Screen.List -> animalListViewModel.loadAnimals()
                    Screen.FoodList -> foodListViewModel.loadFoods()
                    Screen.CalculationTabs -> {
                        equationViewModel.loadEquations()
                        biblioRefViewModel.refreshBiblioRefs()
                        referenceEvViewModel.loadAllReferences()
                    }
                    else -> {}
                }
            }
        }
    }
    LaunchedEffect(nav.selectedFoodUuid) {
        if (nav.selectedFoodUuid == null && nav.screen == Screen.FoodList) foodListViewModel.loadFoods()
    }

    val casViewModel = rememberViewModel(appContainer.synchronisation) {
        fr.vetbrain.vetnutri_mp.ViewModel.CasViewModel(
            { appContainer.synchronisation.cas() },
            {
                fr.vetbrain.vetnutri_mp.Compte.PagesLegales.site(
                    options.site?.takeIf { it.isNotBlank() } ?: appContainer.synchronisation.etat.value.adresseServeur
                )
            },
            auteurs = { animalId -> appContainer.synchronisation.auteurs()?.auteursConsultations(animalId).orEmpty() }
        )
    }
    // Version web : arrivée dans l'espace des cas reçus pour y ouvrir un cas (passage demandé à l'ouverture)
    val arriveeCas = options.actionsCompte?.arriveeCas
    LaunchedEffect(arriveeCas) {
        if (arriveeCas != null) {
            casViewModel.demanderOuverture(arriveeCas)
            options.actionsCompte.onArriveePrise()
            nav.navigate(Screen.CasEnvoyes)
        }
    }
    val models = AppNavModels(
        animalListViewModel = animalListViewModel,
        animalDetailViewModel = animalDetailViewModel,
        createAnimalViewModel = createAnimalViewModel,
        settingsViewModel = settingsViewModel,
        foodListViewModel = foodListViewModel,
        foodEditViewModel = foodEditViewModel,
        biblioRefViewModel = biblioRefViewModel,
        referenceEvViewModel = referenceEvViewModel,
        newReferenceEvViewModel = newReferenceEvViewModel,
        equationViewModel = equationViewModel,
        importViewModel = importViewModel,
        examGradingViewModel = examGradingViewModel,
        crossAnalysisViewModel = crossAnalysisViewModel,
        bulkReferenceEditorViewModel = bulkReferenceEditorViewModel,
        backupRestoreViewModel = backupRestoreViewModel,
        legacyMigrationViewModel = legacyMigrationViewModel,
        bulkAddBiblioToFoodsViewModel = bulkAddBiblioToFoodsViewModel,
        multiRationViewModel = multiRationViewModel,
        fabricationAlimentViewModel = fabricationAlimentViewModel,
        previsionPoidsViewModel = previsionPoidsViewModel,
        casViewModel = casViewModel
    )
    val repos = AppNavRepositories(
        equationRepository = equationRepository,
        recipeRepository = recipeRepository,
        conseilRepository = conseilRepository,
        biblioRefRepository = biblioRefRepository,
        referenceRepository = referenceRepository,
        platformDispatcher = platformDispatcher,
        preferencesRepository = preferencesRepository
    )

    val startupViewModel = remember {
        fr.vetbrain.vetnutri_mp.ViewModel.StartupViewModel(
            foodRepository = settingsViewModel.foodRepository,
            animalRepository = settingsViewModel.animalRepository,
            referenceRepository = referenceRepository,
            conseilRepository = settingsViewModel.conseilRepository,
            synchronisation = appContainer.synchronisation
        )
    }

    // Synchronisation : démarrée une fois la base prête (écran de démarrage passé), arrêtée à la
    // fermeture. Sans compte, demarrer() ne fait que relire l'état local.
    val synchronisation = appContainer.synchronisation
    LaunchedEffect(synchronisation, showStartupScreen) {
        if (!showStartupScreen) {
            try {
                synchronisation.demarrer()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("App", "Synchronisation non démarrée : ${e.message}")
            }
        }
    }
    DisposableEffect(synchronisation) { onDispose { synchronisation.arreter() } }

    // Logo et coordonnées de l'espace ouvert pour l'en-tête des documents, relus à chaque espace
    val espaceOuvertId = synchronisation.etat.collectAsState().value.espace?.id
    LaunchedEffect(synchronisation, espaceOuvertId) {
        fr.vetbrain.vetnutri_mp.Export.IdentiteDocuments.courante = null
        if (espaceOuvertId == null) return@LaunchedEffect
        fr.vetbrain.vetnutri_mp.Export.IdentiteDocuments.courante = try {
            synchronisation.identiteEspaces()?.identite(espaceOuvertId)?.pourDocuments()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.d("App", "Coordonnées de l'espace non lues : ${e.message}")
            null
        }
    }

    CompositionLocalProvider(
        fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation provides synchronisation,
        LocalModeEnLigne provides options.enLigne,
        LocalCompteEnLigne provides options.compteEnLigne,
        LocalActionsCompteEnLigne provides options.actionsCompte
    ) {
    VetNutriTheme {
        Box(modifier = Modifier.fillMaxSize().imePadding()) {
            when {
                showStartupScreen -> StartupScreen(
                    startupViewModel = startupViewModel,
                    settingsViewModel = settingsViewModel,
                    onDatabaseReady = { showStartupScreen = false },
                    onShowBackupDialog = { showStartupBackupDialog = true },
                    onStartExam = { session -> examSession = session },
                    findRecoveryBackup = { startupService.findRecoveryBackup() },
                    restoreRecoveryBackup = { backup -> startupService.restoreBackup(backup) }
                )
                else -> Column(modifier = Modifier.fillMaxSize()) {
                    fr.vetbrain.vetnutri_mp.View.BandeauAnnonces(synchronisation)
                    AvecRetourSysteme(nav) { AppNavHost(nav, models, repos, examSession) }
                }
            }

            // Erreurs signalées par UserErrors (donnée manquante au moment d'agir)
            fr.vetbrain.vetnutri_mp.Components.UserErrorDialog()
            fr.vetbrain.vetnutri_mp.Components.LocalOutilDocuments.current?.Fenetre()

            AppOverlayDialogs(
                showAnimalImportResult = showAnimalImportResult,
                animalImportResult = animalImportResult,
                onDismissAnimalImport = {
                    showAnimalImportResult = false
                    animalListViewModel.resetImportResult()
                },
                showFoodImportResult = showFoodImportResult,
                foodImportResult = foodImportResult,
                onDismissFoodImport = {
                    showFoodImportResult = false
                    settingsViewModel.resetImportResult()
                },
                showStartupBackupDialog = showStartupBackupDialog,
                backupRestoreViewModel = backupRestoreViewModel,
                onDismissStartupBackup = { showStartupBackupDialog = false }
            )
        }
    }
    }
}
