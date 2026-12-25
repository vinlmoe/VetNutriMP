package fr.vetbrain.vetnutri_mp.Export

import fr.vetbrain.vetnutri_mp.Localization.translate
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.interop.UIKitView
import androidx.compose.ui.unit.dp
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.CoreGraphics.CGRectZero
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun HtmlPreviewDialog(
        html: String,
        isVisible: Boolean,
        onConfirmExport: () -> Unit,
        onDismiss: () -> Unit
) {
        if (!isVisible) return
        AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(translate("documents.apercu")) },
                text = {
                        UIKitView(
                                factory = {
                                        // Aperçu d'un document : aucun script n'a à s'y exécuter (le
                                        // compte rendu peut contenir un conseil écrit par quelqu'un d'autre).
                                        val configuration = WKWebViewConfiguration()
                                        configuration.defaultWebpagePreferences.allowsContentJavaScript = false
                                        val webView = WKWebView(frame = CGRectZero.readValue(), configuration = configuration)
                                        webView.loadHTMLString(html, baseURL = null)
                                        webView
                                },
                                modifier = Modifier.fillMaxWidth().height(400.dp)
                        )
                },
                confirmButton = { Button(onClick = onConfirmExport) { Text(translate("documents.exporterPdf")) } },
                dismissButton = { Button(onClick = onDismiss) { Text(translate("documents.fermer")) } }
        )
}
