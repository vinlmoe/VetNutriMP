package fr.vetbrain.vetnutri_mp.Navigation

import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.ConseilRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Repository.PreferencesRepository
import fr.vetbrain.vetnutri_mp.Repository.RecipeRepository
import fr.vetbrain.vetnutri_mp.Utils.PlatformDispatcher
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalDetailViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalListViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.BackupRestoreViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.BiblioRefViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.BulkAddBiblioToFoodsViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.BulkReferenceEditorViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.CreateAnimalViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.CrossConsultationAnalysisViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EquationViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ExamGradingViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FoodEditViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FoodListViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ImportViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.NewReferenceEvViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ReferenceEvViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.LegacyMigrationViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.MultiRationViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SettingsViewModel

internal data class AppNavModels(
    val animalListViewModel: AnimalListViewModel,
    val animalDetailViewModel: AnimalDetailViewModel,
    val createAnimalViewModel: CreateAnimalViewModel,
    val settingsViewModel: SettingsViewModel,
    val foodListViewModel: FoodListViewModel,
    val foodEditViewModel: FoodEditViewModel,
    val biblioRefViewModel: BiblioRefViewModel,
    val referenceEvViewModel: ReferenceEvViewModel,
    val newReferenceEvViewModel: NewReferenceEvViewModel,
    val equationViewModel: EquationViewModel,
    val importViewModel: ImportViewModel,
    val examGradingViewModel: ExamGradingViewModel,
    val crossAnalysisViewModel: CrossConsultationAnalysisViewModel,
    val bulkReferenceEditorViewModel: BulkReferenceEditorViewModel,
    val backupRestoreViewModel: BackupRestoreViewModel?,
    val legacyMigrationViewModel: LegacyMigrationViewModel,
    val bulkAddBiblioToFoodsViewModel: BulkAddBiblioToFoodsViewModel,
    val multiRationViewModel: MultiRationViewModel,
    val fabricationAlimentViewModel: FabricationAlimentViewModel,
    val previsionPoidsViewModel: fr.vetbrain.vetnutri_mp.ViewModel.PrevisionPoidsViewModel,
    /** Cas envoyés pour avis : partagé par l'écran des cas et la fiche animal (cas ouvert, commentaires). */
    val casViewModel: fr.vetbrain.vetnutri_mp.ViewModel.CasViewModel
)

internal data class AppNavRepositories(
    val equationRepository: EquationRepository,
    val recipeRepository: RecipeRepository,
    val conseilRepository: ConseilRepository,
    val biblioRefRepository: BiblioRefRepository,
    val referenceRepository: ReferenceEvRepositoryInterface,
    val platformDispatcher: PlatformDispatcher,
    val preferencesRepository: PreferencesRepository
)
