package fr.vetbrain.vetnutri_mp.Cas

import fr.vetbrain.vetnutri_mp.Data.estDuplicataDeCas
import fr.vetbrain.vetnutri_mp.Data.identifiantDansLeCas

/**
 * Duplicata d'un cas reçu qui passe d'un espace à un autre (version web) : exporté dans l'espace de
 * départ, importé dans l'espace d'arrivée sous le numéro de cet espace, puis retiré de l'espace de
 * départ. Le serveur ne laisse pas un identifiant passer d'un espace à l'autre (même supprimé) : la
 * fiche d'arrivée a d'autres identifiants, les commentaires la suivent par [identifiantDansLeCas].
 */
data class DeplacementFiche(
        val casId: String,
        /** Export de la fiche, identifiants ramenés à ceux du cas ([contenuADeplacer]). */
        val contenu: String,
        val nom: String,
        val depuisEspace: String,
        val depuisNom: String,
        val versEspace: String,
        val versNom: String,
        /** Fiche de départ et sa version lue : retirée seulement si personne ne l'a modifiée depuis. */
        val animalId: String,
        val version: Long?
)

/** Arrivée dans un espace pour un cas : l'ouvrir, ou y déplacer son duplicata. */
data class ArriveeCas(val casId: String, val deplacement: DeplacementFiche? = null)

/**
 * Export [export] du duplicata [animalId] prêt à être importé ailleurs : le préfixe de la fiche
 * (`copie-<cas>-<n>-`) est retiré de tous ses identifiants (animal, consultations, rations, aliments
 * renommés à l'import…), l'import suivant y met celui du nouvel espace. null : pas un duplicata.
 */
fun contenuADeplacer(export: String, animalId: String): String? {
    if (!estDuplicataDeCas(animalId)) return null
    val origine = identifiantDansLeCas(animalId)
    val prefixe = animalId.removeSuffix(origine)
    if (prefixe.isEmpty() || prefixe == animalId) return null
    return export.replace(prefixe, "")
}
