package fr.vetbrain.vetnutri_mp.Export

import androidx.compose.material.AlertDialog
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.imprimerHtml
import fr.vetbrain.vetnutri_mp.Utils.telechargerOctets

// Version web : un document PDF passe par la boîte d'impression du navigateur (« Enregistrer au
// format PDF ») ; les archives sont téléchargées. Les images des graphiques ne sont pas encodées en
// JPEG (pas d'encodeur dans le navigateur côté Kotlin) : les exports d'images ne sont pas proposés.

/** Aperçu : le navigateur affiche le document dans sa propre boîte d'impression. */
@Composable
actual fun HtmlPreviewDialog(html: String, isVisible: Boolean, onConfirmExport: () -> Unit, onDismiss: () -> Unit) {
    if (!isVisible) return
    AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(translate("web.impression.titre")) },
            text = { Text(translate("web.impression.texte")) },
            confirmButton = { TextButton(onClick = { onConfirmExport() }) { Text(translate("web.impression.imprimer")) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(translate("general.cancel")) } }
    )
}

actual fun encoderJpeg(image: ImageBitmap, qualite: Int): ByteArray = ByteArray(0)

actual suspend fun exporterZip(contenu: ByteArray, nomFichier: String): Boolean {
    telechargerOctets(contenu, nomFichier, "application/zip")
    return true
}

actual fun writeTempImageFile(fileName: String, bytes: ByteArray): String = ""

actual object PdfExporter {
    actual suspend fun exportDocument(documentType: DocumentType, data: ExportData, defaultFileName: String): Boolean {
        imprimerHtml(HtmlDocumentBuilder.buildHtml(documentType, data))
        return true
    }

    actual suspend fun exportHtmlDocument(html: String, defaultFileName: String): Boolean {
        imprimerHtml(html)
        return true
    }
}
