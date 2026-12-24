package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.NutrientEnergy
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * Procédé de fabrication d'un aliment : étapes, températures du milieu et du produit, destruction
 * des nutriments par la chaleur. Calcul pur, sans matière première (voir [FabricantAliment]).
 *
 * Modèle et sources : docs/FABRICATION_ALIMENT_COMPLET.tex.
 */

/** Nature d'une étape : ce qu'elle peut faire à l'eau et au produit. */
enum class TypeEtape(
        /** L'étape peut apporter de l'eau (eau de recette, vapeur). */
        val ajouteEau: Boolean = false,
        /** L'étape peut évaporer de l'eau. */
        val retireEau: Boolean = false,
        /** Cisaillement et pression : perte propre à l'extrusion en plus de la chaleur. */
        val cisaillement: Boolean = false,
        /** Passage en filière d'une presse à granulés : sa perte propre en plus de la chaleur. */
        val presse: Boolean = false
) {
    MELANGE(ajouteEau = true),
    PRECONDITIONNEMENT(ajouteEau = true),
    CUISSON(ajouteEau = true, retireEau = true),
    /** À la filière, la détente change une part de l'eau en vapeur : la sortie est plus sèche que le fourreau. */
    EXTRUSION(ajouteEau = true, retireEau = true, cisaillement = true),
    PRESSAGE(presse = true),
    SECHAGE(retireEau = true),
    ENROBAGE,
    EMBOITAGE,
    STERILISATION,
    PASTEURISATION,
    /** L'air qui refroidit des granulés ou des croquettes chaudes les sèche aussi. */
    REFROIDISSEMENT(retireEau = true),
    CONGELATION,
    CONDITIONNEMENT
}

/**
 * Une étape. Le milieu (vapeur, air, eau) va en ligne droite de la température du produit à
 * [consigne] en [montee] minutes, puis y reste [duree] minutes. Le produit le suit avec un retard
 * du premier ordre, de constante de temps [inertie] (0 : il est à la température du milieu).
 *
 * [retard] est le facteur de retard j des conserveurs (jh au chauffage, jc au refroidissement) ;
 * fh = [inertie] × ln 10. À 1, tout le produit est à la même température. Au-delà, le produit se
 * chauffe par conduction : le cœur ne part qu'après un délai et les bords sont plus chauds que lui.
 */
data class EtapeFabrication(
        val id: String = genUUID(),
        val type: TypeEtape,
        /** Nom donné par l'utilisateur ; vide : le nom du type. */
        val nom: String = "",
        /** Température du milieu (°C). */
        val consigne: Double,
        /** Durée de montée ou de descente du milieu (min). */
        val montee: Double = 0.0,
        /** Durée du palier (min). */
        val duree: Double,
        /** Constante de temps du produit (min). */
        val inertie: Double = 0.0,
        /** Humidité visée en sortie (%) ; null : l'étape ne change pas l'eau. */
        val humiditeSortie: Double? = null,
        /** Facteur de retard du cœur ; 1 : produit homogène. */
        val retard: Double = 1.0,
        /**
         * Congélation : minutes pour que le cœur aille de sa température d'entrée à [cibleCongelation],
         * dans un milieu déjà à [consigne] ; null : estimé d'après l'inertie.
         */
        val tempsCongelation: Double? = null
) {
    val dureeTotale: Double
        get() = montee + duree

    /** L'étape gèle le produit : le cœur attend que son eau soit prise en glace. */
    val gele: Boolean
        get() = type == TypeEtape.CONGELATION && consigne <= MILIEU_CONGELATION_MAX
}

data class ProcedeFabrication(
        /** Température des matières premières à l'entrée (°C). */
        val temperatureInitiale: Double = 20.0,
        val etapes: List<EtapeFabrication> = emptyList(),
        /** Températures relevées au cœur dans l'atelier, comptées du début de l'étape [etapeMesures]. */
        val mesures: List<MesureTemperature> = emptyList(),
        val etapeMesures: String? = null
)

/** Ce qui rend une étape incalculable ; vide : l'étape est valable. */
enum class ErreurEtape { CONSIGNE, DUREE, INERTIE, RETARD, HUMIDITE, CONGELATION }

fun erreursEtape(e: EtapeFabrication): List<ErreurEtape> = buildList {
    if (!e.consigne.isFinite() || e.consigne < -60.0 || e.consigne > 300.0) add(ErreurEtape.CONSIGNE)
    if (!e.montee.isFinite() || !e.duree.isFinite() || e.montee < 0.0 || e.duree < 0.0 ||
            e.dureeTotale <= 0.0 || e.dureeTotale > 100_000.0) add(ErreurEtape.DUREE)
    if (!e.inertie.isFinite() || e.inertie < 0.0 || e.inertie > 10_000.0) add(ErreurEtape.INERTIE)
    if (!e.retard.isFinite() || e.retard < 1.0 || e.retard > RETARD_MAX) add(ErreurEtape.RETARD)
    val h = e.humiditeSortie
    if (h != null && (!h.isFinite() || h < 0.0 || h > 95.0)) add(ErreurEtape.HUMIDITE)
    val g = e.tempsCongelation
    if (e.type == TypeEtape.CONGELATION && g != null && (!g.isFinite() || g <= 0.0 || g > 100_000.0)) add(ErreurEtape.CONGELATION)
}

/** Facteur de retard le plus grand accepté : une boîte pleine reste près de 2. */
const val RETARD_MAX = 5.0

/** État à l'instant [temps] (min depuis le début) : température du milieu et du cœur du produit (°C). */
data class PointThermique(val temps: Double, val etape: Int, val milieu: Double, val produit: Double)

/** Courbes de température de tout le procédé. */
class ProfilThermique(
        val etapes: List<EtapeFabrication>,
        val points: List<PointThermique>,
        /** Début de chaque étape (min), puis la fin de la dernière. */
        val bornes: List<Double>,
        /**
         * Température à chaque point de couches de même volume, des bords au cœur, quand une étape
         * chauffe le produit par conduction ; vide : le produit est homogène.
         */
        private val couches: List<DoubleArray> = emptyList()
) {
    val dureeTotale: Double
        get() = bornes.last()

    /**
     * Temps équivalent (min) au cœur à [temperatureReference], étape par étape : intégrale de
     * 10^((T − Tref) / z). Entre deux points la température est prise linéaire, et l'exponentielle
     * intégrée exactement.
     */
    fun tempsEquivalents(temperatureReference: Double, z: Double): DoubleArray {
        val cumul = cumulEquivalent(temperatureReference, z)
        val total = DoubleArray(etapes.size)
        for (i in 1 until points.size) total[points[i].etape] += cumul[i] - cumul[i - 1]
        return total
    }

    /** Cumul du temps équivalent au cœur à chaque point de la courbe. */
    fun cumulEquivalent(temperatureReference: Double, z: Double): DoubleArray = cumul(coeur, temperatureReference, z)

    private val coeur: DoubleArray by lazy { DoubleArray(points.size) { points[it].produit } }

    private fun cumul(temperatures: DoubleArray, tRef: Double, z: Double): DoubleArray {
        val cumul = DoubleArray(points.size)
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            cumul[i] = cumul[i - 1] + if (a.etape == b.etape) tempsEquivalent(b.temps - a.temps, temperatures[i - 1], temperatures[i], tRef, z) else 0.0
        }
        return cumul
    }

    /**
     * Logarithme de la fraction d'un nutriment qui reste à chaque point, en moyenne sur tout le
     * produit : c'est ce que mesure un dosage sur le contenu mélangé d'une boîte. Les bords,
     * chauds plus longtemps, perdent plus que le cœur.
     */
    fun lnRetention(dReference: Double, temperatureReference: Double, z: Double): DoubleArray {
        val pertes = couches.ifEmpty { listOf(coeur) }.map { cumul(it, temperatureReference, z) }
        return DoubleArray(points.size) { i ->
            // Somme d'exponentielles prise par rapport à la plus grande : juste même si tout est détruit
            val moindre = pertes.minOf { it[i] }
            -moindre / dReference * LN10 + if (pertes.size == 1) 0.0 else ln(pertes.sumOf { exp((moindre - it[i]) / dReference * LN10) } / pertes.size)
        }
    }

    /** Valeur stérilisatrice F0 : minutes équivalentes à 121,1 °C, z = 10 °C. */
    val f0: Double by lazy { tempsEquivalents(TREF_F0, Z_F0).sum() }

    /** Valeur pasteurisatrice : minutes équivalentes à 70 °C, z = 7,5 °C. */
    val p70: Double by lazy { tempsEquivalents(TREF_P70, Z_P70).sum() }

    /** Valeur à l'instant [temps] (min) d'une grandeur connue à chaque point. */
    fun valeurA(valeurs: DoubleArray, temps: Double): Double {
        val i = points.indexOfFirst { it.temps >= temps }
        if (i <= 0) return if (i == 0) valeurs.first() else valeurs.last()
        val a = points[i - 1].temps
        val b = points[i].temps
        return if (b <= a) valeurs[i] else valeurs[i - 1] + (valeurs[i] - valeurs[i - 1]) * (temps - a) / (b - a)
    }

    /** Température du cœur à l'instant [temps] (min). */
    fun temperatureA(temps: Double): Double = valeurA(coeur, temps)

    /** Température la plus haute atteinte au cœur dans l'étape [i]. */
    fun temperatureMax(i: Int): Double = points.filter { it.etape == i }.maxOf { it.produit }

    /** Température du cœur à la fin de l'étape [i]. */
    fun temperatureSortie(i: Int): Double = points.last { it.etape == i }.produit

    /** Température moyenne de tout le produit au début de l'étape [i], ou à sa fin. */
    fun temperatureMoyenne(i: Int, sortie: Boolean): Double {
        val k = if (sortie) points.indexOfLast { it.etape == i } else points.indexOfFirst { it.etape == i }
        return if (couches.isEmpty()) points[k].produit else couches.sumOf { it[k] } / couches.size
    }

    /** Temps (min) passé par le cœur entre [haut] et [bas] °C après son point le plus chaud. */
    fun dureeRefroidissement(haut: Double, bas: Double): Double {
        val sommet = coeur.indices.maxBy { coeur[it] }
        return (sommet + 1 until points.size).sumOf { i ->
            val a = coeur[i - 1]
            val b = coeur[i]
            val duree = points[i].temps - points[i - 1].temps
            // Part du segment, pris droit, qui est dans la plage
            val part = if (a == b) { if (a in bas..haut) 1.0 else 0.0 } else (minOf(maxOf(a, b), haut) - maxOf(minOf(a, b), bas)).coerceAtLeast(0.0) / abs(a - b)
            duree * part
        }
    }

    companion object {
        const val TREF_F0 = 121.1
        const val Z_F0 = 10.0
        const val TREF_P70 = 70.0
        const val Z_P70 = 7.5

        /** F0 minimal d'une conserve peu acide (destruction de C. botulinum). */
        const val F0_MINIMAL = 3.0

        /** 70 °C pendant 2 min : repère usuel d'une pasteurisation (Listeria monocytogenes). */
        const val P70_REPERE = 2.0

        /** Refroidissement rapide d'un plat cuit : de 63 à 10 °C au cœur en 2 h au plus (restauration collective, arrêté du 21 décembre 2009). */
        const val FROID_HAUT = 63.0
        const val FROID_BAS = 10.0
        const val FROID_DUREE_MAX = 120.0

        private val LN10 = ln(10.0)

        /** Minutes équivalentes à [tRef] d'un trajet linéaire de [de] à [vers] en [duree] minutes. */
        fun tempsEquivalent(duree: Double, de: Double, vers: Double, tRef: Double, z: Double): Double {
            if (duree <= 0.0) return 0.0
            val x1 = (de - tRef) / z * LN10
            val x2 = (vers - tRef) / z * LN10
            return duree * if (abs(x2 - x1) < 1e-9) exp(x1) else (exp(x2) - exp(x1)) / (x2 - x1)
        }
    }
}

/**
 * Réponse d'un endroit du produit à un milieu dont la température change en ligne droite. [j] est le
 * facteur de retard de cet endroit. Au-delà de 1, quatre retards du premier ordre se suivent : trois
 * courts, puis τ, réglés pour que l'écart au milieu devienne exactement j·exp(−t/τ). Cette suite
 * reste à 0,1 à 1,3 °C, en moyenne, de la conduction complète (série de Fourier) dans une plaque, un
 * boudin ou une boîte, au chauffage comme au refroidissement ; avec deux retards seulement, la
 * stérilisation acquise pendant le refroidissement serait sous-estimée, jusqu'à 45 %. En dessous
 * de 1, l'endroit est près du bord et suit le milieu pour la part 1 − j. Solutions exactes, quel
 * que soit le pas.
 */
internal class ReponseThermique(temperature: Double) {
    /** Sortie de chaque retard (j > 1) ; le premier seul sert quand j ≤ 1. */
    private val etages = DoubleArray(ETAGES) { temperature }
    var temperature = temperature
        private set
    private var jPrecedent = 1.0
    private var jCourts = Double.NaN
    private var courts = 0.0

    fun copie(): ReponseThermique = ReponseThermique(temperature).also {
        etages.copyInto(it.etages)
        it.jPrecedent = jPrecedent
    }

    /** À appeler au début de chaque étape : un produit homogène repart d'une température unique. */
    fun entrer(j: Double) {
        if (jPrecedent == 1.0 || j == 1.0 || (jPrecedent > 1.0) != (j > 1.0)) etages.fill(temperature)
        jPrecedent = j
    }

    fun placer(valeur: Double) {
        etages.fill(valeur)
        temperature = valeur
    }

    /** Avance de [h] minutes ; le milieu part de [milieu] et change de [pente] °C par minute. */
    fun avancer(h: Double, milieu: Double, pente: Double, tau: Double, j: Double) {
        if (h <= 0.0) return
        if (j <= 1.0) {
            etages[0] = milieu + pente * (h - tau) + (etages[0] - milieu + pente * tau) * exp(-h / tau)
            temperature = (1.0 - j) * (milieu + pente * h) + j * etages[0]
            return
        }
        if (j != jCourts) {
            jCourts = j
            courts = partDesCourts(j)
        }
        val constantes = DoubleArray(ETAGES) { if (it == ETAGES - 1) tau else tau * courts * ECARTEMENT.pow(it) }
        // Chaque retard reçoit une droite et des exponentielles, et en rend une de plus
        val poids = DoubleArray(ETAGES)
        var origine = milieu
        for (k in 0 until ETAGES) {
            origine -= pente * constantes[k]
            poids[k] = etages[k] - origine
            for (m in 0 until k) {
                poids[m] *= constantes[m] / (constantes[m] - constantes[k])
                poids[k] -= poids[m]
            }
            etages[k] = origine + pente * h
            for (m in 0..k) etages[k] += poids[m] * exp(-h / constantes[m])
        }
        temperature = etages[ETAGES - 1]
    }

    private companion object {
        const val ETAGES = 4

        /** Rapport entre deux retards courts : presque égaux, mais distincts pour la solution exacte. */
        const val ECARTEMENT = 1.06

        /** Premier retard court, rapporté à τ, qui donne le facteur de retard [j] : 1/j = Π (1 − τₖ/τ). */
        fun partDesCourts(j: Double): Double {
            var bas = 0.0
            var haut = 1.0 / ECARTEMENT.pow(ETAGES - 2)
            repeat(60) {
                val part = (bas + haut) / 2
                var produit = 1.0
                for (k in 0 until ETAGES - 1) produit *= 1.0 - part * ECARTEMENT.pow(k)
                if (produit > 1.0 / j) bas = part else haut = part
            }
            return (bas + haut) / 2
        }
    }
}

/** Facteur de retard au cœur d'une boîte cylindrique chauffée par conduction, surface à la température du milieu. */
const val RETARD_CONDUCTION = 2.0397

/**
 * Écart au milieu, rapporté à celui du cœur, de huit couches de même volume d'un cylindre chauffé par
 * conduction (premier terme de la solution : J0(2,405 r/R) × cos(πz/H)), des bords au cœur.
 */
private val COUCHES = doubleArrayOf(0.0122, 0.0488, 0.0987, 0.1643, 0.2491, 0.3600, 0.5110, 0.7548)

/**
 * Facteur de retard de chaque couche : 1 partout pour un produit homogène, conduction pure à
 * [RETARD_CONDUCTION]. Un retard plus grand vient d'ailleurs (montée du milieu, vide de tête) :
 * il n'écarte pas davantage les bords du cœur.
 */
private fun retardsDesCouches(j: Double): DoubleArray {
    val part = partConduction(j)
    return DoubleArray(COUCHES.size) { (1.0 + part * (RETARD_CONDUCTION * COUCHES[it] - 1.0)).coerceAtLeast(0.0) }
}

/** Part de la conduction dans le retard du cœur : 0 pour un produit homogène, 1 à [RETARD_CONDUCTION]. */
private fun partConduction(j: Double): Double = ((j - 1.0) / (RETARD_CONDUCTION - 1.0)).coerceAtMost(1.0)

/** Points par phase (montée, palier) : resserrés au début, où la température change le plus vite. */
private const val POINTS_PAR_PHASE = 120

/** Courbes de température du procédé. Les étapes doivent être valables ([erreursEtape]). */
fun simulerProcede(procede: ProcedeFabrication): ProfilThermique {
    val points = mutableListOf<PointThermique>()
    val bornes = mutableListOf(0.0)
    var temps = 0.0
    val coeur = ReponseThermique(procede.temperatureInitiale)
    val conduction = procede.etapes.any { it.retard > 1.0 && it.inertie > 0.0 }
    val couches = if (conduction) List(COUCHES.size) { ReponseThermique(procede.temperatureInitiale) } else emptyList()
    val temperatures = couches.map { mutableListOf<Double>() }
    var humidite: Double? = null
    procede.etapes.forEachIndexed { i, e ->
        val depart = coeur.temperature
        var milieu = if (e.montee > 0.0) depart else e.consigne
        val instantane = e.inertie <= 0.0
        val retards = if (conduction) retardsDesCouches(e.retard) else doubleArrayOf()
        coeur.entrer(e.retard)
        couches.forEachIndexed { c, x -> x.entrer(retards[c]) }
        fun noter(t: Double) {
            if (instantane && !e.gele) {
                coeur.placer(milieu)
                couches.forEach { it.placer(milieu) }
            }
            points += PointThermique(t, i, milieu, coeur.temperature)
            couches.forEachIndexed { c, x -> temperatures[c] += x.temperature }
        }
        noter(temps)
        val gel = if (e.gele) CourbeCongelation(e, depart) else null

        fun phase(duree: Double, pente: Double) {
            if (duree <= 0.0) return
            val origine = temps
            var ecoule = 0.0
            for (p in 1..POINTS_PAR_PHASE) {
                val fraction = p.toDouble() / POINTS_PAR_PHASE
                val t = duree * fraction * fraction
                val h = t - ecoule
                if (!instantane) {
                    coeur.avancer(h, milieu, pente, e.inertie, e.retard)
                    couches.forEachIndexed { c, x -> x.avancer(h, milieu, pente, e.inertie, retards[c]) }
                }
                milieu += pente * h
                ecoule = t
                if (gel == null) noter(origine + t)
                else {
                    // Le cœur attend la glace ; les couches le suivent, plus près du froid
                    if (instantane) {
                        coeur.placer(milieu)
                        couches.forEach { it.placer(milieu) }
                    }
                    val c = gel.avancer(h, milieu, coeur.temperature)
                    points += PointThermique(origine + t, i, milieu, c)
                    couches.forEachIndexed { k, x -> temperatures[k] += gel.couche(COUCHES[k], partConduction(e.retard), milieu, x.temperature) }
                }
            }
            temps = origine + duree
        }
        phase(e.montee, if (e.montee > 0.0) (e.consigne - depart) / e.montee else 0.0)
        milieu = e.consigne
        phase(e.duree, 0.0)
        bornes += temps
        if (gel != null && gel.commencee) {
            coeur.placer(points.last().produit)
            couches.forEachIndexed { k, x -> x.placer(temperatures[k].last()) }
        }
        if (e.type == TypeEtape.EXTRUSION) {
            // L'étape d'après reçoit le produit refroidi par l'évaporation
            val t = temperatureApresDetente(coeur.temperature, humidite, e.humiditeSortie)
            coeur.placer(t)
            couches.forEach { it.placer(t) }
        }
        humidite = e.humiditeSortie ?: humidite
    }
    return ProfilThermique(procede.etapes, points, bornes, temperatures.map { it.toDoubleArray() })
}

// --- Destruction des nutriments --------------------------------------------------------------

/** D'où viennent les paramètres d'une cinétique. */
enum class FiabiliteCinetique {
    /** Constantes mesurées dans un aliment chauffé à des températures voisines de 121 °C. */
    MESUREE,
    /** Constantes mesurées dans d'autres conditions, extrapolées à 121 °C. */
    EXTRAPOLEE,
    /** Ordre de grandeur calé sur une perte observée, sans constante publiée retrouvée. */
    ESTIMEE,
    /** Valeur saisie par l'utilisateur. */
    SAISIE
}

/** Comment la perte d'un nutriment est connue. */
enum class ModePerte {
    /** Calculée par la cinétique et la perte d'extrusion. */
    CALCULEE,
    /** Perte totale saisie (dosage avant et après fabrication), répartie comme la perte calculée. */
    TOTALE,
    /** Perte saisie à certaines étapes ; les autres restent calculées. */
    PAR_ETAPE
}

/**
 * Destruction d'un nutriment : premier ordre, D (min pour perdre 90 % à [temperatureReference]) et
 * z (°C qui divisent D par 10). [perteExtrusion] et [pertePressage] (%) s'ajoutent à chaque étape
 * d'extrusion ou de pressage : cisaillement et oxydation, que la chaleur seule n'explique pas. Une
 * perte saisie ([mode]) prend la place du calcul.
 */
data class CinetiqueNutriment(
        /** Label du nutriment. */
        val nutriment: String,
        /** Null : pas de perte à la chaleur seule ; celles d'extrusion et de pressage s'appliquent. */
        val dReference: Double?,
        val temperatureReference: Double = ProfilThermique.TREF_F0,
        val z: Double = 25.0,
        val perteExtrusion: Double = 0.0,
        val fiabilite: FiabiliteCinetique = FiabiliteCinetique.SAISIE,
        val active: Boolean = true,
        /** Référence de la bibliographie de l'application citée pour une valeur saisie. */
        val biblioRefId: String? = null,
        /** Précision libre sur l'origine de la valeur (dosage, page, conditions). */
        val note: String = "",
        val mode: ModePerte = ModePerte.CALCULEE,
        /** Perte (%) d'une matière présente dès la première étape, pour [ModePerte.TOTALE]. */
        val perteTotale: Double? = null,
        /** Perte (%) de ce qui entre dans l'étape, par identifiant d'étape, pour [ModePerte.PAR_ETAPE]. */
        val pertesEtapes: Map<String, Double> = emptyMap(),
        /** Perte (%) propre à chaque pressage en granulés. */
        val pertePressage: Double = 0.0
) {
    val constantesValables: Boolean
        get() = (dReference == null || (dReference.isFinite() && dReference > 0.0)) &&
                z.isFinite() && z > 0.0 && temperatureReference.isFinite() &&
                perteExtrusion.isFinite() && perteExtrusion in 0.0..100.0 &&
                pertePressage.isFinite() && pertePressage in 0.0..100.0

    val valable: Boolean
        get() = when (mode) {
            ModePerte.CALCULEE -> constantesValables
            // Les constantes ne servent qu'à répartir la perte : sans elles, elle va à l'étape la plus chaude
            ModePerte.TOTALE -> perteTotale != null && perteTotale.isFinite() && perteTotale in 0.0..100.0
            ModePerte.PAR_ETAPE -> constantesValables && pertesEtapes.values.all { it.isFinite() && it in 0.0..100.0 }
        }

    /** Une perte saisie remplace le calcul, au moins à une étape. */
    val perteSaisie: Boolean
        get() = mode == ModePerte.TOTALE || (mode == ModePerte.PAR_ETAPE && pertesEtapes.isNotEmpty())

    /** Peut faire perdre quelque chose : les autres n'ont pas de courbe à montrer. */
    val agit: Boolean
        get() = active && valable && (perteSaisie || dReference != null || perteExtrusion > 0.0 || pertePressage > 0.0)

    /** La même cinétique sans perte saisie. */
    fun calculee(): CinetiqueNutriment = copy(mode = ModePerte.CALCULEE, perteTotale = null, pertesEtapes = emptyMap())

    /** Fraction conservée par chaque étape selon les seules constantes. */
    private fun retentionsCalculees(profil: ProfilThermique): DoubleArray {
        val n = profil.etapes.size
        if (!constantesValables) return DoubleArray(n) { 1.0 }
        val reste = DoubleArray(n) { resteMecanique(profil.etapes[it].type) }
        dReference?.let { d ->
            // Part de chaque étape dans la perte du contenu entier de l'emballage
            val ln = profil.lnRetention(d, temperatureReference, z)
            for (i in 1 until ln.size) {
                val etape = profil.points[i].etape
                if (profil.points[i - 1].etape == etape) reste[etape] *= exp(ln[i] - ln[i - 1])
            }
        }
        return reste
    }

    /** Fraction qui reste après le cisaillement ou la filière de l'étape, chaleur à part. */
    private fun resteMecanique(type: TypeEtape): Double = when {
        type.cisaillement -> 1.0 - perteExtrusion / 100.0
        type.presse -> 1.0 - pertePressage / 100.0
        else -> 1.0
    }

    /** Fraction conservée par chaque étape (1 = aucune perte). */
    fun retentions(profil: ProfilThermique): DoubleArray {
        val n = profil.etapes.size
        if (!active || !valable) return DoubleArray(n) { 1.0 }
        val calculees = retentionsCalculees(profil)
        return when (mode) {
            ModePerte.CALCULEE -> calculees
            ModePerte.PAR_ETAPE -> DoubleArray(n) { i -> pertesEtapes[profil.etapes[i].id]?.let { 1.0 - it / 100.0 } ?: calculees[i] }
            ModePerte.TOTALE -> {
                val reste = 1.0 - (perteTotale ?: 0.0) / 100.0
                // Chaque étape garde sa part de la perte calculée (sur une échelle logarithmique, où
                // les pertes successives s'ajoutent)
                val poids = DoubleArray(n) { -ln(calculees[it].coerceAtLeast(PRESQUE_RIEN)) }
                val total = poids.sum()
                val laPlusChaude = if (n == 0) -1 else (0 until n).maxByOrNull { profil.temperatureMax(it) } ?: 0
                DoubleArray(n) { i ->
                    val part = if (total > 1e-9) poids[i] / total else if (i == laPlusChaude) 1.0 else 0.0
                    reste.pow(part)
                }
            }
        }
    }

    /**
     * Fraction conservée à chaque point de la courbe, pour une matière présente dès l'étape
     * [depuis]. Dans une étape, une perte saisie suit l'allure de la perte calculée ; la perte
     * d'extrusion, ou une perte que rien n'explique, se répartit sur la durée de l'étape.
     */
    fun courbeRetention(profil: ProfilThermique, depuis: Int = 0): DoubleArray {
        val points = profil.points
        val resultat = DoubleArray(points.size) { 1.0 }
        if (!active || !valable) return resultat
        val finales = retentions(profil)
        val calculees = retentionsCalculees(profil)
        val lnChaleur = if (constantesValables) dReference?.let { profil.lnRetention(it, temperatureReference, z) } else null
        var avant = 1.0
        var debut = 0.0
        for (i in points.indices) {
            val p = points[i]
            if (i == 0 || points[i - 1].etape != p.etape) {
                if (i > 0 && points[i - 1].etape >= depuis) avant *= finales[points[i - 1].etape]
                debut = lnChaleur?.get(i) ?: 0.0
            }
            if (p.etape < depuis) continue
            val etape = profil.etapes[p.etape]
            val duree = etape.dureeTotale
            val temps = if (duree <= 0.0) 1.0 else ((p.temps - profil.bornes[p.etape]) / duree).coerceIn(0.0, 1.0)
            fun auCoursDuTemps(reste: Double) = if (reste <= 0.0) (if (temps > 0.0) 0.0 else 1.0) else reste.pow(temps)
            val chaleur = if (lnChaleur == null) 1.0 else exp(lnChaleur[i] - debut)
            val calculee = chaleur * if (constantesValables) auCoursDuTemps(resteMecanique(etape.type)) else 1.0
            val finale = finales[p.etape]
            val poids = -ln(calculees[p.etape].coerceAtLeast(PRESQUE_RIEN))
            val enCours = when {
                finale == calculees[p.etape] -> calculee
                poids <= 1e-9 || finale <= 0.0 -> auCoursDuTemps(finale)
                else -> finale.pow(-ln(calculee.coerceAtLeast(PRESQUE_RIEN)) / poids)
            }
            resultat[i] = avant * enCours
        }
        return resultat
    }

    companion object {
        /** Reste au-dessous duquel un nutriment est compté comme entièrement détruit. */
        private const val PRESQUE_RIEN = 1e-300

        /** Perte totale (%) d'une matière présente dès la première étape. */
        fun perteCumulee(retentions: DoubleArray): Double = 100.0 * (1.0 - retentions.fold(1.0) { r, e -> r * e })

        /**
         * Un nutriment dont la perte se saisit : ni eau, ni énergie (calculée), ni rapport, ni
         * somme (méthionine + cystéine suit ses deux acides aminés).
         */
        fun perteModifiable(nutriment: Nutrient): Boolean =
                nutriment != NutrientMain.ENERGIE && nutriment != NutrientMain.HUMIDITE && nutriment != NutrientMain.DM &&
                        nutriment !is NutrientEnergy && nutriment !is NutrientAnalysis

        /**
         * Paramètres proposés, tous modifiables. Ils viennent d'autres aliments et d'autres
         * conditions que le procédé simulé : ils donnent un ordre de grandeur, pas une garantie.
         * Un nutriment absent de la liste est considéré comme stable. La publication de chaque
         * valeur est dans [SourcesThermiques] : une valeur changée ici s'y corrige aussi.
         */
        val PAR_DEFAUT: List<CinetiqueNutriment> = listOf(
                CinetiqueNutriment(NutrientVitam.VITB1.label, 165.0, 121.1, 26.0, 30.0, FiabiliteCinetique.MESUREE, pertePressage = 20.0),
                // Six laits stérilisés (D de 42 à 152 min) : plus lent que dans une purée de foie de bœuf (40 min)
                CinetiqueNutriment(NutrientVitam.VITA.label, 70.0, 121.0, 23.0, 40.0, FiabiliteCinetique.MESUREE, pertePressage = 8.0),
                CinetiqueNutriment(NutrientVitam.RETINOL.label, 70.0, 121.0, 23.0, 40.0, FiabiliteCinetique.MESUREE, pertePressage = 8.0),
                CinetiqueNutriment(NutrientVitam.VITC.label, 246.0, 121.1, 17.3, 50.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.VITB2.label, 540.0, 120.0, 34.0, 10.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.VITB5.label, 2340.0, 121.1, 24.5, 10.0, FiabiliteCinetique.MESUREE),
                // Acide folique du premix : aucune perte mesurée en boîte ; les folates naturels sont bien plus fragiles
                CinetiqueNutriment(NutrientVitam.VITB9.label, null, 121.1, 25.0, 20.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.VITB6.label, 2700.0, 121.1, 24.0, 25.0, FiabiliteCinetique.EXTRAPOLEE),
                // Aucune perte mesurée en boîte : gardée dans la liste pour que la stabilité ait sa source
                CinetiqueNutriment(NutrientVitam.VITB12.label, null, 121.1, 25.0, 0.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.VITE.label, 400.0, 121.1, 25.0, 10.0, FiabiliteCinetique.ESTIMEE),
                CinetiqueNutriment(NutrientVitam.VITD.label, null, 121.1, 25.0, 30.0, FiabiliteCinetique.ESTIMEE, pertePressage = 12.0),
                // Ménadione (K3) non enrobée d'un premix
                CinetiqueNutriment(NutrientVitam.VITK.label, null, 121.1, 25.0, 90.0, FiabiliteCinetique.MESUREE, pertePressage = 70.0),
                // Lysine disponible : aucune constante retrouvée, proposée mais inactive.
                CinetiqueNutriment(AAEnum.LYSINE.label, 800.0, 121.1, 21.0, 0.0, FiabiliteCinetique.ESTIMEE, active = false)
        )
    }
}

// --- Procédés types -----------------------------------------------------------------------------

/** Procédés proposés au départ ; chaque étape se modifie ensuite. */
enum class ProcedeType { CROQUETTES, HUMIDE, PASTEURISE, GRANULES }

fun procedeType(type: ProcedeType): ProcedeFabrication {
    fun etape(t: TypeEtape, consigne: Double, montee: Double, duree: Double, inertie: Double, humidite: Double? = null) =
            EtapeFabrication(type = t, consigne = consigne, montee = montee, duree = duree, inertie = inertie, humiditeSortie = humidite)
    return when (type) {
        ProcedeType.CROQUETTES -> ProcedeFabrication(20.0, listOf(
                etape(TypeEtape.MELANGE, 25.0, 0.0, 10.0, 3.0),
                etape(TypeEtape.PRECONDITIONNEMENT, 90.0, 0.0, 3.0, 0.8, 25.0),
                // 25 à 31 % d'eau dans le fourreau ; la détente à la filière en change une part en vapeur
                etape(TypeEtape.EXTRUSION, 130.0, 0.2, 0.5, 0.1, 20.0),
                // Température du produit : l'air est plus chaud, l'évaporation refroidit le produit
                etape(TypeEtape.SECHAGE, 95.0, 0.0, 25.0, 3.0, 8.0),
                etape(TypeEtape.ENROBAGE, 50.0, 0.0, 5.0, 5.0),
                etape(TypeEtape.REFROIDISSEMENT, 22.0, 0.0, 15.0, 4.0),
                etape(TypeEtape.CONDITIONNEMENT, 20.0, 0.0, 10.0, 10.0)
        ))
        ProcedeType.HUMIDE -> ProcedeFabrication(4.0, listOf(
                etape(TypeEtape.MELANGE, 10.0, 0.0, 15.0, 10.0, 78.0),
                etape(TypeEtape.CUISSON, 80.0, 5.0, 10.0, 4.0),
                etape(TypeEtape.EMBOITAGE, 60.0, 0.0, 10.0, 25.0),
                // Boîte de 400 g (72 × 104 mm) chauffée par conduction dans la vapeur, refroidie dans l'eau
                etape(TypeEtape.STERILISATION, 121.0, 12.0, 70.0, 19.6).copy(retard = 1.95),
                etape(TypeEtape.REFROIDISSEMENT, 20.0, 5.0, 60.0, 26.1).copy(retard = 1.9),
                etape(TypeEtape.CONDITIONNEMENT, 20.0, 0.0, 20.0, 30.0)
        ))
        ProcedeType.PASTEURISE -> ProcedeFabrication(4.0, listOf(
                etape(TypeEtape.MELANGE, 10.0, 0.0, 15.0, 10.0, 70.0),
                etape(TypeEtape.EMBOITAGE, 10.0, 0.0, 10.0, 20.0),
                // Boudin de 60 mm de diamètre, dans l'eau chaude puis glacée
                etape(TypeEtape.PASTEURISATION, 85.0, 5.0, 60.0, 22.6).copy(retard = 1.55),
                etape(TypeEtape.REFROIDISSEMENT, 2.0, 5.0, 90.0, 23.9).copy(retard = 1.55),
                etape(TypeEtape.CONDITIONNEMENT, 4.0, 0.0, 15.0, 30.0)
        ))
        ProcedeType.GRANULES -> ProcedeFabrication(20.0, listOf(
                etape(TypeEtape.MELANGE, 20.0, 0.0, 8.0, 5.0),
                etape(TypeEtape.PRECONDITIONNEMENT, 75.0, 0.0, 1.0, 0.3, 15.5),
                etape(TypeEtape.PRESSAGE, 85.0, 0.0, 0.3, 0.1),
                // L'air du refroidisseur emporte l'eau apportée par la vapeur
                etape(TypeEtape.REFROIDISSEMENT, 22.0, 0.0, 10.0, 3.0, 12.0),
                etape(TypeEtape.CONDITIONNEMENT, 20.0, 0.0, 10.0, 10.0)
        ))
    }
}

// --- Bilan de matière --------------------------------------------------------------------------

/** Une matière première qui entre dans une étape (kg, dont eau). */
data class EntreeMatiere(val id: String, val nom: String, val masse: Double, val eau: Double)

/** Flux d'une étape, en kg pour la masse du lot. */
data class BilanMatiere(
        val etape: Int,
        val entrees: List<EntreeMatiere>,
        val eauAjoutee: Double,
        val eauRetiree: Double,
        /** Masse en sortie d'étape. */
        val masse: Double,
        /** Humidité en sortie d'étape (%). */
        val humidite: Double,
        /** L'humidité visée ne peut pas être atteinte par ce type d'étape. */
        val humiditeHorsPortee: Boolean = false
) {
    /** Humidité (%) avant que l'eau retirée ne s'évapore : celle du fourreau d'une extrudeuse. */
    val humiditeAvantEvaporation: Double
        get() = (masse + eauRetiree).let { if (it > 0.0) 100.0 * (masse * humidite / 100.0 + eauRetiree) / it else 0.0 }
}

/**
 * Masse et humidité à la sortie de chaque étape, par conservation de la matière sèche. Une
 * extrudeuse n'évapore pas plus que ne le permet la chaleur du produit.
 * [entrees] : matières incorporées à chaque étape.
 */
fun bilanMatiere(etapes: List<EtapeFabrication>, entrees: List<List<EntreeMatiere>>): List<BilanMatiere> {
    var masse = 0.0
    var eau = 0.0
    return etapes.mapIndexed { i, e ->
        val arrivees = entrees.getOrElse(i) { emptyList() }
        masse += arrivees.sumOf { it.masse }
        eau += arrivees.sumOf { it.eau }
        var ajoutee = 0.0
        var retiree = 0.0
        var horsPortee = false
        val cible = e.humiditeSortie
        if (cible != null && masse > 0.0) {
            val seche = masse - eau
            val delta = seche * cible / (100.0 - cible) - eau
            when {
                delta > 0.0 && e.type.ajouteEau -> ajoutee = delta
                delta < 0.0 && e.type == TypeEtape.EXTRUSION -> {
                    // À la filière, seule la chaleur du produit évapore l'eau
                    retiree = minOf(-delta, masse * partEvaporableALaFiliere(e.consigne, 100.0 * eau / masse))
                    horsPortee = -delta - retiree > 1e-6 * masse
                }
                delta < 0.0 && e.type.retireEau -> retiree = -delta
                abs(delta) > 1e-6 * masse -> horsPortee = true
            }
            eau += ajoutee - retiree
            masse += ajoutee - retiree
        }
        BilanMatiere(i, arrivees, ajoutee, retiree, masse, if (masse > 0.0) 100.0 * eau / masse else 0.0, horsPortee)
    }
}
