package fr.vetbrain.vetnutri_mp.ExcelPlatform

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.FileUtils
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import java.io.File
import java.util.concurrent.FutureTask
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Implémentation Desktop des opérations de fichiers Excel/CSV.
 *
 * Le dialogue Swing est modal. Il ne doit pas être ouvert directement depuis une coroutine
 * Compose : sa boucle AWT imbriquée peut alors reprendre la continuation Compose de façon
 * réentrante et corrompre son état. On quitte d'abord le dispatcher Compose, puis on demande à
 * l'EDT d'afficher le dialogue.
 */
actual suspend fun openCsvFileForImport(): String? {
    val selectedPath =
            runSwingDialog {
                val fileChooser =
                        JFileChooser().apply {
                            dialogTitle = translate("fichier.importerCsv")
                            fileFilter = FileNameExtensionFilter(translate("fichier.typeCsv"), "csv")
                        }

                if (fileChooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                    fileChooser.selectedFile.absolutePath
                } else {
                    null
                }
            }

    return if (selectedPath != null) {
        try {
            withContext(Dispatchers.IO) { File(selectedPath).readText() }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            UserErrors.report(translate("fichier.illisible"), e)
            null
        }
    } else {
        null
    }
}

actual suspend fun saveCsvFileForExport(csvContent: String, defaultFileName: String): Boolean =
        runSwingDialog {
            FileUtils.enregistrer(translate("fichier.exporterCsv"), defaultFileName, "csv", translate("fichier.typeCsv")) {
                it.writeText(csvContent)
            }
        }

actual suspend fun openCsvFileWithPreview(): String? {
    // Pour Desktop, on utilise la même fonction que l'import normal
    return openCsvFileForImport()
}

actual fun isCsvFileOperationsSupported(): Boolean {
    return true
}


/**
 * Exécute une opération Swing sur l'EDT sans conserver la continuation appelante dans la boucle
 * modale AWT.
 */
internal suspend fun <T> runSwingDialog(block: () -> T): T =
        withContext(Dispatchers.IO) {
            val task = FutureTask(block)
            SwingUtilities.invokeAndWait(task)
            task.get()
        }
