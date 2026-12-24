package fr.vetbrain.vetnutri_mp.ExcelPlatform

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Localization.AndroidContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Implémentation Android des opérations de fichiers Excel/CSV, basée sur
 * ExcelFileOperationsBridge (ActivityResultLauncher enregistrés dans MainActivity.onCreate).
 */

actual suspend fun openCsvFileForImport(): String? {
    val uri = ExcelFileOperationsBridge.pickImportUri() ?: return null
    return withContext(Dispatchers.IO) {
        try {
            AndroidContext.appContext.contentResolver.openInputStream(uri)?.use { inputStream ->
                inputStream.bufferedReader().use { it.readText() }
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            UserErrors.report(translate("fichier.illisible"), e)
            null
        }
    }
}

actual suspend fun saveCsvFileForExport(csvContent: String, defaultFileName: String): Boolean {
    val uri = ExcelFileOperationsBridge.pickExportUri(defaultFileName) ?: return false
    return withContext(Dispatchers.IO) {
        try {
            AndroidContext.appContext.contentResolver.openOutputStream(uri, "wt")
                    .let { it ?: error(translate("fichier.destinationFermee")) }
                    .use { outputStream -> outputStream.write(csvContent.toByteArray()) }
            true
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            UserErrors.report(translate("fichier.ecritureImpossible", defaultFileName, e.messageLisible()), e)
            false
        }
    }
}

actual suspend fun openCsvFileWithPreview(): String? = openCsvFileForImport()

actual fun isCsvFileOperationsSupported(): Boolean = true
