package fr.vetbrain.vetnutri_mp.Navigation

import androidx.compose.material.icons.filled.RateReview
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Business
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import fr.vetbrain.vetnutri_mp.ViewModel.ConseilsViewModel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.IconButtonWithTooltip
import fr.vetbrain.vetnutri_mp.Components.TopBar
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ExamSession
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.View.*

@Composable
internal fun AppNavHost(
    nav: AppNavController,
    models: AppNavModels,
    repos: AppNavRepositories,
    examSession: ExamSession?
) {
    when (nav.screen) {
        Screen.List -> {
            val examBorderModifier =
                if (examSession != null) Modifier.border(1.dp, Color.Red) else Modifier
            // Écran étroit : les outils secondaires de la barre passent dans un menu « ⋮ »
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val barreCompacte = maxWidth < fr.vetbrain.vetnutri_mp.Theme.AppSizes.breakpointCompact
            Column(
                modifier = Modifier.fillMaxSize()
                    .then(examBorderModifier)
                    .padding(if (examSession != null) 2.dp else 0.dp)
            ) {
                val examInfoTitle = examSession?.let { session ->
                    translate("animalList.titreExamen", session.studentNumber.toString(), session.studentId.toString())
                } ?: translate("animalList.titre")
                TopBar(
                    title = examInfoTitle,
                    onSettingsClick = { nav.ouvrirParametres() },
                    // Petit écran : Paramètres passe dans le menu ⋮
                    boutonParametres = !barreCompacte || examSession != null,
                    actions = {
                        // Outils qui portent sur tous les animaux, à côté des paramètres
                        if (examSession == null) {
                            // Examens en ligne : seulement avec un compte connecté (version web, ou
                            // application associée à un compte)
                            val synchronisation = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current
                            val sessionOuverte = synchronisation?.etat?.collectAsState()?.value?.sessionOuverte == true
                            if (sessionOuverte) {
                                // Section Organisation pour une clinique, Examens pour l'enseignement
                                val espacesDuCompte = synchronisation?.etat?.collectAsState()?.value?.espacesDisponibles.orEmpty()
                                val clinique = fr.vetbrain.vetnutri_mp.View.TypesOrganisation.aUneClinique(espacesDuCompte)
                                val libelleSection = translate(if (clinique) "organisation.section.titre" else "examens.titre")
                                IconButtonWithTooltip(
                                    imageVector = if (clinique) androidx.compose.material.icons.Icons.Default.Business
                                        else androidx.compose.material.icons.Icons.Default.School,
                                    contentDescription = libelleSection,
                                    tooltip = libelleSection,
                                    onClick = { nav.navigate(Screen.ExamensEnLigne) },
                                    tint = VetNutriColors.Primary
                                )
                            }
                            if (sessionOuverte) {
                                // Pastille : cas reçus ou envoyés qui ont du nouveau (relus à chaque retour à la liste)
                                val ecranCas = models.casViewModel.ecran.collectAsState().value
                                androidx.compose.runtime.LaunchedEffect(Unit) { models.casViewModel.chargerEnSilence() }
                                androidx.compose.foundation.layout.Box {
                                    IconButtonWithTooltip(
                                        imageVector = androidx.compose.material.icons.Icons.Default.RateReview,
                                        contentDescription = translate("cas.titre"),
                                        tooltip = if (ecranCas.nouveautes > 0) translate("cas.pastille", ecranCas.nouveautes.toString()) else translate("cas.titre"),
                                        onClick = { nav.navigate(Screen.CasEnvoyes) },
                                        tint = VetNutriColors.Primary
                                    )
                                    if (ecranCas.nouveautes > 0) {
                                        androidx.compose.material.Text(
                                            ecranCas.nouveautes.toString(),
                                            color = androidx.compose.ui.graphics.Color.White,
                                            style = androidx.compose.material.MaterialTheme.typography.caption,
                                            modifier = Modifier.align(androidx.compose.ui.Alignment.TopEnd)
                                                .background(VetNutriColors.Error, androidx.compose.foundation.shape.CircleShape)
                                                .padding(horizontal = 5.dp)
                                        )
                                    }
                                }
                            }
                            // Compte : connexion et déconnexion discrètes (réglages complets dans Paramètres)
                            fr.vetbrain.vetnutri_mp.Components.BoutonCompte(
                                synchronisation = synchronisation,
                                enLigne = fr.vetbrain.vetnutri_mp.LocalActionsCompteEnLigne.current,
                                // « Compte et synchronisation… » : Paramètres ouvert sur cet onglet
                                onOuvrirParametres = { nav.ongletParametres = 6; nav.ouvrirParametres() }
                            )
                            if (barreCompacte) {
                                var menuOutils by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                                androidx.compose.foundation.layout.Box(Modifier.size(fr.vetbrain.vetnutri_mp.Theme.AppSizes.iconSizeLarge)) {
                                    IconButtonWithTooltip(
                                        imageVector = androidx.compose.material.icons.Icons.Default.MoreVert,
                                        contentDescription = translate("animalList.autresOutils"),
                                        tooltip = translate("animalList.autresOutils"),
                                        onClick = { menuOutils = true },
                                        tint = VetNutriColors.Primary
                                    )
                                    androidx.compose.material.DropdownMenu(expanded = menuOutils, onDismissRequest = { menuOutils = false }) {
                                        androidx.compose.material.DropdownMenuItem(onClick = { menuOutils = false; nav.navigate(Screen.MultiRation) }) {
                                            androidx.compose.material.Text(translate("multiration.titre"))
                                        }
                                        androidx.compose.material.DropdownMenuItem(onClick = { menuOutils = false; nav.navigate(Screen.Fabrication) }) {
                                            androidx.compose.material.Text(translate("fabrication.titre"))
                                        }
                                        androidx.compose.material.DropdownMenuItem(onClick = { menuOutils = false; nav.navigate(Screen.CrossAnalysis) }) {
                                            androidx.compose.material.Text(translate("animalList.crossAnalysis"))
                                        }
                                        androidx.compose.material.DropdownMenuItem(onClick = { menuOutils = false; nav.ouvrirParametres() }) {
                                            androidx.compose.material.Text(translate("topBar.settings"))
                                        }
                                    }
                                }
                            } else {
                            IconButtonWithTooltip(
                                imageVector = AppIcons.GridOn,
                                contentDescription = translate("multiration.titre"),
                                tooltip = translate("multiration.titre"),
                                onClick = { nav.navigate(Screen.MultiRation) },
                                tint = VetNutriColors.Primary
                            )
                            IconButtonWithTooltip(
                                imageVector = AppIcons.Fabrication,
                                contentDescription = translate("fabrication.titre"),
                                tooltip = translate("fabrication.titre"),
                                onClick = { nav.navigate(Screen.Fabrication) },
                                tint = VetNutriColors.Primary
                            )
                            IconButtonWithTooltip(
                                imageVector = AppIcons.Analytics,
                                contentDescription = translate("animalList.crossAnalysis"),
                                tooltip = translate("animalList.crossAnalysis"),
                                onClick = { nav.navigate(Screen.CrossAnalysis) },
                                tint = VetNutriColors.Primary
                            )
                            }
                        }
                    }
                )

                AnimalListView(
                    viewModel = models.animalListViewModel,
                    onAddAnimal = {
                        nav.isEditing = false
                        nav.selectedAnimal = null
                        models.createAnimalViewModel.resetAnimal()
                        nav.navigate(Screen.Create)
                    },
                    onSelectAnimal = { animal: AnimalEv ->
                        nav.selectedAnimal = animal
                        nav.detailReturnScreen = Screen.List
                        models.animalDetailViewModel.setAnimal(animal, lectureSeule = false)
                        nav.navigate(Screen.Detail)
                    },
                    onEditAnimal = { animal: AnimalEv ->
                        nav.selectedAnimal = animal
                        models.createAnimalViewModel.ouvrirAnimal(animal)
                        nav.isEditing = true
                        nav.navigate(Screen.Create)
                    },
                    onShowFoodList = { nav.navigate(Screen.FoodList) },
                    onShowCalculationTabs = { nav.navigate(Screen.CalculationTabs) },
                    examSession = examSession,
                    // Import rapide : lien jsonbin ou QR code, indisponibles dans la version web
                    importRapide = !fr.vetbrain.vetnutri_mp.LocalModeEnLigne.current,
                    modifier = Modifier.fillMaxWidth().weight(1f)
                )
            }
            }
        }

        Screen.Create -> {
            Column(modifier = Modifier.fillMaxSize()) {
                TopBar(
                    title = if (nav.isEditing) translate("animal.modifierTitre") else translate("animal.ajouterTitre"),
                    onBackClick = {
                        nav.isEditing = false
                        nav.selectedAnimal = null
                        nav.navigate(Screen.List)
                    },
                    onSettingsClick = { nav.ouvrirParametres() }
                )
                CreateAnimalView(
                    viewModel = models.createAnimalViewModel,
                    onNavigateBack = {
                        nav.isEditing = false
                        nav.selectedAnimal = null
                        nav.navigate(Screen.List)
                    },
                    onAnimalCreated = { animal ->
                        nav.isEditing = false
                        nav.selectedAnimal = animal
                        nav.detailReturnScreen = Screen.List
                        models.animalDetailViewModel.setAnimal(animal, lectureSeule = false)
                        nav.navigate(Screen.Detail)
                    },
                    isEditing = nav.isEditing,
                    examSession = examSession,
                    modifier = Modifier.fillMaxWidth().weight(1f)
                )
            }
        }

        Screen.Detail -> {
            Column(modifier = Modifier.fillMaxSize()) {
                AnimalDetailView(
                    viewModel = models.animalDetailViewModel,
                    settingsViewModel = models.settingsViewModel,
                    onNavigateBack = {
                        val retour = nav.detailReturnScreen
                        nav.detailReturnScreen = Screen.List
                        if (retour == Screen.CasEnvoyes) {
                            // Cas refermé : sa fiche de lecture quitte la base du compte
                            models.casViewModel.fermer()
                            models.examGradingViewModel.retirerFichesDeLecture { models.animalListViewModel.loadAnimals() }
                        }
                        nav.navigate(retour)
                    },
                    onOpenSettings = { nav.ouvrirParametres() },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    equationRepository = repos.equationRepository,
                    recipeRepository = repos.recipeRepository,
                    conseilRepository = repos.conseilRepository,
                    isExamMode = examSession != null,
                    previsionPoidsViewModel = models.previsionPoidsViewModel,
                    casViewModel = models.casViewModel
                )
            }
        }

        Screen.FoodList -> {
            FoodListView(
                viewModel = models.foodListViewModel,
                onNavigateBack = { nav.navigate(Screen.List) },
                onOpenSettings = { nav.ouvrirParametres() },
                onEditFood = { foodUuid ->
                    nav.selectedFoodUuid = foodUuid
                    nav.navigate(Screen.FoodEdit)
                },
                onCreateFood = {
                    nav.selectedFoodUuid = null
                    nav.navigate(Screen.FoodEdit)
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.FoodEdit -> {
            FoodEditView(
                viewModel = models.foodEditViewModel,
                onNavigateBack = {
                    nav.selectedFoodUuid = null
                    nav.navigate(Screen.FoodList)
                },
                onNavigateToSettings = { nav.ouvrirParametres() },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.CalculationTabs -> {
            CalculationTabsView(
                equationViewModel = models.equationViewModel,
                biblioRefViewModel = models.biblioRefViewModel,
                referenceEvViewModel = models.referenceEvViewModel,
                conseilRepository = repos.conseilRepository,
                onNavigateBack = { nav.navigate(Screen.List) },
                onEditReferenceEv = { referenceEvId ->
                    nav.selectedReferenceEvId = referenceEvId
                    nav.navigate(Screen.NewReferenceEvEdit)
                },
                onCreateReferenceEv = {
                    nav.selectedReferenceEvId = null
                    nav.navigate(Screen.NewReferenceEvEdit)
                },
                onBulkEditReferences = { ids ->
                    nav.selectedReferenceIdsForBulk = ids
                    models.bulkReferenceEditorViewModel.loadReferences(ids)
                    models.bulkReferenceEditorViewModel.loadAvailableBiblioRefs()
                    nav.navigate(Screen.BulkReferenceEditor)
                },
                onEditConseil = { conseilId ->
                    nav.selectedConseilId = conseilId
                    nav.navigate(Screen.ConseilEdit)
                },
                onCreateConseil = {
                    nav.selectedConseilId = null
                    nav.navigate(Screen.ConseilEdit)
                },
                selectedTab = nav.selectedCalculationTab,
                onTabChanged = { nav.selectedCalculationTab = it },
                modifier = Modifier.fillMaxSize(),
                isExamMode = examSession != null,
                biblioRefRepository = repos.biblioRefRepository,
                equationRepository = repos.equationRepository,
                referenceEvRepository = repos.referenceRepository,
                platformDispatcher = repos.platformDispatcher
            )
        }

        Screen.BiblioRefList -> {
            BiblioRefListView(
                viewModel = models.biblioRefViewModel,
                onEditBiblioRef = { biblioRefId ->
                    nav.selectedBiblioRefId = biblioRefId
                    nav.navigate(Screen.BiblioRefEdit)
                },
                onCreateBiblioRef = {
                    nav.selectedBiblioRefId = null
                    nav.navigate(Screen.BiblioRefEdit)
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.BiblioRefEdit -> {
            BiblioRefEditView(
                viewModel = models.biblioRefViewModel,
                biblioRefId = nav.selectedBiblioRefId,
                onNavigateBack = {
                    nav.selectedBiblioRefId = null
                    nav.navigate(Screen.BiblioRefList)
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.EquationList -> {
            EquationListView(
                viewModel = models.equationViewModel,
                onEditEquation = { equationId ->
                    nav.selectedEquationId = equationId
                    models.equationViewModel.clearOperationMessage()
                    nav.navigate(Screen.EquationEdit)
                },
                onCreateEquation = {
                    nav.selectedEquationId = null
                    models.equationViewModel.clearOperationMessage()
                    nav.navigate(Screen.EquationEdit)
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.EquationEdit -> {
            EquationEditView(
                viewModel = models.equationViewModel,
                equationId = nav.selectedEquationId,
                onNavigateBack = {
                    nav.selectedEquationId = null
                    nav.navigate(Screen.EquationList)
                },
                modifier = Modifier.fillMaxSize()
            )
        }


        Screen.ReferenceEvList -> {
            NutrientRequirementView(
                viewModel = models.referenceEvViewModel,
                onEditReference = { referenceEvId ->
                    nav.selectedReferenceEvId = referenceEvId
                    nav.navigate(Screen.NewReferenceEvEdit)
                },
                onCreateReference = {
                    nav.selectedReferenceEvId = null
                    nav.navigate(Screen.NewReferenceEvEdit)
                },
                onEditNutrients = { referenceEvId ->
                    nav.selectedReferenceEvId = referenceEvId
                    nav.navigate(Screen.ReferenceEvNutrient)
                },
                onBulkEdit = { ids ->
                    nav.selectedReferenceIdsForBulk = ids
                    models.bulkReferenceEditorViewModel.loadReferences(ids)
                    models.bulkReferenceEditorViewModel.loadAvailableBiblioRefs()
                    nav.navigate(Screen.BulkReferenceEditor)
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.ReferenceEvNutrient -> {
            ReferenceEvNutrientView(
                referenceEvViewModel = models.referenceEvViewModel,
                biblioRefRepository = repos.biblioRefRepository,
                referenceEvRepository = repos.referenceRepository,
                platformDispatcher = repos.platformDispatcher,
                referenceEvId = nav.selectedReferenceEvId ?: "",
                onNavigateBack = { nav.navigate(Screen.EquationList) },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.BulkReferenceEditor -> {
            BulkReferenceEditorView(
                viewModel = models.bulkReferenceEditorViewModel,
                onNavigateBack = {
                    nav.selectedCalculationTab = 2
                    nav.navigate(Screen.CalculationTabs)
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.ReferenceEvTabs -> {
            NewReferenceEvEditView(
                viewModel = models.newReferenceEvViewModel,
                referenceId = nav.selectedReferenceEvId,
                onNavigateBack = { nav.navigate(Screen.ReferenceEvList) },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.NewReferenceEvEdit -> {
            NewReferenceEvEditView(
                viewModel = models.newReferenceEvViewModel,
                referenceId = nav.selectedReferenceEvId,
                onNavigateBack = {
                    nav.selectedReferenceEvId = null
                    nav.selectedCalculationTab = 2
                    nav.navigate(Screen.CalculationTabs)
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.ConseilEdit -> {
            val conseilScope = rememberCoroutineScope()
            val conseilsViewModel = remember(repos.conseilRepository) {
                ConseilsViewModel(repos.conseilRepository, conseilScope)
            }
            ConseilEditView(
                viewModel = conseilsViewModel,
                conseilId = nav.selectedConseilId,
                onNavigateBack = {
                    nav.selectedConseilId = null
                    nav.navigate(Screen.CalculationTabs)
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.Settings -> {
            // Retour à l'écran d'origine ; la fiche animal est relue (préférences ou données changées)
            val quitterParametres: () -> Unit = {
                val retour = nav.retourParametres
                nav.retourParametres = Screen.List
                if (retour == Screen.Detail) {
                    models.animalDetailViewModel.relireAnimal(
                        onAbsent = { nav.navigate(Screen.List) },
                        onPret = { nav.navigate(Screen.Detail) }
                    )
                } else {
                    nav.navigate(retour)
                }
            }
            Scaffold(
                topBar = {
                    TopBarSimple(
                        title = translate("settings.title"),
                        onNavigateBack = quitterParametres
                    )
                }
            ) { paddingValues ->
                androidx.compose.runtime.CompositionLocalProvider(
                    fr.vetbrain.vetnutri_mp.View.LocalOuvrirAdministrationSite provides { nav.navigate(Screen.AdministrationSite) }
                ) {
                SettingsView(
                    viewModel = models.settingsViewModel,
                    importViewModel = models.importViewModel,
                    onImportAnimals = { models.importViewModel.importAnimalsFromFileUI() },
                    onBack = quitterParametres,
                    onAnimalListRefresh = { models.animalListViewModel.loadAnimals() },
                    onFoodListRefresh = {},
                    modifier = Modifier.padding(paddingValues),
                    onSpeciesClick = { species ->
                        nav.selectedSpecies = species
                        nav.navigate(Screen.SpeciesPreferences)
                    },
                    onBackupClick = { nav.navigate(Screen.BackupRestore) },
                    onLegacyMigrationClick = { nav.navigate(Screen.LegacyMigration) },
                    onBulkBiblioClick = { nav.navigate(Screen.BulkAddBiblioToFoods) },
                    isExamMode = examSession != null,
                    ongletInitial = nav.ongletParametres
                )
                androidx.compose.runtime.LaunchedEffect(Unit) { nav.ongletParametres = 0 }
                }
            }
        }

        Screen.BulkAddBiblioToFoods -> {
            BulkAddBiblioToFoodsView(
                viewModel = models.bulkAddBiblioToFoodsViewModel,
                onNavigateBack = { nav.navigate(Screen.Settings) },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.SpeciesPreferences -> {
            val species = nav.selectedSpecies
            if (species != null) {
                Scaffold(
                    topBar = {
                        TopBarSimple(
                            title = "${"preferences.title".translate()} ${species.translateEnum()}",
                            onNavigateBack = { nav.navigate(Screen.Settings) }
                        )
                    }
                ) { paddingValues ->
                    fr.vetbrain.vetnutri_mp.View.SpeciesPreferencesView(
                        species = species,
                        settingsViewModel = models.settingsViewModel,
                        modifier = Modifier.padding(paddingValues)
                    )
                }
            } else {
                nav.navigate(Screen.Settings)
            }
        }

        Screen.MultiRation -> {
            MultiRationExplorerView(
                viewModel = models.multiRationViewModel,
                onNavigateBack = { nav.navigate(Screen.List) },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.Fabrication -> {
            FabricationAlimentView(
                viewModel = models.fabricationAlimentViewModel,
                exploration = models.multiRationViewModel.parametres.collectAsState().value,
                onVersExploration = { aliment ->
                    models.multiRationViewModel.ajouterAliment(fr.vetbrain.vetnutri_mp.Data.RoleExploration.ENERGIE, aliment)
                    nav.navigate(Screen.MultiRation)
                },
                onNavigateBack = { nav.navigate(Screen.List) },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.AdministrationSite -> {
            val synchronisation = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current
            val administrationViewModel = fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel(synchronisation) {
                fr.vetbrain.vetnutri_mp.ViewModel.AdministrationSiteViewModel({ synchronisation?.administration() }, apresPublication = { synchronisation?.synchroniserMaintenant() })
            }
            fr.vetbrain.vetnutri_mp.View.AdministrationSiteView(
                viewModel = administrationViewModel,
                onNavigateBack = { nav.navigate(Screen.Settings) }
            )
        }

        Screen.CasEnvoyes -> {
            val casViewModel = models.casViewModel
            // Lecteur (compte et espace) : les fiches importées d'un cas ont des identifiants propres
            val etatSync = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current?.etat?.collectAsState()?.value
            val lecteur = etatSync?.compte?.id?.let { "$it/${etatSync.espace?.id.orEmpty()}" }
            // Fiche de lecture restée d'un cas quitté autrement que par « Retour » (Paramètres…)
            androidx.compose.runtime.LaunchedEffect(Unit) {
                models.examGradingViewModel.retirerFichesDeLecture()
                casViewModel.chargerReglage()
            }
            val ecranCasListe by casViewModel.ecran.collectAsState()
            // Espace des cas reçus (choisi par le destinataire) : s'il n'est pas l'espace ouvert,
            // proposer d'y passer avant d'importer la fiche (lecture ou duplicata)
            val espaceCourant = etatSync?.espace
            val espaceVoulu = ecranCasListe.espaceDesCas?.let { id -> etatSync?.espacesDisponibles.orEmpty().firstOrNull { it.id == id } }
            var demandeEspace by remember { androidx.compose.runtime.mutableStateOf<Pair<fr.vetbrain.vetnutri_mp.Cas.CasEnvoye, () -> Unit>?>(null) }
            val dansLEspaceDesCas: (fr.vetbrain.vetnutri_mp.Cas.CasEnvoye, () -> Unit) -> Unit = { cas, action ->
                if (espaceVoulu != null && espaceCourant != null && espaceVoulu.id != espaceCourant.id) {
                    casViewModel.finOuverture()
                    demandeEspace = cas to action
                } else action()
            }
            val actionsWeb = fr.vetbrain.vetnutri_mp.LocalActionsCompteEnLigne.current
            demandeEspace?.let { (cas, action) ->
                val passer = actionsWeb?.onOuvrirCasDansEspace
                androidx.compose.material.AlertDialog(
                    onDismissRequest = { demandeEspace = null },
                    title = { androidx.compose.material.Text(translate("cas.espace.titre")) },
                    text = {
                        androidx.compose.foundation.layout.Column {
                            androidx.compose.material.Text(translate("cas.espace.demande", espaceVoulu?.name.orEmpty(), espaceCourant?.name.orEmpty()))
                            if (passer == null) androidx.compose.material.Text(translate("cas.espace.application", espaceVoulu?.name.orEmpty()))
                        }
                    },
                    confirmButton = {
                        if (passer != null && espaceVoulu != null) {
                            androidx.compose.material.TextButton(onClick = { demandeEspace = null; passer(espaceVoulu.id, cas.id, null) }) {
                                androidx.compose.material.Text(translate("cas.espace.passer", espaceVoulu.name))
                            }
                        } else {
                            androidx.compose.material.TextButton(onClick = { demandeEspace = null; action() }) { androidx.compose.material.Text(translate("cas.espace.ici")) }
                        }
                    },
                    dismissButton = {
                        if (passer != null) {
                            androidx.compose.material.TextButton(onClick = { demandeEspace = null; action() }) { androidx.compose.material.Text(translate("cas.espace.ici")) }
                        } else {
                            androidx.compose.material.TextButton(onClick = { demandeEspace = null }) { androidx.compose.material.Text(translate("general.cancel")) }
                        }
                    }
                )
            }
            // Déplacement d'un duplicata vers un autre espace du compte (version web seulement : une
            // application est liée à un seul espace). Copié à l'arrivée, puis retiré du départ.
            val espacesDArrivee = etatSync?.espacesDisponibles.orEmpty().filter { it.role != "lecture" && it.id != espaceCourant?.id }
            var aDeplacer by remember { androidx.compose.runtime.mutableStateOf<Pair<fr.vetbrain.vetnutri_mp.Cas.CasEnvoye, String>?>(null) }
            var versEspace by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
            var deplacementEnCours by remember { androidx.compose.runtime.mutableStateOf(false) }
            val deplacerDuplicata: ((fr.vetbrain.vetnutri_mp.Cas.CasEnvoye, String) -> Unit)? =
                    if (actionsWeb?.onOuvrirCasDansEspace == null || espacesDArrivee.isEmpty() || espaceCourant == null) null
                    else { cas, animalId -> versEspace = espacesDArrivee.firstOrNull { it.id == ecranCasListe.espaceDesCas }?.id ?: espacesDArrivee.first().id; aDeplacer = cas to animalId }
            aDeplacer?.let { (cas, animalId) ->
                val passer = actionsWeb?.onOuvrirCasDansEspace
                val depart = espaceCourant
                val arrivee = espacesDArrivee.firstOrNull { it.id == versEspace }
                val nomFiche = models.animalListViewModel.animals.value.firstOrNull { it.uuid == animalId }?.nom ?: cas.title
                androidx.compose.material.AlertDialog(
                    onDismissRequest = { if (!deplacementEnCours) aDeplacer = null },
                    title = { androidx.compose.material.Text(translate("cas.deplacer")) },
                    text = {
                        androidx.compose.foundation.layout.Column {
                            androidx.compose.material.Text(translate("cas.deplacer.aide", nomFiche, depart?.name.orEmpty()))
                            espacesDArrivee.forEach { e ->
                                androidx.compose.foundation.layout.Row(
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().clickable(enabled = !deplacementEnCours) { versEspace = e.id }
                                ) {
                                    androidx.compose.material.RadioButton(selected = versEspace == e.id, onClick = { versEspace = e.id }, enabled = !deplacementEnCours)
                                    androidx.compose.material.Text(e.name)
                                }
                            }
                        }
                    },
                    confirmButton = {
                        androidx.compose.material.TextButton(enabled = !deplacementEnCours && arrivee != null && passer != null && depart != null, onClick = {
                            if (arrivee == null || passer == null || depart == null) return@TextButton
                            deplacementEnCours = true
                            models.examGradingViewModel.exporterFiche(animalId, { animal ->
                                models.settingsViewModel.exportAnimalJson(animal, repos.equationRepository, repos.recipeRepository, repos.conseilRepository)
                            }) { animal, export, erreur ->
                                deplacementEnCours = false
                                aDeplacer = null
                                val contenu = export?.let { fr.vetbrain.vetnutri_mp.Cas.contenuADeplacer(it, animalId) }
                                if (animal == null || contenu == null) {
                                    casViewModel.signaler(erreur ?: translate("cas.illisible"))
                                } else {
                                    passer(arrivee.id, cas.id, fr.vetbrain.vetnutri_mp.Cas.DeplacementFiche(
                                        casId = cas.id, contenu = contenu, nom = animal.nom, depuisEspace = depart.id, depuisNom = depart.name,
                                        versEspace = arrivee.id, versNom = arrivee.name, animalId = animalId, version = animal.versionEnLigne
                                    ))
                                }
                            }
                        }) { androidx.compose.material.Text(translate("cas.deplacer.confirmer", arrivee?.name.orEmpty())) }
                    },
                    dismissButton = {
                        androidx.compose.material.TextButton(enabled = !deplacementEnCours, onClick = { aDeplacer = null }) {
                            androidx.compose.material.Text(translate("general.cancel"))
                        }
                    }
                )
            }
            val montrerFiche: (String) -> Unit = { animalId ->
                casViewModel.rattacher(animalId)
                nav.detailReturnScreen = Screen.CasEnvoyes
                nav.navigate(Screen.Detail)
            }
            // Cas reçu (ou fiche d'origine absente de cette base) : fiche de lecture, en lecture seule
            val ouvrirFicheDeLecture: (fr.vetbrain.vetnutri_mp.Cas.CasEnvoye) -> Unit = { cas -> dansLEspaceDesCas(cas) {
                val contenu = cas.content
                if (contenu == null) {
                    casViewModel.signaler(fr.vetbrain.vetnutri_mp.Localization.translate("cas.illisible"))
                } else {
                    models.examGradingViewModel.importerCasRecu(cas.id, contenu, lecture = true, lecteur = lecteur) { animalId, erreur ->
                        if (animalId == null || erreur != null) {
                            casViewModel.signaler(erreur ?: fr.vetbrain.vetnutri_mp.Localization.translate("cas.illisible"))
                        } else {
                            models.animalDetailViewModel.openAnimalReadOnly(animalId, null) { montrerFiche(animalId) }
                        }
                    }
                }
            } }
            // Duplicatas des cas reçus déjà dans la base : « Ouvrir mon duplicata »
            val animauxDeLaBase by models.animalListViewModel.animals.collectAsState()
            val duplicatas = remember(animauxDeLaBase) { fr.vetbrain.vetnutri_mp.Cas.duplicatasDesCas(animauxDeLaBase.map { it.uuid }) }
            // Fiches de lecture restées dans la base (page fermée pendant la lecture) : retirées
            // (elles apparaissaient comme « Animal anonyme » dans la liste)
            val restees = remember(animauxDeLaBase, ecranCasListe.recus, ecranCasListe.envoyes) {
                fr.vetbrain.vetnutri_mp.Data.fichesDeLectureRestees(
                        animauxDeLaBase.map { it.uuid }, (ecranCasListe.recus + ecranCasListe.envoyes).map { it.id }.toSet(), lecteur
                )
            }
            androidx.compose.runtime.LaunchedEffect(restees) {
                if (restees.isNotEmpty()) models.examGradingViewModel.retirerAnimaux(restees) { models.animalListViewModel.loadAnimals() }
            }
            val ouvrirDuplicata: (String) -> Unit = { animalId ->
                models.animalDetailViewModel.openAnimalIfPresent(animalId, onAbsent = { casViewModel.finOuverture() }) {
                    casViewModel.finOuverture()
                    nav.detailReturnScreen = Screen.CasEnvoyes
                    nav.navigate(Screen.Detail)
                }
            }
            // Le cas s'ouvre dans la fiche animal habituelle, entière. L'auteur et un co-auteur
            // (collègue du même espace) retrouvent la fiche d'origine (modifiable) avec les
            // commentaires ; un destinataire lit une fiche de lecture importée le temps de la lecture.
            val ouvrirCas: (fr.vetbrain.vetnutri_mp.Cas.CasEnvoye) -> Unit = { cas ->
                val origine = cas.animalId?.takeIf { cas.mine || cas.coauthor }
                if (origine == null) {
                    ouvrirFicheDeLecture(cas)
                } else {
                    models.animalDetailViewModel.openAnimalIfPresent(origine, onAbsent = { ouvrirFicheDeLecture(cas) }) {
                        montrerFiche(origine)
                    }
                }
            }
            // Arrivée dans un autre espace pour un cas : ouvert dès qu'il est dans la liste, ou son
            // duplicata importé (déplacement) puis retiré de l'espace de départ
            val scopeCas = rememberCoroutineScope()
            androidx.compose.runtime.LaunchedEffect(ecranCasListe.aOuvrir, ecranCasListe.recus) {
                val arrivee = ecranCasListe.aOuvrir ?: return@LaunchedEffect
                val cas = ecranCasListe.recus.firstOrNull { it.id == arrivee.casId } ?: return@LaunchedEffect
                casViewModel.demanderOuverture(null)
                val d = arrivee.deplacement ?: return@LaunchedEffect run { casViewModel.ouvrir(cas, ouvrirCas) }
                models.examGradingViewModel.importerCasRecu(cas.id, d.contenu, lecteur = lecteur, deplacement = true) { animalId, erreur ->
                    if (animalId == null || erreur != null) {
                        // Rien n'est retiré au départ : la fiche y reste
                        casViewModel.signaler(translate("cas.deplacer.echec", erreur ?: translate("cas.illisible"), d.depuisNom))
                    } else {
                        models.animalListViewModel.loadAnimals()
                        scopeCas.launch {
                            val raison = actionsWeb?.retirerFicheDeDepart?.invoke(d)
                            casViewModel.informer(raison ?: translate("cas.deplacer.fait", d.nom, d.versNom))
                        }
                    }
                }
            }
            androidx.compose.runtime.CompositionLocalProvider(fr.vetbrain.vetnutri_mp.View.LocalDeplacerDuplicata provides deplacerDuplicata) {
            fr.vetbrain.vetnutri_mp.View.CasView(
                viewModel = casViewModel,
                duplicatas = duplicatas,
                onOuvrirDuplicata = ouvrirDuplicata,
                onNavigateBack = { nav.navigate(Screen.List) },
                onSettings = { nav.ouvrirParametres() },
                onOuvrir = ouvrirCas,
                // Duplicata : fiche ordinaire du compte, visible dans la liste des animaux
                onDupliquer = { cas -> dansLEspaceDesCas(cas) {
                    val contenu = cas.content
                    if (contenu == null) {
                        casViewModel.duplique(fr.vetbrain.vetnutri_mp.Localization.translate("cas.illisible"))
                    } else {
                        // Duplicata nommé d'après le titre du cas (un animal anonymisé n'a pas de nom), puis ouvert
                        models.examGradingViewModel.importerCasRecu(cas.id, contenu, titre = cas.title, lecteur = lecteur) { animalId, erreur ->
                            if (erreur == null) models.animalListViewModel.loadAnimals()
                            casViewModel.duplique(erreur)
                            if (erreur == null && animalId != null) ouvrirDuplicata(animalId)
                        }
                    }
                } }
            )
            }
        }

        Screen.ExamensEnLigne -> {
            val synchronisation = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current
            val examensViewModel = fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel(synchronisation) {
                fr.vetbrain.vetnutri_mp.ViewModel.ExamensEnLigneViewModel({ synchronisation?.examens() })
            }
            val ouvrirNotation: (String, String) -> Unit = { examCode, exerciseCode ->
                models.examGradingViewModel.choisirExamen(examCode, exerciseCode)
                models.examGradingViewModel.choisirEtape(0)
                nav.navigate(Screen.CrossAnalysisGrading)
            }
            if (synchronisation != null) {
                fr.vetbrain.vetnutri_mp.View.OrganisationView(
                    synchronisation = synchronisation,
                    examensViewModel = examensViewModel,
                    onNavigateBack = { nav.navigate(Screen.List) },
                    onOuvrirNotation = ouvrirNotation
                )
            } else {
                ExamensEnLigneView(
                    viewModel = examensViewModel,
                    onNavigateBack = { nav.navigate(Screen.List) },
                    onOuvrirNotation = ouvrirNotation
                )
            }
        }

        Screen.CrossAnalysis -> {
            CrossConsultationAnalysisView(
                viewModel = models.crossAnalysisViewModel,
                onNavigateBack = { nav.navigate(Screen.List) },
                onOpenResults = { nav.navigate(Screen.CrossAnalysisResults) },
                onOpenGrading = { nav.navigate(Screen.CrossAnalysisGrading) },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.CrossAnalysisGrading -> {
            CrossConsultationGradingView(
                analysisViewModel = models.crossAnalysisViewModel,
                gradingViewModel = models.examGradingViewModel,
                onNavigateBack = { nav.navigate(Screen.CrossAnalysis) },
                // Copie en lecture seule ; le retour de la fiche ramène à la notation, dans l'état laissé
                onOpenCopie = { animalId, consultationId ->
                    models.animalDetailViewModel.openAnimalReadOnly(animalId, consultationId) {
                        nav.detailReturnScreen = Screen.CrossAnalysisGrading
                        nav.navigate(Screen.Detail)
                    }
                }
            )
        }

        Screen.CrossAnalysisResults -> {
            CrossConsultationResultsView(
                viewModel = models.crossAnalysisViewModel,
                onNavigateBack = { nav.navigate(Screen.CrossAnalysis) },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.BackupRestore -> {
            val backupVm = models.backupRestoreViewModel
            if (backupVm != null) {
                BackupRestoreView(
                    viewModel = backupVm,
                    onBack = { nav.navigate(Screen.Settings) }
                )
            } else {
                nav.navigate(Screen.Settings)
            }
        }

        Screen.LegacyMigration -> {
            LegacyMigrationView(
                viewModel = models.legacyMigrationViewModel,
                onNavigateBack = { nav.navigate(Screen.Settings) },
                modifier = Modifier.fillMaxSize()
            )
        }

        Screen.TestYellowBox -> {
            Box(modifier = Modifier.fillMaxSize().background(Color.Yellow)) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        translate("auto.navigation.appnavhost.test_boate_jaune_ceci_est_un_test_de_visibilita"),
                        style = MaterialTheme.typography.h4,
                        color = Color.Red,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(24.dp)
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(
                        onClick = { nav.navigate(Screen.List) },
                        colors = ButtonDefaults.buttonColors(backgroundColor = Color.Blue)
                    ) { Text(translate("auto.navigation.appnavhost.retour_a_la_liste"), color = Color.White) }
                }
            }
        }
    }
}

