package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Utils.genUUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** Dernière modification d'une ration que l'utilisateur peut annuler (suppression, ajustement, recette ajoutée). */
data class AnnulationRation(
        val consultationId: String,
        val rationId: String,
        val avant: List<AlimentRation>,
        val apres: List<AlimentRation>,
        /** Aliment retiré ; null : quantités ajustées. */
        val alimentRetire: String? = null,
        /** Recette dont les aliments viennent d'être ajoutés. */
        val recetteAjoutee: String? = null,
        /** Deux modifications identiques restent deux messages. */
        val id: String = genUUID()
)

/**
 * Annule le passage de [avant] à [apres] dans la ration telle qu'elle est maintenant ([courant]) : ce que
 * l'utilisateur a changé depuis (autre quantité, aliment ajouté ou retiré) est gardé.
 */
fun annulerModificationRation(
        avant: List<AlimentRation>,
        apres: List<AlimentRation>,
        courant: List<AlimentRation>
): List<AlimentRation> {
    val quantitesAvant = avant.associate { it.uuid to it.quantite }
    val quantitesApres = apres.associate { it.uuid to it.quantite }
    val resultat = courant.mapNotNull { ligne ->
        val ancienne = quantitesAvant[ligne.uuid]
        when {
            // Ligne que le geste n'a pas touchée, ou corrigée depuis
            ligne.quantite != quantitesApres[ligne.uuid] -> ligne
            // Aliment ajouté par le geste
            ancienne == null -> null
            else -> ligne.copy(quantite = ancienne)
        }
    }.toMutableList()
    avant.forEachIndexed { index, ligne ->
        val retiree = ligne.uuid !in quantitesApres
        // Une seule ligne par aliment et par ration : repris entre-temps, il n'est pas remis
        val present = resultat.any { it.uuid == ligne.uuid || (it.refAlimUnif != null && it.refAlimUnif == ligne.refAlimUnif) }
        // Nouvel identifiant : la ligne d'origine a été supprimée, en base comme sur le serveur
        if (retiree && !present) resultat.add(index.coerceAtMost(resultat.size), ligne.copy(uuid = genUUID()))
    }
    return resultat
}

/** Multiplie toutes les quantités pour que la ration apporte [besoin] kcal ; null si ce n'est pas calculable. */
fun quantitesCouvrantLeBesoin(ration: Ration, energieApportee: Double, besoin: Double?): List<AlimentRation>? {
    val facteur = if (besoin != null && energieApportee > 0.0) besoin / energieApportee else return null
    if (!facteur.isFinite() || facteur <= 0.0) return null
    return rationAjusteeTroupeau(ration, facteur).alimentMutableList
}

/** Couverture assez éloignée du besoin pour que les alertes sur les nutriments traduisent surtout l'énergie. */
fun energieLoinDuBesoin(energieApportee: Double, pourcentageCouverture: Double): Boolean =
        energieApportee > 0.0 && pourcentageCouverture > 0.0 && pourcentageCouverture !in 80.0..120.0

/**
 * Quantité suivante (g) des boutons − et + : au gramme sous 20 g, par 5 g sous 100 g, par 10 g au-delà,
 * en tombant sur un multiple du pas.
 */
fun quantiteVoisine(quantite: Double, augmenter: Boolean): Double {
    val q = abs(quantite)
    val pas = when {
        q < 20.0 || (!augmenter && q == 20.0) -> 1.0
        q < 100.0 || (!augmenter && q == 100.0) -> 5.0
        else -> 10.0
    }
    return if (augmenter) (floor(q / pas + 1e-9) + 1) * pas else ((ceil(q / pas - 1e-9) - 1) * pas).coerceAtLeast(0.0)
}
