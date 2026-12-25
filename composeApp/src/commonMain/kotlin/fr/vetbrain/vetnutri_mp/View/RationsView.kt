package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Localization.deuxPoints
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.orUserError
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import fr.vetbrain.vetnutri_mp.Components.IconWithTooltip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.CenteredMessage
import fr.vetbrain.vetnutri_mp.Components.RationItem
import fr.vetbrain.vetnutri_mp.Data.*
import fr.vetbrain.vetnutri_mp.Data.ValeurNutritionnelle
import fr.vetbrain.vetnutri_mp.Data.convertirPreferencesVersLabelsNutriments
import fr.vetbrain.vetnutri_mp.Enumer.*
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Animal
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.AnalNut
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.AnimalDetail
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Consultation
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Evolutive
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.General
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Ration as RationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.View.AnalNut.AnalyseNutritionnelleCard
import fr.vetbrain.vetnutri_mp.View.AnalNut.MultiNutrientAdjustmentView
import fr.vetbrain.vetnutri_mp.View.AnalNut.NutrientDetailDialog
import fr.vetbrain.vetnutri_mp.View.AnalNut.SectionAlimentsRation
import fr.vetbrain.vetnutri_mp.View.AnalNut.SectionBilanEnergetique
import fr.vetbrain.vetnutri_mp.View.AnalNut.SectionCoefficients
import fr.vetbrain.vetnutri_mp.View.AnalNut.SectionValeursMetaboliques
import fr.vetbrain.vetnutri_mp.View.AnalNut.AnalyseQuantitativeRationSection
import fr.vetbrain.vetnutri_mp.View.Components.RecipeDialog
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalDetailViewModel
import kotlinx.coroutines.launch

// Suppression du calcul local de DE : on utilisera EquationEvaluator avec nutriments
// complémentaires

/**
 * Rations d'un animal.
 * - S'appuie sur `AnimalDetailViewModel` pour les consultations/rations/ref. nutritionnelles.
 * - Calcule BE/K/énergie additionnelle et affiche les rations + analyses associées.
 * - Gère export/partage et feedback via `showSnackbar`.
 */
@Composable
fun RationsView(
        viewModel: AnimalDetailViewModel,
        showSnackbar: (String) -> Unit,
        modifier: Modifier = Modifier,
        equationRepository: EquationRepository,
        isExamMode: Boolean = false
) {
        // Dialogues et sélections de l'onglet, partagés avec la grille de cartes
        val dialogues = remember { RationsDialogState() }
        val animal by viewModel.animal.collectAsState()
        val selectedConsultation by viewModel.selectedConsultation.collectAsState()
        // Troupeau : consultation vue depuis un animal du type analysé (poids, référentiel, K du
        // type), utilisée pour les besoins et l'analyse ; identique à selectedConsultation sinon
        val consultationAnalysee by viewModel.consultationAnalysee.collectAsState()
        val typeTroupeauAnalyse by viewModel.typeTroupeauAnalyse.collectAsState()
        val analyseTroupeau by viewModel.analyseTroupeau.collectAsState()
        val apportsTroupeauEntier by viewModel.apportsTroupeauEntier.collectAsState()
        // Troupeau analysé dans son ensemble : pas de besoins d'un individu (poids, référentiel,
        // K), mais l'analyse des apports au troupeau entier
        val troupeauEntier = animal?.estTroupeau == true && typeTroupeauAnalyse == null
        var showCopyRationDialog by dialogues.showCopyRationDialog
        if (showCopyRationDialog && !isExamMode) {
                CopyRationDialog(
                        consultations = animal?.consultations.orEmpty().filter {
                                it.uuid != selectedConsultation?.uuid && it.idAnim == animal?.uuid
                        },
                        onDismiss = { showCopyRationDialog = false },
                        onCopy = { consultation, ration ->
                                if (viewModel.copyRationFromConsultation(consultation.uuid, ration.uuid)) {
                                        showCopyRationDialog = false
                                        showSnackbar(translate("copieRation.reprise"))
                                } else {
                                        showSnackbar(translate("copieRation.impossible"))
                                }
                        }
                )
        }
        val availableReferences by viewModel.availableReferences.collectAsState()
        val selectedRation by viewModel.selectedRation.collectAsState()
        val lectureSeuleFiche by viewModel.lectureSeule.collectAsState()
        val rationAnalysisScope by viewModel.rationAnalysisScope.collectAsState()

        // Mode d'analyse groupée : la ration analysée n'est plus une ration de la consultation mais
        // la moyenne de toutes les rations actuelles (ou de toutes les proposées), pondérée par le
        // coefficient de chaque ration. Sa composition est donc en lecture seule.
        // Troupeau : la ration d'un animal d'un type est elle aussi virtuelle (lecture seule)
        val analyseGroupee = rationAnalysisScope.estGroupe || typeTroupeauAnalyse != null
        val rationsActuelles =
                remember(selectedConsultation) {
                        RationAggregator.rationsDuGroupe(
                                selectedConsultation,
                                RationAnalysisScope.GROUPE_ACTUELLES
                        )
                }
        val rationsProposees =
                remember(selectedConsultation) {
                        RationAggregator.rationsDuGroupe(
                                selectedConsultation,
                                RationAnalysisScope.GROUPE_PROPOSEES
                        )
                }

        // Rations principales, chacune suivie des étapes de son plan évolutif (triées par poids)
        val rationsAffichees =
                remember(selectedConsultation) {
                        val consultation = selectedConsultation
                        consultation?.let { c ->
                                PlanEvolutif.rationsPrincipales(c).sortedForDisplay().flatMap { parent ->
                                        listOf(parent) +
                                                PlanEvolutif.planTrie(c, parent).filter {
                                                        it.uuid != parent.uuid
                                                }
                                }
                        } ?: emptyList()
                }
        // Plan évolutif : dialogues d'étape (création / édition) et de synthèse
        var parentNouvelleEtape by dialogues.parentNouvelleEtape
        var etapeAEditer by dialogues.etapeAEditer
        var parentSynthese by dialogues.parentSynthese
        val bilansEtapes by viewModel.bilansEtapes.collectAsState()
        // Étape du plan évolutif actuellement sélectionnée (null hors plan)
        val etapeSelectionnee =
                remember(selectedConsultation, selectedRation?.uuid) {
                        val consultation = selectedConsultation
                        consultation?.rations
                                ?.firstOrNull { it.uuid == selectedRation?.uuid }
                                ?.takeIf { VariablesEtape.estEtape(consultation, it) }
                }

        // Résolution centralisée des références maladies sélectionnées + logs
        val referencesMaladiesResolues =
                remember(selectedConsultation?.referencesMaladies, availableReferences) {
                        val ids = selectedConsultation?.referencesMaladies ?: emptyList()

                        val resolved =
                                ids.mapNotNull { id ->
                                        availableReferences.firstOrNull { it.uuid == id }
                                }
                        if (resolved.isEmpty()) {
                                if (ids.isNotEmpty()) {} else {}
                        } else {}
                        resolved
                }

        // Récupération des valeurs métaboliques calculées
        val poidsMetabolique by viewModel.poidsMetabolique.collectAsState()
        // Poids utilisé pour les besoins (poids de l'étape pour un plan évolutif)
        val poidsEffectif by viewModel.poidsEffectif.collectAsState()
        val besoinEnergetiqueStandard by viewModel.besoinEnergetiqueStandard.collectAsState()
        // Le BE final devient la seule valeur de BE utilisée dans la vue
        val referenceUtilisee by viewModel.referenceUtilisee.collectAsState()
        // Variables propres aux étapes : celles des équations d'énergie (et complémentaires)
        val variablesEtapeRequises =
                remember(referenceUtilisee, referencesMaladiesResolues) {
                        fr.vetbrain.vetnutri_mp.Utils.VariablesEnergie.variablesEnergieRequises(
                                referenceUtilisee,
                                referencesMaladiesResolues
                        )
                }

        // L'énergie apportée sera calculée plus bas après chargement des préférences
        var energieApportee by remember { mutableStateOf(0.0) }

        // Calcul du K calculé (produit de tous les coefficients K + coefficient d'ajustement)
        val kCalcule =
                remember(consultationAnalysee) {
                        RationAnalysisCalculations.calculerCoefficientGlobal(consultationAnalysee)
                }

        // Préférences partagées (filtrage des nutriments, mode d'affichage), chargées par le ViewModel
        val preferencesApplication by viewModel.preferences.collectAsState()

        // Énergie additionnelle issue des références maladies (calculée dans le ViewModel)
        val energieAdditionnelle by viewModel.energieAdditionnelle.collectAsState()

        // Calcul du BE après K et du BE total final (K déjà inclus dans besoinEnergetiqueTotal du VM)
        val beApresK = remember(besoinEnergetiqueStandard, kCalcule) {
                RationAnalysisCalculations.calculerBesoinApresK(
                        besoinEnergetiqueStandard,
                        kCalcule
                )
        }
        val besoinEnergetiqueTotal = remember(beApresK, energieAdditionnelle) {
                RationAnalysisCalculations.calculerBesoinTotal(
                        beApresK,
                        energieAdditionnelle
                )
        }

        // Délégue le calcul d'énergie additionnelle au ViewModel quand les dépendances changent
        LaunchedEffect(
                consultationAnalysee,
                referencesMaladiesResolues,
                referenceUtilisee,
                selectedRation,
                // Plan évolutif : relancer une fois le BEE de l'étape recalculé
                besoinEnergetiqueStandard,
                poidsMetabolique
        ) {
                val consultation = consultationAnalysee
                val ration = selectedRation
                if (consultation != null && ration != null) {
                        viewModel.updateEnergieAdditionnelle(
                                referencesMaladies = referencesMaladiesResolues,
                                consultation = consultation,
                                ration = ration,
                                referenceEv = referenceUtilisee
                        )
                }
        }

        // Calcul du pourcentage de couverture avec le BE total final
        val pourcentageCouverture =
                remember(energieApportee, besoinEnergetiqueTotal) {
                        RationAnalysisCalculations.calculerPourcentageCouverture(
                                energieApportee,
                                besoinEnergetiqueTotal
                        )
                }

        // Calcul du K Observé avec le besoin énergétique de référence
        val kObserve =
                remember(energieApportee, besoinEnergetiqueStandard) {
                        RationAnalysisCalculations.calculerCoefficientObserve(
                                energieApportee,
                                besoinEnergetiqueStandard
                        )
                }

        // Calcul de l'énergie totale apportée par la ration sélectionnée (avec nutriments
        // complémentaires)
        val energieKey = listOf(selectedRation, referenceUtilisee, preferencesApplication, animal)
        LaunchedEffect(energieKey) {
                val rationActuelle = selectedRation
                val reference = referenceUtilisee
                val prefsApp = preferencesApplication
                val animalActuel = animal

                energieApportee =
                        if (rationActuelle != null &&
                                        reference != null &&
                                        prefsApp != null &&
                                        animalActuel != null
                        ) {
                                val prefsEspece =
                                        prefsApp.getPreferencesEspece(animalActuel.getEspece())
                                // Utiliser getDensiteEnergetiqueMoyenne() qui utilise les nouvelles
                                // fonctions d'énergie
                                // et multiplier par la quantité totale pour obtenir l'énergie
                                // totale
                                val densiteEnergetique =
                                        rationActuelle.getDensiteEnergetiqueMoyenne(
                                                referenceEv = reference,
                                                equationRepository = equationRepository
                                        )
                                densiteEnergetique * rationActuelle.getQuantiteTotale()
                        } else 0.0
        }

        // États pour les dialogues et navigation
        var showRationEditDialog by dialogues.showRationEditDialog
        var showAddAlimentView by dialogues.showAddAlimentView
        var rationToEdit by dialogues.rationToEdit
        var rationForAddAliment by dialogues.rationForAddAliment
        var editingAlimentId by remember { mutableStateOf<String?>(null) }

        // Scope pour les coroutines locales dans le composable
        val coroutineScope = rememberCoroutineScope()
        val focusManager = LocalFocusManager.current

        // États pour les dialogues de section agrandie
        var showMetabolicValuesDialog by dialogues.showMetabolicValuesDialog
        var showCoefficientsDialog by dialogues.showCoefficientsDialog

        // États pour le dialog détaillé de nutriment
        var showNutrimentDetailDialog by dialogues.showNutrimentDetailDialog
        var selectedNutrimentData by dialogues.selectedNutrimentData

        // Sélection locale (non sauvegardée) du type d'expression des besoins
        val typeExpressionBesoinFromPrefs by viewModel.typeExpressionBesoin.collectAsState()
        val typeExpressionBesoinOverride by viewModel.typeExpressionBesoinOverride.collectAsState()
        var showTypeExpressionMenu by remember { mutableStateOf(false) }
        val typeExpressionOptions = remember { TypeExpressionBesoin.getValidUnits() }

        val effectiveTypeExpressionBesoin =
                typeExpressionBesoinOverride
                        ?: typeExpressionBesoinFromPrefs
                        ?: TypeExpressionBesoin.DEFAULT
        var showRationNutrientInspector by dialogues.showRationNutrientInspector

        val nutrimentsSelectionnesPreferences =
                remember(animal, preferencesApplication) {
                        val animalActuel = animal
                        val prefsApp = preferencesApplication
                        if (animalActuel != null && prefsApp != null) {
                                val preferencesEspece =
                                        prefsApp.getPreferencesEspece(animalActuel.getEspece())
                                val nutrimentsLabels =
                                        convertirPreferencesVersLabelsNutriments(preferencesEspece)
                                if (nutrimentsLabels.isNotEmpty()) {
                                        nutrimentsLabels
                                } else {
                                        listOf(
                                                "PROTEINE",
                                                "LIPIDE",
                                                "ENA",
                                                "CELLULOSE",
                                                "CENDRE",
                                                "CAL",
                                                "PHOS"
                                        )
                                }
                        } else {
                                listOf(
                                        "PROTEINE",
                                        "LIPIDE",
                                        "ENA",
                                        "CELLULOSE",
                                        "CENDRE",
                                        "CAL",
                                        "PHOS",
                                        "FE",
                                        "ZN",
                                        "CU",
                                        "MN",
                                        "I",
                                        "SE",
                                        "NA",
                                        "K",
                                        "MG",
                                        "CHL",
                                        "VITA",
                                        "VITD",
                                        "VITE",
                                        "VITB1",
                                        "VITB2",
                                        "VITB3",
                                        "VITB5",
                                        "VITB6",
                                        "VITB8",
                                        "VITB9",
                                        "VITB12",
                                        "O3",
                                        "O6",
                                        "AG205",
                                        "AG226",
                                        "EPADHA",
                                        "AG60",
                                        "AG80",
                                        "AG100",
                                        "LYSINE",
                                        "METHIONINE",
                                        "TRYPTOPHANE",
                                        "CAP",
                                        "O6O3",
                                        "KNA",
                                        "ZNCU",
                                        "TAURINE",
                                        "CARNITINE"
                                )
                        }
                }


        // tactile : téléphone, cibles de 48 dp
        val typeExpressionSelector: @Composable RowScope.(tactile: Boolean) -> Unit = { tactile ->
                Box {
                        Row(
                                modifier = Modifier
                                        .heightIn(min = if (tactile) AppSizes.buttonHeight else AppSizes.iconSizeXSmall)
                                        .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                                showTypeExpressionMenu = true
                                        }
                                        .padding(horizontal = AppSizes.paddingXSmall),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingXSmall)
                        ) {
                                Text(
                                        text =
                                                libelleExpressionBesoin(effectiveTypeExpressionBesoin),
                                        style = MaterialTheme.typography.caption,
                                        color = VetNutriColors.Primary
                                )
                                Icon(
                                        imageVector = Icons.Filled.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = VetNutriColors.Primary,
                                        modifier = Modifier.size(AppSizes.iconSizeXSmall)
                                )
                        }
                        DropdownMenu(
                                expanded = showTypeExpressionMenu,
                                onDismissRequest = { showTypeExpressionMenu = false }
                        ) {
                                typeExpressionOptions.forEach { type ->
                                        DropdownMenuItem(
                                                onClick = {
                                                        viewModel.setTypeExpressionBesoinOverride(
                                                                type
                                                        )
                                                        showTypeExpressionMenu = false
                                                }
                                        ) {
                                                Row(
                                                        verticalAlignment =
                                                                Alignment.CenterVertically,
                                                        horizontalArrangement =
                                                                Arrangement.spacedBy(
                                                                        AppSizes.paddingXSmall
                                                                )
                                                ) {
                                                        Text(
                                                                text =
                                                                        libelleExpressionBesoin(type),
                                                                style =
                                                                        MaterialTheme.typography.body2
                                                        )
                                                        if (type == effectiveTypeExpressionBesoin) {
                                                                Icon(
                                                                        imageVector =
                                                                                Icons.Filled.Check,
                                                                        contentDescription = null,
                                                                        tint =
                                                                                VetNutriColors
                                                                                        .Primary,
                                                                        modifier =
                                                                                Modifier.size(16.dp)
                                                                )
                                                        }
                                                }
                                        }
                                }
                        }
                }

                if (selectedRation != null && referenceUtilisee != null) {
                        IconWithTooltip(
                                imageVector = Icons.Filled.Share,
                                contentDescription = translate("ration.exportAnalysisPdf"),
                                tooltip = translate("ration.exportAnalysisPdf"),
                                tint = VetNutriColors.Primary,
                                modifier = Modifier.size(if (tactile) AppSizes.buttonHeight else AppSizes.iconSizeXSmall),
                                onClick = {
                                        val rationAExporter = selectedRation
                                        val animalActuel = animal
                                        if (rationAExporter != null && animalActuel != null) {
                                                val exportData =
                                                        fr.vetbrain.vetnutri_mp.Export.ExportData(
                                                                animal = animalActuel,
                                                                ration = rationAExporter,
                                                                reference = referenceUtilisee,
                                                                title =
                                                                        translate(AnimalDetail.RATION_ANALYSIS_TITLE) +
                                                                                rationAExporter.name.let { if (it.isNotBlank()) " - $it" else "" },
                                                                typeExpressionBesoin =
                                                                        effectiveTypeExpressionBesoin,
                                                                // Poids réel, ou poids de l'étape pour un plan évolutif
                                                                poidsAnimal =
                                                                        if (fr.vetbrain.vetnutri_mp.Data.VariablesEtape.estEtape(
                                                                                        selectedConsultation,
                                                                                        rationAExporter
                                                                                )
                                                                        ) poidsEffectif
                                                                        else consultationAnalysee?.weight,
                                                                poidsMetabolique =
                                                                        poidsMetabolique,
                                                                besoinEnergetiqueEntretien =
                                                                        besoinEnergetiqueStandard,
                                                                besoinEnergetiqueStandard =
                                                                        besoinEnergetiqueStandard,
                                                                besoinEnergetiqueTotal =
                                                                        besoinEnergetiqueTotal,
                                                                energieApportee = energieApportee,
                                                                energieAdditionnelle =
                                                                        energieAdditionnelle,
                                                                kCalcule = kCalcule,
                                                                kObserve = kObserve,
                                                                pourcentageCouverture =
                                                                        pourcentageCouverture,
                                                                equationRepository =
                                                                        equationRepository,
                                                                referencesMaladies =
                                                                        referencesMaladiesResolues
                                                        )
                                                coroutineScope.launch(
                                                        fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
                                                                .IO
                                                ) {
                                                        fr.vetbrain.vetnutri_mp.Export.PdfExporter
                                                                .exportDocument(
                                                                        fr.vetbrain.vetnutri_mp
                                                                                .Export
                                                                                .DocumentType
                                                                                .RATION_ANALYSIS,
                                                                        exportData,
                                                                        "analyse_ration_${animalActuel.nom}_${rationAExporter.name}.pdf"
                                                                )
                                                }
                                        }
                                }
                        )
                }
        }

        // État pour le dialog d'ajustement multi-nutriments
        var showMultiNutrientAdjustmentDialog by dialogues.showMultiNutrientAdjustmentDialog
        var showRecipeDialog by dialogues.showRecipeDialog
        var showSaveRecipeDialog by dialogues.showSaveRecipeDialog
        var newRecipeName by dialogues.newRecipeName

        // État pour le dialog de confirmation de suppression de ration
        var showDeleteRationDialog by dialogues.showDeleteRationDialog
        var rationToDelete by dialogues.rationToDelete

        // Dialog de gestion des recettes
        if (!isExamMode && showRecipeDialog) {
                RecipeDialog(
                        library = viewModel.recipeLibrary,
                        onApply = { recette ->
                                viewModel.applyRecipeToRation(recette)
                                showRecipeDialog = false
                        },
                        onClose = { showRecipeDialog = false }
                )
        }

        if (!isExamMode && showSaveRecipeDialog) {
                AlertDialog(
                        onDismissRequest = { showSaveRecipeDialog = false },
                        title = { Text(translate(RationKeys.CREATE_RECIPE)) },
                        text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                                singleLine = true,
                                                value = newRecipeName,
                                                onValueChange = { newRecipeName = it },
                                                label = { Text(translate(RationKeys.RECIPE_NAME)) },
                                                modifier = Modifier.fillMaxWidth()
                                        )
                                        val especeLabel = selectedRation?.espece?.let { Espece.getFromString(it)?.translateEnum() ?: it } ?: ""
                                        if (especeLabel.isNotEmpty()) {
                                                Text(
                                                        "${translate(Animal.SPECIES)}${deuxPoints()} $especeLabel",
                                                        style = MaterialTheme.typography.body2
                                                )
                                        }
                                }
                        },
                        confirmButton = {
                                Button(
                                        enabled = newRecipeName.isNotBlank(),
                                        onClick = {
                                                val ration = selectedRation
                                                if (ration != null && newRecipeName.isNotBlank()) {
                                                        coroutineScope.launch {
                                                                try {
                                                                        viewModel.saveRationAsRecipe(ration, newRecipeName)
                                                                        showSnackbar(
                                                                                "${translate(RationKeys.RECIPE_CREATED)} $newRecipeName"
                                                                        )
                                                                } catch (err: Exception) {
                                                                        err.rethrowIfCancellation()
                                                                        showSnackbar(
                                                                                "${translate(General.ERROR)}${deuxPoints()} ${err.message ?: translate(RationKeys.RECIPE_CREATE_ERROR_FALLBACK)}"
                                                                        )
                                                                } finally {
                                                                        showSaveRecipeDialog = false
                                                                }
                                                        }
                                                }
                                        }
                                ) { Text(translate(General.CREATE)) }
                        },
                        dismissButton = {
                                OutlinedButton(onClick = { showSaveRecipeDialog = false }) {
                                        Text(translate(General.CANCEL))
                                }
                        }
                )
        }

        // Afficher la vue d'ajout d'aliment si nécessaire
        if (showAddAlimentView && rationForAddAliment != null) {
                AddAlimentView(
                        viewModel = viewModel,
                        ration = rationForAddAliment!!,
                        onNavigateBack = {
                                showAddAlimentView = false
                                rationForAddAliment = null
                        },
                        besoinEnergetiqueTotal = besoinEnergetiqueTotal,
                        equationRepository = equationRepository,
                        onAddAliment = { aliment, quantite ->
                                // Ajout asynchrone pour garantir la version complète de l'aliment
                                coroutineScope.launch {
                                        val alimentComplet =
                                                viewModel.getAlimentComplet(aliment.uuid)
                                        if (alimentComplet == null) {
                                                showSnackbar(
                                                        translate(RationKeys.FOOD_NOT_FOUND_ERROR)
                                                )
                                                return@launch
                                        }
                                        // La sélection a pu changer pendant le chargement de l'aliment
                                        val consultation =
                                                selectedConsultation.orUserError(
                                                        translate("erreur.raison.aucuneConsultation")
                                                ) ?: return@launch
                                        val ration =
                                                rationForAddAliment.orUserError(
                                                        translate("erreur.raison.rationIndisponible")
                                                ) ?: return@launch
                                        val newAlimentRation =
                                                AlimentRation(
                                                        refAlimUnif = alimentComplet.uuid,
                                                        quantite = quantite,
                                                        aliment = alimentComplet,
                                                        refRation = ration.uuid
                                                )
                                        // Aliment déjà présent : quantité cumulée (une ligne par aliment en base)
                                        val updatedAliments =
                                                ajouterOuCumulerAliment(
                                                                ration.alimentMutableList,
                                                                newAlimentRation
                                                        )
                                                        .toMutableList()
                                        val updatedRation =
                                                ration.copy(alimentMutableList = updatedAliments)

                                        val updatedRations = consultation.rations.toMutableList()
                                        val rationIndex =
                                                updatedRations.indexOfFirst { it.uuid == ration.uuid }
                                        if (rationIndex < 0) {
                                                UserErrors.report(
                                                        translate("erreur.rationHorsConsultation", ration.name)
                                                )
                                                return@launch
                                        }
                                        updatedRations[rationIndex] = updatedRation
                                        viewModel.updateConsultation(
                                                consultation.copy(rations = updatedRations)
                                        )
                                        viewModel.selectRation(updatedRation)
                                        // Référence locale pour les ajouts suivants
                                        rationForAddAliment = updatedRation
                                        // Ne pas fermer la vue pour permettre l'ajout multiple
                                        // d'aliments
                                }
                        },
                        modifier = modifier
                )
        } else {
                val scrollState = rememberScrollState()
                // Hauteur de l'en-tête mesurée : la grille prend la place restante de la fenêtre,
                // sans descendre sous une hauteur lisible (la page défile alors, par exemple sous
                // le panneau d'un troupeau)
                var hauteurEnTete by remember { mutableStateOf(0) }
                val densite = LocalDensity.current

                BoxWithConstraints(Modifier.fillMaxSize()) {
                val hauteurGrille = maxOf(maxHeight - with(densite) { hauteurEnTete.toDp() }, AppSizes.hauteurMinGrilleRations)
                val grilleVisible = maxWidth - AppSizes.paddingMedium * 2 >= 600.dp
                Column(modifier = Modifier.fillMaxSize().verticalScroll(scrollState)) {
                        Column(Modifier.onSizeChanged { hauteurEnTete = it.height }) {
                        EnTeteRations(
                                dialogues = dialogues,
                                analyseGroupee = analyseGroupee,
                                analyseTroupeau = analyseTroupeau,
                                animal = animal,
                                apportsTroupeauEntier = apportsTroupeauEntier,
                                besoinEnergetiqueStandard = besoinEnergetiqueStandard,
                                besoinEnergetiqueTotal = besoinEnergetiqueTotal,
                                consultationAnalysee = consultationAnalysee,
                                effectiveTypeExpressionBesoin = effectiveTypeExpressionBesoin,
                                energieAdditionnelle = energieAdditionnelle,
                                energieApportee = energieApportee,
                                equationRepository = equationRepository,
                                etapeSelectionnee = etapeSelectionnee,
                                focusManager = focusManager,
                                isExamMode = isExamMode,
                                kCalcule = kCalcule,
                                kObserve = kObserve,
                                modifier = modifier,
                                nutrimentsSelectionnesPreferences = nutrimentsSelectionnesPreferences,
                                poidsMetabolique = poidsMetabolique,
                                pourcentageCouverture = pourcentageCouverture,
                                preferencesApplication = preferencesApplication,
                                rationAnalysisScope = rationAnalysisScope,
                                rationsActuelles = rationsActuelles,
                                rationsAffichees = rationsAffichees,
                                rationsProposees = rationsProposees,
                                referenceUtilisee = referenceUtilisee,
                                referencesMaladiesResolues = referencesMaladiesResolues,
                                selectedConsultation = selectedConsultation,
                                selectedRation = selectedRation,
                                showSnackbar = showSnackbar,
                                troupeauEntier = troupeauEntier,
                                typeExpressionSelector = { typeExpressionSelector(true) },
                                typeTroupeauAnalyse = typeTroupeauAnalyse,
                                viewModel = viewModel
                        )
                        // Catalogue synchronisé : aliments remplacés par une nouvelle version
                        selectedRation?.let { ration ->
                                NouvellesVersionsRation(
                                        aliments = ration.alimentMutableList,
                                        modifiable = !analyseGroupee && !isExamMode && !lectureSeuleFiche,
                                        onMettreAJour = viewModel::remplacerAlimentsParNouvelleVersion,
                                        modifier = Modifier.padding(horizontal = AppSizes.paddingMedium)
                                )
                        }
                        }

                        // Contenu principal - grille 2x2 de cartes (colonnes fixes 50/50).
                        // Sans consultation, seules des cartes vides seraient affichées : le
                        // message de sélection suffit (et la grille serait illisible sur téléphone).
                        // Écran étroit : l'en-tête affiche déjà rations, aliments et apports en une
                        // colonne (même seuil que EnTeteRations, marges comprises)
                        if (grilleVisible) GrilleRations(
                                dialogues = dialogues,
                                analyseGroupee = analyseGroupee,
                                analyseTroupeau = analyseTroupeau,
                                animal = animal,
                                apportsTroupeauEntier = apportsTroupeauEntier,
                                besoinEnergetiqueStandard = besoinEnergetiqueStandard,
                                besoinEnergetiqueTotal = besoinEnergetiqueTotal,
                                effectiveTypeExpressionBesoin = effectiveTypeExpressionBesoin,
                                energieApportee = energieApportee,
                                equationRepository = equationRepository,
                                focusManager = focusManager,
                                isExamMode = isExamMode,
                                modifier = modifier,
                                nutrimentsSelectionnesPreferences = nutrimentsSelectionnesPreferences,
                                poidsEffectif = poidsEffectif,
                                pourcentageCouverture = pourcentageCouverture,
                        poidsMetabolique = poidsMetabolique,
                                preferencesApplication = preferencesApplication,
                                rationAnalysisScope = rationAnalysisScope,
                                rationsActuelles = rationsActuelles,
                                rationsAffichees = rationsAffichees,
                                rationsProposees = rationsProposees,
                                referenceUtilisee = referenceUtilisee,
                                referencesMaladiesResolues = referencesMaladiesResolues,
                                selectedConsultation = selectedConsultation,
                                selectedRation = selectedRation,
                                showSnackbar = showSnackbar,
                                troupeauEntier = troupeauEntier,
                                typeExpressionSelector = { typeExpressionSelector(false) },
                                hauteur = hauteurGrille,
                                viewModel = viewModel
                        )

                        // Afficher le dialogue d'édition de ration si nécessaire
                        // Plan évolutif : nouvelle étape sous une ration
                        parentNouvelleEtape?.let { parent ->
                                selectedConsultation?.let { consultation ->
                                        EtapeEditDialog(
                                                titre = translate(Evolutive.NEW_STEP_TITLE_FORMAT, parent.name),
                                                consultation = consultation,
                                                etape = null,
                                                variablesRequises = variablesEtapeRequises,
                                                onDismiss = { parentNouvelleEtape = null },
                                                onSave = { poids, variables, libelle ->
                                                        parentNouvelleEtape = null
                                                        viewModel.ajouterEtape(parent, poids, variables, libelle)
                                                }
                                        )
                                }
                        }
                        // Plan évolutif : édition du poids et des variables d'une étape
                        etapeAEditer?.let { etape ->
                                selectedConsultation?.let { consultation ->
                                        EtapeEditDialog(
                                                titre = translate(Evolutive.EDIT_STEP_TITLE),
                                                consultation = consultation,
                                                etape = etape,
                                                variablesRequises = variablesEtapeRequises,
                                                onDismiss = { etapeAEditer = null },
                                                onSave = { poids, variables, libelle ->
                                                        etapeAEditer = null
                                                        viewModel.mettreAJourEtape(etape, poids, variables, libelle = libelle)
                                                }
                                        )
                                }
                        }
                        // Plan évolutif : synthèse ingrédients × étapes
                        parentSynthese?.let { parent ->
                                selectedConsultation?.let { consultation ->
                                        SynthesePlanDialog(
                                                consultation = consultation,
                                                parent = consultation.rations.firstOrNull { it.uuid == parent.uuid } ?: parent,
                                                bilans = bilansEtapes,
                                                onQuantite = { etape, ref, quantite ->
                                                        viewModel.mettreAJourQuantiteEtape(etape, ref, quantite)
                                                },
                                                onPropager = {
                                                        val source = consultation.rations.firstOrNull { it.uuid == parent.uuid } ?: parent
                                                        val ajouts = viewModel.propagerAlimentsEtape(source)
                                                        showSnackbar(translate(Evolutive.PROPAGATE_DONE, ajouts.toString()))
                                                },
                                                onDismiss = { parentSynthese = null }
                                        )
                                }
                        }

                        if (showRationEditDialog) {
                                RationEditDialog(
                                        ration = rationToEdit,
                                        onDismiss = {
                                                showRationEditDialog = false
                                                rationToEdit = null
                                        },
                                        onSave = { updatedRation ->
                                                if (rationToEdit == null) {
                                                        // Création d'une nouvelle ration
                                                        // Assurer que la ration est liée à
                                                        // la
                                                        // consultation
                                                        val newRation =
                                                                updatedRation.copy(
                                                                        idConsult =
                                                                                selectedConsultation
                                                                                        ?.uuid
                                                                                        ?: ""
                                                                )

                                                        selectedConsultation?.let { consultation ->
                                                                // Créer une copie de la
                                                                // liste des
                                                                // rations et y ajouter la
                                                                // nouvelle
                                                                // ration
                                                                val updatedRations =
                                                                        consultation.rations
                                                                                .toMutableList()
                                                                updatedRations.add(newRation)

                                                                // Mettre à jour la
                                                                // consultation
                                                                // avec la nouvelle liste de
                                                                // rations
                                                                val updatedConsultation =
                                                                        consultation.copy(
                                                                                rations =
                                                                                        updatedRations
                                                                        )

                                                                // Sauvegarder la
                                                                // consultation mise
                                                                // à jour
                                                                viewModel.updateConsultation(
                                                                        updatedConsultation
                                                                )

                                                                // Sélectionner la nouvelle
                                                                // ration
                                                                viewModel.selectRation(newRation)

                                                                showSnackbar(
                                                                        translate(
                                                                                RationKeys.CREATED,
                                                                                newRation.name
                                                                        )
                                                                )
                                                        }
                                                } else {
                                                        // Mise à jour d'une ration
                                                        // existante
                                                        viewModel.updateRation(updatedRation)
                                                        showSnackbar(
                                                                translate(
                                                                        RationKeys.UPDATED,
                                                                        updatedRation.name
                                                                )
                                                        )
                                                }

                                                showRationEditDialog = false
                                                rationToEdit = null
                                        }
                                )
                        }

                        // Dialogues d'agrandissement des sections
                        if (showMetabolicValuesDialog) {
                                MetabolicValuesDialog(
                                        selectedConsultation = consultationAnalysee,
                                        poidsCalcul = poidsEffectif,
                                        poidsMetabolique = poidsMetabolique,
                                        besoinEnergetiqueStandard = besoinEnergetiqueStandard,
                                        besoinEnergetiqueTotal = besoinEnergetiqueTotal,
                                        kObserve = kObserve,
                                        kCalcule = kCalcule,
                                        referenceUtilisee = referenceUtilisee,
                                        onDismiss = { showMetabolicValuesDialog = false }
                                )
                        }

                        if (showCoefficientsDialog) {
                                CoefficientsDialog(
                                        selectedConsultation = consultationAnalysee,
                                        viewModel = viewModel,
                                        onDismiss = { showCoefficientsDialog = false }
                                )
                        }
                }
                }

                // Dialog détaillé de nutriment
                if (showNutrimentDetailDialog && selectedNutrimentData != null) {
                        val (valeurNutritionnelle, ration) = selectedNutrimentData!!
                        NutrientDetailDialog(
                                valeurNutritionnelle = valeurNutritionnelle,
                                ration = ration,
                                poidsMetabolique = poidsMetabolique,
                                referenceUtilisee = referenceUtilisee,
                                besoinEnergetiqueEntretien = besoinEnergetiqueStandard,
                                besoinEnergetiqueCible = besoinEnergetiqueTotal,
                                poidsAnimal = poidsEffectif,
                                espece = animal?.getEspece() ?: Espece.CHIEN,
                                preferences = preferencesApplication,
                                equationRepository = equationRepository,
                                referencesMaladies = referencesMaladiesResolues,
                                onDismiss = {
                                        showNutrimentDetailDialog = false
                                        selectedNutrimentData = null
                                }
                        )
                }

                // Dialog d'ajustement multi-nutriments
                if (showMultiNutrientAdjustmentDialog &&
                                selectedRation != null &&
                                referenceUtilisee != null &&
                                besoinEnergetiqueTotal != null &&
                                // Lu plus bas avec !! : sans ce test, plantage tant que le BEE
                                // n'est pas calculé
                                besoinEnergetiqueStandard != null
                ) {
                        val ration = selectedRation!!
                        val reference = referenceUtilisee!!
                        val besoinEnergetique = besoinEnergetiqueTotal!!

                        MultiNutrientAdjustmentView(
                                ration = ration,
                                referenceUtilisee = reference,
                                besoinEnergetiqueTotal = besoinEnergetique,
                                besoinEnergetiqueStandard = besoinEnergetiqueStandard!!,
                                poidsAnimal = poidsEffectif,
                                poidsMetabolique = poidsMetabolique,
                                equationRepository = equationRepository,
                                onConfirm = { result ->
                                        if (result.success) {
                                                // Appliquer les ajustements à la ration
                                                result.adjustedAliments?.let { adjustedAliments ->
                                                        coroutineScope.launch {
                                                                viewModel.updateRationAliments(
                                                                        ration,
                                                                        adjustedAliments
                                                                )
                                                                // Un message propose d'annuler (AnimalDetailView)
                                                        }
                                                }
                                        } else {
                                                showSnackbar(
                                                        "${translate(General.ERROR)}${deuxPoints()} ${result.message}"
                                                )
                                        }
                                        showMultiNutrientAdjustmentDialog = false
                                },
                                onDismiss = { showMultiNutrientAdjustmentDialog = false }
                        )
                }

                // Dialog de confirmation de suppression de ration
                if (showDeleteRationDialog) {
                        val rationCible = rationToDelete
                        if (rationCible != null) {
                                AlertDialog(
                                        onDismissRequest = {
                                                showDeleteRationDialog = false
                                                rationToDelete = null
                                        },
                                        title = {
                                                Text(
                                                        translate(RationKeys.DELETE_CONFIRM_TITLE),
                                                        style = MaterialTheme.typography.h6,
                                                        color = VetNutriColors.Error
                                                )
                                        },
                                        text = {
                                                Text(
                                                        translate(
                                                                RationKeys.DELETE_CONFIRM_MESSAGE,
                                                                rationCible.name
                                                        ),
                                                        style = MaterialTheme.typography.body1
                                                )
                                        },
                                        confirmButton = {
                                                Button(
                                                        onClick = {
                                                                viewModel.removeRationFromConsultation(
                                                                        rationCible
                                                                )
                                                                showSnackbar(
                                                                        translate(
                                                                                RationKeys.DELETED,
                                                                                rationCible.name
                                                                        )
                                                                )
                                                                showDeleteRationDialog = false
                                                                rationToDelete = null
                                                        },
                                                        colors =
                                                                ButtonDefaults.buttonColors(
                                                                        backgroundColor =
                                                                                VetNutriColors.Error,
                                                                        contentColor =
                                                                                VetNutriColors.OnError
                                                                )
                                                ) { Text(translate(General.DELETE)) }
                                        },
                                        dismissButton = {
                                                TextButton(
                                                        onClick = {
                                                                showDeleteRationDialog = false
                                                                rationToDelete = null
                                                        }
                                                ) { Text(translate(General.CANCEL)) }
                                        }
                                )
                        }
                }
        }
}

/** « Pour 1000 kcal de besoin » : le dénominateur est le besoin de l'animal, pas l'énergie de la ration. */
private fun libelleExpressionBesoin(type: fr.vetbrain.vetnutri_mp.Enumer.TypeExpressionBesoin): String =
        if (type == fr.vetbrain.vetnutri_mp.Enumer.TypeExpressionBesoin.PAR_KCAL) translate("rations.pour1000kcalDeBesoin")
        else type.unitReqEnum.translateEnum()
