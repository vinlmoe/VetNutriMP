package fr.vetbrain.vetnutri_mp.Components

/**
 * Textes qu'un champ a transmis à l'écran et qui ne lui sont pas encore revenus.
 *
 * L'écran rend chaque texte au champ, parfois après la lettre suivante (frappe rapide, appareil
 * lent). Ce retour est un écho : le reprendre effacerait les lettres tapées entre-temps. Seule une
 * valeur que le champ n'a pas émise (bouton effacer, fiche rechargée…) remplace le texte affiché.
 */
internal class EchosDeSaisie {
    private val emis = ArrayDeque<String>()

    /** Vrai si [texte] est à transmettre : il diffère du dernier transmis ou, à défaut, de [valeur]. */
    fun emettre(texte: String, valeur: String): Boolean {
        if (texte == (emis.lastOrNull() ?: valeur)) return false
        if (emis.size >= MAX) emis.removeFirst()
        emis.addLast(texte)
        return true
    }

    /** Vrai si [valeur], reçue de l'écran, remplace le texte [affiche] ; faux si elle est déjà affichée ou un écho. */
    fun remplace(valeur: String, affiche: String): Boolean {
        val position = emis.indexOf(valeur)
        if (valeur == affiche || position < 0) {
            emis.clear()
            return valeur != affiche
        }
        repeat(position + 1) { emis.removeFirst() }
        return false
    }

    private companion object {
        const val MAX = 200
    }
}
