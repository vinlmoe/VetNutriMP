package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import de.rototor.pdfbox.graphics2d.PdfBoxGraphics2D
import java.awt.BasicStroke
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.font.FontRenderContext
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode
import kotlin.math.ceil
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle

internal actual fun FigureModule.enImage(pointsParPouce: Int): ImageBitmap = image(pointsParPouce).toComposeImageBitmap()

private val MESURE = FontRenderContext(null, true, true)
private val POLICES = ConcurrentHashMap<Pair<Double, Boolean>, Font>()

private fun police(corps: Double, gras: Boolean): Font = POLICES.getOrPut(corps to gras) {
    Font(Font.SANS_SERIF, if (gras) Font.BOLD else Font.PLAIN, 1).deriveFont(corps.toFloat())
}

internal actual fun largeurDuTexte(texte: String, corps: Double, gras: Boolean): Double = police(corps, gras).getStringBounds(texte, MESURE).width

internal fun FigureModule.image(pointsParPouce: Int = 300): BufferedImage {
    val echelle = pointsParPouce / 72.0
    val image = BufferedImage(ceil(l * echelle).toInt(), ceil(h * echelle).toInt(), BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    try {
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, image.width, image.height)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.scale(echelle, echelle)
        ToileJava(g, l, h).dessiner()
    } finally {
        g.dispose()
    }
    return image
}

/** Image à sa taille réelle : la résolution est dans le fichier. */
internal fun FigureModule.ecrirePng(fichier: File, pointsParPouce: Int = 300) {
    val image = image(pointsParPouce)
    val ecrivain = ImageIO.getImageWritersByFormatName("png").next()
    try {
        val donnees = ecrivain.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), null)
        val taille = (25.4 / pointsParPouce).toString()
        val dimension = IIOMetadataNode("Dimension")
        listOf("HorizontalPixelSize", "VerticalPixelSize").forEach { nom ->
            dimension.appendChild(IIOMetadataNode(nom).apply { setAttribute("value", taille) })
        }
        donnees.mergeTree("javax_imageio_1.0", IIOMetadataNode("javax_imageio_1.0").apply { appendChild(dimension) })
        fichier.delete()
        ImageIO.createImageOutputStream(fichier).use { sortie ->
            ecrivain.output = sortie
            ecrivain.write(null, IIOImage(image, null, donnees), null)
        }
    } finally {
        ecrivain.dispose()
    }
}

/** Dessin vectoriel ; les textes y sont des tracés : aucune police à trouver sur l'ordinateur qui le lit. */
internal fun FigureModule.ecrirePdf(fichier: File) {
    PDDocument().use { document ->
        val page = PDPage(PDRectangle(l.toFloat(), h.toFloat()))
        document.addPage(page)
        val g = PdfBoxGraphics2D(document, l.toFloat(), h.toFloat())
        try {
            ToileJava(g, l, h).dessiner()
        } finally {
            g.dispose()
        }
        PDPageContentStream(document, page).use { it.drawForm(g.xFormObject) }
        document.save(fichier)
    }
}

/** Toile de Java : une image, ou une page de PDF. */
private class ToileJava(private val g: Graphics2D, largeur: Double, hauteur: Double) : Toile(largeur, hauteur) {
    override fun ligneDeTexte(x: Double, y: Double, texte: String, corps: Double, couleur: Color, gras: Boolean, cale: Cale, debout: Boolean) {
        val avant = g.transform
        g.font = police(corps, gras)
        g.color = couleur.java()
        g.translate(x, y)
        if (debout) g.rotate(-Math.PI / 2)
        val debut = when (cale) {
            Cale.GAUCHE -> 0.0
            Cale.CENTRE -> -largeurDe(texte, corps, gras) / 2
            Cale.DROITE -> -largeurDe(texte, corps, gras)
        }
        g.drawString(texte, debut.toFloat(), (corps * BASE).toFloat())
        g.transform = avant
    }

    override fun chemin(points: List<Pair<Double, Double>>, couleur: Color, epaisseur: Double, tirets: Boolean) {
        g.color = couleur.java()
        g.stroke = trait(epaisseur, tirets)
        g.draw(trace(points))
    }

    override fun rond(x: Double, y: Double, rayon: Double, fond: Color, bord: Color?, epaisseur: Double) =
        forme(Ellipse2D.Double(x - rayon, y - rayon, rayon * 2, rayon * 2), fond, bord, epaisseur)

    override fun polygone(points: List<Pair<Double, Double>>, fond: Color, bord: Color?, epaisseur: Double) =
        forme(trace(points).apply { closePath() }, fond, bord, epaisseur)

    private fun trace(points: List<Pair<Double, Double>>) = Path2D.Double().apply {
        points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
    }

    private fun forme(forme: Shape, fond: Color, bord: Color?, epaisseur: Double) {
        g.color = fond.java()
        g.fill(forme)
        if (bord != null) {
            g.color = bord.java()
            g.stroke = trait(epaisseur)
            g.draw(forme)
        }
    }

    private fun Color.java() = java.awt.Color(toArgb(), true)

    private fun trait(epaisseur: Double, tirets: Boolean = false) = BasicStroke(
        epaisseur.toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f, if (tirets) TIRETS else null, 0f
    )
}
