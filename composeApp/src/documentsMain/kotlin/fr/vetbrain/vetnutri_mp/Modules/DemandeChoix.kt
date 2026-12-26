package fr.vetbrain.vetnutri_mp.Modules

import kotlinx.coroutines.CompletableDeferred

/** Animal et consultation d'un document Word ou PowerPoint, sous le [code] que portent ses valeurs. [consultation] vide : la dernière. */
internal data class DossierDocument(val code: String, val animal: String, val consultation: String, val libelle: String)

/** Ce qu'un document sait recevoir. */
internal enum class Genre(val cle: String) {
    VALEUR("valeur"), FIGURE("figure"), TABLEAU("tableau");

    companion object {
        fun lire(cle: String): Genre? = entries.firstOrNull { it.cle == cle }
    }
}

/** Valeur, figure ou tableau inséré dans un document. */
internal data class ElementDocument(val code: String, val genre: Genre, val nom: String)

/** [COPIE] : version web, rien ne reste relié au document. */
internal enum class ModeChoix { LIBRE, WORD, POWERPOINT, ANIMAL, COPIE }

/** Ce que l'utilisateur a choisi dans la fenêtre. */
internal sealed interface Choix {
    data class Element(val animal: String, val consultation: String, val genre: Genre, val nom: String, val largeur: Double = 0.0) : Choix
    data class Groupes(val genre: Genre, val nom: String, val largeur: Double = 0.0) : Choix

    /** Le code [remplace] du document parlera désormais de cet animal. */
    data class Animal(val animal: String, val consultation: String, val remplace: String) : Choix
}

/** Fenêtre à montrer ; [reponse] reçoit le choix, null si l'utilisateur renonce. [ration] et [onglet] : ce qu'elle montre d'abord. */
internal class DemandeChoix(
    val mode: ModeChoix, val animal: String? = null, val consultation: String? = null, val documents: List<DossierDocument> = emptyList(),
    val ration: String? = null, val onglet: OngletChoix = OngletChoix.FIGURE
) {
    val reponse = CompletableDeferred<Choix?>()
}
