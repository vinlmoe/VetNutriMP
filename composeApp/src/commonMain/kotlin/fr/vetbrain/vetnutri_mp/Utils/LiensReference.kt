package fr.vetbrain.vetnutri_mp.Utils

/** Passage d'un texte (de [debut] à [fin], exclu) qui mène à la page [adresse]. */
data class LienTexte(val debut: Int, val fin: Int, val adresse: String)

/**
 * DOI et adresses web écrits dans une référence bibliographique, pour les ouvrir d'un clic.
 *
 * Une référence peut venir d'un fichier ou d'un partage : seules des adresses `http(s)` sont rendues, et
 * le passage cliquable est l'adresse elle-même ou le DOI, jamais un texte qui en cacherait une autre.
 */
object LiensReference {
    private const val FIN = "[^\\s\"“”«»]+"
    private val MOTIF = Regex("https?://$FIN|www\\.$FIN|10\\.\\d{4,9}/$FIN", RegexOption.IGNORE_CASE)
    private const val PONCTUATION = ".,;:!?'’*"
    private val FERMANTS = mapOf(')' to '(', ']' to '[', '}' to '{', '>' to '<')

    fun liens(texte: String): List<LienTexte> = MOTIF.findAll(texte).mapNotNull { m ->
        val brut = sansFin(m.value)
        val debut = m.range.first
        val doi = brut.startsWith("10.")
        when {
            // « 210.1234/… » ou « a.10.1234/… » : la suite d'un autre mot
            debut > 0 && (texte[debut - 1].isLetterOrDigit() || (doi && texte[debut - 1] == '.')) -> null
            doi -> LienTexte(debut, debut + brut.length, "https://doi.org/" + encoder(brut)).takeIf { brut.substringAfter('/').isNotEmpty() }
            brut.startsWith("www.", ignoreCase = true) -> LienTexte(debut, debut + brut.length, "https://$brut").takeIf { '.' in brut.drop(4) }
            else -> LienTexte(debut, debut + brut.length, brut).takeIf { brut.substringAfter("://").isNotEmpty() }
        }
    }.toList()

    /** Première adresse de la référence : dans son texte, sinon dans sa fiche BibTeX. */
    fun adresse(reference: String, bibtex: String = ""): String? =
            (liens(reference).firstOrNull() ?: liens(bibtex.replace("\\", "")).firstOrNull())?.adresse

    /** Sans la ponctuation de la phrase, ni une parenthèse fermée qui n'a pas été ouverte dans l'adresse. */
    private fun sansFin(texte: String): String {
        var t = texte
        while (t.isNotEmpty()) {
            val c = t.last()
            val ouvrant = FERMANTS[c]
            if (c in PONCTUATION || (ouvrant != null && t.count { it == ouvrant } < t.count { it == c })) t = t.dropLast(1) else break
        }
        return t
    }

    /** Un DOI ancien peut contenir `<`, `>` ou `#`, interdits tels quels dans une adresse. */
    private fun encoder(doi: String): String =
            doi.replace("%", "%25").replace("<", "%3C").replace(">", "%3E").replace("#", "%23").replace("?", "%3F")
}
