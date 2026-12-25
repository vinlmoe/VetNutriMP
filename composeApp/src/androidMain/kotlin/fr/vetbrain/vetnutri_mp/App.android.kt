package fr.vetbrain.vetnutri_mp

import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Localization.AndroidContext
import fr.vetbrain.vetnutri_mp.Service.FileService

actual fun createFileService(): FileService {
    return AndroidContext.appContext?.let { FileService(it) }
            ?: throw IllegalStateException("Android context not initialized")
}

/** La base est mise de côté à la prochaine ouverture : l'application ne peut pas se relancer elle-même. */
actual fun performDatabaseFactoryReset(): String? = try {
    fr.vetbrain.vetnutri_mp.DataBase.demanderMiseDeCote(fr.vetbrain.vetnutri_mp.DataBase.getDatabasePath(fr.vetbrain.vetnutri_mp.Localization.AndroidContext.appContext))
    null
} catch (e: Exception) {
    e.rethrowIfCancellation()
    e.messageLisible()
}

actual suspend fun exportPdfDocument(
    documentType: fr.vetbrain.vetnutri_mp.Export.DocumentType,
    data: fr.vetbrain.vetnutri_mp.Export.ExportData,
    defaultFileName: String
): Boolean {
    return fr.vetbrain.vetnutri_mp.Export.PdfExporter.exportDocument(
        documentType = documentType,
        data = data,
        defaultFileName = defaultFileName
    )
}
