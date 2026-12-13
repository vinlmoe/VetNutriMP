package fr.vetbrain.vetnutri_mp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import fr.vetbrain.vetnutri_mp.DataBase.RoomSyncLocalStore
import fr.vetbrain.vetnutri_mp.Sync.SyncManager
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.ConseilRepository
import fr.vetbrain.vetnutri_mp.Repository.ConsultationRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseAnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseBiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseConseilRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseConsultationRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseEquationRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseExamGradingRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseFoodRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseRecipeRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseReferenceEvRepository
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository
import fr.vetbrain.vetnutri_mp.Repository.FoodRepository
import fr.vetbrain.vetnutri_mp.Repository.PreferencesRepository
import fr.vetbrain.vetnutri_mp.Repository.RecipeRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Repository.ExamGradingRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseMultiRationExplorationRepository
import fr.vetbrain.vetnutri_mp.Repository.MultiRationExplorationRepository
import fr.vetbrain.vetnutri_mp.Service.FileService
import fr.vetbrain.vetnutri_mp.Service.StartupService
import fr.vetbrain.vetnutri_mp.Utils.createPreferencesStorage

data class AppContainer(
    val animalRepository: AnimalRepository,
    val foodRepository: FoodRepository,
    val consultationRepository: ConsultationRepository,
    val examGradingRepository: ExamGradingRepository,
    val recipeRepository: RecipeRepository,
    val biblioRefRepository: BiblioRefRepository,
    val equationRepository: EquationRepository,
    val conseilRepository: ConseilRepository,
    val referenceRepository: ReferenceEvRepositoryInterface,
    val exportImportRepository: ExportImportRepository,
    val fileService: FileService,
    val startupService: StartupService,
    val preferencesRepository: PreferencesRepository,
    val multiRationExplorationRepository: MultiRationExplorationRepository,
    val previsionPoidsRepository: fr.vetbrain.vetnutri_mp.Repository.PrevisionPoidsRepository,
    /** Compte et synchronisation avec le serveur (facultatif : sans compte, rien ne change). */
    val synchronisation: SynchronisationService
)

/**
 * Dépôts Room des données de l'application et dépôt d'import / export qui les combine. Seule
 * construction de ces dépôts : [rememberAppContainer] et l'outil d'export des lignes du catalogue
 * (`Outils/ExportLignesCatalogue`, desktop) passent par ici et suivent donc le même câblage.
 */
class RoomRepositories(appDatabase: AppDatabase) {
    val animalRepository = DatabaseAnimalRepository(
        appDatabase.animalDao(),
        appDatabase.foodDao(),
        appDatabase.nutrientValueDao()
    )
    val foodRepository = DatabaseFoodRepository(
        appDatabase.foodDao(),
        appDatabase.nutrientValueDao(),
        appDatabase.customNutrientDao(),
        appDatabase.alimentBiblioRefDao(),
        appDatabase.biblioRefDao(),
        appDatabase.energyPerSpeciesDao()
    )
    val consultationRepository = DatabaseConsultationRepository(appDatabase.consultationDao(), foodRepository)
    val recipeRepository = DatabaseRecipeRepository(appDatabase.recipeDao(), appDatabase.foodDao())
    val biblioRefRepository = DatabaseBiblioRefRepository(appDatabase.biblioRefDao())
    val equationRepository = DatabaseEquationRepository(appDatabase.equationDao(), appDatabase.biblioRefDao())
    val conseilRepository = DatabaseConseilRepository(appDatabase.htmlSectionDao())
    val referenceRepository = DatabaseReferenceEvRepository(
        appDatabase.referenceEvDao(),
        appDatabase.equationDao(),
        appDatabase.biblioRefDao()
    )
    val exportImportRepository = ExportImportRepository(
        animalRepository = animalRepository,
        foodRepository = foodRepository,
        equationRepository = equationRepository,
        referenceRepository = referenceRepository,
        biblioRepository = biblioRefRepository,
        consultationRepository = consultationRepository,
        recipeRepository = recipeRepository,
        conseilRepository = conseilRepository
    )
}

@Composable
fun rememberAppContainer(appDatabase: AppDatabase): AppContainer {
    val depots = remember { RoomRepositories(appDatabase) }
    val animalRepository = depots.animalRepository
    val foodRepository = depots.foodRepository
    val consultationRepository = depots.consultationRepository
    val examGradingRepository = remember { DatabaseExamGradingRepository(appDatabase.examGradingDao()) }
    val recipeRepository = depots.recipeRepository
    val biblioRefRepository = depots.biblioRefRepository
    val equationRepository = depots.equationRepository
    val conseilRepository = depots.conseilRepository
    val referenceRepository = depots.referenceRepository
    val exportImportRepository = depots.exportImportRepository
    val fileService = remember { createFileService() }
    val startupService = remember { StartupService(exportImportRepository, fileService) }
    val preferencesRepository = remember { PreferencesRepository(createPreferencesStorage()) }
    val multiRationExplorationRepository =
        remember { DatabaseMultiRationExplorationRepository(appDatabase.multiRationExplorationDao()) }
    val previsionPoidsRepository = remember {
        fr.vetbrain.vetnutri_mp.Repository.DatabasePrevisionPoidsRepository(
            appDatabase.weightForecastLogDao(), createPreferencesStorage()
        )
    }

    // Une instance par base : ses passages tournent sur AppDispatchers.IO dans ce scope, annulé
    // quand l'application quitte la composition (App.kt appelle aussi arreter()).
    val synchronisationScope = rememberCoroutineScope()
    val synchronisation: SynchronisationService = remember(appDatabase) {
        SyncManager(store = RoomSyncLocalStore(appDatabase), scope = synchronisationScope)
    }

    return AppContainer(
        animalRepository = animalRepository,
        foodRepository = foodRepository,
        consultationRepository = consultationRepository,
        examGradingRepository = examGradingRepository,
        recipeRepository = recipeRepository,
        biblioRefRepository = biblioRefRepository,
        equationRepository = equationRepository,
        conseilRepository = conseilRepository,
        referenceRepository = referenceRepository,
        exportImportRepository = exportImportRepository,
        fileService = fileService,
        startupService = startupService,
        preferencesRepository = preferencesRepository,
        multiRationExplorationRepository = multiRationExplorationRepository,
        previsionPoidsRepository = previsionPoidsRepository,
        synchronisation = synchronisation
    )
}
