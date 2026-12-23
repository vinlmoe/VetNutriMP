package fr.vetbrain.vetnutri_mp.Data

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

// Congélation d'un emballage : temps d'après Pham (1986) et température du cœur. Calcul pur.
// Modèle, vérifications et limites : docs/FABRICATION_ALIMENT_COMPLET.tex.

/** Au-dessus (°C), le milieu est trop peu froid pour la formule : l'étape refroidit sans geler. */
const val MILIEU_CONGELATION_MAX = -10.0

/** Température usuelle d'un produit surgelé, au cœur (°C). */
const val COEUR_SURGELE = -18.0

/**
 * Écart (°C) gardé entre le cœur et le milieu : plus près, la formule finit trop tôt (15 % à 3 °C,
 * face à un calcul par différences finies).
 */
private const val ECART_AU_MILIEU = 5.0

/** Température du cœur (°C) où se compte le temps de congélation, dans un milieu à [consigne]. */
fun cibleCongelation(consigne: Double): Double = maxOf(COEUR_SURGELE, consigne + ECART_AU_MILIEU)

/** Chaleurs du produit par unité de volume, celles de la formule de Pham. */
data class ChaleursCongelation(
        /** Avant la glace (J/m³·K). */
        val nonGele: Double,
        /** Une fois gelé (J/m³·K). */
        val gele: Double,
        /** Dégagée par l'eau qui gèle (J/m³). */
        val glace: Double,
        /** Conductivité du produit gelé (W/m·K). */
        val conductivite: Double
)

/** Température (°C) où sont prises les propriétés du produit gelé, comme dans la publication. */
private const val REFERENCE_GELE = -30.0

/** Null si la composition n'est pas valable ou si le produit est trop sec pour geler. */
fun chaleursCongelation(composition: CompositionProduit): ChaleursCongelation? {
    val frais = proprietesThermiques(composition, 10.0) ?: return null
    val gele = proprietesCongelees(composition, REFERENCE_GELE) ?: return null
    val glace = partGlace(composition, REFERENCE_GELE)
    if (glace < GLACE_MINIMALE) return null
    return ChaleursCongelation(
            frais.masseVolumique * frais.chaleurMassique, gele.masseVolumique * gele.chaleurMassique,
            gele.masseVolumique * glace * CHALEUR_GLACE * 1000.0, gele.conductivite
    )
}

/** Part de glace au-dessous de laquelle un produit est dit sec. */
private const val GLACE_MINIMALE = 0.1

/**
 * Pham (1986) : temps pour que le cœur passe de [depart] à [coeur] °C, à une constante près qui ne
 * dépend que de l'emballage. Le refroidissement et la prise en glace sont comptés chacun avec son
 * écart moyen de température avec le milieu.
 */
internal fun effortCongelation(c: ChaleursCongelation, depart: Double, milieu: Double, coeur: Double): Double {
    val moyenne = 1.8 + 0.263 * coeur + 0.105 * milieu
    val refroidir = c.nonGele * (depart - moyenne).coerceAtLeast(0.0) / ((depart + moyenne) / 2.0 - milieu)
    val geler = (c.glace + c.gele * (moyenne - coeur)) / (moyenne - milieu)
    return refroidir + geler
}

/**
 * Temps de congélation (min) d'un emballage, de [depart] à [coeur] °C, dans un milieu à [milieu] °C
 * avec un échange de [echange] W/m²·K. Boîte et barquette : dimension équivalente de Pham, jamais
 * plus lente que la plaque de même épaisseur. Null si une valeur n'est pas valable.
 */
fun tempsCongelation(
        forme: FormeEmballage,
        dimensions: List<Double>,
        chaleurs: ChaleursCongelation,
        echange: Double,
        depart: Double,
        milieu: Double,
        coeur: Double = cibleCongelation(milieu)
): Double? {
    if (dimensions.size != forme.dimensions || dimensions.any { !it.isFinite() || it <= 0.0 } || !echange.isFinite() || echange <= 0.0) return null
    if (!depart.isFinite() || !milieu.isFinite() || milieu > MILIEU_CONGELATION_MAX || coeur <= milieu || depart <= coeur) return null
    val metres = dimensions.map { it / 1000.0 }
    val effort = effortCongelation(chaleurs, depart, milieu, coeur)

    /** [volumeSurAire] (m) et dimension [d] (m) où circule la chaleur. */
    fun minutes(volumeSurAire: Double, d: Double) = volumeSurAire / echange * (1.0 + echange * d / chaleurs.conductivite / 4.0) * effort / 60.0

    /** Pavé dont les deux petits côtés sont [a] et [b] ; au plus le temps de la plaque d'épaisseur [a]. */
    fun pave(volumeSurAire: Double, a: Double, b: Double) =
            minOf(minutes(volumeSurAire, 1.46 * sqrt(a * b)), minutes(a / 2.0, a))
    return when (forme) {
        FormeEmballage.BOUDIN -> minutes(metres[0] / 4.0, metres[0])
        FormeEmballage.BARQUETTE -> {
            val (a, b, c) = metres.sorted()
            pave(1.0 / (2.0 * (1.0 / a + 1.0 / b + 1.0 / c)), a, b)
        }
        FormeEmballage.BOITE -> {
            val (diametre, hauteur) = metres
            // Côté du carré qui gèle comme le cercle
            val biot = echange * diametre / chaleurs.conductivite
            val cote = diametre * 3.0 / (2.0 * biot) * (sqrt(1.0 + 4.0 * biot / 3.0 + biot * biot / 3.0) - 1.0)
            val volume = PI * diametre * diametre / 4.0 * hauteur
            val aire = PI * diametre * diametre / 2.0 + PI * diametre * hauteur
            val cotes = listOf(cote, cote, hauteur).sorted()
            pave(volume / aire, cotes[0], cotes[1])
        }
    }
}

/**
 * Température du cœur pendant la congélation. Il se refroidit d'abord comme un produit non gelé,
 * s'arrête au point de congélation tant que la glace n'est pas prise jusqu'à lui, puis suit la
 * formule de Pham écrite pour des températures de plus en plus basses.
 */
internal class CourbeCongelation(private val etape: EtapeFabrication, private val depart: Double) {
    private val milieuFinal = etape.consigne
    private val cible = cibleCongelation(milieuFinal)
    private val entree = maxOf(depart, POINT_CONGELATION)

    /** Minutes, dans un milieu à [milieuFinal], pour amener le cœur à [coeur]. */
    private fun minutes(coeur: Double): Double = resistance * effortCongelation(CHALEURS, entree, milieuFinal, coeur)

    private val resistance: Double =
            etape.tempsCongelation?.let { it / effortCongelation(CHALEURS, entree, milieuFinal, cible) }
                    // Sans conduction dans le produit, la même résistance freine le froid et la glace
                    ?: (etape.inertie.coerceAtLeast(INERTIE_MINIMALE) / CHALEURS.nonGele)

    private val finPalier = minutes(POINT_CONGELATION)
    private val finFormule = minutes(cible)

    /** Vitesse (°C/min) à la cible, prolongée par une approche exponentielle du milieu. */
    private val lenteur: Double = (minutes(cible) - minutes(cible + 0.05)) / 0.05 * (cible - milieuFinal)

    /** Temps passé, ramené à un milieu déjà à [milieuFinal]. */
    private var ecoule = 0.0
    private var attente = 0.0
    private var coeur = depart

    /** Part de la glace prise vers le cœur, de 0 à 1. */
    private var avance = 0.0
    var commencee = false
        private set

    /** Avance de [h] minutes dans un milieu à [milieu] ; [refroidi] : température du cœur si rien ne gelait. */
    fun avancer(h: Double, milieu: Double, refroidi: Double): Double {
        ecoule += h * ((POINT_CONGELATION - milieu) / (POINT_CONGELATION - milieuFinal)).coerceIn(0.0, 1.0)
        if (depart <= POINT_CONGELATION) {
            // Entré déjà gelé : seule la chaleur sensible compte
            coeur = refroidi
            return coeur
        }
        if (!commencee) {
            if (refroidi > POINT_CONGELATION) {
                coeur = refroidi
                return coeur
            }
            commencee = true
            // Un cœur resté chaud plus longtemps que le palier prévu gèle d'autant plus tard
            attente = (ecoule - finPalier).coerceAtLeast(0.0)
        }
        val t = ecoule - attente
        avance = (t / finPalier).coerceIn(0.0, 1.0)
        coeur = when {
            t <= finPalier -> POINT_CONGELATION
            t < finFormule -> temperatureA(t)
            else -> milieuFinal + (cible - milieuFinal) * exp(-(t - finFormule) / lenteur)
        }
        return coeur
    }

    private fun temperatureA(t: Double): Double {
        var haut = POINT_CONGELATION
        var bas = cible
        repeat(40) {
            val m = (haut + bas) / 2.0
            if (minutes(m) < t) haut = m else bas = m
        }
        return (haut + bas) / 2.0
    }

    /** Température d'une couche dont l'écart au milieu vaut [forme] fois celui du cœur ; [conduction] : de 0 à 1. */
    fun couche(forme: Double, conduction: Double, milieu: Double, refroidie: Double): Double {
        if (!commencee) return if (depart <= POINT_CONGELATION) refroidie else maxOf(refroidie, POINT_CONGELATION)
        val gelee = milieu + (coeur - milieu) * (1.0 - conduction + conduction * forme)
        return minOf(POINT_CONGELATION, POINT_CONGELATION + (gelee - POINT_CONGELATION) * avance)
    }

    private companion object {
        /** Minutes : évite de diviser par zéro pour un produit à la température du milieu. */
        const val INERTIE_MINIMALE = 0.01

        /** L'allure de la courbe dépend peu de la recette ; sa durée, elle, vient de [EtapeFabrication.tempsCongelation]. */
        val CHALEURS: ChaleursCongelation = chaleursCongelation(CompositionProduit.HUMIDE)!!
    }
}
