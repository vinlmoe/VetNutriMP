package fr.vetbrain.vetnutri_mp.Compte

/**
 * Adresses électroniques trouvées dans un texte collé ou un fichier CSV (liste d'une promotion) :
 * n'importe quels séparateurs, « Nom <adresse> », colonnes de noms ou de numéros ignorées. Seul un
 * mot qui contient « @ » est lu : [valides] sans doublon, [invalides] à corriger.
 */
data class ListeCourriels(val valides: List<String>, val invalides: List<String>) {
    companion object {
        /** Au-delà, le texte n'est sans doute pas une promotion. */
        const val MAX = 1000

        private val SEPARATEURS = Regex("[\\s,;:<>()\\[\\]\"|\u00A0\uFEFF]+")
        private val ADRESSE = Regex("[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(\\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*@([A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?\\.)+[A-Za-z]{2,}")

        fun lire(texte: String): ListeCourriels {
            val vues = HashSet<String>()
            val (valides, invalides) = texte.split(SEPARATEURS).asSequence()
                    .filter { '@' in it }
                    // Apostrophe d'un tableur, point ou guillemet de fin de phrase
                    .map { it.trim('\'', '.', '«', '»', '“', '”') }
                    .filter { it.isNotEmpty() && vues.add(it.lowercase()) }
                    .partition { it.length <= 254 && ADRESSE.matches(it) }
            return ListeCourriels(valides, invalides)
        }
    }
}
