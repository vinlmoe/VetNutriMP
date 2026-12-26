package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.ui.graphics.Color
import fr.vetbrain.vetnutri_mp.Localization.translate
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Logiciel où l'on colle : chacun lit autre chose. */
internal enum class Destination(val cle: String) {
    OFFICE("office"), LATEX("latex"), R("r");

    val libelle: String get() = translate("documents.copie.$cle")
}

/** Ce qui part dans le presse-papiers. */
internal sealed interface Copie {
    /** [largeur] (cm) : celle qu'aura l'image dans le document. */
    class Image(val figure: FigureModule, val largeur: Double) : Copie {
        /** 300 points par pouce à cette largeur. */
        val pointsParPouce: Int get() = (300 * largeur / figure.largeur).roundToInt()
    }

    /** [html] : le même contenu mis en forme, pour un traitement de texte. */
    class Texte(val texte: String, val html: String? = null) : Copie
}

/**
 * Met [copie] dans le presse-papiers et dit s'il l'a prise. Le navigateur n'accepte que pendant un clic : à appeler
 * directement du bouton, sans coroutine.
 */
internal expect fun copier(copie: Copie, fini: (Boolean) -> Unit)

/** Faux si [destination] ne ferait rien de ce qui est montré. */
internal fun EtatChoix.sePrete(destination: Destination): Boolean = when (val a = apercu) {
    is Apercu.Image -> destination != Destination.R || a.donnees != null
    is Apercu.Tableau, is Apercu.Texte -> true
    else -> false
}

/** Contenu montré, écrit pour [destination], sans lien avec le logiciel ; null si elle ne [sePrete] pas. */
internal fun EtatChoix.copie(destination: Destination): Copie? = when (val a = apercu) {
    is Apercu.Image -> when (destination) {
        Destination.OFFICE -> Copie.Image(a.figure, largeur)
        Destination.LATEX -> Copie.Texte(a.figure.tikz(largeur))
        Destination.R -> a.donnees?.let { Copie.Texte(it.codeR()) }
    }
    is Apercu.Tableau -> when (destination) {
        Destination.OFFICE -> Copie.Texte(a.tableau.texte(), a.tableau.html())
        Destination.LATEX -> Copie.Texte("% ${translate("documents.copie.preambule", "\\usepackage{array,booktabs,longtable,tabularx}")}\n" + a.tableau.latex(seul = true))
        Destination.R -> Copie.Texte((a.donnees ?: a.tableau).codeR())
    }
    is Apercu.Texte -> Copie.Texte(
        when (destination) {
            Destination.OFFICE -> a.texte
            Destination.LATEX -> echapperLatex(a.texte, seul = true)
            Destination.R -> a.valeur?.let { nombreR(it) } ?: texteR(a.texte)
        }
    )
    else -> null
}

// ---- Traitement de texte, tableur ---------------------------------------------------------------------------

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

// ---- R ------------------------------------------------------------------------------------------------------

private fun texteR(x: String) = "\"" + x.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

private fun nombreR(x: Double): String = if (x == x.roundToLong().toDouble() && abs(x) < 1e15) x.roundToLong().toString() else x.toString()

/** Nombre écrit dans un tableau, « ≥ » compris ; null si ce n'en est pas un. */
private fun lireNombre(x: String): Double? =
    x.removePrefix("≥").filterNot { it == '\u00a0' || it == ' ' }.replace(',', '.').replace('−', '-').takeIf { NOMBRE.matches(it) }?.toDouble()

private val NOMBRE = Regex("""-?\d+(\.\d+)?([eE]-?\d+)?""")

/**
 * Tableau écrit en R : une colonne de nombres devient un vecteur de nombres, « — » devient NA. Un apport qui n'est
 * qu'un minimum (« ≥ ») est signalé dans une colonne à côté.
 */
internal fun TableauModule.codeR(): String {
    val colonnesR = mutableListOf<Pair<String, List<String>>>()
    if (lignes.any { it.groupe != null }) {
        var groupe = ""
        colonnesR += translate("documents.copie.groupe") to lignes.map { l -> texteR((l.groupe ?: groupe).also { groupe = it }) }
    }
    colonnes.forEachIndexed { j, c ->
        val nom = c.entete.replace('\n', ' ').replace('\u00a0', ' ').ifBlank { "V${j + 1}" }
        val cellules = lignes.map { it.cellules[j].trim() }
        val nombres = cellules.map { lireNombre(it) }
        val chiffree = cellules.indices.all { nombres[it] != null || cellules[it] == ABSENT || cellules[it].isEmpty() } && nombres.any { it != null }
        colonnesR += nom to if (chiffree) nombres.map { x -> x?.let { nombreR(it) } ?: "NA" } else cellules.map { if (it == ABSENT) "NA" else texteR(it) }
        if (chiffree && cellules.any { it.startsWith("≥") }) {
            colonnesR += "$nom (${translate("documents.copie.minimum")})" to cellules.map { if (it.startsWith("≥")) "TRUE" else "FALSE" }
        }
    }
    val entete = (listOf(titre) + notes).joinToString("\n") { "# " + it.replace('\n', ' ').replace('\u00a0', ' ') }
    return entete + "\nvetnutri <- data.frame(\n" +
        colonnesR.joinToString(",\n") { (nom, valeurs) -> "  ${texteR(nom)} = c(${valeurs.joinToString(", ")})" } + ",\n  check.names = FALSE\n)\n"
}

// ---- TikZ ---------------------------------------------------------------------------------------------------

/** Figure en code LaTeX, large de [cm] : vectorielle, dans les polices du document, sans fichier à joindre. */
internal fun FigureModule.tikz(cm: Double): String {
    val trace = ToileTikz(l, h).also { it.dessiner() }
    return "% ${translate("documents.copie.preambule", "\\usepackage{tikz}")}\n\\resizebox{${decimal(cm)}cm}{!}{%\n\\begin{tikzpicture}[x=1pt,y=-1pt,line join=round]\n" +
        trace.code() + "\\end{tikzpicture}}\n"
}

private fun decimal(x: Double): String = ((x * 100).roundToLong() / 100.0).let { if (it == it.roundToLong().toDouble()) it.roundToLong().toString() else it.toString() }

private class ToileTikz(largeur: Double, hauteur: Double) : Toile(largeur, hauteur) {
    private val lignes = StringBuilder()
    private val couleurs = LinkedHashMap<String, String>()

    fun code(): String = couleurs.entries.joinToString("") { (rgb, nom) -> "\\definecolor{$nom}{HTML}{$rgb}\n" } +
        "\\useasboundingbox (0,0) rectangle (${decimal(largeur)},${decimal(hauteur)});\n" + lignes

    private fun nom(c: Color): String {
        fun deux(x: Float) = (x * 255).roundToInt().toString(16).padStart(2, '0').uppercase()
        return couleurs.getOrPut(deux(c.red) + deux(c.green) + deux(c.blue)) { "vetnutri${'a' + couleurs.size / 26}${'a' + couleurs.size % 26}" }
    }

    private fun point(x: Double, y: Double) = "(${decimal(x)},${decimal(y)})"

    override fun ligneDeTexte(x: Double, y: Double, texte: String, corps: Double, couleur: Color, gras: Boolean, cale: Cale, debout: Boolean) {
        val ancre = when (cale) {
            Cale.GAUCHE -> "base west"
            Cale.CENTRE -> "base"
            Cale.DROITE -> "base east"
        }
        val base = corps * BASE
        val police = "\\sffamily${if (gras) "\\bfseries" else ""}\\fontsize{${decimal(corps)}}{${decimal(corps * INTERLIGNE)}}\\selectfont"
        lignes.append("\\node[anchor=$ancre,inner sep=0pt,text=${nom(couleur)}${if (debout) ",rotate=90" else ""},font=$police] at ")
            .append(if (debout) point(x + base, y) else point(x, y + base)).append(" {").append(echapperLatex(texte, seul = true)).append("};\n")
    }

    override fun chemin(points: List<Pair<Double, Double>>, couleur: Color, epaisseur: Double, tirets: Boolean) {
        val motif = if (tirets) ",dash pattern=" + TIRETS.withIndex().joinToString(" ") { (i, t) -> (if (i % 2 == 0) "on " else "off ") + decimal(t.toDouble()) + "pt" } else ""
        lignes.append("\\draw[${nom(couleur)},line width=${decimal(epaisseur)}pt$motif] ${points.joinToString(" -- ") { (x, y) -> point(x, y) }};\n")
    }

    private fun aplat(fond: Color, bord: Color?, epaisseur: Double) = "\\path[fill=${nom(fond)}${bord?.let { ",draw=${nom(it)},line width=${decimal(epaisseur)}pt" }.orEmpty()}] "

    override fun rond(x: Double, y: Double, rayon: Double, fond: Color, bord: Color?, epaisseur: Double) {
        lignes.append(aplat(fond, bord, epaisseur)).append("${point(x, y)} circle[radius=${decimal(rayon)}pt];\n")
    }

    override fun polygone(points: List<Pair<Double, Double>>, fond: Color, bord: Color?, epaisseur: Double) {
        lignes.append(aplat(fond, bord, epaisseur)).append("${points.joinToString(" -- ") { (x, y) -> point(x, y) }} -- cycle;\n")
    }
}
