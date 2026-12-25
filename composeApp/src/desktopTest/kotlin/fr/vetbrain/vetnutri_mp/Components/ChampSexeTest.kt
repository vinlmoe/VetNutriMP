package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import fr.vetbrain.vetnutri_mp.Enumer.Sex
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class ChampSexeTest {
    @BeforeTest fun francais() = LocalizationManager.initialize("fr")

    @Test
    fun nonPreciseSeChoisitEtSeReprend() = runDesktopComposeUiTest(500, 500) {
        var sexe by mutableStateOf<Sex?>(null)
        setContent { ChampSexe(sexe, onSexe = { sexe = it }) }
        onNodeWithText("Non précisé").assertIsDisplayed().performClick()
        onNodeWithText("Femelle stérilisée").performClick()
        waitForIdle()
        assertEquals(Sex.FEMELLE_STERILISEE, sexe)
        onAllNodesWithText("Non précisé").fetchSemanticsNodes().let { assertEquals(0, it.size) }
        onNode(hasText("Femelle stérilisée") and hasClickAction()).performClick()
        onNodeWithText("Non précisé").performClick()
        waitForIdle()
        assertNull(sexe)
    }
}
