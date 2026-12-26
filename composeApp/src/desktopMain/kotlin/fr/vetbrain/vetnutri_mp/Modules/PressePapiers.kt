package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Utils.AppLog
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException

internal actual fun copier(copie: Copie, fini: (Boolean) -> Unit) {
    val contenu = when (copie) {
        is Copie.Image -> ImageCopiee(copie.figure.image(300))
        is Copie.Texte -> if (copie.html == null) StringSelection(copie.texte) else TableauCopie(copie.html, copie.texte)
    }
    val pris = try {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(contenu, null)
        true
    } catch (e: IllegalStateException) {
        // Un autre programme tient le presse-papiers à cet instant
        AppLog.d("Modules", "Presse-papiers occupé : ${e.message}")
        false
    }
    fini(pris)
}

private class ImageCopiee(private val image: Image) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
    override fun getTransferData(flavor: DataFlavor): Any = if (isDataFlavorSupported(flavor)) image else throw UnsupportedFlavorException(flavor)
}

/** Tableau mis en forme pour un traitement de texte, colonnes séparées par des tabulations pour un tableur. */
private class TableauCopie(private val html: String, private val texte: String) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.allHtmlFlavor, DataFlavor.stringFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in transferDataFlavors
    override fun getTransferData(flavor: DataFlavor): Any = when (flavor) {
        DataFlavor.allHtmlFlavor -> html
        DataFlavor.stringFlavor -> texte
        else -> throw UnsupportedFlavorException(flavor)
    }
}
