package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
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
    fun variableManquante_quitterLEcranEnregistreQuandMeme() = runDesktopComposeUiTest(1400, 900) {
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
        poids("6")
        onNodeWithContentDescription(translate(LocalizationKeys.ConsultationEdit.CONFIRM_VALIDE)).performClick()
        waitForIdle()
        assertEquals(0, recues.size, "variable manquante : le dire avant d'enregistrer")
        affichee = false
        waitForIdle()
        assertEquals(listOf("c"), recues.map { it.uuid })
    }

    /** Éditeur affiché seul ; rend ce qui a été enregistré et le nombre d'abandons. */
    private fun essaiEditeur(
            consultation: ConsultationEv,
            nouvelle: Boolean = false,
            suivi: Boolean = false,
            action: androidx.compose.ui.test.ComposeUiTest.() -> Unit
    ): Pair<List<ConsultationEv>, Int> {
        val recues = mutableListOf<ConsultationEv>()
        var abandons = 0
        runDesktopComposeUiTest(1000, 1600) {
            var affichee by mutableStateOf(true)
            setContent {
                if (affichee) ConsultationFullScreenEditView(
                        consultation = consultation, animalEspece = Espece.CHIEN,
                        availableReferences = remember { listOf(ReferenceEv(uuid = "ref", nom = "Entretien", espece = Espece.CHIEN)) },
                        nouvelle = nouvelle, suivi = suivi,
                        onBackPressed = { recues += it; affichee = false }, onCancel = { abandons++; affichee = false }
                )
            }
            waitForIdle()
            action()
            waitForIdle()
        }
        return recues to abandons
    }

    private fun androidx.compose.ui.test.ComposeUiTest.bouton(cle: String) {
        onNodeWithText(translate(cle)).performClick()
        waitForIdle()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.retour() {
        onNodeWithContentDescription(translate(LocalizationKeys.AnimalDetail.BACK)).performClick()
        waitForIdle()
    }

    private val brouillon = ConsultationEv(uuid = "c", date = LocalDate(2026, 12, 22))

    private fun androidx.compose.ui.test.ComposeUiTest.poids(valeur: String) =
            onNode(hasSetTextAction() and hasText(translate("consultation.edit.weightLabel"))).performTextReplacement(valeur)

    @Test
    fun retour_enregistreLeBrouillonIncomplet() {
        val (recues, abandons) = essaiEditeur(brouillon, nouvelle = true) { poids("12,5"); retour() }
        assertEquals(listOf(12.5 to null), recues.map { it.weight to it.referenceGeneraleId })
        assertEquals(0, abandons)
    }

    @Test
    fun nouvelleConsultationSansSaisie_nEstPasCreee() {
        assertEquals(emptyList<ConsultationEv>() to 1, essaiEditeur(brouillon, nouvelle = true) { retour() })
    }

    @Test
    fun consultationDeSuivi_enregistreeMemeSansSaisie() {
        assertEquals(listOf("c"), essaiEditeur(brouillon, nouvelle = true, suivi = true) { retour() }.first.map { it.uuid })
    }

    @Test
    fun coche_enregistreAussiUneConsultationACompleter() {
        val (recues, _) = essaiEditeur(brouillon) {
            poids("12")
            onNodeWithContentDescription(translate(LocalizationKeys.ConsultationEdit.CONFIRM_VALIDE)).performClick()
            waitForIdle()
            bouton("consultation.edit.completeLater")
        }
        assertEquals(listOf(12.0), recues.map { it.weight })
    }

    @Test
    fun completerMaintenant_conduitAuChampManquant() {
        val (recues, _) = essaiEditeur(brouillon.copy(referenceGeneraleId = "ref")) {
            onNodeWithContentDescription(translate(LocalizationKeys.ConsultationEdit.CONFIRM_VALIDE)).performClick()
            waitForIdle()
            bouton("consultation.edit.completeNow")
            mainClock.advanceTimeBy(500)
            waitForIdle()
            onNode(isFocused() and hasSetTextAction()).performTextReplacement("8")
            waitForIdle()
            retour()
        }
        assertEquals(listOf(8.0), recues.map { it.weight })
    }

    @Test
    fun abandonner_demandeEtNEnregistreRien() {
        assertEquals(emptyList<ConsultationEv>() to 1, essaiEditeur(brouillon) {
            poids("12")
            waitForIdle()
            bouton("consultation.edit.abandon")
            bouton(LocalizationKeys.ConsultationEdit.CANCEL_DIALOG_CONFIRM)
        })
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
                            val courante = rations.getValue(ration.uuid)
                            rations[ration.uuid] = courante.copy(alimentMutableList =
                                    courante.alimentMutableList.map { if (it.uuid == id) it.copy(quantite = q) else it }.toMutableList())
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
            // La ligne en cours de saisie n'a plus de crayon : le seul restant est celui de b
            crayon(0)
            onNode(hasSetTextAction()).assertExists("l'aliment suivant passe en édition")
        })
    }

    @Test
    fun entree_valideEtPasseALAlimentSuivant() {
        assertEquals(mapOf("a" to 350.0, "b" to 80.0, "c" to 100.0), essaiQuantite {
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            mainClock.advanceTimeBy(500)
            waitForIdle()
            onNode(hasSetTextAction()).performTextReplacement("80")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            onNode(hasSetTextAction()).assertDoesNotExist()
        })
    }

    @Test
    fun boutonPlusDUneAutreLigne_gardeLaQuantiteTapee() {
        assertEquals(mapOf("a" to 350.0, "b" to 110.0, "c" to 100.0), essaiQuantite {
            onNodeWithContentDescription(translate("alimentItem.increase", "b")).performClick()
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
