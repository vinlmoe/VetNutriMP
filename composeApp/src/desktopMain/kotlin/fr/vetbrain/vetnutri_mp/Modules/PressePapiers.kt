package fr.vetbrain.vetnutri_mp.Modules

import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage

/** Copie vers les autres logiciels. IllegalStateException si l'un d'eux tient le presse-papiers à cet instant. */
internal object PressePapiers {
    fun texte(texte: String) = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(texte), null)

    fun image(image: BufferedImage) = Toolkit.getDefaultToolkit().systemClipboard.setContents(ImageCopiee(image), null)

    /** Tableau mis en forme pour un traitement de texte, colonnes séparées par des tabulations pour un tableur. */
    fun tableau(tableau: TableauModule) = Toolkit.getDefaultToolkit().systemClipboard.setContents(TableauCopie(tableau.html(), tableau.texte()), null)

    private class ImageCopiee(private val image: Image) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
        override fun getTransferData(flavor: DataFlavor): Any = if (isDataFlavorSupported(flavor)) image else throw UnsupportedFlavorException(flavor)
    }

    private class TableauCopie(private val html: String, private val texte: String) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(DataFlavor.allHtmlFlavor, DataFlavor.stringFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in transferDataFlavors
        override fun getTransferData(flavor: DataFlavor): Any = when (flavor) {
            DataFlavor.allHtmlFlavor -> html
            DataFlavor.stringFlavor -> texte
            else -> throw UnsupportedFlavorException(flavor)
        }
    }
}

/** Filets en haut, sous l'en-tête et en bas, comme dans un document : les styles suivent quand on le colle. */
internal fun TableauModule.html(): String = buildString {
    fun ecrire(x: String) = x.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\u00a0", "&nbsp;").replace("\n", "<br>")
    val trait = "1px solid #191919"
    fun rangee(cellules: List<String>, style: String) = append(
        cellules.mapIndexed { i, x -> "<td style=\"text-align:${if (colonnes[i].aDroite) "right" else "left"};padding:2px 8px;$style\">${ecrire(x)}</td>" }.joinToString("", "<tr>", "</tr>")
    )
    append("<table style=\"border-collapse:collapse;border-top:$trait;border-bottom:$trait;font-size:10pt\">")
    if (avecEntetes) rangee(colonnes.map { it.entete }, "font-weight:bold;border-bottom:$trait")
    lignes.forEachIndexed { i, l ->
        if (l.groupe != null && l.groupe != lignes.getOrNull(i - 1)?.groupe) {
            append("<tr><td colspan=\"${colonnes.size}\" style=\"padding:6px 8px 2px;font-style:italic\">${ecrire(l.groupe)}</td></tr>")
        }
        rangee(l.cellules, if (!l.gras) "" else "font-weight:bold" + if (i > 0 && !lignes[i - 1].gras) ";border-top:$trait" else "")
    }
    append("</table>")
    if (notes.isNotEmpty()) append("<p style=\"font-size:8pt\">${notes.joinToString("<br>") { ecrire(it) }}</p>")
}

internal fun TableauModule.texte(): String = buildList {
    if (avecEntetes) add(colonnes.joinToString("\t") { it.entete })
    lignes.forEachIndexed { i, l ->
        l.groupe?.takeIf { it != lignes.getOrNull(i - 1)?.groupe }?.let { add(it) }
        add(l.cellules.joinToString("\t"))
    }
    addAll(notes)
}.joinToString("\n")
