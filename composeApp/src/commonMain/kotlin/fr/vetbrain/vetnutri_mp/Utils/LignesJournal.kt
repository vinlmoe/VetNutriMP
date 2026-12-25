package fr.vetbrain.vetnutri_mp.Utils

/** Lignes du journal d'un import ; celles des éléments refusés sont marquées, pour être reprises dans le résultat. */
object LignesJournal {
    private const val MARQUE = '\u0001'

    fun erreur(texte: String): String = MARQUE + texte

    fun estErreur(ligne: String): Boolean = ligne.startsWith(MARQUE)

    fun texte(ligne: String): String = ligne.trimStart(MARQUE)
}
