package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Localization.deuxPoints
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.*
import androidx.compose.material.DrawerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.LocalOutilDocuments
import fr.vetbrain.vetnutri_mp.Components.RetourSysteme
import fr.vetbrain.vetnutri_mp.Components.RichTextEditor
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.rationsDeLOrdonnance
import fr.vetbrain.vetnutri_mp.Export.DocumentType
import fr.vetbrain.vetnutri_mp.Export.ExportData
import fr.vetbrain.vetnutri_mp.Export.HtmlDocumentBuilder
import fr.vetbrain.vetnutri_mp.Export.HtmlPreviewDialog
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.AnimalDetail
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Animal
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Chart
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.General
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Settings
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Repository.RecipeRepository
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Utils.copyToClipboardComposable
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalDetailSection
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalDetailViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SettingsViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import fr.vetbrain.vetnutri_mp.Components.ShareLinkDialog
import fr.vetbrain.vetnutri_mp.Components.IconButtonWithTooltip
import fr.vetbrain.vetnutri_mp.Components.AnonymizationDialog

typealias RecipeRepo = fr.vetbrain.vetnutri_mp.Repository.RecipeRepository

/**
 * Vue principale pour afficher les détails d'un animal
 *
 * @param viewModel ViewModel contenant les données de l'animal
 * @param settingsViewModel ViewModel pour les paramètres
 * @param onNavigateBack Action à exécuter pour revenir à l'écran précédent
 * @param onOpenSettings Action à exécuter pour ouvrir les paramètres
 * @param modifier Modificateur optionnel pour personnaliser l'apparence
 */
@Composable
fun AnimalDetailView(
        viewModel: AnimalDetailViewModel,
        settingsViewModel: SettingsViewModel,
        onNavigateBack: () -> Unit,
        onOpenSettings: () -> Unit = {},
        modifier: Modifier = Modifier,
        equationRepository: EquationRepository,
        recipeRepository: RecipeRepository,
        conseilRepository: fr.vetbrain.vetnutri_mp.Repository.ConseilRepository,
        isExamMode: Boolean = false,
        previsionPoidsViewModel: fr.vetbrain.vetnutri_mp.ViewModel.PrevisionPoidsViewModel? = null,
        // Cas envoyés pour avis : envoi, cas ouvert dans cette fiche et ses commentaires
        casViewModel: fr.vetbrain.vetnutri_mp.ViewModel.CasViewModel? = null
) {
        val animal by viewModel.animal.collectAsState()
        val currentSection by viewModel.currentSection.collectAsState()
        val showFullScreenEdit by viewModel.showFullScreenEdit.collectAsState()
        val selectedConsultation by viewModel.selectedConsultation.collectAsState()
        var showConsultationDetail by remember { mutableStateOf(false) }
        val lectureSeule by viewModel.lectureSeule.collectAsState()

        // État du drawer pour les écrans étroits
        val drawerState = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()

        // État pour les messages Snackbar
        val snackbarHostState = remember { SnackbarHostState() }

        // Cas vivants tirés de cette fiche : elle leur est renvoyée telle qu'elle est maintenant
        val synchronisationCas = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current
        val actualiserCasVivants: () -> Unit = {
                val fiche = viewModel.animal.value
                if (casViewModel != null && fiche != null && !viewModel.lectureSeule.value) {
                        casViewModel.actualiserCasVivants(fiche.uuid) {
                                exporterFicheAJour(synchronisationCas, viewModel, settingsViewModel, equationRepository, recipeRepository, conseilRepository, false, fiche)
                        }
                }
        }

        // Une consultation en cours d'édition s'enregistre d'elle-même quand son éditeur est quitté
        // (ConsultationFullScreenEditView) : l'enregistrer aussi d'ici écraserait la saisie par la
        // consultation telle qu'elle était à l'ouverture
        val handleNavigateBack: () -> Unit = {
                actualiserCasVivants()
                onNavigateBack()
        }

        // Options du menu
        val menuOptions =
                listOf(
                        MenuOption(
                                section = AnimalDetailSection.IDENTIFICATION,
                                title = translate(AnimalDetail.IDENTIFICATION),
                                icon = Icons.Default.Person
                        ),
                        MenuOption(
                                section = AnimalDetailSection.CONSULTATIONS,
                                title = translate(AnimalDetail.CONSULTATIONS),
                                icon = Icons.AutoMirrored.Filled.EventNote
                        ),
                        MenuOption(
                                section = AnimalDetailSection.RATIONS,
                                title = translate(AnimalDetail.RATIONS),
                                icon = Icons.AutoMirrored.Filled.List
                        ),
                        MenuOption(
                                section = AnimalDetailSection.GRAPHIQUE,
                                title = translate(AnimalDetail.GRAPH),
                                icon = Icons.AutoMirrored.Filled.ShowChart
                        ),
                        MenuOption(
                                section = AnimalDetailSection.GRAPHIQUE_ALIMENTS,
                                title = translate(AnimalDetail.FOOD_GRAPH),
                                icon = Icons.Default.BarChart
                        ),
                        MenuOption(
                                section = AnimalDetailSection.EXPORT,
                                title = translate(AnimalDetail.EXPORT),
                                icon = Icons.Default.Description
                        )
                )

        var showDeleteConfirmation by remember { mutableStateOf(false) }
        var isEditing by remember { mutableStateOf(false) }

        animal?.let { animalDetails ->
                // Utiliser BoxWithConstraints pour déterminer si l'écran est large
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        // Cas ouvert dans cette fiche : bandeau et commentaires, à côté sur un écran large
                        val ecranCas = casViewModel?.ecran?.collectAsState()?.value
                        val casAffiche = ecranCas?.ouvert?.takeIf { ecranCas.animalOuvert == animalDetails.uuid }
                        // Commentaires ouverts d'office seulement s'ils tiennent à côté de la fiche
                        var panneauCas by remember(casAffiche?.id) { mutableStateOf(casAffiche != null && maxWidth >= 960.dp) }
                        val largeurPanneauCas = 360.dp
                        val panneauACote = casAffiche != null && panneauCas &&
                                maxWidth >= AppSizes.breakpointCompact + largeurPanneauCas
                        val isWideScreen = maxWidth - (if (panneauACote) largeurPanneauCas else 0.dp) > AppSizes.breakpointWideScreen
                        val rationDuCas by viewModel.selectedRation.collectAsState()
                        val panneauDuCas: @Composable (Modifier) -> Unit = { modifierPanneau ->
                                if (casViewModel != null && ecranCas != null && casAffiche != null) {
                                        PanneauCommentairesCas(
                                                ecran = ecranCas, cas = casAffiche, viewModel = casViewModel, animal = animalDetails,
                                                consultation = selectedConsultation, ration = rationDuCas,
                                                onAfficher = { consultation, rationId -> viewModel.selectConsultation(consultation, rationId) },
                                                modifier = modifierPanneau
                                        )
                                }
                        }

                        // Écran large : menu en barre latérale ; écran étroit : menu en tiroir
                        Column(Modifier.fillMaxSize()) {
                        if (lectureSeule) BandeauLectureSeule(casRecu = casAffiche != null)
                        if (ecranCas != null && casAffiche != null) {
                                BandeauCas(
                                        ecran = ecranCas, cas = casAffiche, panneauOuvert = panneauCas,
                                        onPanneau = { panneauCas = !panneauCas },
                                        // Cas vivant : renvoyé maintenant ; cas figé : nouvelle version dans le même fil
                                        onActualiser = if (!casAffiche.mine || lectureSeule || casViewModel == null) null
                                                else if (casAffiche.live) actualiserCasVivants
                                                else ({
                                                        viewModel.animal.value?.let { fiche ->
                                                                casViewModel.mettreAJourCas(casAffiche, fiche.uuid) {
                                                                        exporterFicheAJour(synchronisationCas, viewModel, settingsViewModel, equationRepository, recipeRepository, conseilRepository, false, fiche)
                                                                }
                                                        }
                                                        Unit
                                                })
                                )
                        }
                        Row(Modifier.weight(1f)) {
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                        // Fiche d'un cas : qui a fait chaque consultation, joint au cas par son auteur
                        val auteursCas = remember(casAffiche?.content) { fr.vetbrain.vetnutri_mp.Data.auteursDuCas(casAffiche?.content) }
                        androidx.compose.runtime.CompositionLocalProvider(LocalAuteursDuCas provides auteursCas) {
                        AnimalDetailLayout(
                                isWideScreen = isWideScreen,
                                drawerState = drawerState,
                                animalDetails = animalDetails,
                                currentSection = currentSection,
                                menuOptions = menuOptions,
                                onNavigateBack = handleNavigateBack,
                                onOpenSettings = onOpenSettings,
                                viewModel = viewModel,
                                settingsViewModel = settingsViewModel,
                                isEditing = isEditing,
                                // Lecture seule : ni modification de l'identification, ni suppression
                                onIsEditingChange = { if (!lectureSeule) isEditing = it },
                                onShowDeleteConfirmation = { if (!lectureSeule) showDeleteConfirmation = true },
                                showConsultationDetail = showConsultationDetail,
                                onShowConsultationDetail = { showConsultationDetail = it },
                                equationRepository = equationRepository,
                                recipeRepository = recipeRepository,
                                conseilRepository = conseilRepository,
                                isExamMode = isExamMode,
                                previsionPoidsViewModel = previsionPoidsViewModel,
                                casViewModel = casViewModel,
                                casRecuOuvert = casAffiche != null && lectureSeule
                        )
                        }
                        }
                        if (panneauACote) {
                                androidx.compose.material.Surface(elevation = 2.dp, modifier = Modifier.width(largeurPanneauCas).fillMaxHeight()) {
                                        panneauDuCas(Modifier.fillMaxSize())
                                }
                        }
                        }
                        }
                        // Écran étroit : les commentaires s'ouvrent par-dessus la fiche
                        if (casAffiche != null && panneauCas && !panneauACote) {
                                androidx.compose.ui.window.Dialog(onDismissRequest = { panneauCas = false }) {
                                        androidx.compose.material.Surface(shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
                                                Column {
                                                        Box(Modifier.weight(1f)) { panneauDuCas(Modifier.fillMaxSize()) }
                                                        TextButton(onClick = { panneauCas = false }, modifier = Modifier.align(Alignment.End)) {
                                                                Text(translate("examens.fermer"))
                                                        }
                                                }
                                        }
                                }
                        }

                        // Boîte de dialogue de confirmation de suppression
                        if (showDeleteConfirmation) {
                                ConfirmDialog(
                                        title = translate(General.CONFIRM_DELETE),
                                        message = translate(AnimalDetail.DELETE_CONFIRM_MESSAGE),
                                        onConfirm = {
                                                // Sauvegarder automatiquement si une édition est en
                                                // cours
                                                val currentConsultation = selectedConsultation
                                                if (showFullScreenEdit &&
                                                                currentConsultation != null
                                                ) {
                                                        scope.launch {
                                                                viewModel.saveFromFullScreen(
                                                                        currentConsultation
                                                                )
                                                                // Puis supprimer l'animal
                                                                val success =
                                                                        viewModel.deleteAnimal()
                                                                if (success) {
                                                                        onNavigateBack()
                                                                }
                                                                showDeleteConfirmation = false
                                                        }
                                                } else {
                                                        // Appeler la fonction de suppression du
                                                        // ViewModel
                                                        val success = viewModel.deleteAnimal()
                                                        if (success) {
                                                                // Naviguer vers la liste des
                                                                // animaux
                                                                onNavigateBack()
                                                        }
                                                        showDeleteConfirmation = false
                                                }
                                        },
                                        onDismiss = { showDeleteConfirmation = false }
                                )
                        }
                }
        }
}

/**
 * Bandeau d'une fiche ouverte en lecture seule : copie d'examen (le bouton Retour du menu ramène
 * à la notation) ou cas reçu pour avis ([casRecu] : il ramène aux cas).
 */
@Composable
private fun BandeauLectureSeule(casRecu: Boolean = false) {
        Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                        .background(Color(0xFF8A6D1B).copy(alpha = 0.10f))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF8A6D1B), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(translate(if (casRecu) "cas.lectureSeule" else "lectureSeule.bandeau"), color = Color(0xFF8A6D1B), fontSize = 13.sp, modifier = Modifier.weight(1f))
        }
}

/**
 * Fiche animal : menu des sections et contenu de la section courante. Écran large : menu en
 * barre latérale permanente ; écran étroit : même menu dans un tiroir ouvert par un bouton d'en-tête.
 */
@Composable
private fun AnimalDetailLayout(
        isWideScreen: Boolean,
        drawerState: DrawerState,
        animalDetails: AnimalEv,
        currentSection: AnimalDetailSection,
        menuOptions: List<MenuOption>,
        onNavigateBack: () -> Unit,
        onOpenSettings: () -> Unit,
        viewModel: AnimalDetailViewModel,
        settingsViewModel: SettingsViewModel,
        isEditing: Boolean,
        onIsEditingChange: (Boolean) -> Unit,
        onShowDeleteConfirmation: () -> Unit,
        showConsultationDetail: Boolean,
        onShowConsultationDetail: (Boolean) -> Unit,
        equationRepository: EquationRepository,
        recipeRepository: RecipeRepository,
        conseilRepository: fr.vetbrain.vetnutri_mp.Repository.ConseilRepository,
        isExamMode: Boolean = false,
        previsionPoidsViewModel: fr.vetbrain.vetnutri_mp.ViewModel.PrevisionPoidsViewModel? = null,
        casViewModel: fr.vetbrain.vetnutri_mp.ViewModel.CasViewModel? = null,
        // Cas reçu ouvert en lecture seule : le bouton Retour ramène aux cas
        casRecuOuvert: Boolean = false
) {
        // Retour du système : comme « Retour » du menu, sauf si une partie de la fiche est ouverte par-dessus
        RetourSysteme(onNavigateBack)

        // Scope pour les coroutines
        val scope = rememberCoroutineScope()
        
        // État pour les messages Snackbar
        val snackbarHostState = remember { SnackbarHostState() }
        
        // Un message remplace le précédent, sans toucher à celui qui propose d'annuler
        var messageEnCours by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        val afficherMessage: (String) -> Unit = { message ->
                messageEnCours?.cancel()
                messageEnCours = scope.launch { snackbarHostState.showSnackbar(message) }
        }
        val annulation by viewModel.annulationRation.collectAsState()
        LaunchedEffect(annulation, currentSection) {
                val modification = annulation ?: return@LaunchedEffect
                if (currentSection != AnimalDetailSection.RATIONS) {
                        viewModel.oublierAnnulation(modification)
                        return@LaunchedEffect
                }
                messageEnCours?.cancel()
                val resultat = snackbarHostState.showSnackbar(
                        message = modification.alimentRetire?.let { translate("rations.alimentRetire", it) }
                                ?: modification.recetteAjoutee?.let { translate("rations.recetteAjoutee", it) }
                                ?: translate("rations.quantitesAjustees"),
                        actionLabel = translate(fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.General.CANCEL),
                        duration = SnackbarDuration.Long
                )
                if (resultat == SnackbarResult.ActionPerformed) viewModel.annulerModification(modification)
                else viewModel.oublierAnnulation(modification)
        }

        // État pour le partage en ligne
        var shareLink by remember { mutableStateOf<fr.vetbrain.vetnutri_mp.Service.ShareLink?>(null) }
        var showShareDialog by remember { mutableStateOf(false) }
        var showAnonymizationDialog by remember { mutableStateOf(false) }
        // Examens en ligne : « Rendre ma copie » (compte connecté seulement)
        var showRendreCopie by remember { mutableStateOf(false) }
        var showEnvoyerCas by remember { mutableStateOf(false) }
        val synchronisationExamens = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current
        val sessionExamens = synchronisationExamens?.etat?.collectAsState()?.value?.sessionOuverte == true
        val lectureSeuleExamens by viewModel.lectureSeule.collectAsState()
        // « Rendre ma copie » : seulement pour un compte inscrit comme étudiant dans une école
        var etudiantInscrit by remember { mutableStateOf(false) }
        LaunchedEffect(synchronisationExamens, sessionExamens) {
                etudiantInscrit = sessionExamens && try {
                        synchronisationExamens?.examens()?.ecolesEtudiant()?.isNotEmpty() == true
                } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        fr.vetbrain.vetnutri_mp.Utils.AppLog.d("AnimalDetailView", "Écoles de l'étudiant non lues : ${e.message}")
                        false
                }
        }
        // Cas reçu en lecture seule (choix de l'auteur) : ni export ni partage de la fiche
        val casSansExport = casRecuOuvert && casViewModel?.ecran?.collectAsState()?.value?.ouvert?.readOnly == true
        val consultationExamens by viewModel.selectedConsultation.collectAsState()
        val shareLauncher = fr.vetbrain.vetnutri_mp.Utils.rememberShareLauncher()
        
        // État pour l'éditeur de texte enrichi
        var currentHtmlContent by remember {
                mutableStateOf(fr.vetbrain.vetnutri_mp.Export.RichTextContent())
        }
        var showRichTextEditor by remember { mutableStateOf(false) }

        // État pour les conseils personnalisés (sauvegardés)
        var availableConseils by remember {
                mutableStateOf<List<fr.vetbrain.vetnutri_mp.Export.HtmlSection>>(emptyList())
        }
        // État pour les sections HTML créées localement (temporaires)
        var localHtmlSections by remember {
                mutableStateOf<List<fr.vetbrain.vetnutri_mp.Export.HtmlSection>>(emptyList())
        }
        var selectedConseils by remember {
                mutableStateOf<List<fr.vetbrain.vetnutri_mp.Export.HtmlSection>>(emptyList())
        }
        var isLoadingConseils by remember { mutableStateOf(true) }
        var showSearchDialog by remember { mutableStateOf(false) }
        var pendingCopyText by remember { mutableStateOf<String?>(null) }
        var anamneseText by remember { mutableStateOf("") }
        var examenCliniqueText by remember { mutableStateOf("") }
        var facteurNutritionnelClefText by remember { mutableStateOf("") }
        var additionalText by remember { mutableStateOf("") }
        var practitionerContact by remember { mutableStateOf(PractitionerContact()) }
        val selectedConsultation by viewModel.selectedConsultation.collectAsState()
        var selectedRationIdsForPrescription by remember(selectedConsultation?.uuid) {
                mutableStateOf(selectedConsultation?.rationsDeLOrdonnance() ?: emptySet())
        }
        var savePrescriptionJob by remember(selectedConsultation?.uuid) {
                mutableStateOf<Job?>(null)
        }

        fun schedulePrescriptionSave() {
                val consultation = selectedConsultation ?: return
                savePrescriptionJob?.cancel()
                savePrescriptionJob =
                        scope.launch {
                                delay(400)
                                val updatedConsultation =
                                        consultation.copy(
                                                prescriptionAnamnese = anamneseText,
                                                prescriptionExamenClinique = examenCliniqueText,
                                                prescriptionFacteurNutritionnelClef =
                                                        facteurNutritionnelClefText,
                                                prescriptionAdditionalText = additionalText,
                                                prescriptionSelectedConseilIds =
                                                        selectedConseils
                                                                .map { it.id }
                                                                .toMutableList(),
                                                prescriptionLocalHtmlSections =
                                                        localHtmlSections.toMutableList(),
                                                prescriptionSelectedRationIds =
                                                        selectedRationIdsForPrescription
                                                                .toMutableList()
                                        )
                                if (updatedConsultation != consultation) {
                                        viewModel.updateConsultation(updatedConsultation)
                                }
                        }
        }

        LaunchedEffect(selectedConsultation?.uuid) {
                val consultation = selectedConsultation
                if (consultation == null) {
                        anamneseText = ""
                        examenCliniqueText = ""
                        facteurNutritionnelClefText = ""
                        additionalText = ""
                        localHtmlSections = emptyList()
                        selectedConseils = emptyList()
                        selectedRationIdsForPrescription = emptySet()
                        return@LaunchedEffect
                }
                anamneseText = consultation.prescriptionAnamnese
                examenCliniqueText = consultation.prescriptionExamenClinique
                facteurNutritionnelClefText = consultation.prescriptionFacteurNutritionnelClef
                additionalText = consultation.prescriptionAdditionalText
                localHtmlSections = consultation.prescriptionLocalHtmlSections
                selectedRationIdsForPrescription = consultation.rationsDeLOrdonnance()
                val selectedConseilIds =
                        consultation.prescriptionSelectedConseilIds.toSet()
                selectedConseils =
                        if (selectedConseilIds.isEmpty()) {
                                emptyList()
                        } else {
                                availableConseils.filter { it.id in selectedConseilIds }
                        }
        }

        LaunchedEffect(availableConseils, selectedConsultation?.uuid) {
                val consultation = selectedConsultation ?: return@LaunchedEffect
                if (selectedConseils.isNotEmpty()) {
                        return@LaunchedEffect
                }
                if (consultation.prescriptionSelectedConseilIds.isEmpty()) {
                        return@LaunchedEffect
                }
                val selectedConseilIds =
                        consultation.prescriptionSelectedConseilIds.toSet()
                selectedConseils =
                        availableConseils.filter { it.id in selectedConseilIds }
        }
        // Charger les conseils personnalisés
        LaunchedEffect(Unit) {
                if (isExamMode) {
                        availableConseils = emptyList()
                        isLoadingConseils = false
                        return@LaunchedEffect
                }
                try {
                        val result = viewModel.getActiveAdvices()
                        if (result.isSuccess) {
                                availableConseils = result.getOrThrow()
                        }
                } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        AppLog.e("AnimalDetailView", e.message ?: "Erreur", e)
                } finally {
                        isLoadingConseils = false
                }
        }
        LaunchedEffect(Unit) {
                try {
                        val prefs = viewModel.getLoadedPreferences()
                        practitionerContact =
                                PractitionerContact(
                                        nom = prefs.nomUtilisateur,
                                        numeroOrdre = prefs.numeroOrdre,
                                        adressePostale = prefs.adressePostale,
                                        codePostal = prefs.codePostal,
                                        ville = prefs.ville,
                                        telephone = prefs.telephone,
                                        email = prefs.email
                                )
                } catch (ignored: Exception) { ignored.rethrowIfCancellation(); AppLog.d("AnimalDetailView", "Exception ignorée : ${ignored.message}") }
        }
        
        // Variables pour la prévisualisation et l'export
        var showPreview by remember {
                mutableStateOf(false)
        }
        var previewHtml by remember {
                mutableStateOf("")
        }
        var previewMode by remember { mutableStateOf("PRESCRIPTION") }
        var previewCompteRenduText by remember { mutableStateOf("") }
        
        // Fonction pour récupérer les conseils sélectionnés (conseils + sections locales)
        val getSelectedConseils:
                () -> List<fr.vetbrain.vetnutri_mp.Export.HtmlSection> =
                {
                        selectedConseils + localHtmlSections
                }

        // Menu des sections, actions sur l'animal et accès aux paramètres ; apresNavigation ferme le
        // tiroir sur écran étroit
        val menu: @Composable (apresNavigation: () -> Unit) -> Unit = { apresNavigation ->
                Column(
                        modifier =
                                Modifier.width(250.dp)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState())
                                        .padding(AppSizes.paddingMedium),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)
                ) {
                        // En-tête avec nom et espèce de l'animal
                        Column(modifier = Modifier.fillMaxWidth()) {
                                Text(text = animalDetails.nom, style = MaterialTheme.typography.h5)
                                if (isExamMode && !animalDetails.examExerciseId.isNullOrBlank()) {
                                        Text(
                                                text =
                                                        "${translate(Animal.EXAM_EXERCISE_ID)}${deuxPoints()} ${animalDetails.examExerciseId}",
                                                style = MaterialTheme.typography.body2,
                                                color = VetNutriColors.Primary
                                        )
                                }
                                Text(
                                        text =
                                                buildString {
                                                        append(animalDetails.getEspece().translateEnum())
                                                        if (!animalDetails.id.isNullOrBlank()) {
                                                                append(" (")
                                                                append(animalDetails.id)
                                                                append(")")
                                                        }
                                                },
                                        style = MaterialTheme.typography.subtitle1,
                                        color = Color.Gray
                                )
                        }

                        Divider()

                        // Options du menu
                        menuOptions.forEach { option ->
                                MenuOptionItem(
                                        option = option,
                                        isSelected = currentSection == option.section,
                                        onClick = {
                                                viewModel.navigateTo(option.section)
                                                apresNavigation()
                                        }
                                )
                        }

                        Spacer(modifier = Modifier.weight(1.0f))

                        // Bouton exporter animal
                        if (!casSansExport) Button(
                                onClick = {
                                        scope.launch {
                                                exporterAnimalComplet(
                                                        animal = animalDetails,
                                                        viewModel = viewModel,
                                                        settingsViewModel = settingsViewModel,
                                                        equationRepository = equationRepository,
                                                        recipeRepository = recipeRepository,
                                                        conseilRepository = conseilRepository,
                                                        snackbarHostState = snackbarHostState
                                                )
                                        }
                                },
                                colors =
                                        ButtonDefaults.buttonColors(
                                                backgroundColor = VetNutriColors.Primary,
                                                contentColor = VetNutriColors.OnPrimary
                                        ),
                                modifier = Modifier.fillMaxWidth()
                        ) {
                                Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = translate(AnimalDetail.EXPORT_ANIMAL)
                                )
                                Spacer(modifier = Modifier.width(AppSizes.paddingSmall))
                                Text(text = translate(AnimalDetail.EXPORT_ANIMAL))
                        }

                        // Graphiques, tableaux et valeurs de la consultation affichée, pour Word, PowerPoint ou LaTeX (ordinateur)
                        val outilDocuments = LocalOutilDocuments.current
                        if (outilDocuments != null && !casSansExport && animalDetails.consultations.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(AppSizes.paddingSmall))
                                val rationAffichee by viewModel.selectedRation.collectAsState()
                                OutlinedButton(
                                        onClick = {
                                                outilDocuments.montrerAnimal(
                                                        animalDetails.uuid, consultationExamens?.uuid, rationAffichee?.uuid,
                                                        enTableau = currentSection == AnimalDetailSection.RATIONS
                                                )
                                                apresNavigation()
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                ) {
                                        Icon(imageVector = Icons.Default.Description, contentDescription = null)
                                        Spacer(modifier = Modifier.width(AppSizes.paddingSmall))
                                        Text(text = translate("documents.outil.ouvrir"))
                                }
                        }
                        
                        // Bouton partager en ligne (jsonbin : indisponible dans la version web)
                        if (!fr.vetbrain.vetnutri_mp.LocalModeEnLigne.current && !casSansExport) {
                        Spacer(modifier = Modifier.height(AppSizes.paddingSmall))
                        Button(
                                onClick = {
                                        showAnonymizationDialog = true
                                },
                                colors =
                                        ButtonDefaults.buttonColors(
                                                backgroundColor = VetNutriColors.Secondary,
                                                contentColor = VetNutriColors.OnSecondary
                                        ),
                                modifier = Modifier.fillMaxWidth()
                        ) {
                                Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = translate(AnimalDetail.SHARE_ONLINE)
                                )
                                Spacer(modifier = Modifier.width(AppSizes.paddingSmall))
                                Text(text = translate(AnimalDetail.SHARE_ONLINE))
                        }
                        }

                        // Rendre la copie d'un examen en ligne (étudiant inscrit dans une école)
                        if (sessionExamens && etudiantInscrit && !lectureSeuleExamens && !animalDetails.uuid.startsWith(fr.vetbrain.vetnutri_mp.Data.PREFIXE_COPIE_EN_LIGNE)) {
                                Spacer(modifier = Modifier.height(AppSizes.paddingSmall))
                                OutlinedButton(
                                        onClick = { showRendreCopie = true },
                                        modifier = Modifier.fillMaxWidth()
                                ) {
                                        Icon(imageVector = Icons.Default.School, contentDescription = translate("examens.rendreCopie"))
                                        Spacer(modifier = Modifier.width(AppSizes.paddingSmall))
                                        Text(text = translate("examens.rendreCopie"))
                                }
                        }

                        // Envoyer la fiche pour avis ou correction (hors examen aussi)
                        if (sessionExamens && !lectureSeuleExamens && casViewModel != null) {
                                Spacer(modifier = Modifier.height(AppSizes.paddingSmall))
                                Button(
                                        onClick = { showEnvoyerCas = true },
                                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary),
                                        modifier = Modifier.fillMaxWidth()
                                ) {
                                        Icon(imageVector = Icons.Default.RateReview, contentDescription = null)
                                        Spacer(modifier = Modifier.width(AppSizes.paddingSmall))
                                        Text(text = translate("cas.envoyer"))
                                }
                        }

                        // Bouton retour
                        Spacer(modifier = Modifier.height(AppSizes.paddingSmall))
                        Button(
                                onClick = onNavigateBack,
                                colors =
                                        ButtonDefaults.buttonColors(
                                                backgroundColor = VetNutriColors.Secondary,
                                                contentColor = VetNutriColors.OnSecondary
                                        ),
                                modifier = Modifier.fillMaxWidth()
                        ) {
                                Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = translate(AnimalDetail.BACK)
                                )
                                Spacer(modifier = Modifier.width(AppSizes.paddingSmall))
                                // Copie ouverte depuis la notation : ce même bouton y ramène (pas de second bouton)
                                Text(text = when {
                                        casRecuOuvert -> translate("cas.retour")
                                        viewModel.lectureSeule.collectAsState().value -> translate("lectureSeule.retourNotation")
                                        else -> translate(AnimalDetail.BACK)
                                })
                        }

                        // Ajout de l'option Paramètres en bas du menu
                        Spacer(modifier = Modifier.height(AppSizes.paddingSmall))
                        MenuOptionItem(
                                option =
                                        MenuOption(
                                                section = AnimalDetailSection.IDENTIFICATION,
                                                title = translate(Settings.TITLE),
                                                icon = Icons.Default.Settings
                                        ),
                                isSelected = false,
                                onClick = {
                                        onOpenSettings()
                                        apresNavigation()
                                }
                        )
                }
        }

        // Contenu de la section courante, dialogues et messages
        val contenu: @Composable BoxScope.() -> Unit = {
                if (showEnvoyerCas && casViewModel != null) {
                        DialogueEnvoyerCas(
                                viewModel = casViewModel,
                                animal = animalDetails,
                                exporterAnimal = {
                                        exporterFicheAJour(synchronisationExamens, viewModel, settingsViewModel, equationRepository, recipeRepository, conseilRepository, true, animalDetails)
                                },
                                onDismiss = { showEnvoyerCas = false }
                        )
                }

                if (showRendreCopie && synchronisationExamens != null) {
                        val examensViewModel = fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel(synchronisationExamens, animalDetails.uuid) {
                                fr.vetbrain.vetnutri_mp.ViewModel.ExamensEnLigneViewModel({ synchronisationExamens.examens() })
                        }
                        DialogueRendreCopie(
                                viewModel = examensViewModel,
                                animal = animalDetails,
                                consultationInitiale = consultationExamens?.uuid,
                                exporterAnimal = {
                                        settingsViewModel.exportAnimalJson(animalDetails, equationRepository, recipeRepository, conseilRepository)
                                },
                                onDismiss = { showRendreCopie = false }
                        )
                }

                // Dialog d'anonymisation
                if (showAnonymizationDialog) {
                        AnonymizationDialog(
                                onConfirm = { shouldAnonymize, shouldEncrypt ->
                                        showAnonymizationDialog = false
                                        scope.launch {
                                                partagerAnimalEnLigne(
                                                        animal = animalDetails,
                                                        viewModel = viewModel,
                                                        settingsViewModel = settingsViewModel,
                                                        equationRepository = equationRepository,
                                                        recipeRepository = recipeRepository,
                                                        conseilRepository = conseilRepository,
                                                        snackbarHostState = snackbarHostState,
                                                        onShareLinkGenerated = { link ->
                                                                shareLink = link
                                                                showShareDialog = true
                                                        },
                                                        shouldAnonymize = shouldAnonymize,
                                                        shouldEncrypt = shouldEncrypt
                                                )
                                        }
                                },
                                onDismiss = {
                                        showAnonymizationDialog = false
                                }
                        )
                }

                // Dialog de partage avec QR Code
                shareLink?.let { link ->
                        if (showShareDialog) {
                                ShareLinkDialog(
                                        shareLink = link,
                                        onDismiss = {
                                                showShareDialog = false
                                                shareLink = null
                                        },
                                        onShare = { shareLauncher(link.qrCodeData ?: link.binId) }
                                )
                        }
                }
                when (currentSection) {
                        AnimalDetailSection.IDENTIFICATION -> {
                                if (isEditing) {
                                        RetourSysteme { onIsEditingChange(false) }
                                        AnimalEditView(
                                                animal = animalDetails,
                                                onSave = { updatedAnimal ->
                                                        viewModel.updateAnimal(
                                                                updatedAnimal
                                                        )
                                                        onIsEditingChange(false)
                                                },
                                                onCancel = { onIsEditingChange(false) },
                                                modifier =
                                                        Modifier.fillMaxSize()
                                                                .padding(
                                                                        AppSizes.paddingMedium
                                                                )
                                        )
                                } else {
                                        AnimalIdentificationView(
                                                animal = animalDetails,
                                                onEdit = { onIsEditingChange(true) },
                                                onDelete = onShowDeleteConfirmation,
                                                lectureSeule = viewModel.lectureSeule.collectAsState().value,
                                                modifier =
                                                        Modifier.fillMaxSize()
                                                                .padding(
                                                                        AppSizes.paddingMedium
                                                                )
                                        )
                                }
                        }
                        AnimalDetailSection.CONSULTATIONS -> {
                                ConsultationsView(
                                        viewModel = viewModel,
                                        showConsultationDetail = showConsultationDetail,
                                        onShowConsultationDetail = onShowConsultationDetail,
                                        modifier = Modifier.fillMaxSize()
                                )
                        }
                        AnimalDetailSection.RATIONS -> {
                                RationsView(
                                        viewModel = viewModel,
                                        showSnackbar = afficherMessage,
                                        equationRepository = equationRepository,
                                        isExamMode = isExamMode
                                )
                        }
                        AnimalDetailSection.GRAPHIQUE -> {
                                AnalyseGraphiqueView(
                                        viewModel = viewModel,
                                        equationRepository = equationRepository,
                                        modifier = Modifier.fillMaxSize(),
                                        previsionPoidsViewModel = previsionPoidsViewModel
                                )
                        }
                        AnimalDetailSection.GRAPHIQUE_ALIMENTS -> {
                                val availableFoods by
                                        viewModel.availableFoods.collectAsState()
                                val isLoadingFoods by
                                        viewModel.isLoadingFoods.collectAsState()

                                if (isLoadingFoods) {
                                        Column(
                                                modifier =
                                                        Modifier.fillMaxSize()
                                                                .padding(
                                                                        AppSizes.paddingMedium
                                                                ),
                                                verticalArrangement = Arrangement.Center,
                                                horizontalAlignment =
                                                        Alignment.CenterHorizontally
                                        ) {
                                                CircularProgressIndicator(
                                                        color = VetNutriColors.Primary
                                                )
                                                Spacer(
                                                        modifier =
                                                                Modifier.height(
                                                                        AppSizes.paddingMedium
                                                                )
                                                )
                                                Text(
                                                        translate(AnimalDetail.LOADING_FOODS),
                                                        style =
                                                                MaterialTheme.typography
                                                                        .body1,
                                                        color =
                                                                MaterialTheme.colors
                                                                        .onSurface.copy(
                                                                        alpha = 0.7f
                                                                )
                                                )
                                        }
                                } else if (availableFoods.isNotEmpty()) {
                                        // ✨ Utiliser les états du ViewModel pour persister
                                        // la sélection
                                        val showAnalyseGraphique by
                                                viewModel.showAnalyseGraphique
                                                        .collectAsState()
                                        val alimentsSelectionnes by
                                                viewModel.alimentsSelectionnes
                                                        .collectAsState()
                                        val alimentsGroupeB by
                                                viewModel.alimentsGroupeB
                                                        .collectAsState()
                                        val comparaisonActive by viewModel.comparaisonActive.collectAsState()
                                        val nomGroupeA by viewModel.nomGroupeA.collectAsState()
                                        val nomGroupeB by viewModel.nomGroupeB.collectAsState()
                                        val analyseSelectionFilters by
                                                viewModel.analyseSelectionFilters
                                                        .collectAsState()

                                        if (showAnalyseGraphique &&
                                                        alimentsSelectionnes.isNotEmpty()
                                        ) {
                                                // Afficher la vue d'analyse graphique
                                                // Récupérer les aliments complets avec
                                                // leurs valeurs nutritionnelles
                                                var alimentsComplets by remember {
                                                        mutableStateOf<
                                                                List<
                                                                        fr.vetbrain.vetnutri_mp.Data.AlimentEv>>(
                                                                emptyList()
                                                        )
                                                }
                                                var isLoadingAlimentsComplets by remember {
                                                        mutableStateOf(true)
                                                }

                                                LaunchedEffect(alimentsSelectionnes) {
                                                        isLoadingAlimentsComplets = true
                                                        // Chargement groupé (quelques requêtes pour toute la
                                                        // sélection) ; un aliment introuvable garde sa version légère
                                                        val alimentsAvecValeurs =
                                                                try {
                                                                        val complets =
                                                                                viewModel.getAlimentsComplets(
                                                                                        alimentsSelectionnes.map { it.uuid }
                                                                                )
                                                                        alimentsSelectionnes.map { complets[it.uuid] ?: it }
                                                                } catch (e: Exception) {
                                                                        e.rethrowIfCancellation()
                                                                        AppLog.e("AnimalDetailView", e.message ?: "Erreur", e)
                                                                        alimentsSelectionnes
                                                                }

                                                        alimentsComplets =
                                                                alimentsAvecValeurs
                                                        isLoadingAlimentsComplets = false
                                                }

                                                // Groupe B complet (comparaison), chargé de la même façon
                                                var groupeBComplet by remember {
                                                        mutableStateOf<List<fr.vetbrain.vetnutri_mp.Data.AlimentEv>>(emptyList())
                                                }
                                                LaunchedEffect(alimentsGroupeB) {
                                                        groupeBComplet =
                                                                try {
                                                                        val complets = viewModel.getAlimentsComplets(alimentsGroupeB.map { it.uuid })
                                                                        alimentsGroupeB.map { complets[it.uuid] ?: it }
                                                                } catch (e: Exception) {
                                                                        e.rethrowIfCancellation()
                                                                        AppLog.e("AnimalDetailView", e.message ?: "Erreur", e)
                                                                        alimentsGroupeB
                                                                }
                                                }

                                                if (isLoadingAlimentsComplets) {
                                                        Box(
                                                                modifier =
                                                                        Modifier.fillMaxSize(),
                                                                contentAlignment =
                                                                        Alignment.Center
                                                        ) {
                                                                Column(
                                                                        horizontalAlignment =
                                                                                Alignment
                                                                                        .CenterHorizontally,
                                                                        verticalArrangement =
                                                                                Arrangement
                                                                                        .spacedBy(
                                                                                                AppSizes.paddingMedium
                                                                                        )
                                                                ) {
                                                                        CircularProgressIndicator(
                                                                                color =
                                                                                        VetNutriColors
                                                                                                .Primary
                                                                        )
                                                                        Text(
                                                                                text =
                                                                                        translate(AnimalDetail.LOADING_NUTRITION),
                                                                                style =
                                                                                        MaterialTheme
                                                                                                .typography
                                                                                                .body1,
                                                                                color =
                                                                                        MaterialTheme
                                                                                                .colors
                                                                                                .onSurface
                                                                                                .copy(
                                                                                                        alpha =
                                                                                                                0.7f
                                                                                                )
                                                                        )
                                                                }
                                                        }
                                                } else {
                                                        AnalyseGraphiqueAlimentsView(
                                                                aliments = alimentsComplets,
                                                                // Suivre la référence : elle peut être chargée après l'ouverture
                                                                referenceEv =
                                                                        viewModel
                                                                                .referenceUtilisee
                                                                                .collectAsState()
                                                                                .value,
                                                                equationRepository =
                                                                        equationRepository,
                                                                viewModel = viewModel,
                                                                onClose = {
                                                                        viewModel
                                                                                .hideAnalyseGraphique()
                                                                },
                                                                modifier =
                                                                        Modifier.fillMaxSize(),
                                                                alimentsComparaison = if (comparaisonActive) groupeBComplet else emptyList(),
                                                                nomGroupeA = nomGroupeA,
                                                                nomGroupeB = nomGroupeB
                                                        )
                                                }
                                        } else {
                                                // Deux groupes : A (analysé) et B (facultatif, comparé à A par
                                                // des boîtes à moustaches) ; une vue de sélection par onglet
                                                var ongletGroupe by remember { mutableStateOf(0) }
                                                // Sans comparaison, seul le groupe A existe : pas d'onglets ni de noms
                                                val groupeA = !comparaisonActive || ongletGroupe == 0
                                                Column(modifier = Modifier.fillMaxSize()) {
                                                        if (!comparaisonActive) {
                                                                Row(
                                                                        modifier = Modifier.fillMaxWidth(),
                                                                        horizontalArrangement = Arrangement.End
                                                                ) {
                                                                        TextButton(onClick = { viewModel.setComparaisonActive(true) }) {
                                                                                Icon(Icons.Default.Add, contentDescription = null)
                                                                                Spacer(Modifier.width(AppSizes.paddingSmall))
                                                                                Text(translate("graph.comparaison.enable"))
                                                                        }
                                                                }
                                                        } else {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                        TabRow(
                                                                modifier = Modifier.weight(1f),
                                                                selectedTabIndex = ongletGroupe,
                                                                backgroundColor = MaterialTheme.colors.surface
                                                        ) {
                                                                Tab(
                                                                        selected = groupeA,
                                                                        onClick = { ongletGroupe = 0 },
                                                                        text = { Text(libelleGroupe("A", nomGroupeA, alimentsSelectionnes.size), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                                                                )
                                                                Tab(
                                                                        selected = !groupeA,
                                                                        onClick = { ongletGroupe = 1 },
                                                                        text = { Text(libelleGroupe("B", nomGroupeB, alimentsGroupeB.size), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                                                                )
                                                        }
                                                        IconButton(onClick = { viewModel.setComparaisonActive(false) }) {
                                                                Icon(Icons.Default.Close, contentDescription = translate("graph.comparaison.disable"))
                                                        }
                                                        }
                                                        // Nom du groupe de l'onglet (facultatif), repris dans la comparaison et l'export
                                                        OutlinedTextField(
                                                                value = if (groupeA) nomGroupeA else nomGroupeB,
                                                                onValueChange = { viewModel.setNomGroupe(groupeA, it) },
                                                                label = { Text(translate("graph.groupe.nameLabel", if (groupeA) "A" else "B")) },
                                                                singleLine = true,
                                                                modifier = Modifier.fillMaxWidth().padding(horizontal = AppSizes.paddingSmall)
                                                        )
                                                        if (!groupeA) {
                                                                Text(
                                                                        translate("graph.groupe.info"),
                                                                        style = MaterialTheme.typography.caption,
                                                                        modifier = Modifier.padding(AppSizes.paddingSmall)
                                                                )
                                                        }
                                                        }
                                                        key(groupeA) {
                                                AnalyseSelectionAlimentsView(
                                                        aliments = availableFoods,
                                                        onClose = { /* Retour à la section précédente */
                                                        },
                                                        onAlimentSelected = { /* Gestion de la sélection */
                                                        },
                                                        onPrimaryAction = { aliments ->
                                                                // Depuis le groupe B, l'analyse porte toujours sur le groupe A
                                                                viewModel.lancerAnalyseGraphique(
                                                                        if (groupeA) aliments else alimentsSelectionnes
                                                                )
                                                        },
                                                        primaryActionLabel = translate(Chart.VIEW_GRAPHIC_ANALYSIS_ACTION),
                                                        alimentsInitialementSelectionnes =
                                                                if (groupeA) alimentsSelectionnes else alimentsGroupeB,
                                                        onSelectionChanged = { nouvelleSelection ->
                                                                if (groupeA) viewModel.setAlimentsSelectionnes(nouvelleSelection)
                                                                else viewModel.setAlimentsGroupeB(nouvelleSelection)
                                                        },
                                                        filtersInitial =
                                                                analyseSelectionFilters,
                                                        onFiltersChange = {
                                                                viewModel
                                                                        .setAnalyseSelectionFilters(
                                                                                it
                                                                        )
                                                        },
                                                        onLoadNutrients = { foodUuids, nutrients ->
                                                                viewModel.loadNutrientsForFoods(foodUuids, nutrients)
                                                        },
                                                        modifier = Modifier.weight(1f).fillMaxWidth()
                                                )
                                                        }
                                                }
                                        }
                                } else {
                                        Column(
                                                modifier =
                                                        Modifier.fillMaxSize()
                                                                .padding(
                                                                        AppSizes.paddingMedium
                                                                ),
                                                verticalArrangement = Arrangement.Center,
                                                horizontalAlignment =
                                                        Alignment.CenterHorizontally
                                        ) {
                                                Text(
                                                        translate(AnimalDetail.NO_FOOD_AVAILABLE),
                                                        style = MaterialTheme.typography.h5,
                                                        color = VetNutriColors.Primary
                                                )
                                                Text(
                                                        translate(AnimalDetail.NO_FOOD_GRAPH_AVAILABLE),
                                                        style =
                                                                MaterialTheme.typography
                                                                        .body1,
                                                        color =
                                                                MaterialTheme.colors
                                                                        .onSurface.copy(
                                                                        alpha = 0.7f
                                                                )
                                                )
                                        }
                                }
                        }
                        AnimalDetailSection.EXPORT -> {
                                val selectedRation by
                                        viewModel.selectedRation.collectAsState()
                                val referenceUtilisee by
                                        viewModel.referenceUtilisee.collectAsState()
                                val besoinEnergetiqueStandard by viewModel.besoinEnergetiqueStandard.collectAsState()
                                val poidsMetabolique by viewModel.poidsMetabolique.collectAsState()
                                if (showRichTextEditor) {
                                        RetourSysteme { showRichTextEditor = false }
                                        // Éditeur de texte enrichi
                                        Column(modifier = Modifier.fillMaxSize()) {
                                                Row(
                                                        modifier =
                                                                Modifier.fillMaxWidth()
                                                                        .padding(
                                                                                AppSizes.paddingMedium
                                                                        ),
                                                        horizontalArrangement =
                                                                Arrangement.SpaceBetween,
                                                        verticalAlignment =
                                                                Alignment.CenterVertically
                                                ) {
                                                        Text(
                                                                translate(AnimalDetail.HTML_EDITOR),
                                                                style =
                                                                        MaterialTheme
                                                                                .typography
                                                                                .h6,
                                                                color =
                                                                        VetNutriColors
                                                                                .Primary
                                                        )
                                                        Button(
                                                                onClick = {
                                                                        showRichTextEditor =
                                                                                false
                                                                },
                                                                colors =
                                                                        ButtonDefaults
                                                                                .buttonColors(
                                                                                        backgroundColor =
                                                                                                VetNutriColors
                                                                                                        .Secondary,
                                                                                        contentColor =
                                                                                                VetNutriColors
                                                                                                        .OnSecondary
                                                                                )
                                                        ) { Text(translate(AnimalDetail.BACK_TO_EXPORT)) }
                                                }

                                                RichTextEditor(
                                                        initialContent = currentHtmlContent,
                                                        onContentChange = { content ->
                                                                currentHtmlContent = content
                                                        },
                                                        modifier = Modifier.weight(1f)
                                                )

                                                // Boutons d'action
                                                Row(
                                                        modifier =
                                                                Modifier.fillMaxWidth()
                                                                        .padding(
                                                                                AppSizes.paddingMedium
                                                                        ),
                                                        horizontalArrangement =
                                                                Arrangement.spacedBy(
                                                                        AppSizes.paddingSmall
                                                                )
                                                ) {
                                                        Button(
                                                                onClick = {
                                                                        // Créer une
                                                                        // nouvelle section
                                                                        // HTML
                                                                        val newSection =
                                                                                fr.vetbrain
                                                                                        .vetnutri_mp
                                                                                        .Export
                                                                                        .HtmlSection(
                                                                                                id =
                                                                                                        "section_${kotlin.time.Clock.System.now().toEpochMilliseconds()}",
                                                                                                title =
                                                                                                        translate(
                                                                                                                AnimalDetail.CUSTOM_SECTION_TITLE,
                                                                                                                (availableConseils.size + 1).toString()
                                                                                                        ),
                                                                                                content =
                                                                                                        currentHtmlContent,
                                                                                                category =
                                                                                                        fr.vetbrain
                                                                                                                .vetnutri_mp
                                                                                                                .Export
                                                                                                                .SectionCategory
                                                                                                                .CUSTOM
                                                                                        )
                                                                        // Ajouter à la
                                                                        // liste des
                                                                        // sections HTML
                                                                        // locales
                                                                        localHtmlSections =
                                                                                localHtmlSections +
                                                                                        newSection
                                                                        schedulePrescriptionSave()
                                                                        currentHtmlContent =
                                                                                fr.vetbrain
                                                                                        .vetnutri_mp
                                                                                        .Export
                                                                                        .RichTextContent()
                                                                        showRichTextEditor =
                                                                                false
                                                                },
                                                                enabled =
                                                                        currentHtmlContent
                                                                                .blocks
                                                                                .isNotEmpty()
                                                        ) { Text(translate(AnimalDetail.ADD_SECTION)) }

                                                        OutlinedButton(
                                                                onClick = {
                                                                        currentHtmlContent =
                                                                                fr.vetbrain
                                                                                        .vetnutri_mp
                                                                                        .Export
                                                                                        .RichTextContent()
                                                                }
                                                        ) { Text(translate(AnimalDetail.CLEAR_SECTION)) }
                                                }
                                        }
                                } else {
                                        // Préparation de l'ordonnance et du compte rendu
                                        val compteRenduText =
                                                buildCompteRenduText(
                                                        animal = animalDetails,
                                                        consultation = selectedConsultation,
                                                        practitionerContact = practitionerContact,
                                                        anamnese = anamneseText,
                                                        examenClinique = examenCliniqueText,
                                                        facteurNutritionnelClef = facteurNutritionnelClefText,
                                                        additionalText = additionalText,
                                                        selectedConseils = selectedConseils
                                                )
                                        PrescriptionPreparationPanel(
                                                consultation = selectedConsultation,
                                                selectedRationIds = selectedRationIdsForPrescription,
                                                onSelectedRationIdsChange = {
                                                        selectedRationIdsForPrescription = it
                                                        schedulePrescriptionSave()
                                                },
                                                isExamMode = isExamMode,
                                                selectedConseils = selectedConseils,
                                                onRemoveConseil = { conseil ->
                                                        selectedConseils = selectedConseils.filter { it.id != conseil.id }
                                                        schedulePrescriptionSave()
                                                },
                                                onAddConseil = { showSearchDialog = true },
                                                localSections = localHtmlSections,
                                                onRemoveLocalSection = { section ->
                                                        localHtmlSections = localHtmlSections.filter { it.id != section.id }
                                                        schedulePrescriptionSave()
                                                },
                                                onOpenSectionEditor = { showRichTextEditor = true },
                                                anamnese = anamneseText,
                                                onAnamneseChange = {
                                                        anamneseText = it
                                                        schedulePrescriptionSave()
                                                },
                                                examenClinique = examenCliniqueText,
                                                onExamenCliniqueChange = {
                                                        examenCliniqueText = it
                                                        schedulePrescriptionSave()
                                                },
                                                facteurNutritionnelClef = facteurNutritionnelClefText,
                                                onFacteurNutritionnelClefChange = {
                                                        facteurNutritionnelClefText = it
                                                        schedulePrescriptionSave()
                                                },
                                                additionalText = additionalText,
                                                onAdditionalTextChange = {
                                                        additionalText = it
                                                        schedulePrescriptionSave()
                                                },
                                                onCopyCompteRendu = {
                                                        pendingCopyText = compteRenduText
                                                        scope.launch {
                                                                snackbarHostState.showSnackbar(translate(AnimalDetail.CR_COPY_SUCCESS))
                                                        }
                                                },
                                                onPreviewCompteRendu = {
                                                        previewMode = "CR"
                                                        previewCompteRenduText = compteRenduText
                                                        previewHtml =
                                                                buildCompteRenduHtml(
                                                                        animal = animalDetails,
                                                                        consultation = selectedConsultation,
                                                                        practitionerContact = practitionerContact,
                                                                        anamnese = anamneseText,
                                                                        examenClinique = examenCliniqueText,
                                                                        facteurNutritionnelClef = facteurNutritionnelClefText,
                                                                        additionalText = additionalText,
                                                                        selectedConseils = selectedConseils
                                                                )
                                                        showPreview = true
                                                },
                                                onPreviewPrescription = {
                                                        scope.launch {
                                                                try {
                                                                        val prefs = viewModel.getLoadedPreferences()
                                                                        val practitioner = fr.vetbrain.vetnutri_mp.Export.PractitionerInfo(
                                                                                nom = prefs.nomUtilisateur,
                                                                                numeroOrdre = prefs.numeroOrdre,
                                                                                adressePostale = prefs.adressePostale,
                                                                                codePostal = prefs.codePostal,
                                                                                ville = prefs.ville,
                                                                                telephone = prefs.telephone,
                                                                                email = prefs.email
                                                                        )
                                                                        val selectedRationsForPrescription: List<Ration> =
                                                                                selectedConsultation?.rations
                                                                                        ?.filter { ration: Ration ->
                                                                                                selectedRationIdsForPrescription
                                                                                                        .contains(
                                                                                                                ration.uuid
                                                                                                        )
                                                                                        }
                                                                                        ?.toList()
                                                                                                ?: emptyList()
                                                                        previewHtml =
                                                                                HtmlDocumentBuilder
                                                                                        .buildHtml(
                                                                                                DocumentType
                                                                                                        .PRESCRIPTION,
                                                                                                ExportData(
                                                                                                        animal =
                                                                                                                animalDetails,
                                                                                                        ration =
                                                                                                                null,
                                                                                                        reference =
                                                                                                                referenceUtilisee,
                                                                                                        conseils =
                                                                                                                listOf(
                                                                                                                        translate(AnimalDetail.DEFAULT_ADVICE_HYDRATION)
                                                                                                                ),
                                                                                                        title =
                                                                                                                translate(AnimalDetail.PRESCRIPTION_TITLE),
                                                                                                        additionalText =
                                                                                                                additionalText,
                                                                                                        htmlSections =
                                                                                                                getSelectedConseils(),
                                                                                                        rations = selectedRationsForPrescription,
                                                                                                        practitioner = practitioner,
                                                                                                        poidsAnimal = selectedConsultation?.effectiveWeight?.toDouble(),
                                                                                                        poidsMetabolique = null,
                                                                                                        besoinEnergetiqueEntretien = null,
                                                                                                        // Plan évolutif exporté en tableau ingrédients × étapes
                                                                                                        consultation = selectedConsultation
                                                                                                )
                                                                                        )
                                                                        previewMode = "PRESCRIPTION"
                                                                        previewCompteRenduText = ""
                                                                        showPreview = true
                                                                } catch (e: Exception) {
                                                                        e.rethrowIfCancellation()
                                                                        val selectedRationsForPrescription: List<Ration> =
                                                                                selectedConsultation?.rations
                                                                                        ?.filter { ration: Ration ->
                                                                                                selectedRationIdsForPrescription
                                                                                                        .contains(
                                                                                                                ration.uuid
                                                                                                        )
                                                                                        }
                                                                                        ?.toList()
                                                                                                ?: emptyList()
                                                                        previewHtml = HtmlDocumentBuilder.buildHtml(
                                                                                DocumentType.PRESCRIPTION,
                                                                                ExportData(
                                                                                        animal = animalDetails,
                                                                                        ration = null,
                                                                                        reference = referenceUtilisee,
                                                                                        conseils = emptyList(),
                                                                                        title = translate(AnimalDetail.PRESCRIPTION_TITLE),
                                                                                        additionalText = additionalText,
                                                                                        htmlSections = getSelectedConseils(),
                                                                                        rations = selectedRationsForPrescription,
                                                                                        practitioner = null,
                                                                                        poidsAnimal = selectedConsultation?.effectiveWeight?.toDouble(),
                                                                                        poidsMetabolique = null,
                                                                                        besoinEnergetiqueEntretien = null,
                                                                                        // Plan évolutif exporté en tableau ingrédients × étapes
                                                                                        consultation = selectedConsultation
                                                                                )
                                                                        )
                                                                        previewMode = "PRESCRIPTION"
                                                                        previewCompteRenduText = ""
                                                                        showPreview = true
                                                                }
                                                        }
                                                }
                                        )
                                }

                                // Dialogue de prévisualisation HTML (en dehors du LazyColumn)
                                                HtmlPreviewDialog(
                                                        html = previewHtml,
                                                        isVisible = showPreview,
                                                        onConfirmExport = {
                                                                val selectedRationsForPrescription: List<Ration> =
                                                                        selectedConsultation?.rations
                                                                                ?.filter { ration: Ration ->
                                                                                        selectedRationIdsForPrescription
                                                                                                .contains(
                                                                                                        ration.uuid
                                                                                                )
                                                                                }
                                                                                ?.toList()
                                                                                        ?: emptyList()
                                                                handlePdfExport(
                                                                        previewHtml = previewHtml,
                                                                        previewMode = previewMode,
                                                                        animalDetails = animalDetails,
                                                                        selectedConsultation = selectedConsultation,
                                                                        selectedRationsForPrescription = selectedRationsForPrescription,
                                                                        referenceUtilisee = referenceUtilisee,
                                                                        additionalText = additionalText,
                                                                        getSelectedConseils = getSelectedConseils,
                                                                        loadPreferences = viewModel::getLoadedPreferences,
                                                                        scope = scope
                                                                )
                                                                showPreview = false
                                                        },
                                                        onDismiss = { showPreview = false }
                                                )
                                if (pendingCopyText != null) {
                                        copyToClipboardComposable(pendingCopyText!!)
                                        LaunchedEffect(pendingCopyText) { pendingCopyText = null }
                                }
                        }
                }

                // Dialogue de recherche et sélection des conseils
                if (showSearchDialog) {
                        ConseilPickerDialog(
                                availableConseils = availableConseils,
                                selectedConseils = selectedConseils,
                                onAdd = { conseil ->
                                        selectedConseils = selectedConseils + conseil
                                        schedulePrescriptionSave()
                                },
                                onDismiss = { showSearchDialog = false }
                        )
                }
                // En dernier : au-dessus du contenu, en bas
                SnackbarHost(hostState = snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter))
        }

        val examBorderModifier =
                if (isExamMode) {
                        Modifier.border(1.dp, Color.Red)
                } else {
                        Modifier
                }

        Box(
                modifier =
                        Modifier.fillMaxSize().then(examBorderModifier)
                                .padding(if (isExamMode) 2.dp else 0.dp)
        ) {
                if (isWideScreen) {
                        Row(modifier = Modifier.fillMaxSize()) {
                                menu {}
                                Box(modifier = Modifier.weight(1f).fillMaxHeight(), content = contenu)
                        }
                } else {
                        if (drawerState.isOpen) RetourSysteme { scope.launch { drawerState.close() } }
                        ModalDrawer(
                                drawerState = drawerState,
                                drawerContent = { menu { scope.launch { drawerState.close() } } }
                        ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                        // En-tête avec bouton menu (remplace la TopAppBar)
                                        Row(
                                                modifier =
                                                        Modifier.fillMaxWidth()
                                                                .padding(AppSizes.paddingMedium),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                        ) {
                                                IconButtonWithTooltip(
                                                        onClick = { scope.launch { drawerState.open() } },
                                                        imageVector = Icons.Default.Menu,
                                                        contentDescription = translate(AnimalDetail.MENU),
                                                        tooltip = translate(AnimalDetail.MENU),
                                                        tint = VetNutriColors.Primary
                                                )

                                                Text(
                                                        text = animalDetails.nom,
                                                        style = MaterialTheme.typography.h6,
                                                        color = VetNutriColors.Primary
                                                )

                                                // Espace vide pour équilibrer la mise en page
                                                Spacer(modifier = Modifier.size(AppSizes.iconSizeLarge))
                                        }

                                        Divider(
                                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.12f),
                                                thickness = AppSizes.dividerHeight
                                        )

                                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), content = contenu)
                                }
                        }
                }
        }
}

/**
 * Export de la fiche à envoyer dans un cas : synchronisée puis relue, pour ne pas partir sans les
 * consultations faites ailleurs (collègue de la clinique, autre poste) depuis l'ouverture. Si
 * [afficher], la fiche affichée suit ([AnimalDetailViewModel.ficheAJour]).
 */
private suspend fun exporterFicheAJour(
        synchronisation: fr.vetbrain.vetnutri_mp.Sync.SynchronisationService?,
        viewModel: AnimalDetailViewModel,
        settingsViewModel: SettingsViewModel,
        equationRepository: EquationRepository,
        recipeRepository: RecipeRepository,
        conseilRepository: fr.vetbrain.vetnutri_mp.Repository.ConseilRepository,
        afficher: Boolean,
        fiche: fr.vetbrain.vetnutri_mp.Data.AnimalEv
): String {
        try {
                synchronisation?.synchroniserMaintenant()?.join()
        } catch (e: Exception) {
                e.rethrowIfCancellation()
                fr.vetbrain.vetnutri_mp.Utils.AppLog.d("AnimalDetailView", "Synchronisation avant l'envoi du cas : ${e.message}")
        }
        val relue = viewModel.ficheAJour(afficher)?.takeIf { it.uuid == fiche.uuid } ?: fiche
        return settingsViewModel.exportAnimalJson(relue, equationRepository, recipeRepository, conseilRepository)
}
