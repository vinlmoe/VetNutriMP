package fr.vetbrain.vetnutri_mp.Navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import fr.vetbrain.vetnutri_mp.Components.EcouterRetourSysteme
import fr.vetbrain.vetnutri_mp.Components.LocalPileRetour
import fr.vetbrain.vetnutri_mp.Components.PileRetour

/**
 * Écran que montre le bouton Retour de [ecran] (mêmes destinations que `onNavigateBack` dans
 * [AppNavHost]) ; null pour la liste des animaux, l'accueil de l'application.
 */
internal fun AppNavController.ecranDeRetour(ecran: Screen = screen): Screen? = when (ecran) {
    Screen.List -> null
    Screen.Detail -> detailReturnScreen
    Screen.Settings -> retourParametres
    Screen.FoodEdit -> Screen.FoodList
    Screen.BiblioRefEdit -> Screen.BiblioRefList
    Screen.EquationEdit, Screen.ReferenceEvNutrient -> Screen.EquationList
    Screen.ReferenceEvTabs -> Screen.ReferenceEvList
    Screen.BulkReferenceEditor, Screen.NewReferenceEvEdit, Screen.ConseilEdit -> Screen.CalculationTabs
    Screen.SpeciesPreferences, Screen.BackupRestore, Screen.LegacyMigration,
    Screen.BulkAddBiblioToFoods, Screen.AdministrationSite -> Screen.Settings
    Screen.CrossAnalysisGrading, Screen.CrossAnalysisResults -> Screen.CrossAnalysis
    Screen.Create, Screen.FoodList, Screen.CalculationTabs, Screen.BiblioRefList, Screen.EquationList,
    Screen.ReferenceEvList, Screen.CrossAnalysis, Screen.MultiRation, Screen.Fabrication,
    Screen.ExamensEnLigne, Screen.CasEnvoyes, Screen.TestYellowBox -> Screen.List
}

/** Nombre de Retour entre l'écran affiché et la liste des animaux. */
internal fun AppNavController.profondeurEcran(): Int {
    val vus = mutableSetOf<Screen>()
    var ecran: Screen? = screen
    // Une fiche et Paramètres peuvent se renvoyer l'un à l'autre : s'arrêter à l'écran déjà vu
    while (ecran != null && vus.add(ecran)) ecran = ecranDeRetour(ecran)
    return if (ecran == null) vus.size - 1 else vus.size
}

/**
 * Retour du système dans l'application : l'écran affiché répond (sa barre du haut, ou une partie ouverte
 * par-dessus) ; un écran sans bouton Retour ramène à celui qui le précède.
 */
internal class RetourApplication(private val nav: AppNavController) {
    val pile = PileRetour()

    /** 0 sur la liste des animaux ; un niveau de plus par partie ouverte dans l'écran affiché. */
    val profondeur: Int
        get() = if (nav.screen == Screen.List) pile.taille else nav.profondeurEcran() + (pile.taille - 1).coerceAtLeast(0)

    fun revenir() {
        if (!pile.revenir()) nav.ecranDeRetour()?.let(nav::navigate)
    }
}

/** Relie le Retour du système aux écrans de [contenu]. */
@Composable
internal fun AvecRetourSysteme(nav: AppNavController, contenu: @Composable () -> Unit) {
    val retour = remember(nav) { RetourApplication(nav) }
    val profondeur by remember(retour) { derivedStateOf { retour.profondeur } }
    EcouterRetourSysteme(profondeur, retour::revenir)
    CompositionLocalProvider(LocalPileRetour provides retour.pile, content = contenu)
}
