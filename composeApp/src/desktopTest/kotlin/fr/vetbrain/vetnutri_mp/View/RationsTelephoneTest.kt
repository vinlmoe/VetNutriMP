package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.RationItem
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.PreferencesRepository
import fr.vetbrain.vetnutri_mp.RoomRepositories
import fr.vetbrain.vetnutri_mp.Sync.BaseDeTest
import fr.vetbrain.vetnutri_mp.Utils.PreferencesStorage
import fr.vetbrain.vetnutri_mp.View.AnalNut.AnalyseNutritionnelleCard
import fr.vetbrain.vetnutri_mp.View.AnalNut.BasculeAffichage
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalDetailSection
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalDetailViewModel
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Onglet Rations sur un téléphone : actions qui se touchent sans erreur, rien hors de l'écran. */
@OptIn(ExperimentalTestApi::class)
class RationsTelephoneTest {
    @BeforeTest fun francais() = LocalizationManager.initialize("fr")

    private fun ComposeUiTest.boutons(description: String) =
            onAllNodesWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun actionsDUneRation_dansUnMenuSurTelephone() = runDesktopComposeUiTest(400, 800) {
        val gestes = mutableListOf<String>()
        var tactile by mutableStateOf(true)
        setContent {
            RationItem(
                    ration = Ration(uuid = "r", name = "Croquettes"), isSelected = false, tactile = tactile,
                    onClick = { gestes += "choisir" }, onEdit = { gestes += "éditer" }, onDelete = { gestes += "supprimer" },
                    onDuplicate = { gestes += "dupliquer" }, onAjouterEtape = { gestes += "étape" }
            )
        }
        val supprimer = translate("general.delete")
        assertEquals(0, boutons(supprimer))
        val menu = translate("menu.autresActions")
        for (libelle in listOf("general.edit", "general.delete", "ration.duplicateAction", "evolutive.addStepTo")) {
            onNodeWithContentDescription(menu).assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp).performClick()
            onNodeWithText(translate(libelle)).performClick()
            waitForIdle()
        }
        assertEquals(listOf("éditer", "supprimer", "dupliquer", "étape"), gestes)
        // Écran large : les icônes restent à portée de souris
        tactile = false
        waitForIdle()
        assertEquals(1, boutons(supprimer))
        assertEquals(0, boutons(menu))
    }

    @Test
    fun rationEnLectureSeule_sansAction() = runDesktopComposeUiTest(400, 800) {
        setContent {
            RationItem(
                    ration = Ration(uuid = "r", name = "Croquettes"), isSelected = false, tactile = true, lectureSeule = true,
                    onClick = {}, onEdit = {}, onDelete = {}, onDuplicate = {}, onAjouterEtape = {}
            )
        }
        assertEquals(0, boutons(translate("menu.autresActions")))
    }

    @Test
    fun enTeteDeLAnalyse_tientEn360Dp() = runDesktopComposeUiTest(360, 800) {
        setContent {
            AnalyseNutritionnelleCard(
                    ration = Ration(uuid = "r", name = "Croquettes"), poidsMetabolique = 5.0, referenceUtilisee = null,
                    besoinEnergetiqueEntretien = 500.0, poidsAnimal = 8.0, onNutrimentClick = { _, _ -> },
                    titleOverride = "", contextBadgeLabel = "APPORTS", modifier = Modifier.fillMaxWidth(),
                    // Sélecteur d'expression des besoins : sa place dans l'onglet Rations
                    headerActions = { BasculeAffichage("Par kg de poids métabolique", "expression", false, {}, tactile = true) }
            )
        }
        val cartes = translate("analnut.view.cards")
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithContentDescription(translate("analnut.tooltip.show_bullets")).fetchSemanticsNodes().isNotEmpty()
        }
        val mot = onNodeWithText(cartes, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(mot.size.height < mot.size.width, "« $cartes » écrit sur une ligne : ${mot.size}")
        for (cle in listOf("analnut.tooltip.show_all", "analnut.tooltip.show_bullets")) {
            val bascule = onNode(hasContentDescription(translate(cle)) and hasClickAction()).assertHeightIsAtLeast(48.dp).fetchSemanticsNode()
            assertTrue(bascule.boundsInRoot.right <= 360f && bascule.boundsInRoot.left >= 0f, "$cle dans l'écran : ${bascule.boundsInRoot}")
            assertEquals(bascule.boundsInRoot.width, bascule.size.width.toFloat(), "$cle n'est pas coupé")
        }
        // Le mot compte pour la bascule
        onNodeWithText(cartes).performClick()
        waitForIdle()
        onNodeWithText(translate("analnut.view.bullet")).assertExists()
    }

    private fun avecFicheSansConsultation(lectureSeule: Boolean = false, essai: ComposeUiTest.(AnimalDetailViewModel) -> Unit) =
            BaseDeTest().use { base ->
                val depots = RoomRepositories(base.db)
                val animal = AnimalEv(uuid = "a", nom = "Rex")
                runBlocking { depots.animalRepository.saveAnimal(animal) }
                val vm = AnimalDetailViewModel(
                        depots.consultationRepository, depots.animalRepository, depots.referenceRepository,
                        PreferencesRepository(PreferencesStorage()), depots.foodRepository, depots.equationRepository
                )
                runDesktopComposeUiTest(400, 800) {
                    vm.setAnimal(animal, lectureSeule = lectureSeule)
                    setContent { RationsView(vm, showSnackbar = {}, equationRepository = depots.equationRepository) }
                    essai(vm)
                }
            }

    @Test
    fun sansConsultation_proposeDeCreerLaPremiere() = avecFicheSansConsultation { vm ->
        val creer = translate("consultation.add")
        waitUntil(timeoutMillis = 10_000) { vm.animal.value != null }
        onNodeWithText(translate("consultation.none")).assertExists()
        onNodeWithText(creer).performClick()
        waitUntil(timeoutMillis = 10_000) { vm.showFullScreenEdit.value }
        assertEquals(AnimalDetailSection.CONSULTATIONS, vm.currentSection.value)
    }

    @Test
    fun sansConsultation_enLectureSeule_neProposeRien() = avecFicheSansConsultation(lectureSeule = true) { vm ->
        waitUntil(timeoutMillis = 10_000) { vm.animal.value != null }
        onNodeWithText(translate("consultation.none")).assertExists()
        onNodeWithText(translate("consultation.add")).assertDoesNotExist()
    }
}
