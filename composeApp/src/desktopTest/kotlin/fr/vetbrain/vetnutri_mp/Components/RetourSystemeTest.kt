package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Un écran répond au Retour du système tant qu'il est affiché, par son propre bouton Retour. */
@OptIn(ExperimentalTestApi::class)
class RetourSystemeTest {
    @Test
    fun barreDuHautPuisPartieOuverte_laPlusProfondeRepond() = runDesktopComposeUiTest(600, 400) {
        val pile = PileRetour()
        val gestes = mutableListOf<String>()
        var affiche by mutableStateOf(true)
        var tiroir by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalPileRetour provides pile) {
                if (affiche) {
                    TopBar(title = "Fiche", onBackClick = { gestes += "fiche"; affiche = false }, onSettingsClick = {})
                    if (tiroir) RetourSysteme { gestes += "tiroir"; tiroir = false }
                }
            }
        }
        waitForIdle()
        assertEquals(1, pile.taille)
        tiroir = true
        waitForIdle()
        assertTrue(pile.revenir())
        waitForIdle()
        assertTrue(pile.revenir())
        waitForIdle()
        assertEquals(listOf("tiroir", "fiche"), gestes)
        assertFalse(pile.revenir(), "plus rien d'ouvert : le système quitte l'application")
    }

    @Test
    fun actionChangeeEntreTemps_laDerniereSert() = runDesktopComposeUiTest(600, 400) {
        val pile = PileRetour()
        var numero by mutableStateOf(1)
        var recu = 0
        setContent {
            val n = numero
            CompositionLocalProvider(LocalPileRetour provides pile) { TopBarSimple(title = "Écran", onNavigateBack = { recu = n }) }
        }
        waitForIdle()
        numero = 2
        waitForIdle()
        pile.revenir()
        assertEquals(2, recu)
        assertEquals(1, pile.taille)
    }
}
