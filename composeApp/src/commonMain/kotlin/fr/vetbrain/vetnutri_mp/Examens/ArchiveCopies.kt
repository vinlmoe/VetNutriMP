package fr.vetbrain.vetnutri_mp.Examens

import fr.vetbrain.vetnutri_mp.Export.ArchiveZip
import fr.vetbrain.vetnutri_mp.Utils.Csv

/**
 * Archive des copies remises d'un examen : un fichier JSON par copie, réimportable, et une liste
 * CSV (étudiant, remise, note). Sert à garder les copies hors du site, avant de fermer une école
 * par exemple. Calcul pur.
 */
object ArchiveCopies {
    const val LISTE = "copies.csv"
    private val INTERDITS = Regex("[^\\p{L}\\p{N}._-]+")

    /** [texte] réduit à un nom de fichier sûr partout ; vide s'il n'en reste rien. */
    fun nomSur(texte: String): String = texte.replace(INTERDITS, "_").trim('_', '.', '-').take(80)

    /** [entetes] : titres des colonnes de la liste, dans l'ordre de [ligne]. */
    fun creer(copies: List<CopieRemise>, entetes: List<String>): ByteArray {
        val pris = mutableSetOf(LISTE)
        val fichiers = mutableListOf<Pair<String, ByteArray>>()
        val lignes = copies.map { copie ->
            val contenu = copie.copy
            val nom = if (contenu == null) "" else {
                val base = nomSur(listOfNotNull(copie.studentNumber, copie.displayName).joinToString("_")).ifEmpty { "copie" }
                // Deux étudiants peuvent porter le même nom ; Windows ne distingue pas la casse
                generateSequence(1) { it + 1 }.map { n -> if (n == 1) "$base.json" else "$base-$n.json" }.first { pris.add(it.lowercase()) }
            }
            if (contenu != null) fichiers += nom to contenu.encodeToByteArray()
            ligne(nom, copie)
        }
        val csv = (listOf(entetes) + lignes).joinToString("\r\n", prefix = "\uFEFF", postfix = "\r\n") { l -> l.joinToString(";") { Csv.champ(it) } }
        return ArchiveZip.creer(listOf(LISTE to csv.encodeToByteArray()) + fichiers)
    }

    private fun ligne(fichier: String, c: CopieRemise): List<String> = listOf(
            fichier, c.displayName.orEmpty(), c.email.orEmpty(), c.studentNumber.orEmpty(), c.animalName, c.attempt.toString(), c.submittedAt,
            c.result?.score?.toString().orEmpty(), c.result?.maxScore?.toString().orEmpty()
    )
}
