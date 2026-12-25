package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

// Conservation du produit fini : pertes pendant le stockage et activité de l'eau. Calcul pur.
// Modèle, sources et limites : docs/FABRICATION_ALIMENT_COMPLET.tex.

/** Durée et température de conservation visées pour le produit fini. */
data class ConservationProduit(
        /** Durée de conservation (mois) ; 0 : le produit fini est jugé à la sortie d'usine. */
        val mois: Double = 0.0,
        /** Température d'entreposage (°C). */
        val temperature: Double = 20.0
) {
    val agit: Boolean
        get() = valable && mois > 0.0

    val valable: Boolean
        get() = mois.isFinite() && mois >= 0.0 && mois <= 120.0 && temperature.isFinite() && temperature in -40.0..60.0

    companion object {
        /** Température des essais de référence (°C) : une étagère de magasin. */
        const val TEMPERATURE_REFERENCE = 20.0

        /** Température de l'essai accéléré (°C). */
        const val TEMPERATURE_CHAUDE = 50.0
    }
}

/**
 * Vitesse de perte d'un nutriment pendant le stockage, du premier ordre : [parMois20] et
 * [parMois50] sont les constantes (par mois) mesurées à 20 et à 50 °C. Entre les deux, la vitesse
 * suit une loi géométrique (Arrhenius sur cet intervalle) ; au-dessous de 20 °C elle ne descend
 * plus, faute de mesure montrant un gain au froid.
 */
data class VitesseConservation(
        val nutriment: String,
        val parMois20: Double,
        val parMois50: Double,
        val fiabilite: FiabiliteCinetique
) {
    val valable: Boolean
        get() = parMois20.isFinite() && parMois20 >= 0.0 && parMois50.isFinite() && parMois50 >= parMois20

    /** Constante de perte (par mois) à [temperature] °C. */
    fun parMois(temperature: Double): Double {
        if (!valable) return 0.0
        if (parMois20 <= 0.0) return parMois50
        val t = temperature.coerceAtLeast(ConservationProduit.TEMPERATURE_REFERENCE)
        val part = (t - ConservationProduit.TEMPERATURE_REFERENCE) /
                (ConservationProduit.TEMPERATURE_CHAUDE - ConservationProduit.TEMPERATURE_REFERENCE)
        return parMois20 * (parMois50 / parMois20).pow(part)
    }

    /** Fraction conservée après [conservation]. */
    fun retention(conservation: ConservationProduit): Double =
            if (!conservation.agit || !valable) 1.0 else exp(-parMois(conservation.temperature) * conservation.mois)

    /** Mois au bout desquels il reste [part] de la teneur, à [temperature] °C ; null si rien ne se perd. */
    fun moisPour(part: Double, temperature: Double): Double? {
        val k = parMois(temperature)
        return if (k <= 0.0 || part <= 0.0 || part >= 1.0) null else -ln(part) / k
    }

    companion object {
        /**
         * Vitesses proposées, relevées sur des croquettes extrudées (vitamines du premix, ×10 pour
         * être dosables) entreposées 24 mois : moindres carrés sur le logarithme de ce qui reste de la
         * teneur initiale, sans les deux valeurs aberrantes de l'essai. Un nutriment absent de la liste est traité comme
         * stable au stockage : c'est une hypothèse, pas une mesure. Les publications sont dans
         * [SourcesThermiques] ; une valeur changée ici s'y corrige aussi.
         */
        val PAR_DEFAUT: List<VitesseConservation> = listOf(
                VitesseConservation(NutrientVitam.VITA.label, 0.043, 0.74, FiabiliteCinetique.MESUREE),
                VitesseConservation(NutrientVitam.RETINOL.label, 0.043, 0.74, FiabiliteCinetique.MESUREE),
                VitesseConservation(NutrientVitam.VITD.label, 0.014, 0.41, FiabiliteCinetique.MESUREE),
                // Rien de mesurable à 20 °C en 24 mois : la vitesse froide est déduite du rapport
                // trouvé pour les vitamines A et D (17 et 29 entre 50 et 20 °C)
                VitesseConservation(NutrientVitam.VITE.label, 0.015 / RAPPORT_CHAUD_FROID, 0.015, FiabiliteCinetique.EXTRAPOLEE),
                VitesseConservation(NutrientVitam.VITB9.label, 0.14 / RAPPORT_CHAUD_FROID, 0.14, FiabiliteCinetique.EXTRAPOLEE),
                // 95 % de la thiamine retrouvée à 12 mois dans douze croquettes du commerce (24 °C)
                VitesseConservation(NutrientVitam.VITB1.label, 0.004, 0.46, FiabiliteCinetique.MESUREE)
        )

        /**
         * Vitesses propres à un aliment humide ([ActiviteEau.estHumide]), à la place de celles des
         * croquettes. Thiamine : 17,8 % perdus en six mois d'entrepôt dans la boîte pour chat dont elle
         * vient du seul prémélange ; les recettes avec levure la gardent mieux. La température de
         * l'entrepôt n'était pas réglée : la vitesse est prise à 20 °C. À 50 °C, elle suit l'énergie
         * d'activation de la thiamine en solution à pH 6 (20 kcal/mol, soit un rapport de 24).
         */
        val HUMIDE: List<VitesseConservation> = listOf(
                VitesseConservation(NutrientVitam.VITB1.label, 0.033, 0.80, FiabiliteCinetique.EXTRAPOLEE)
        )

        /** Vitesse de [nutriment] ; celle des croquettes quand un aliment [humide] n'a pas la sienne. */
        fun pour(nutriment: String, humide: Boolean = false): VitesseConservation? =
                (if (humide) HUMIDE.firstOrNull { it.nutriment == nutriment } else null) ?: PAR_DEFAUT.firstOrNull { it.nutriment == nutriment }
    }
}

/** Rapport pris entre la vitesse à 50 °C et celle à 20 °C, faute de mesure au froid. */
private const val RAPPORT_CHAUD_FROID = 20.0

/**
 * Activité de l'eau d'un aliment sec, estimée de son humidité par le modèle GAB de six croquettes
 * du commerce (adsorption à 30 °C) : la moyenne des six, et l'étendue qu'elles couvrent.
 */
data class ActiviteEau(val moyenne: Double, val minimum: Double, val maximum: Double) {
    /** Au-dessus, les moisissures les plus résistantes peuvent pousser. */
    val risqueMoisissures: Boolean
        get() = maximum > SEUIL_SUR

    companion object {
        /** Activité de l'eau sous laquelle aucun micro-organisme ne se développe. */
        const val SEUIL_SUR = 0.60

        /** Humidité (%) au-delà de laquelle le produit n'est plus un aliment sec. */
        const val HUMIDITE_MAX = 20.0

        /** Trop d'eau pour un aliment sec : les mesures faites sur des croquettes ne valent plus. */
        fun estHumide(humidite: Double): Boolean = humidite > HUMIDITE_MAX

        /** X (g d'eau / 100 g de matière sèche), C et k du modèle GAB de chaque aliment mesuré. */
        private val GAB = listOf(
                doubleArrayOf(4.236, 22.101, 0.958),
                doubleArrayOf(3.973, 39.695, 0.991),
                doubleArrayOf(3.442, 14.763, 1.016),
                doubleArrayOf(3.979, 32.582, 0.963),
                doubleArrayOf(4.031, 72.437, 0.966),
                doubleArrayOf(3.647, 29.699, 0.987)
        )

        /** Eau retenue (g / 100 g de matière sèche) à l'activité [aw] par l'aliment [p]. */
        private fun teneur(p: DoubleArray, aw: Double): Double {
            val (x, c, k) = Triple(p[0], p[1], p[2])
            val ka = k * aw
            return x * c * ka / ((1.0 - ka) * (1.0 - ka + c * ka))
        }

        /** Activité de l'eau de l'aliment [p] qui retient [teneur] g / 100 g de matière sèche. */
        private fun activite(p: DoubleArray, teneur: Double): Double {
            var bas = 0.0
            var haut = 0.98
            repeat(60) {
                val m = (bas + haut) / 2.0
                if (teneur(p, m) < teneur) bas = m else haut = m
            }
            return (bas + haut) / 2.0
        }

        /**
         * Activité de l'eau estimée d'un produit à [humidite] % d'eau. Null au-dessus de
         * [HUMIDITE_MAX] : les isothermes mesurées ne vont pas si haut, et un aliment humide a de
         * toute façon une activité proche de 1.
         */
        fun depuisHumidite(humidite: Double): ActiviteEau? {
            if (!humidite.isFinite() || humidite <= 0.0 || humidite > HUMIDITE_MAX) return null
            val sec = 100.0 * humidite / (100.0 - humidite)
            val valeurs = GAB.map { activite(it, sec) }
            return ActiviteEau(valeurs.sum() / valeurs.size, valeurs.min(), valeurs.max())
        }

        /** Humidité (%) qui donne en moyenne l'activité [aw]. */
        fun humiditePour(aw: Double): Double {
            val sec = GAB.sumOf { teneur(it, aw) } / GAB.size
            return 100.0 * sec / (100.0 + sec)
        }
    }
}
