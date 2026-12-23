package fr.vetbrain.vetnutri_mp.Data

/** Composition d'un produit, en parts de masse ; seules les proportions comptent. */
data class CompositionProduit(
        val eau: Double,
        val proteines: Double,
        val lipides: Double,
        /** Amidon et sucres. */
        val glucides: Double,
        val fibres: Double,
        val cendres: Double
) {
    internal val parts: DoubleArray
        get() = doubleArrayOf(eau, proteines, lipides, glucides, fibres, cendres)

    val valable: Boolean
        get() = parts.all { it.isFinite() && it >= 0.0 } && parts.sum() > 0.0

    /** La même matière sèche avec [humidite] % d'eau. */
    fun avecHumidite(humidite: Double): CompositionProduit {
        val seche = proteines + lipides + glucides + fibres + cendres
        if (seche <= 0.0) return this
        val f = (100.0 - humidite) / seche
        return CompositionProduit(humidite, proteines * f, lipides * f, glucides * f, fibres * f, cendres * f)
    }

    companion object {
        /** Aliment humide courant, quand la recette n'est pas encore calculée. */
        val HUMIDE = CompositionProduit(eau = 78.0, proteines = 9.5, lipides = 6.0, glucides = 3.7, fibres = 0.5, cendres = 2.3)

        /** Croquette courante. */
        val CROQUETTE = CompositionProduit(eau = 8.0, proteines = 28.0, lipides = 14.0, glucides = 40.0, fibres = 3.0, cendres = 7.0)
    }
}

data class ProprietesThermiques(
        /** Conductivité (W/m·K). */
        val conductivite: Double,
        /** Masse volumique (kg/m³), sans bulles d'air. */
        val masseVolumique: Double,
        /** Chaleur massique (J/kg·K). */
        val chaleurMassique: Double
) {
    /** Diffusivité (m²/s) : la vitesse à laquelle la chaleur gagne le cœur. */
    val diffusivite: Double
        get() = conductivite / (masseVolumique * chaleurMassique)
}

/** Coefficients d'un constituant : a + b·T + c·T², T en °C. */
private class Constituant(val conductivite: DoubleArray, val masseVolumique: DoubleArray, val chaleurMassique: DoubleArray)

/**
 * Choi et Okos (1986), de −40 à 150 °C : eau, protéines, lipides, glucides, fibres, cendres, dans
 * l'ordre de [CompositionProduit.parts].
 */
private val CONSTITUANTS = listOf(
        Constituant(doubleArrayOf(5.7109e-1, 1.7625e-3, -6.7036e-6), doubleArrayOf(997.18, 3.1439e-3, -3.7574e-3), doubleArrayOf(4176.2, -9.0864e-2, 5.4731e-3)),
        Constituant(doubleArrayOf(1.7881e-1, 1.1958e-3, -2.7178e-6), doubleArrayOf(1329.9, -0.5184, 0.0), doubleArrayOf(2008.2, 1.2089, -1.3129e-3)),
        Constituant(doubleArrayOf(1.8071e-1, -2.7604e-4, -1.7749e-7), doubleArrayOf(925.59, -0.41757, 0.0), doubleArrayOf(1984.2, 1.4733, -4.8008e-3)),
        Constituant(doubleArrayOf(2.0141e-1, 1.3874e-3, -4.3312e-6), doubleArrayOf(1599.1, -0.31046, 0.0), doubleArrayOf(1548.8, 1.9625, -5.9399e-3)),
        Constituant(doubleArrayOf(1.8331e-1, 1.2497e-3, -3.1683e-6), doubleArrayOf(1311.5, -0.36589, 0.0), doubleArrayOf(1845.9, 1.8306, -4.6509e-3)),
        Constituant(doubleArrayOf(3.2962e-1, 1.4011e-3, -2.9069e-6), doubleArrayOf(2423.8, -0.28063, 0.0), doubleArrayOf(1092.6, 1.8896, -3.6817e-3))
)

/** Glace : mêmes auteurs, mêmes formes. */
private val GLACE = Constituant(doubleArrayOf(2.2196, -6.2489e-3, 1.0154e-4), doubleArrayOf(916.89, -0.13071, 0.0), doubleArrayOf(2062.3, 6.0769, 0.0))

/** Température (°C) où une viande commence à geler ; une recette plus salée gèle plus bas. */
const val POINT_CONGELATION = -1.7

/** Chaleur (kJ/kg) dégagée par l'eau qui gèle. */
const val CHALEUR_GLACE = 333.6

/** Eau que les protéines retiennent et qui ne gèle pas (kg par kg de protéines). */
private const val EAU_LIEE = 0.4

/** Part de la masse du produit changée en glace à [temperature] °C : loi de Raoult, eau liée aux protéines déduite. */
fun partGlace(composition: CompositionProduit, temperature: Double): Double {
    if (!composition.valable || temperature >= POINT_CONGELATION) return 0.0
    val libre = (composition.eau - EAU_LIEE * composition.proteines) / composition.parts.sum()
    return (libre * (1.0 - POINT_CONGELATION / temperature)).coerceAtLeast(0.0)
}

/**
 * Propriétés d'un aliment congelé. La glace forme un réseau continu qui conduit la chaleur, le
 * reste y est dispersé (Maxwell-Eucken) ; la chaleur massique ne compte pas la glace qui se forme.
 */
fun proprietesCongelees(composition: CompositionProduit, temperature: Double): ProprietesThermiques? {
    if (!composition.valable || !temperature.isFinite()) return null
    val t = temperature.coerceIn(-40.0, POINT_CONGELATION)
    fun valeur(c: DoubleArray) = c[0] + c[1] * t + c[2] * t * t
    val glace = partGlace(composition, t)
    val somme = composition.parts.sum()
    val masses = composition.parts.mapIndexed { i, p -> p / somme - if (i == 0) glace else 0.0 }
    val volumes = masses.indices.map { masses[it] / valeur(CONSTITUANTS[it].masseVolumique) }
    val reste = volumes.sum()
    val volume = reste + glace / valeur(GLACE.masseVolumique)
    val dispersee = volumes.indices.sumOf { volumes[it] / reste * valeur(CONSTITUANTS[it].conductivite) }
    val glacePure = valeur(GLACE.conductivite)
    val part = reste / volume
    return ProprietesThermiques(
            conductivite = if (glace <= 0.0) dispersee
            else glacePure * (2 * glacePure + dispersee - 2 * part * (glacePure - dispersee)) / (2 * glacePure + dispersee + part * (glacePure - dispersee)),
            masseVolumique = 1.0 / volume,
            chaleurMassique = masses.indices.sumOf { masses[it] * valeur(CONSTITUANTS[it].chaleurMassique) } + glace * valeur(GLACE.chaleurMassique)
    )
}

/** Chaleur contenue (kJ/kg) comptée depuis 0 °C ; sous le point de congélation, la glace formée est déduite. */
fun enthalpie(composition: CompositionProduit, temperature: Double): Double {
    fun sensible(t: Double) = (proprietesThermiques(composition, t / 2.0)?.chaleurMassique ?: 0.0) / 1000.0 * t
    if (temperature >= POINT_CONGELATION) return sensible(temperature)
    val gele = proprietesCongelees(composition, (temperature + POINT_CONGELATION) / 2.0) ?: return 0.0
    return sensible(POINT_CONGELATION) + gele.chaleurMassique / 1000.0 * (temperature - POINT_CONGELATION) - CHALEUR_GLACE * partGlace(composition, temperature)
}

/**
 * Propriétés d'un aliment non congelé d'après sa composition : la chaleur massique est la moyenne
 * des constituants selon leur masse, la conductivité selon leur volume. Null si la composition
 * n'est pas valable. L'air d'un produit expansé n'est pas compté.
 */
fun proprietesThermiques(composition: CompositionProduit, temperature: Double): ProprietesThermiques? {
    if (!composition.valable || !temperature.isFinite()) return null
    val t = temperature.coerceIn(0.0, 150.0)
    fun valeur(c: DoubleArray) = c[0] + c[1] * t + c[2] * t * t
    val somme = composition.parts.sum()
    val masses = composition.parts.map { it / somme }
    val volumes = masses.indices.map { masses[it] / valeur(CONSTITUANTS[it].masseVolumique) }
    val volume = volumes.sum()
    return ProprietesThermiques(
            conductivite = volumes.indices.sumOf { volumes[it] / volume * valeur(CONSTITUANTS[it].conductivite) },
            masseVolumique = 1.0 / volume,
            chaleurMassique = masses.indices.sumOf { masses[it] * valeur(CONSTITUANTS[it].chaleurMassique) }
    )
}

/** Chaleur (kJ/kg) prise par l'eau qui s'évapore à [temperature] °C : 2 501 à 0 °C, 2 257 à 100 °C. */
fun chaleurEvaporation(temperature: Double): Double = 2501.0 - 2.44 * temperature.coerceIn(0.0, 100.0)

/** Au-dessous (°C), l'air de l'atelier n'évapore presque plus : une détente ne refroidit pas davantage. */
const val DETENTE_MINIMUM = 40.0

/** Chaleur massique (kJ/kg·K) dans l'extrudeuse, à [humidite] % d'eau. */
private fun chaleurMassiqueExtrudat(humidite: Double): Double =
        proprietesThermiques(CompositionProduit.CROQUETTE.avecHumidite(humidite.coerceIn(0.0, 99.0)), 100.0)!!.chaleurMassique / 1000.0

/** Eau (kg par kg de produit) que la chaleur d'un produit à [temperature] °C peut évaporer après la filière. */
fun partEvaporableALaFiliere(temperature: Double, humidite: Double): Double =
        (chaleurMassiqueExtrudat(humidite) * (temperature - DETENTE_MINIMUM) / chaleurEvaporation(100.0)).coerceAtLeast(0.0)

/**
 * Température (°C) d'un produit juste après la filière d'une extrudeuse. Sous pression, il dépasse
 * 100 °C ; à l'air libre c'est impossible, et la vapeur qui s'échappe prend sa chaleur au produit.
 * [avant] et [apres] : humidités (%) dans le fourreau et après la filière, null si inconnues.
 */
fun temperatureApresDetente(temperature: Double, avant: Double?, apres: Double?): Double {
    val evaporee = if (avant != null && apres != null && apres < avant && avant < 100.0) (avant - apres) / (100.0 - apres) else 0.0
    val refroidie = temperature - evaporee * chaleurEvaporation(100.0) / chaleurMassiqueExtrudat(avant ?: 25.0)
    return minOf(temperature, 100.0, maxOf(refroidie, DETENTE_MINIMUM))
}
