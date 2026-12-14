package fr.vetbrain.vetnutri_mp

import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.DataBase.*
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

/**
 * Dépendances de l'application (injection manuelle), communes aux applications installées
 * (`rememberAppContainer`, base Room) et à la version web (`EnLigne/ConteneurWeb`, données de
 * l'espace en ligne). Les vues et ViewModels ne voient que les interfaces de dépôt.
 */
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

/** Accès aux tables : la base Room (`AppDatabase`) ou, en ligne, `EnLigne/DaosEnLigne`. */
interface DaosApplication {
    fun foodDao(): FoodDao
    fun animalDao(): AnimalDao
    fun consultationDao(): ConsultationDao
    fun recipeDao(): RecipeDao
    fun nutrientValueDao(): NutrientValueDao
    fun customNutrientDao(): CustomNutrientDao
    fun biblioRefDao(): BiblioRefDao
    fun alimentBiblioRefDao(): AlimentBiblioRefDao
    fun equationDao(): EquationDao
    fun referenceEvDao(): ReferenceEvDao
    fun htmlSectionDao(): HtmlSectionDao
    fun examGradingDao(): ExamGradingDao
    fun energyPerSpeciesDao(): EnergyPerSpeciesDao
    fun multiRationExplorationDao(): MultiRationExplorationDao
    fun weightForecastLogDao(): WeightForecastLogDao
}

/**
 * Dépôts des données de l'application et dépôt d'import / export qui les combine, construits sur
 * des [DaosApplication]. Seule construction de ces dépôts : `rememberAppContainer` et l'outil
 * d'export des lignes du catalogue (`Outils/ExportLignesCatalogue`, desktop) passent par
 * `RoomRepositories`, la version web par `ConteneurWeb` : même câblage partout.
 */
open class DepotsDonnees(daos: DaosApplication) {
    val animalRepository = DatabaseAnimalRepository(
        daos.animalDao(),
        daos.foodDao(),
        daos.nutrientValueDao()
    )
    val foodRepository = DatabaseFoodRepository(
        daos.foodDao(),
        daos.nutrientValueDao(),
        daos.customNutrientDao(),
        daos.alimentBiblioRefDao(),
        daos.biblioRefDao(),
        daos.energyPerSpeciesDao()
    )
    val consultationRepository = DatabaseConsultationRepository(daos.consultationDao(), foodRepository)
    val recipeRepository = DatabaseRecipeRepository(daos.recipeDao(), daos.foodDao())
    val biblioRefRepository = DatabaseBiblioRefRepository(daos.biblioRefDao())
    val equationRepository = DatabaseEquationRepository(daos.equationDao(), daos.biblioRefDao())
    val conseilRepository = DatabaseConseilRepository(daos.htmlSectionDao())
    val referenceRepository = DatabaseReferenceEvRepository(
        daos.referenceEvDao(),
        daos.equationDao(),
        daos.biblioRefDao()
    )
    val examGradingRepository = DatabaseExamGradingRepository(daos.examGradingDao())
    val multiRationExplorationRepository = DatabaseMultiRationExplorationRepository(daos.multiRationExplorationDao())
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
