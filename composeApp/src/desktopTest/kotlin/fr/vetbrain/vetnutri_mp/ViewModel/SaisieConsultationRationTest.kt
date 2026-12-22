package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.Equation
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.VariablesEnergie
import fr.vetbrain.vetnutri_mp.View.AnalNut.SectionAlimentsRation
import fr.vetbrain.vetnutri_mp.View.ConsultationFullScreenEditView
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

/** Ce qui a été saisi n'est jamais perdu sans que l'utilisateur l'ait demandé. */
@OptIn(ExperimentalTestApi::class)
class SaisieConsultationRationTest {

    @BeforeTest fun francais() = LocalizationManager.initialize("fr")

    @Test
    fun enregistrementRefuse_quitterLEcranEnregistreQuandMeme() = runDesktopComposeUiTest(1400, 900) {
        val reference = ReferenceEv(uuid = "ref", nom = "Croissance", espece = Espece.CHIEN)
                .apply { equationBEE = Equation(equationScript = "(254-135*BW/AW)*BW^0.75") }
        assertTrue(VariablesEnergie.variablesRequises(reference).isNotEmpty(), "le référentiel demande une variable")
        val recues = mutableListOf<ConsultationEv>()
        var affichee by mutableStateOf(true)
        val consultation = ConsultationEv(uuid = "c", date = LocalDate(2026, 12, 22), weight = 5.0, referenceGeneraleId = "ref")
        setContent {
            if (affichee) ConsultationFullScreenEditView(
                    consultation = consultation, animalEspece = Espece.CHIEN,
                    availableReferences = remember { listOf(reference) },
                    onBackPressed = { recues += it }, onCancel = {}
            )
        }
        onNodeWithContentDescription(translate(LocalizationKeys.ConsultationEdit.CONFIRM_VALIDE)).performClick()
        waitForIdle()
        assertEquals(0, recues.size, "variable manquante : enregistrement refusé")
        affichee = false
        waitForIdle()
        assertEquals(listOf("c"), recues.map { it.uuid })
    }

    private var compacte = true

    private fun essaiQuantite(action: androidx.compose.ui.test.ComposeUiTest.(changerDeRation: () -> Unit) -> Unit): Map<String, Double> {
        fun aliment(id: String) = AlimentRation(uuid = id, refAlimUnif = id, quantite = 100.0, aliment = AlimentEv(uuid = id, nom = id))
        val rations = mutableMapOf(
                "r1" to Ration(uuid = "r1", alimentMutableList = mutableListOf(aliment("a"), aliment("b"))),
                "r2" to Ration(uuid = "r2", alimentMutableList = mutableListOf(aliment("c")))
        )
        runDesktopComposeUiTest(1000, 800) {
            var affichee by mutableStateOf("r1")
            var version by mutableStateOf(0)
            setContent {
                val ration = remember(affichee, version) { rations.getValue(affichee) }
                SectionAlimentsRation(
                        selectedRation = ration, referenceUtilisee = null, besoinEnergetiqueTotal = null,
                        besoinEnergetiqueStandard = null, equationRepository = null, onAddAliment = {},
                        onMultiNutrientAdjustment = {}, onOpenRecipeDialog = {}, onSaveRecipe = {}, showSnackbar = {},
                        isCompact = compacte,
                        onUpdateAliments = { _, _ -> },
                        onUpdateQuantite = { id, q ->
                            rations[ration.uuid] = ration.copy(alimentMutableList =
                                    ration.alimentMutableList.map { if (it.uuid == id) it.copy(quantite = q) else it }.toMutableList())
                            version++
                        },
                        onRemoveAliment = {}
                )
            }
            crayon(0)
            onNode(hasSetTextAction()).performTextReplacement("350")
            waitForIdle()
            action { affichee = "r2" }
            waitForIdle()
        }
        return rations.values.flatMap { it.alimentMutableList }.associate { it.uuid to it.quantite }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.crayon(n: Int) {
        onAllNodesWithContentDescription(translate("alimentItem.editQuantity"))[n].performClick()
        mainClock.advanceTimeBy(500)
        waitForIdle()
    }

    @Test
    fun quantiteTapee_gardeeEnPassantALAlimentSuivant() {
        assertEquals(mapOf("a" to 350.0, "b" to 100.0, "c" to 100.0), essaiQuantite {
            crayon(1)
            onNode(hasSetTextAction()).assertExists("l'aliment suivant passe en édition")
        })
    }

    @Test
    fun quantiteTapee_listeDefilante() {
        compacte = false
        quantiteTapee_gardeeEnPassantALAlimentSuivant()
    }

    @Test
    fun quantiteTapee_gardeeEnChangeantDeRation() {
        assertEquals(mapOf("a" to 350.0, "b" to 100.0, "c" to 100.0), essaiQuantite { changer -> changer() })
    }
}
