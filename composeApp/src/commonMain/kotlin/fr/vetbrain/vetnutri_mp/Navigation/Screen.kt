package fr.vetbrain.vetnutri_mp.Navigation

internal sealed class Screen {
    object List : Screen()
    object Create : Screen()
    object Detail : Screen()
    object FoodList : Screen()
    object FoodEdit : Screen()
    object CalculationTabs : Screen()
    object BulkReferenceEditor : Screen()
    object NewReferenceEvEdit : Screen()
    object ConseilEdit : Screen()
    object Settings : Screen()
    object SpeciesPreferences : Screen()
    object BackupRestore : Screen()
    object CrossAnalysis : Screen()
    object CrossAnalysisResults : Screen()
    object CrossAnalysisGrading : Screen()
    object LegacyMigration : Screen()
    object BulkAddBiblioToFoods : Screen()
    object MultiRation : Screen()
    /** Fabrication d'un aliment complet à partir de matières premières. */
    object Fabrication : Screen()
    object ExamensEnLigne : Screen()
    /** Cas envoyés pour avis ou correction, et cas reçus (compte connecté). */
    object CasEnvoyes : Screen()
    object AdministrationSite : Screen()
}
