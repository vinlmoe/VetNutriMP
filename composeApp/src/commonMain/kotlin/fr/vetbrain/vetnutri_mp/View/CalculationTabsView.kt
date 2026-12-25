package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Components.RetourSysteme
import fr.vetbrain.vetnutri_mp.Components.AdaptiveTabRow
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.AnimalDetail
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Reference
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.ConseilRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.PlatformDispatcher
import fr.vetbrain.vetnutri_mp.ViewModel.BiblioRefViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EquationViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.NewReferenceEvViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ReferenceEvViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

/**
 * Vue à onglets pour naviguer entre les équations, les références bibliographiques et les besoins
 * nutritionnels
 *
 * @param equationViewModel ViewModel pour les équations
 * @param biblioRefViewModel ViewModel pour les références bibliographiques
 * @param referenceEvViewModel ViewModel pour les références évaluées
 * @param onNavigateBack Callback pour revenir à l'écran précédent
 * @param onEditReferenceEv Callback pour éditer une référence évaluée
 * @param onCreateReferenceEv Callback pour créer une nouvelle référence évaluée
 * @param selectedTab Index de l'onglet sélectionné (par défaut 0)
 * @param onTabChanged Callback appelé quand l'onglet change
 * @param modifier Modifier à appliquer à la vue
 * @param biblioRefRepository Repository pour les références bibliographiques
 * @param equationRepository Repository pour les équations
 * @param referenceEvRepository Repository pour les références évaluées
 * @param platformDispatcher Dispatcher pour les opérations asynchrones
 */
@Composable
fun CalculationTabsView(
        equationViewModel: EquationViewModel,
        biblioRefViewModel: BiblioRefViewModel,
        referenceEvViewModel: ReferenceEvViewModel,
        conseilRepository: ConseilRepository,
        onNavigateBack: () -> Unit,
        onEditReferenceEv: (String) -> Unit,
        onCreateReferenceEv: () -> Unit,
        onBulkEditReferences: (List<String>) -> Unit = {},
        onEditConseil: (String) -> Unit,
        onCreateConseil: () -> Unit,
        selectedTab: Int = 0,
        onTabChanged: (Int) -> Unit = {},
        modifier: Modifier = Modifier,
        isExamMode: Boolean = false,
        biblioRefRepository: BiblioRefRepository? = null,
        equationRepository: EquationRepository? = null,
        referenceEvRepository: ReferenceEvRepositoryInterface? = null,
        platformDispatcher: PlatformDispatcher? = null
) {
        var selectedEquationId by remember { mutableStateOf<String?>(null) }
        var selectedBiblioRefId by remember { mutableStateOf<String?>(null) }
        var isCreatingBiblioRef by remember { mutableStateOf(false) }
        var isCreatingEquation by remember { mutableStateOf(false) }
        var selectedReferenceEvId by remember { mutableStateOf<String?>(null) }
        var isEditingReferenceEv by remember { mutableStateOf(false) }

        // Gérer l'édition d'une équation existante
        if (selectedEquationId != null) {
                EquationEditView(
                        viewModel = equationViewModel,
                        equationId = selectedEquationId,
                        onNavigateBack = { selectedEquationId = null }
                )
                return
        }

        // Gérer la création d'une nouvelle équation
        if (isCreatingEquation) {
                EquationEditView(
                        viewModel = equationViewModel,
                        equationId = null,
                        onNavigateBack = { isCreatingEquation = false }
                )
                return
        }

        // Gérer l'édition d'une référence bibliographique existante
        if (selectedBiblioRefId != null) {
                BiblioRefEditView(
                        viewModel = biblioRefViewModel,
                        biblioRefId = selectedBiblioRefId,
                        onNavigateBack = { selectedBiblioRefId = null }
                )
                return
        }

        // Gérer la création d'une nouvelle référence bibliographique
        if (isCreatingBiblioRef) {
                BiblioRefEditView(
                        viewModel = biblioRefViewModel,
                        biblioRefId = null,
                        onNavigateBack = { isCreatingBiblioRef = false }
                )
                return
        }

        // Gérer l'édition d'une référence évaluée en interne
        if (isEditingReferenceEv &&
                        selectedReferenceEvId != null &&
                        biblioRefRepository != null &&
                        equationRepository != null &&
                        referenceEvRepository != null &&
                        platformDispatcher != null
        ) {
                // Gardé entre deux recompositions : recréé à chaque recomposition, il repartait d'une
                // référence vide (« Nouvelle référence ») et l'enregistrement ne revenait plus à la liste.
                val referenceEvEditViewModel =
                        rememberViewModel(selectedReferenceEvId, referenceEvRepository) {
                                NewReferenceEvViewModel(
                                        repository = referenceEvRepository,
                                        equationRepository = equationRepository,
                                        biblioRefRepository = biblioRefRepository
                                )
                        }
                NewReferenceEvEditView(
                        viewModel = referenceEvEditViewModel,
                        referenceId = selectedReferenceEvId,
                        onNavigateBack = {
                                isEditingReferenceEv = false
                                selectedReferenceEvId = null
                        },
                        modifier = Modifier.fillMaxSize()
                )
                return
        }

        RetourSysteme(onNavigateBack)
        Column(modifier = modifier.fillMaxSize()) {
                TopAppBar(
                        title = { Text(translate("calculationTabs.title")) },
                        navigationIcon = {
                                IconButton(onClick = onNavigateBack) {
                                        Icon(
                                                imageVector = AppIcons.ArrowBack,
                                                contentDescription = AnimalDetail.BACK.translate()
                                        )
                                }
                        },
                        // Barre claire, comme Paramètres et les listes
                        backgroundColor = MaterialTheme.colors.surface,
                        contentColor = MaterialTheme.colors.onSurface,
                        elevation = 0.dp
                )

                AdaptiveTabRow(
                        selectedTabIndex = selectedTab,
                        tabCount = 4,
                        backgroundColor = MaterialTheme.colors.surface,
                        contentColor = VetNutriColors.Primary
                ) {
                        Tab(
                                selected = selectedTab == 0,
                                onClick = { onTabChanged(0) },
                                text = { Text(Reference.TAB_EQUATIONS.translate()) }
                        )
                        Tab(
                                selected = selectedTab == 1,
                                onClick = { onTabChanged(1) },
                                text = { Text(translate("calculationTabs.biblioRefTab")) }
                        )
                        Tab(
                                selected = selectedTab == 2,
                                onClick = { onTabChanged(2) },
                                text = { Text(translate("calculationTabs.calculationSystemsTab")) }
                        )
                        Tab(
                                selected = selectedTab == 3,
                                onClick = { if (!isExamMode) onTabChanged(3) },
                                modifier = Modifier.alpha(if (isExamMode) 0.5f else 1f),
                                text = { Text(translate("calculationTabs.customAdviceTab")) }
                        )
                }

                when (selectedTab) {
                        0 ->
                                EquationListView(
                                        viewModel = equationViewModel,
                                        onEditEquation = { selectedEquationId = it },
                                        onCreateEquation = { isCreatingEquation = true }
                                )
                        1 ->
                                BiblioRefListView(
                                        viewModel = biblioRefViewModel,
                                        onEditBiblioRef = { selectedBiblioRefId = it },
                                        onCreateBiblioRef = { isCreatingBiblioRef = true }
                                )
                        2 ->
                                NutrientRequirementView(
                                        viewModel = referenceEvViewModel,
                                        onEditReference = { referenceEvId ->
                                                selectedReferenceEvId = referenceEvId
                                                isEditingReferenceEv = true
                                        },
                                        onCreateReference = onCreateReferenceEv,
                                        onEditNutrients = { referenceEvId ->
                                                selectedReferenceEvId = referenceEvId
                                                isEditingReferenceEv = true
                                        },
                                        onBulkEdit = onBulkEditReferences
                                )
                        3 ->
                                if (isExamMode) {
                                        Box(
                                                modifier = Modifier.fillMaxSize().padding(16.dp),
                                                contentAlignment = Alignment.Center
                                        ) {
                                                Text(translate("calculationTabs.customAdviceUnavailableExamMode"))
                                        }
                                } else {
                                        ConseilsPersonnalisesView(
                                                conseilRepository = conseilRepository,
                                                onNavigateBack = onNavigateBack,
                                                onEditConseil = onEditConseil,
                                                onCreateConseil = onCreateConseil
                                        )
                                }
                }
        }
}

/**
 * Vue temporaire pour afficher les besoins nutritionnels À développer ultérieurement avec un
 * ViewModel dédié
 */
@Composable
fun NutrientRequirementViewTemp() {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                Text(translate("calculationTabs.featureInDevelopment"), style = MaterialTheme.typography.h5)

                Text(
                        translate("calculationTabs.featureInDevelopmentDesc"),
                        style = MaterialTheme.typography.body1,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 16.dp)
                )
        }
}

sealed class Screen {
        object List : Screen()
        object Create : Screen()
        object Detail : Screen()
        object FoodList : Screen()
        object FoodEdit : Screen()
        object BiblioRefList : Screen()
        object BiblioRefEdit : Screen()
        object EquationList : Screen()
        object EquationEdit : Screen()
        object CalculationTabs : Screen()
        object ReferenceEvList : Screen()
        object ReferenceEvEdit : Screen()
}
