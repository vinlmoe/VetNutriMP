package fr.vetbrain.vetnutri_mp.Outils

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest

/**
 * Le paquet R lit des fichiers écrits par l'application : dictionnaires, base d'exemple, résultats
 * attendus. Un calcul, un nutriment ou une traduction changé ici doit y arriver.
 */
class ExportPaquetRTest {

    private val moduleDir: File = File(System.getProperty("user.dir")).let { dir ->
        if (File(dir, "src/commonMain").isDirectory) dir else File(dir, "composeApp")
    }
    private val source = File(moduleDir, "src/commonMain/resources/data/vetnutri_export_init.json")
    private val duDepot = File(moduleDir.absoluteFile.parentFile, "vetnutriR/inst/extdata")
    private val dossier: File = Files.createTempDirectory("export-paquet-r").toFile()

    @AfterTest
    fun nettoyer() {
        dossier.deleteRecursively()
    }

    @Test
    fun lesFichiersDuPaquetRSontCeuxDeLApplication() = runTest(timeout = 5.minutes) {
        val fichiers = ExportPaquetR.export(source, dossier).map { it.relativeTo(dossier).invariantSeparatorsPath }
        assertTrue(fichiers.size > 10, "Fichiers attendus : dictionnaires, base et résultats")
        val anciens = listOf("dictionnaires", "exemple").flatMap { sous ->
            File(duDepot, sous).listFiles().orEmpty().map { "$sous/${it.name}" }
        }
        assertEquals(fichiers.sorted(), anciens.sorted(), "Fichiers de vetnutriR/inst/extdata")
        val differents = fichiers.filter { nom ->
            File(dossier, nom).readText().lines() != File(duDepot, nom).readText().lines()
        }
        assertTrue(
            differents.isEmpty(),
            "Fichiers du paquet R à refaire (./gradlew :composeApp:exportPaquetR, puis les tests R) : $differents"
        )
    }
}
