package fr.vetbrain.vetnutri_mp.View

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.InMemoryAnimalRepository
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalListViewModel
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking

/** Liste des animaux : ouvrir une fiche d'un clic n'importe où, et savoir quoi faire d'une base vide. */
@OptIn(ExperimentalTestApi::class)
class AnimalListViewTest {
    private val depot = InMemoryAnimalRepository()
    private val menu get() = translate("menu.autresActions")
    private val aucunAnimal get() = translate("animalList.noAnimalFound")

    @BeforeTest fun francais() = LocalizationManager.initialize("fr")

    private fun ComposeUiTest.nombre(texte: String) = onAllNodesWithText(texte).fetchSemanticsNodes().size
    private fun ComposeUiTest.attendre(texte: String) = waitUntil(timeoutMillis = 5_000) { nombre(texte) > 0 }

    private fun ComposeUiTest.afficher(
            depot: AnimalRepository = this@AnimalListViewTest.depot, onAjouter: () -> Unit = {}, onOuvrir: (AnimalEv) -> Unit = {}
    ): AnimalListViewModel {
        val vm = AnimalListViewModel(depot)
        setContent {
            AnimalListView(
                    viewModel = vm, onAddAnimal = onAjouter, onSelectAnimal = onOuvrir, onEditAnimal = {},
                    onShowFoodList = {}, onShowCalculationTabs = null
            )
        }
        vm.loadAnimals()
        return vm
    }

    @Test
    fun clicSurLaCarte_ouvreLaFiche() = runDesktopComposeUiTest(400, 800) {
        runBlocking { depot.saveAnimal(AnimalEv(uuid = "a", nom = "Filou")) }
        val ouverts = mutableListOf<String>()
        afficher(onOuvrir = { ouverts += it.uuid })
        attendre("Filou")
        onNodeWithText("Filou").performClick()
        waitForIdle()
        assertEquals(listOf("a"), ouverts)
    }

    @Test
    fun supprimer_parLeMenuPuisUneConfirmation() = runDesktopComposeUiTest(400, 800) {
        runBlocking { depot.saveAnimal(AnimalEv(uuid = "a", nom = "Filou")) }
        val ouverts = mutableListOf<String>()
        afficher(onOuvrir = { ouverts += it.uuid })
        attendre("Filou")
        val supprimer = translate("general.delete")
        assertEquals(0, onAllNodesWithContentDescription(supprimer).fetchSemanticsNodes().size, "pas de corbeille à côté de la flèche")
        onNodeWithContentDescription(menu).assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp).performClick()
        onNodeWithText(supprimer).performClick()
        waitForIdle()
        assertEquals(1, runBlocking { depot.getAllAnimals() }.size, "rien n'est supprimé avant la confirmation")
        assertTrue(ouverts.isEmpty(), "le menu n'ouvre pas la fiche")
        onNodeWithText("Confirmer").performClick()
        waitUntil(timeoutMillis = 5_000) { runBlocking { depot.getAllAnimals() }.isEmpty() }
        attendre(aucunAnimal)
    }

    @Test
    fun baseVide_proposeDAjouterUnAnimal() = runDesktopComposeUiTest(400, 800) {
        var ajouts = 0
        afficher(onAjouter = { ajouts++ })
        attendre(aucunAnimal)
        onNodeWithText(translate("animalList.noAnimalHint")).assertExists()
        onNodeWithText(translate("animalList.addAnimalDesc")).performClick()
        waitForIdle()
        assertEquals(1, ajouts)
    }

    @Test
    fun rechercheSansResultat_neDitPasQueLaBaseEstVide() = runDesktopComposeUiTest(400, 800) {
        runBlocking { depot.saveAnimal(AnimalEv(uuid = "a", nom = "Filou")) }
        val vm = afficher()
        attendre("Filou")
        vm.setSearchQuery("zzz")
        attendre(translate("animalList.noFilterResults"))
        assertEquals(0, nombre(aucunAnimal))
    }

    @Test
    fun lectureEnCours_nAnnoncePasUneBaseVide() = runDesktopComposeUiTest(400, 800) {
        val lue = CompletableDeferred<Unit>()
        val lent = object : AnimalRepository by depot {
            override suspend fun getAllAnimals(): List<AnimalEv> { lue.await(); return depot.getAllAnimals() }
        }
        val vm = AnimalListViewModel(lent)
        mainClock.autoAdvance = false
        setContent {
            AnimalListView(
                    viewModel = vm, onAddAnimal = {}, onSelectAnimal = {}, onEditAnimal = {},
                    onShowFoodList = {}, onShowCalculationTabs = null
            )
        }
        vm.loadAnimals()
        mainClock.advanceTimeBy(500)
        assertEquals(0, nombre(aucunAnimal))
        lue.complete(Unit)
        mainClock.autoAdvance = true
        attendre(aucunAnimal)
    }
}
