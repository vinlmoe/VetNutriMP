package fr.vetbrain.vetnutri_mp.Utils

import androidx.compose.ui.graphics.ImageBitmap
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.io.encoding.Base64

/** Image PNG ou JPEG en base64 (logo d'un espace) prête à afficher ; null si elle est illisible. */
fun imageDepuisBase64(base64: String): ImageBitmap? = try {
    Base64.decode(base64.filterNot { it.isWhitespace() }).decodeToImageBitmap()
} catch (e: Exception) {
    e.rethrowIfCancellation()
    AppLog.d("ImageBase64", "Image illisible : ${e.message}")
    null
}
