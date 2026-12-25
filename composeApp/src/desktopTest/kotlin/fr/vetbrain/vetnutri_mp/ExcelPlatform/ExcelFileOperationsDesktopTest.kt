package fr.vetbrain.vetnutri_mp.ExcelPlatform

import fr.vetbrain.vetnutri_mp.Utils.FileUtils
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import java.io.File
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExcelFileOperationsDesktopTest {

    @Test
    fun ensureCsvExtension_withoutExtension_appendsCsv() {
        assertEquals("references_export.csv", FileUtils.avecExtension("references_export", "csv"))
    }

    @Test
    fun ensureCsvExtension_alreadyPresent_leftUnchanged() {
        assertEquals("references_export.csv", FileUtils.avecExtension("references_export.csv", "csv"))
    }

    @Test
    fun ensureCsvExtension_otherExtension_appendsCsvAnyway() {
        // Le nom garde son extension d'origine, ".csv" est simplement ajouté à la suite
        // (comportement existant, on ne remplace pas une extension différente).
        assertEquals("notes.xlsx.csv", FileUtils.avecExtension("notes.xlsx", "csv"))
    }

    /** Une date écrite avec des « / » dans le nom proposé visait un dossier inexistant : rien n'était enregistré. */
    @Test
    fun nomPropose_sansCaractereInterdit() {
        assertEquals("12_Rex_23-12-2026.pdf", FileUtils.nomPropose("12_Rex_23/12/2026.pdf", "pdf"))
        assertEquals("vetnutri.json", FileUtils.nomPropose("", "json"))
    }

    @Test
    fun echecDEcriture_estDit() {
        UserErrors.dismiss()
        assertTrue(!FileUtils.ecrire(File("/dossier-absent/x.pdf")) { it.writeText("x") })
        assertTrue(UserErrors.current.value.orEmpty().contains("x.pdf"))
        UserErrors.dismiss()
    }

    @Test
    fun isCsvFileOperationsSupported_true() {
        assertTrue(isCsvFileOperationsSupported())
    }

    @Test
    fun runSwingDialog_calledFromSwingCoroutine_executesOnEdtWithoutDeadlock() = runBlocking {
        val result =
                withContext(Dispatchers.Swing) {
                    runSwingDialog {
                        assertTrue(SwingUtilities.isEventDispatchThread())
                        "dialog-result"
                    }
                }

        assertEquals("dialog-result", result)
    }
}
