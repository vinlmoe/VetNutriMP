package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Palette catégorielle vérifiée pour les daltoniens, dans cet ordre. Les couleurs d'état sont réservées
// au respect des seuils et toujours doublées d'une forme.
internal val PALETTE = listOf(0x257DE0, 0xF47230, 0x00B894, 0xF2A600, 0xEE7FAC, 0x008A17, 0x6A4CE2, 0xEC4647).map(::couleur)
internal val ENCRE = couleur(0x191919)
internal val ENCRE_2 = couleur(0x666666)
internal val GRILLE = couleur(0xE4E4E4)
internal val BANDE = couleur(0xCCE3FD)
internal val AUTRES = couleur(0x9C9C9C)

internal fun couleur(rgb: Int): Color = Color(0xFF000000 or rgb.toLong())

/** Couleur mêlée de blanc : un aplat clair, sans transparence (que des lecteurs de PDF impriment mal). */
internal fun Color.eclaircie(part: Double): Color {
    fun c(x: Float) = (255 - (1 - x) * 255 * part).roundToInt()
    return Color(c(red), c(green), c(blue))
}

/** Texte lisible sur ce fond. */
internal fun Color.encreDessus(): Color = if (0.299 * red + 0.587 * green + 0.114 * blue > 0.45) ENCRE else Color.White

/**
 * Graphique d'un document, dessiné une seule fois pour l'écran, Word ou LaTeX : [dessiner] trace en
 * points, l'image, le PDF et le code TikZ ne sont que des sorties du même dessin.
 *
 * @param largeur et [hauteur] en centimètres.
 * @param description texte de remplacement de l'image.
 */
internal class FigureModule(val largeur: Double, val hauteur: Double, val description: String, val dessiner: Toile.() -> Unit) {
    /** Dimensions en points. */
    val l: Double get() = largeur * 72 / 2.54
    val h: Double get() = hauteur * 72 / 2.54
}

/** Image à montrer à l'écran, ou à copier. */
internal expect fun FigureModule.enImage(pointsParPouce: Int): ImageBitmap

/** Largeur d'un texte, en points, dans la police dont la plateforme dessine les figures. */
internal expect fun largeurDuTexte(texte: String, corps: Double, gras: Boolean): Double

/** Alignement d'un texte par rapport au point donné. */
internal enum class Cale { GAUCHE, CENTRE, DROITE }

/** Tracés élémentaires, en points ; y vers le bas. */
internal abstract class Toile(val largeur: Double, val hauteur: Double) {

    fun largeurDe(texte: String, corps: Double = 8.0, gras: Boolean = false): Double = Companion.largeurDe(texte, corps, gras)

    /** [y] : milieu de la hauteur des lettres. Les lignes d'un texte coupé descendent à partir de là. */
    fun texte(x: Double, y: Double, texte: String, corps: Double = 8.0, couleur: Color = ENCRE, gras: Boolean = false, cale: Cale = Cale.GAUCHE) =
        texte.split('\n').forEachIndexed { i, ligne -> if (ligne.isNotEmpty()) ligneDeTexte(x, y + corps * i * INTERLIGNE, ligne, corps, couleur, gras, cale, false) }

    /** Texte tourné d'un quart de tour, centré sur [y]. */
    fun texteVertical(x: Double, y: Double, texte: String, corps: Double = 8.5, couleur: Color = ENCRE_2) =
        ligneDeTexte(x, y, texte, corps, couleur, false, Cale.CENTRE, true)

    /** Une ligne de texte, centrée en hauteur sur [y] ; [debout] : tournée d'un quart de tour, de bas en haut. */
    protected abstract fun ligneDeTexte(x: Double, y: Double, texte: String, corps: Double, couleur: Color, gras: Boolean, cale: Cale, debout: Boolean)

    fun ligne(x1: Double, y1: Double, x2: Double, y2: Double, couleur: Color, epaisseur: Double = 0.6, tirets: Boolean = false) =
        chemin(listOf(x1 to y1, x2 to y2), couleur, epaisseur, tirets)

    fun ligneBrisee(points: List<Pair<Double, Double>>, couleur: Color, epaisseur: Double, tirets: Boolean = false) = chemin(points, couleur, epaisseur, tirets)

    protected abstract fun chemin(points: List<Pair<Double, Double>>, couleur: Color, epaisseur: Double, tirets: Boolean)

    fun rectangle(x: Double, y: Double, l: Double, h: Double, fond: Color, bord: Color? = null, epaisseur: Double = 0.6) {
        val (a, b) = x + maxOf(0.0, l) to y + maxOf(0.0, h)
        polygone(listOf(x to y, a to y, a to b, x to b), fond, bord, epaisseur)
    }

    abstract fun rond(x: Double, y: Double, rayon: Double, fond: Color, bord: Color? = null, epaisseur: Double = 0.8)

    abstract fun polygone(points: List<Pair<Double, Double>>, fond: Color, bord: Color? = null, epaisseur: Double = 0.8)

    fun triangle(x: Double, y: Double, rayon: Double, fond: Color, bord: Color? = null, epaisseur: Double = 0.8) =
        polygone(listOf(x to y - rayon * 1.2, x + rayon * 1.1 to y + rayon * 0.8, x - rayon * 1.1 to y + rayon * 0.8), fond, bord, epaisseur)

    fun carre(x: Double, y: Double, rayon: Double, fond: Color, bord: Color? = null, epaisseur: Double = 0.8) =
        rectangle(x - rayon * 0.9, y - rayon * 0.9, rayon * 1.8, rayon * 1.8, fond, bord, epaisseur)

    companion object {
        const val INTERLIGNE = 1.25

        /** Du milieu de la hauteur des lettres à la ligne de base, en parts du corps. */
        const val BASE = 0.35
        val TIRETS = floatArrayOf(4f, 3f)

        fun largeurDe(texte: String, corps: Double = 8.0, gras: Boolean = false): Double =
            texte.split('\n').maxOf { if (it.isEmpty()) 0.0 else largeurDuTexte(it, corps, gras) }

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
    if (graduations.any { abs(it * 10.0.pow(decimales) - (it * 10.0.pow(decimales)).roundToLong()) > 1e-6 && abs(it) < 1e6 }) decimales++
    return graduations.map { nombre(it, decimales) }
}
