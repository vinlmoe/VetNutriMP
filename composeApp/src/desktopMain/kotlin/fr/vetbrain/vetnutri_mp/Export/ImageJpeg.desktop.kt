package fr.vetbrain.vetnutri_mp.Export

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import java.io.File
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface

actual fun encoderJpeg(image: ImageBitmap, qualite: Int): ByteArray {
    val source = image.asSkiaBitmap()
    val surface = Surface.makeRasterN32Premul(source.width, source.height)
    surface.canvas.clear(Color.WHITE)
    surface.canvas.drawImage(Image.makeFromBitmap(source), 0f, 0f)
    return surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, qualite)?.bytes
            ?: error("Encodage JPEG impossible")
}

actual suspend fun exporterZip(contenu: ByteArray, nomFichier: String): Boolean {
    // Tests automatisés (pilote de captures) : enregistrement sans dialogue
    System.getenv("VETNUTRI_TEST_EXPORT_DIR")?.takeIf { it.isNotBlank() }?.let { dossier ->
        File(dossier).mkdirs()
        File(dossier, nomFichier).writeBytes(contenu)
        return true
    }
    // Le dialogue Swing s'ouvre sur l'EDT, jamais depuis la coroutine Compose appelante (runSwingDialog)
    return fr.vetbrain.vetnutri_mp.ExcelPlatform.runSwingDialog {
        fr.vetbrain.vetnutri_mp.Utils.FileUtils.enregistrer(
                fr.vetbrain.vetnutri_mp.Localization.translate("fichier.enregistrer"), nomFichier, "zip", "ZIP (*.zip)"
        ) { it.writeBytes(contenu) }
    }
}
