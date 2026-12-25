package fr.vetbrain.vetnutri_mp.Theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.Button
import androidx.compose.material.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import fr.vetbrain.vetnutri_mp.Utils.PreferencesStorage
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** L'échelle choisie dans Paramètres agrandit tout l'écran, une seule fois, et se retrouve au démarrage suivant. */
@OptIn(ExperimentalTestApi::class)
class EchelleInterfaceTest {
    private lateinit var maison: String
    private lateinit var dossier: File

    @BeforeTest fun preparer() {
        maison = System.getProperty("user.home")
        dossier = Files.createTempDirectory("vetnutri-echelle-test").toFile()
        System.setProperty("user.home", dossier.path)
        EchelleInterface.regler(1f)
    }

    @AfterTest fun terminer() {
        System.setProperty("user.home", maison)
        dossier.deleteRecursively()
        EchelleInterface.regler(1f)
    }

    @Test
    fun boutonTexteEtDialogue_grandissentEnsemble() = runDesktopComposeUiTest(900, 700) {
        setContent {
            // Deux thèmes l'un dans l'autre, comme dans la version web
            VetNutriTheme {
                VetNutriTheme {
                    Button(onClick = {}, modifier = Modifier.testTag("bouton")) { Text("Enregistrer", Modifier.testTag("texte")) }
                    Dialog(onDismissRequest = {}) { Box(Modifier.testTag("dialogue").size(100.dp)) }
                }
            }
        }
        fun taille(marque: String) = onNodeWithTag(marque, useUnmergedTree = true).fetchSemanticsNode().size
        val marques = listOf("bouton", "texte", "dialogue")
        val avant = marques.associateWith { taille(it) }
        EchelleInterface.regler(1.5f)
        waitForIdle()
        marques.forEach { m ->
            val rapport = taille(m).height.toDouble() / avant.getValue(m).height
            assertTrue(abs(rapport - 1.5) < 0.1, "$m : hauteur × $rapport au lieu de 1,5")
        }
    }

    @Test
    fun taillesDeTexteDuSysteme_gardees() = runDesktopComposeUiTest(400, 300) {
        EchelleInterface.regler(2f)
        var vue = 0f
        var police = 0f
        setContent { VetNutriTheme { vue = LocalDensity.current.density; police = LocalDensity.current.fontScale } }
        waitForIdle()
        assertEquals(2f * density.density, vue)
        assertEquals(density.fontScale, police)
    }

    @Test
    fun borneeEtSansDeriveDArrondi() {
        repeat(5) { EchelleInterface.regler(EchelleInterface.valeur + EchelleInterface.PAS) }
        assertEquals(1.5f, EchelleInterface.valeur)
        EchelleInterface.regler(9f)
        assertEquals(EchelleInterface.MAX, EchelleInterface.valeur)
        EchelleInterface.regler(0.1f)
        assertEquals(EchelleInterface.MIN, EchelleInterface.valeur)
    }

    @Test
    fun gardeePourLeDemarrageSuivant() = runTest {
        EchelleInterface.regler(1.3f)
        EchelleInterface.enregistrer()
        EchelleInterface.regler(1f)
        EchelleInterface.charger()
        assertEquals(1.3f, EchelleInterface.valeur)
    }

    @Test
    fun reglageIllisible_lEchelleNeChangePas() = runTest {
        for (texte in listOf("", "grand", "NaN")) {
            PreferencesStorage().saveString("interface.scale", texte)
            EchelleInterface.charger()
            assertEquals(1f, EchelleInterface.valeur, "« $texte »")
        }
    }
}
