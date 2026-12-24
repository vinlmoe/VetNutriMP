package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import kotlin.test.Test
import kotlin.test.assertEquals

/** Liste à cocher (espèces d'un aliment) : le nom coche la case, pas seulement la case elle-même. */
@OptIn(ExperimentalTestApi::class)
class MultiSelectionCardTest {

    @Test
    fun leNomCocheLaCase() = runDesktopComposeUiTest(width = 900, height = 700) {
        val choisis = mutableStateListOf<String>()
        setContent {
            MultiSelectionCard(
                titre = "Espèces",
                elementsDisponibles = listOf("Chien", "Chat"),
                elementsSelectionnes = choisis,
                onSelectionChange = { choisis.clear(); choisis.addAll(it) },
                getLabel = { it },
                getIdentifiant = { "code $it" },
                couleurArrierePlan = Color.Gray,
            )
        }
        onNodeWithText(translate(LocalizationKeys.General.SELECT_PLACEHOLDER)).performClick()
        onNodeWithText("Chien").performClick()
        waitForIdle()
        assertEquals(listOf("Chien"), choisis.toList())
    }
}
