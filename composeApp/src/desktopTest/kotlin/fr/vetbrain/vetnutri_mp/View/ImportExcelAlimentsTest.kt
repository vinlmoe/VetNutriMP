package fr.vetbrain.vetnutri_mp.View

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.DatabaseBiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseFoodRepository
import fr.vetbrain.vetnutri_mp.Service.ExcelFoodService
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** Import CSV des aliments : rien n'est écrit avant « Confirmer l'import », puis une seule fois. */
@OptIn(ExperimentalTestApi::class)
class ImportExcelAlimentsTest {
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    private val depot = DatabaseFoodRepository(
        foodDao = db.foodDao(),
        nutrientValueDao = db.nutrientValueDao(),
        customNutrientDao = db.customNutrientDao(),
        alimentBiblioRefDao = db.alimentBiblioRefDao(),
        biblioRefDao = db.biblioRefDao(),
        energyPerSpeciesDao = db.energyPerSpeciesDao()
    )
    private val service = ExcelFoodService(depot, DatabaseBiblioRefRepository(db.biblioRefDao()))

    // Sans UUID : un second enregistrement créerait des doublons
    private val csv = "Nom;PROTEINE (g);VITA (UI);RETINOL (µg)\nPoulet;12 %;26,5;40,5\nRiz;7;;"

    private fun nombreAliments() = runBlocking { depot.getAllFoodIds().size }

    @AfterTest
    fun fermer() = db.close()

    @Test
    fun annulerNEcritRienEtConfirmerEcritUneSeuleFois() = runDesktopComposeUiTest(width = 1000, height = 1400) {
        val importer = "auto.view.excelimportexportcomponents.importer_depuis_csv"
        val confirmer = "auto.view.excelimportexportcomponents.confirmer_l_import"
        setContent {
            ExcelImportExportSection(excelFoodService = service, choisirFichierCsv = { csv })
        }
        fun ouvrirApercu() {
            onNodeWithText(translate(importer)).performClick()
            onNodeWithText(translate("startup.continue")).performClick()
            waitUntil(timeoutMillis = 10_000) {
                onAllNodes(hasText("Rien n'est encore enregistré", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
        }

        ouvrirApercu()
        onNodeWithText("nouveaux : 2, déjà dans la base : 0", substring = true).assertExists()
        onNodeWithText("« 12 % » n'est pas un nombre", substring = true).assertExists()
        assertEquals(0, nombreAliments())
        onNodeWithText(translate("general.cancel")).performClick()
        waitForIdle()
        assertEquals(0, nombreAliments())

        ouvrirApercu()
        onNodeWithText(translate(confirmer)).performClick()
        waitUntil(timeoutMillis = 10_000) {
            onAllNodes(hasText("Import réussi", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(2, nombreAliments())

        val poulet = runBlocking {
            depot.getFoodsByUuids(depot.getAllFoodIds().toList()).values.single { it.nom == "Poulet" }
        }
        assertEquals(
            mapOf("VITA" to 26.5, "RETINOL" to 40.5),
            poulet.valMap.entries.associate { it.key.label to it.value.value }
        )
    }
}
