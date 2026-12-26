package fr.vetbrain.vetnutri_mp.Modules

/** Caractères que LaTeX réserve ou ne connaît pas, et leur écriture. */
private val SYMBOLES_LATEX: Map<String, String> = mapOf(
    "\\" to "\\textbackslash{}", "{" to "\\{", "}" to "\\}", "$" to "\\$", "&" to "\\&", "#" to "\\#", "%" to "\\%", "_" to "\\_",
    "^" to "\\textasciicircum{}", "~" to "\\textasciitilde{}", "<" to "\\textless{}", ">" to "\\textgreater{}",
    "\n" to "\\newline ", "\t" to " ", "\r" to "",
    "\u00a0" to "~", "\u202f" to "\\,", "≥" to "$\\geq$", "≤" to "$\\leq$", "\u2212" to "$-$", "↓" to "$\\downarrow$", "↑" to "$\\uparrow$",
    "→" to "$\\rightarrow$", "–" to "--", "—" to "---", "’" to "'", "‘" to "`", "“" to "``", "”" to "''", "…" to "\\dots{}",
    "€" to "\\texteuro{}", "µ" to "\\textmu{}", "μ" to "\\textmu{}", "°" to "\\textdegree{}", "×" to "$\\times$", "±" to "$\\pm$",
    "·" to "$\\cdot$", "•" to "\\textbullet{}", "≈" to "$\\approx$", "≠" to "$\\neq$",
    "²" to "\\textsuperscript{2}", "³" to "\\textsuperscript{3}", "¹" to "\\textsuperscript{1}", "⁰" to "\\textsuperscript{0}",
    "⁴" to "\\textsuperscript{4}", "⁵" to "\\textsuperscript{5}", "⁶" to "\\textsuperscript{6}", "⁷" to "\\textsuperscript{7}",
    "₀" to "\\textsubscript{0}", "₁" to "\\textsubscript{1}", "₂" to "\\textsubscript{2}", "₃" to "\\textsubscript{3}", "₄" to "\\textsubscript{4}",
    "α" to "$\\alpha$", "β" to "$\\beta$", "γ" to "$\\gamma$", "ω" to "$\\omega$", "Δ" to "$\\Delta$"
)

/** « C18:2 » : babel mettrait une espace devant ce deux-points. */
private val DEUX_POINTS_COLLES = Regex("""(?<=[^\s\u00a0\u202f]):(?=\S)""")

/**
 * Texte écrit pour LaTeX. Un caractère qu'il ne saurait pas écrire (émoji…) passe par `\vncaractere`, de vetnutri.sty ;
 * [seul] : le texte se colle dans un document qui ne le charge pas, ce caractère y reste tel quel.
 */
internal fun echapperLatex(texte: String, seul: Boolean = false): String {
    val colles = DEUX_POINTS_COLLES.findAll(texte).mapTo(HashSet()) { it.range.first }
    return buildString {
        var i = 0
        while (i < texte.length) {
            val double = texte[i].isHighSurrogate() && i + 1 < texte.length && texte[i + 1].isLowSurrogate()
            val signe = texte.substring(i, if (double) i + 2 else i + 1)
            val code = if (double) 0x10000 + ((signe[0].code - 0xD800) shl 10) + (signe[1].code - 0xDC00) else signe[0].code
            when {
                i in colles -> append("\\string:")
                !double && signe in SYMBOLES_LATEX -> append(SYMBOLES_LATEX.getValue(signe))
                !seul && (code < 32 || code in 127..160 || code > 383) -> append("\\vncaractere{${code.toString(16).uppercase()}}")
                else -> append(signe)
            }
            i += signe.length
        }
    }
}

/** Tableau « booktabs » à la largeur du texte ; au-delà de 25 lignes, coupé entre les pages. [seul] : voir [echapperLatex]. */
internal fun TableauModule.latex(seul: Boolean = false): String {
    fun echapper(texte: String) = echapperLatex(texte, seul)
    val n = colonnes.size
    val droites = colonnes.map { it.aDroite }
    val corps = lignes.flatMapIndexed { i, l ->
        buildList {
            if (l.groupe != null && l.groupe != lignes.getOrNull(i - 1)?.groupe) {
                if (i > 0) add("\\addlinespace")
                add("\\multicolumn{$n}{@{}l}{\\textit{${echapper(l.groupe)}}} \\\\*")
            }
            if (l.gras && lignes.getOrNull(i - 1)?.gras != true) add("\\midrule")
            add(l.cellules.joinToString(" & ") { if (l.gras) "\\textbf{${echapper(it)}}" else echapper(it) } + " \\\\")
        }
    }
    val entete = if (!avecEntetes) emptyList() else listOf(
        colonnes.withIndex().joinToString(" & ") { (j, c) -> enTete(c, j, seul) } + " \\\\", "\\midrule"
    )
    val style = if (n > 6) "{\\footnotesize\\setlength{\\tabcolsep}{3pt}" else "{\\small"
    fun large(part: String) = ">{\\raggedright\\arraybackslash}p{$part\\linewidth}"
    val simples = droites.map { if (it) "r" else "l" }
    val long = lignes.size > 25
    val code = if (long) {
        val formats = simples.toMutableList()
        formats[0] = large(if (n > 6) "0.21" else if (n > 4) "0.3" else "0.45")
        if (n > 6 && !droites.last()) formats[n - 1] = large("0.15")
        listOf("$style\\setlength{\\LTleft}{0pt}\\setlength{\\LTright}{\\fill}", "\\begin{longtable}{@{}${formats.joinToString("")}@{}}", "\\toprule") +
            entete + listOf("\\endhead", "\\bottomrule", "\\endfoot") + corps + "\\end{longtable}}"
    } else {
        val souple = ">{\\raggedright\\arraybackslash}X"
        val formats = simples.toMutableList()
        if (n == 2 && !avecEntetes) formats[1] = souple else formats[0] = souple
        // Un texte long ailleurs qu'en première colonne se partage la largeur avec elle
        if (n > 2) for (j in 1 until n) if (!droites[j] && lignes.any { it.cellules[j].length > 35 }) formats[j] = souple
        if (n > 6 && !droites.last()) formats[n - 1] = large("0.15")
        listOf("\\noindent", style, "\\begin{tabularx}{\\linewidth}{@{}${formats.joinToString("")}@{}}", "\\toprule") + entete + corps +
            listOf("\\bottomrule", "\\end{tabularx}}")
    }
    val bas = if (notes.isEmpty()) emptyList() else listOf(
        if (long) "" else "\\par\\smallskip", "{\\footnotesize\\noindent ${notes.joinToString(" ") { echapper(it) }}\\par}"
    )
    return (code + bas).joinToString("\n", postfix = "\n")
}

/** En-tête long : coupé en deux lignes, pour ne pas élargir la colonne. */
private fun enTete(c: Colonne, rang: Int, seul: Boolean): String {
    val lignes = mutableListOf("")
    if (c.entete.length > 11 && rang > 0) {
        c.entete.split(' ').forEach { mot ->
            if (lignes.last().isNotEmpty() && lignes.last().length + 1 + mot.length > 11) lignes += mot
            else lignes[lignes.lastIndex] = (lignes.last() + " " + mot).trim()
        }
    } else lignes[0] = c.entete
    val textes = lignes.map { echapperLatex(it, seul) }
    return if (textes.size == 1) "\\textbf{${textes[0]}}" else "\\textbf{\\shortstack[${if (c.aDroite) "r" else "l"}]{${textes.joinToString("\\\\")}}}"
}
