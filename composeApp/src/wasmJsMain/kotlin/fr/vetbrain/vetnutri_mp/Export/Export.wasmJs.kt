package fr.vetbrain.vetnutri_mp.Export

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

// Version web : les exports PDF, images et archives ne sont pas encore proposés.

@Composable
actual fun HtmlPreviewDialog(html: String, isVisible: Boolean, onConfirmExport: () -> Unit, onDismiss: () -> Unit) {}

actual fun encoderJpeg(image: ImageBitmap, qualite: Int): ByteArray = ByteArray(0)

actual suspend fun exporterZip(contenu: ByteArray, nomFichier: String): Boolean = false

actual fun writeTempImageFile(fileName: String, bytes: ByteArray): String = ""

actual object PdfExporter {
    actual suspend fun exportDocument(documentType: DocumentType, data: ExportData, defaultFileName: String): Boolean = false
    actual suspend fun exportHtmlDocument(html: String, defaultFileName: String): Boolean = false
}
