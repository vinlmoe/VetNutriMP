package fr.vetbrain.vetnutri_mp.Modules

import de.rototor.pdfbox.graphics2d.PdfBoxGraphics2D
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.font.FontRenderContext
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle

// Palette catégorielle vérifiée pour les daltoniens, dans cet ordre. Les couleurs d'état sont réservées
// au respect des seuils et toujours doublées d'une forme.
internal val PALETTE = listOf(0x257DE0, 0xF47230, 0x00B894, 0xF2A600, 0xEE7FAC, 0x008A17, 0x6A4CE2, 0xEC4647).map(::Color)
internal val ENCRE = Color(0x191919)
internal val ENCRE_2 = Color(0x666666)
internal val GRILLE = Color(0xE4E4E4)
internal val BANDE = Color(0xCCE3FD)
internal val AUTRES = Color(0x9C9C9C)

/** Couleur mêlée de blanc : un aplat clair, sans transparence (que des lecteurs de PDF impriment mal). */
internal fun Color.eclaircie(part: Double): Color {
    fun c(x: Int) = (255 - (255 - x) * part).roundToInt()
    return Color(c(red), c(green), c(blue))
}

/** Texte lisible sur ce fond. */
internal fun Color.encreDessus(): Color = if ((0.299 * red + 0.587 * green + 0.114 * blue) / 255 > 0.45) ENCRE else Color.WHITE

/**
 * Graphique d'un document, dessiné une seule fois pour l'écran, Word ou LaTeX : [dessiner] trace en
 * points, l'image et le PDF ne sont que deux sorties du même dessin.
 *
 * @param largeur et [hauteur] en centimètres.
 * @param description texte de remplacement de l'image.
 */
internal class FigureModule(val largeur: Double, val hauteur: Double, val description: String, private val dessiner: Toile.() -> Unit) {
    private val l = largeur * 72 / 2.54
    private val h = hauteur * 72 / 2.54

    fun image(pointsParPouce: Int = 300): BufferedImage {
        val echelle = pointsParPouce / 72.0
        val image = BufferedImage(ceil(l * echelle).toInt(), ceil(h * echelle).toInt(), BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        try {
            g.color = Color.WHITE
            g.fillRect(0, 0, image.width, image.height)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g.scale(echelle, echelle)
            Toile(g, l, h).dessiner()
        } finally {
            g.dispose()
        }
        return image
    }

    /** Image à sa taille réelle : la résolution est dans le fichier. */
    fun ecrirePng(fichier: File, pointsParPouce: Int = 300) {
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
    fun ecrirePdf(fichier: File) {
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(l.toFloat(), h.toFloat()))
            document.addPage(page)
            val g = PdfBoxGraphics2D(document, l.toFloat(), h.toFloat())
            try {
                Toile(g, l, h).dessiner()
            } finally {
                g.dispose()
            }
            PDPageContentStream(document, page).use { it.drawForm(g.xFormObject) }
            document.save(fichier)
        }
    }
}

/** Alignement d'un texte par rapport au point donné. */
internal enum class Cale { GAUCHE, CENTRE, DROITE }

/** Tracés élémentaires, en points ; y vers le bas. */
internal class Toile(val g: Graphics2D, val largeur: Double, val hauteur: Double) {

    fun largeurDe(texte: String, corps: Double = 8.0, gras: Boolean = false): Double = Companion.largeurDe(texte, corps, gras)

    /** [y] : milieu de la hauteur des lettres. Les lignes d'un texte coupé descendent à partir de là. */
    fun texte(x: Double, y: Double, texte: String, corps: Double = 8.0, couleur: Color = ENCRE, gras: Boolean = false, cale: Cale = Cale.GAUCHE) {
        g.font = police(corps, gras)
        g.color = couleur
        texte.split('\n').forEachIndexed { i, ligne ->
            if (ligne.isEmpty()) return@forEachIndexed
            val debut = when (cale) {
                Cale.GAUCHE -> x
                Cale.CENTRE -> x - largeurDe(ligne, corps, gras) / 2
                Cale.DROITE -> x - largeurDe(ligne, corps, gras)
            }
            g.drawString(ligne, debut.toFloat(), (y + corps * (0.35 + i * INTERLIGNE)).toFloat())
        }
    }

    /** Texte tourné d'un quart de tour, centré sur [y]. */
    fun texteVertical(x: Double, y: Double, texte: String, corps: Double = 8.5, couleur: Color = ENCRE_2) {
        val avant = g.transform
        g.translate(x, y)
        g.rotate(-Math.PI / 2)
        texte(0.0, 0.0, texte, corps, couleur, cale = Cale.CENTRE)
        g.transform = avant
    }

    fun ligne(x1: Double, y1: Double, x2: Double, y2: Double, couleur: Color, epaisseur: Double = 0.6, tirets: Boolean = false) {
        g.color = couleur
        g.stroke = trait(epaisseur, tirets)
        g.draw(Line2D.Double(x1, y1, x2, y2))
    }

    fun ligneBrisee(points: List<Pair<Double, Double>>, couleur: Color, epaisseur: Double) {
        val chemin = Path2D.Double()
        points.forEachIndexed { i, (x, y) -> if (i == 0) chemin.moveTo(x, y) else chemin.lineTo(x, y) }
        g.color = couleur
        g.stroke = trait(epaisseur)
        g.draw(chemin)
    }

    fun rectangle(x: Double, y: Double, l: Double, h: Double, fond: Color, bord: Color? = null, epaisseur: Double = 0.6) =
        forme(Rectangle2D.Double(x, y, maxOf(0.0, l), maxOf(0.0, h)), fond, bord, epaisseur)

    fun rond(x: Double, y: Double, rayon: Double, fond: Color, bord: Color? = null, epaisseur: Double = 0.8) =
        forme(Ellipse2D.Double(x - rayon, y - rayon, rayon * 2, rayon * 2), fond, bord, epaisseur)

    fun triangle(x: Double, y: Double, rayon: Double, fond: Color, bord: Color? = null, epaisseur: Double = 0.8) {
        val chemin = Path2D.Double()
        chemin.moveTo(x, y - rayon * 1.2)
        chemin.lineTo(x + rayon * 1.1, y + rayon * 0.8)
        chemin.lineTo(x - rayon * 1.1, y + rayon * 0.8)
        chemin.closePath()
        forme(chemin, fond, bord, epaisseur)
    }

    fun carre(x: Double, y: Double, rayon: Double, fond: Color, bord: Color? = null, epaisseur: Double = 0.8) =
        forme(Rectangle2D.Double(x - rayon * 0.9, y - rayon * 0.9, rayon * 1.8, rayon * 1.8), fond, bord, epaisseur)

    private fun forme(forme: java.awt.Shape, fond: Color, bord: Color?, epaisseur: Double) {
        g.color = fond
        g.fill(forme)
        if (bord != null) {
            g.color = bord
            g.stroke = trait(epaisseur)
            g.draw(forme)
        }
    }

    private fun trait(epaisseur: Double, tirets: Boolean = false) = BasicStroke(
        epaisseur.toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f, if (tirets) floatArrayOf(4f, 3f) else null, 0f
    )

    companion object {
        const val INTERLIGNE = 1.25
        private val MESURE = FontRenderContext(null, true, true)
        private val polices = java.util.concurrent.ConcurrentHashMap<Pair<Double, Boolean>, Font>()

        private fun police(corps: Double, gras: Boolean): Font = polices.getOrPut(corps to gras) {
            Font(Font.SANS_SERIF, if (gras) Font.BOLD else Font.PLAIN, 1).deriveFont(corps.toFloat())
        }

        fun largeurDe(texte: String, corps: Double = 8.0, gras: Boolean = false): Double =
            texte.split('\n').maxOf { if (it.isEmpty()) 0.0 else police(corps, gras).getStringBounds(it, MESURE).width }

        /** Texte coupé entre les mots pour tenir dans [largeur] ; un mot trop long reste entier. */
        fun couper(texte: String, largeur: Double, corps: Double = 8.0, gras: Boolean = false): String {
            val lignes = mutableListOf<String>()
            texte.split('\n').forEach { paragraphe ->
                var ligne = ""
                paragraphe.split(' ').filter { it.isNotEmpty() }.forEach { mot ->
                    val essai = if (ligne.isEmpty()) mot else "$ligne $mot"
                    if (ligne.isNotEmpty() && largeurDe(essai, corps, gras) > largeur) {
                        lignes += ligne
                        ligne = mot
                    } else ligne = essai
                }
                lignes += ligne
            }
            return lignes.joinToString("\n")
        }

        fun hauteurDe(texte: String, corps: Double): Double = (texte.count { it == '\n' } + 1) * corps * INTERLIGNE
    }
}

/** Élément d'une légende : sa marque, dessinée au point donné, et son nom. */
internal class Legende(val nom: String, val marque: Toile.(Double, Double) -> Unit)

/** Zone laissée au graphique, entre le titre, la légende et les notes. */
internal class Zone(val gauche: Double, val haut: Double, val droite: Double, val bas: Double) {
    val largeur: Double get() = droite - gauche
    val hauteur: Double get() = bas - haut
}

private const val MARGE = 6.0

/** Légende rangée en lignes, de gauche à droite ; rend sa hauteur. */
private fun Toile.legende(elements: List<Legende>, y: Double, colonnes: Int?): Double {
    if (elements.isEmpty()) return 0.0
    val pas = 13.0
    val place = largeur - 2 * MARGE
    if (colonnes != null) {
        val l = place / colonnes
        var debut = y
        elements.chunked(colonnes).forEach { rangee ->
            val textes = rangee.map { Toile.couper(it.nom, l - 18) }
            rangee.forEachIndexed { i, e ->
                (e.marque)(MARGE + i * l + 5, debut + pas / 2)
                texte(MARGE + i * l + 13, debut + pas / 2, textes[i])
            }
            debut += maxOf(pas, textes.maxOf { Toile.hauteurDe(it, 8.0) } + 3)
        }
        return debut - y + 3
    }
    var x = MARGE
    var ligne = y
    elements.forEach { e ->
        val l = 13 + largeurDe(e.nom) + 14
        if (x > MARGE && x + l - 14 > MARGE + place) {
            x = MARGE
            ligne += pas
        }
        (e.marque)(x + 5, ligne + pas / 2)
        texte(x + 13, ligne + pas / 2, e.nom)
        x += l
    }
    return ligne + pas - y + 3
}

/** Titre, sous-titre, légende et notes ; rend la zone du graphique, axes compris. */
internal fun Toile.cadre(titre: String, sousTitre: String? = null, notes: List<String> = emptyList(), legende: List<Legende> = emptyList(), colonnes: Int? = null): Zone {
    val place = largeur - 2 * MARGE
    var y = MARGE
    fun bloc(texte: String, corps: Double, couleur: Color, gras: Boolean) {
        val coupe = Toile.couper(texte, place, corps, gras)
        texte(MARGE, y + corps * 0.6, coupe, corps, couleur, gras)
        y += Toile.hauteurDe(coupe, corps)
    }
    bloc(titre, 11.0, ENCRE, true)
    if (sousTitre != null) bloc(sousTitre, 9.0, ENCRE_2, false)
    y += 4
    y += legende(legende, y, colonnes)
    var bas = hauteur - MARGE
    if (notes.isNotEmpty()) {
        val coupees = notes.joinToString("\n") { Toile.couper(it, place, 7.5) }
        bas -= Toile.hauteurDe(coupees, 7.5)
        texte(MARGE, bas + 7.5 * 0.6, coupees, 7.5, ENCRE_2)
        bas -= 4
    }
    return Zone(MARGE, y, largeur - 12, bas)
}

/** Graduations rondes de [bas] à [haut], au nombre de [n] environ. */
internal fun graduer(bas: Double, haut: Double, n: Int = 5): List<Double> {
    if (!(haut > bas)) return listOf(bas)
    val brut = (haut - bas) / n
    val puissance = 10.0.pow(floor(log10(brut)))
    val pas = puissance * when {
        brut / puissance <= 1.0 -> 1.0
        brut / puissance <= 2.0 -> 2.0
        brut / puissance <= 2.5 -> 2.5
        brut / puissance <= 5.0 -> 5.0
        else -> 10.0
    }
    val premier = ceil(bas / pas - 1e-9).toLong()
    val dernier = floor(haut / pas + 1e-9).toLong()
    return (premier..dernier).map { it * pas }
}

/** Même nombre de décimales pour toutes les graduations d'un axe. */
internal fun nommerGraduations(graduations: List<Double>): List<String> {
    val pas = graduations.zipWithNext { a, b -> b - a }.minOrNull() ?: return graduations.map { nombre(it, zeros = false) }
    var decimales = maxOf(0, ceil(-log10(pas) - 1e-9).toInt())
    // Un pas de 2,5 demande une décimale de plus que sa grandeur
    if (graduations.any { abs(it * 10.0.pow(decimales) - (it * 10.0.pow(decimales)).roundToInt()) > 1e-6 && abs(it) < 1e6 }) decimales++
    return graduations.map { nombre(it, decimales) }
}
