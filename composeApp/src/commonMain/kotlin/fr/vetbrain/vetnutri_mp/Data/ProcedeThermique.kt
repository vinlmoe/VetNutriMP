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
        val cisaillement: Boolean = false
) {
    MELANGE(ajouteEau = true),
    PRECONDITIONNEMENT(ajouteEau = true),
    CUISSON(ajouteEau = true, retireEau = true),
    EXTRUSION(ajouteEau = true, cisaillement = true),
    PRESSAGE,
    SECHAGE(retireEau = true),
    ENROBAGE,
    EMBOITAGE,
    STERILISATION,
    PASTEURISATION,
    REFROIDISSEMENT,
    CONGELATION,
    CONDITIONNEMENT
}

/**
 * Une étape. Le milieu (vapeur, air, eau) va en ligne droite de la température du produit à
 * [consigne] en [montee] minutes, puis y reste [duree] minutes. Le produit le suit avec un retard
 * du premier ordre, de constante de temps [inertie] (0 : il est à la température du milieu).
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
        val humiditeSortie: Double? = null
) {
    val dureeTotale: Double
        get() = montee + duree
}

data class ProcedeFabrication(
        /** Température des matières premières à l'entrée (°C). */
        val temperatureInitiale: Double = 20.0,
        val etapes: List<EtapeFabrication> = emptyList()
)

/** Ce qui rend une étape incalculable ; vide : l'étape est valable. */
enum class ErreurEtape { CONSIGNE, DUREE, INERTIE, HUMIDITE }

fun erreursEtape(e: EtapeFabrication): List<ErreurEtape> = buildList {
    if (!e.consigne.isFinite() || e.consigne < -60.0 || e.consigne > 300.0) add(ErreurEtape.CONSIGNE)
    if (!e.montee.isFinite() || !e.duree.isFinite() || e.montee < 0.0 || e.duree < 0.0 ||
            e.dureeTotale <= 0.0 || e.dureeTotale > 100_000.0) add(ErreurEtape.DUREE)
    if (!e.inertie.isFinite() || e.inertie < 0.0 || e.inertie > 10_000.0) add(ErreurEtape.INERTIE)
    val h = e.humiditeSortie
    if (h != null && (!h.isFinite() || h < 0.0 || h > 95.0)) add(ErreurEtape.HUMIDITE)
}

/** État à l'instant [temps] (min depuis le début) : température du milieu et du produit (°C). */
data class PointThermique(val temps: Double, val etape: Int, val milieu: Double, val produit: Double)

/** Courbes de température de tout le procédé. */
class ProfilThermique(
        val etapes: List<EtapeFabrication>,
        val points: List<PointThermique>,
        /** Début de chaque étape (min), puis la fin de la dernière. */
        val bornes: List<Double>
) {
    val dureeTotale: Double
        get() = bornes.last()

    /**
     * Temps équivalent (min) à [temperatureReference], étape par étape : intégrale de
     * 10^((T − Tref) / z). Entre deux points la température est prise linéaire, et l'exponentielle
     * intégrée exactement.
     */
    fun tempsEquivalents(temperatureReference: Double, z: Double): DoubleArray {
        val total = DoubleArray(etapes.size)
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            if (a.etape == b.etape) total[b.etape] += segment(a, b, temperatureReference, z)
        }
        return total
    }

    /** Cumul du temps équivalent à chaque point de la courbe. */
    fun cumulEquivalent(temperatureReference: Double, z: Double): DoubleArray {
        val cumul = DoubleArray(points.size)
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            cumul[i] = cumul[i - 1] + if (a.etape == b.etape) segment(a, b, temperatureReference, z) else 0.0
        }
        return cumul
    }

    private fun segment(a: PointThermique, b: PointThermique, tRef: Double, z: Double): Double {
        val dt = b.temps - a.temps
        if (dt <= 0.0) return 0.0
        val x1 = (a.produit - tRef) / z * LN10
        val x2 = (b.produit - tRef) / z * LN10
        return dt * if (abs(x2 - x1) < 1e-9) exp(x1) else (exp(x2) - exp(x1)) / (x2 - x1)
    }

    /** Valeur stérilisatrice F0 : minutes équivalentes à 121,1 °C, z = 10 °C. */
    val f0: Double by lazy { tempsEquivalents(TREF_F0, Z_F0).sum() }

    /** Valeur pasteurisatrice : minutes équivalentes à 70 °C, z = 7,5 °C. */
    val p70: Double by lazy { tempsEquivalents(TREF_P70, Z_P70).sum() }

    /** Température la plus haute atteinte par le produit dans l'étape [i]. */
    fun temperatureMax(i: Int): Double = points.filter { it.etape == i }.maxOf { it.produit }

    /** Température du produit à la fin de l'étape [i]. */
    fun temperatureSortie(i: Int): Double = points.last { it.etape == i }.produit

    companion object {
        const val TREF_F0 = 121.1
        const val Z_F0 = 10.0
        const val TREF_P70 = 70.0
        const val Z_P70 = 7.5

        /** F0 minimal d'une conserve peu acide (destruction de C. botulinum). */
        const val F0_MINIMAL = 3.0

        /** 70 °C pendant 2 min : repère usuel d'une pasteurisation (Listeria monocytogenes). */
        const val P70_REPERE = 2.0

        private val LN10 = ln(10.0)
    }
}

/** Points par phase (montée, palier) : resserrés au début, où la température change le plus vite. */
private const val POINTS_PAR_PHASE = 120

/** Courbes de température du procédé. Les étapes doivent être valables ([erreursEtape]). */
fun simulerProcede(procede: ProcedeFabrication): ProfilThermique {
    val points = mutableListOf<PointThermique>()
    val bornes = mutableListOf(0.0)
    var temps = 0.0
    var produit = procede.temperatureInitiale
    procede.etapes.forEachIndexed { i, e ->
        val depart = produit
        var milieu = if (e.montee > 0.0) depart else e.consigne
        if (e.inertie <= 0.0) produit = milieu
        points += PointThermique(temps, i, milieu, produit)

        fun phase(duree: Double, pente: Double) {
            if (duree <= 0.0) return
            val origine = temps
            var ecoule = 0.0
            for (j in 1..POINTS_PAR_PHASE) {
                val fraction = j.toDouble() / POINTS_PAR_PHASE
                val t = duree * fraction * fraction
                val h = t - ecoule
                // Solution exacte de dT/dt = (Ta − T)/τ pour un milieu linéaire Ta = milieu + pente·s
                produit = if (e.inertie <= 0.0) milieu + pente * h
                else {
                    val tau = e.inertie
                    milieu + pente * (h - tau) + (produit - milieu + pente * tau) * exp(-h / tau)
                }
                milieu += pente * h
                ecoule = t
                points += PointThermique(origine + t, i, milieu, produit)
            }
            temps = origine + duree
        }
        phase(e.montee, if (e.montee > 0.0) (e.consigne - depart) / e.montee else 0.0)
        milieu = e.consigne
        phase(e.duree, 0.0)
        bornes += temps
    }
    return ProfilThermique(procede.etapes, points, bornes)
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
 * z (°C qui divisent D par 10). [perteExtrusion] (%) s'ajoute à chaque étape d'extrusion :
 * cisaillement et oxydation, que la chaleur seule n'explique pas. Une perte saisie ([mode]) prend
 * la place du calcul.
 */
data class CinetiqueNutriment(
        /** Label du nutriment. */
        val nutriment: String,
        /** Null : pas de cinétique connue, seule la perte d'extrusion s'applique. */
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
        val pertesEtapes: Map<String, Double> = emptyMap()
) {
    val constantesValables: Boolean
        get() = (dReference == null || (dReference.isFinite() && dReference > 0.0)) &&
                z.isFinite() && z > 0.0 && temperatureReference.isFinite() &&
                perteExtrusion.isFinite() && perteExtrusion in 0.0..100.0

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
        get() = active && valable && (perteSaisie || dReference != null || perteExtrusion > 0.0)

    /** La même cinétique sans perte saisie. */
    fun calculee(): CinetiqueNutriment = copy(mode = ModePerte.CALCULEE, perteTotale = null, pertesEtapes = emptyMap())

    /** Fraction conservée par chaque étape selon les seules constantes. */
    private fun retentionsCalculees(profil: ProfilThermique): DoubleArray {
        val n = profil.etapes.size
        if (!constantesValables) return DoubleArray(n) { 1.0 }
        val equivalents = dReference?.let { profil.tempsEquivalents(temperatureReference, z) }
        return DoubleArray(n) { i ->
            val chaleur = if (dReference == null || equivalents == null) 1.0 else 10.0.pow(-equivalents[i] / dReference)
            chaleur * if (profil.etapes[i].type.cisaillement) 1.0 - perteExtrusion / 100.0 else 1.0
        }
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
        val equivalents = if (constantesValables) dReference?.let { profil.cumulEquivalent(temperatureReference, z) } else null
        val resteExtrusion = if (constantesValables) 1.0 - perteExtrusion / 100.0 else 1.0
        var avant = 1.0
        var debut = 0.0
        for (i in points.indices) {
            val p = points[i]
            if (i == 0 || points[i - 1].etape != p.etape) {
                if (i > 0 && points[i - 1].etape >= depuis) avant *= finales[points[i - 1].etape]
                debut = equivalents?.get(i) ?: 0.0
            }
            if (p.etape < depuis) continue
            val etape = profil.etapes[p.etape]
            val duree = etape.dureeTotale
            val temps = if (duree <= 0.0) 1.0 else ((p.temps - profil.bornes[p.etape]) / duree).coerceIn(0.0, 1.0)
            fun auCoursDuTemps(reste: Double) = if (reste <= 0.0) (if (temps > 0.0) 0.0 else 1.0) else reste.pow(temps)
            val chaleur = if (dReference == null || equivalents == null) 1.0 else 10.0.pow(-(equivalents[i] - debut) / dReference)
            val calculee = chaleur * if (etape.type.cisaillement) auCoursDuTemps(resteExtrusion) else 1.0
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
                CinetiqueNutriment(NutrientVitam.VITB1.label, 165.0, 121.1, 26.0, 30.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.VITA.label, 40.0, 122.0, 23.0, 40.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.RETINOL.label, 40.0, 122.0, 23.0, 40.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.VITC.label, 246.0, 121.1, 17.3, 50.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.VITB2.label, 540.0, 120.0, 34.0, 0.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.VITB5.label, 2340.0, 121.1, 24.5, 0.0, FiabiliteCinetique.MESUREE),
                CinetiqueNutriment(NutrientVitam.VITB9.label, 33.0, 120.0, 37.0, 20.0, FiabiliteCinetique.ESTIMEE),
                CinetiqueNutriment(NutrientVitam.VITB6.label, 2700.0, 121.1, 24.0, 0.0, FiabiliteCinetique.EXTRAPOLEE),
                CinetiqueNutriment(NutrientVitam.VITB12.label, 150.0, 121.1, 23.0, 0.0, FiabiliteCinetique.ESTIMEE),
                CinetiqueNutriment(NutrientVitam.VITE.label, 400.0, 121.1, 25.0, 10.0, FiabiliteCinetique.ESTIMEE),
                CinetiqueNutriment(NutrientVitam.VITD.label, null, 121.1, 25.0, 30.0, FiabiliteCinetique.ESTIMEE),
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
                etape(TypeEtape.EXTRUSION, 130.0, 0.2, 0.5, 0.1, 27.0),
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
                etape(TypeEtape.STERILISATION, 122.0, 12.0, 60.0, 15.0),
                etape(TypeEtape.REFROIDISSEMENT, 20.0, 10.0, 45.0, 15.0),
                etape(TypeEtape.CONDITIONNEMENT, 20.0, 0.0, 20.0, 30.0)
        ))
        ProcedeType.PASTEURISE -> ProcedeFabrication(4.0, listOf(
                etape(TypeEtape.MELANGE, 10.0, 0.0, 15.0, 10.0, 70.0),
                etape(TypeEtape.EMBOITAGE, 10.0, 0.0, 10.0, 20.0),
                etape(TypeEtape.PASTEURISATION, 85.0, 5.0, 60.0, 12.0),
                etape(TypeEtape.REFROIDISSEMENT, 2.0, 5.0, 75.0, 15.0),
                etape(TypeEtape.CONDITIONNEMENT, 4.0, 0.0, 15.0, 30.0)
        ))
        ProcedeType.GRANULES -> ProcedeFabrication(20.0, listOf(
                etape(TypeEtape.MELANGE, 20.0, 0.0, 8.0, 5.0),
                etape(TypeEtape.PRECONDITIONNEMENT, 75.0, 0.0, 1.0, 0.3, 15.5),
                etape(TypeEtape.PRESSAGE, 85.0, 0.0, 0.3, 0.1),
                etape(TypeEtape.REFROIDISSEMENT, 22.0, 0.0, 10.0, 3.0),
                etape(TypeEtape.SECHAGE, 25.0, 0.0, 5.0, 5.0, 12.0),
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
)

/**
 * Masse et humidité à la sortie de chaque étape, par conservation de la matière sèche.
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
                delta < 0.0 && e.type.retireEau -> retiree = -delta
                abs(delta) > 1e-6 * masse -> horsPortee = true
            }
            eau += ajoutee - retiree
            masse += ajoutee - retiree
        }
        BilanMatiere(i, arrivees, ajoutee, retiree, masse, if (masse > 0.0) 100.0 * eau / masse else 0.0, horsPortee)
    }
}
