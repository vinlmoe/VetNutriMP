package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test

/** Rangées avec retour à la ligne : aucun élément, éléments à la ligne, élément trop large. */
@OptIn(ExperimentalTestApi::class)
class FlowRowTest {

    @Test
    fun sansElement_hauteurNulle() = runDesktopComposeUiTest(width = 400, height = 300) {
        // Un cas envoyé pour avis sans pastille : une hauteur négative arrêtait tout l'écran
        setContent { Column { FlowRow(Modifier.testTag("rangees"), mainAxisSpacing = 6.dp, crossAxisSpacing = 4.dp) {} } }
        onNodeWithTag("rangees", useUnmergedTree = true).assertHeightIsEqualTo(0.dp)
    }

    @Test
    fun retourALaLigne() = runDesktopComposeUiTest(width = 400, height = 300) {
        setContent {
            Column {
                FlowRow(Modifier.testTag("rangees"), mainAxisSpacing = 6.dp, crossAxisSpacing = 4.dp) {
                    repeat(3) { Box(Modifier.size(150.dp, 20.dp)) }
                }
            }
        }
        onNodeWithTag("rangees", useUnmergedTree = true).assertHeightIsEqualTo(44.dp)
    }

    @Test
    fun elementTropLarge_pasDeRangeeVideAvantLui() = runDesktopComposeUiTest(width = 400, height = 300) {
        setContent {
            Column {
                FlowRow(Modifier.testTag("rangees"), mainAxisSpacing = 6.dp, crossAxisSpacing = 4.dp) {
                    Box(Modifier.size(399.dp, 20.dp).testTag("large"))
                }
            }
        }
        onNodeWithTag("large", useUnmergedTree = true).assertTopPositionInRootIsEqualTo(0.dp)
        onNodeWithTag("rangees", useUnmergedTree = true).assertHeightIsEqualTo(20.dp)
    }
}
