package fr.vetbrain.vetnutri_mp.Navigation

import kotlin.test.Test
import kotlin.test.assertEquals

/** Retour du système (Android, navigateur) : même chemin que les boutons Retour des écrans. */
class RetourApplicationTest {
    private val nav = AppNavController()
    private val retour = RetourApplication(nav)

    @Test
    fun surLaListe_rienNEstRetenu() {
        assertEquals(0, retour.profondeur)
        retour.revenir()
        assertEquals(Screen.List, nav.screen)
    }

    @Test
    fun ecranSansBoutonRetour_reculeJusquALaListe() {
        nav.navigate(Screen.Settings)
        nav.navigate(Screen.LegacyMigration)
        assertEquals(2, retour.profondeur)
        retour.revenir()
        assertEquals(Screen.Settings, nav.screen)
        retour.revenir()
        assertEquals(Screen.List, nav.screen)
        assertEquals(0, retour.profondeur)
    }

    @Test
    fun parametresOuvertsDepuisUneFiche_yRamenent() {
        nav.navigate(Screen.Detail)
        nav.ouvrirParametres()
        assertEquals(2, retour.profondeur)
        retour.revenir()
        assertEquals(Screen.Detail, nav.screen)
    }

    @Test
    fun ficheEtEcranQuiSeRenvoientLUnALAutre_profondeurFinie() {
        nav.detailReturnScreen = Screen.Settings
        nav.retourParametres = Screen.Detail
        nav.navigate(Screen.Detail)
        assertEquals(2, retour.profondeur)
    }

    @Test
    fun partieOuverteDansLEcran_repondAvantLui() {
        nav.navigate(Screen.Detail)
        val gestes = mutableListOf<String>()
        val ecran = { gestes += "écran"; nav.navigate(Screen.List) }
        val tiroir = { gestes += "tiroir"; Unit }
        retour.pile.ajouter(ecran)
        assertEquals(1, retour.profondeur, "l'écran compte une fois, avec ou sans sa barre")
        retour.pile.ajouter(tiroir)
        assertEquals(2, retour.profondeur)
        retour.revenir()
        retour.pile.retirer(tiroir)
        assertEquals(Screen.Detail, nav.screen)
        retour.revenir()
        assertEquals(listOf("tiroir", "écran"), gestes)
        assertEquals(Screen.List, nav.screen)
    }
}
