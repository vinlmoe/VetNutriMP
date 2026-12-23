package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Data.ProfilThermique.Companion.tempsEquivalent
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

// Comment régler l'inertie et le facteur de retard d'une étape : d'après les dimensions de
// l'emballage, ou d'après des températures mesurées au cœur. Calcul pur, sans interface ni base.

/** Inertie (min) et facteur de retard du cœur, au sens d'[EtapeFabrication]. */
data class Penetration(val inertie: Double, val retard: Double)

// --- D'après l'emballage ------------------------------------------------------------------------

/** Forme du contenu ; les dimensions sont en millimètres. */
enum class FormeEmballage(val dimensions: Int) {
    /** Diamètre et hauteur. */
    BOITE(2),
    /** Longueur, largeur et épaisseur d'une barquette ou d'un sachet. */
    BARQUETTE(3),
    /** Diamètre d'un boudin, bien plus long que large. */
    BOUDIN(1)
}

/**
 * Diffusivité thermique (m²/s) d'un aliment humide autour de 120 °C : avec elle, les F0 publiés d'une
 * boîte de 400 g se retrouvent à partir de ses seules dimensions. Eau : 1,7 × 10⁻⁷.
 */
const val DIFFUSIVITE_HUMIDE = 1.65e-7

/**
 * Pénétration de la chaleur par conduction jusqu'au cœur, la surface étant à la température du
 * milieu (vapeur ou eau agitée). Un contenu liquide, qui bouge, chauffe plus vite. Null si une
 * dimension n'est pas valable.
 */
fun penetrationEmballage(forme: FormeEmballage, dimensions: List<Double>, diffusivite: Double = DIFFUSIVITE_HUMIDE): Penetration? {
    if (dimensions.size != forme.dimensions || dimensions.any { !it.isFinite() || it <= 0.0 } || !diffusivite.isFinite() || diffusivite <= 0.0) return null
    val metres = dimensions.map { it / 1000.0 }
    fun ecart(secondes: Double): Double = when (forme) {
        FormeEmballage.BOITE -> ecartCylindre(diffusivite * secondes / (metres[0] / 2).pow(2)) * ecartPlaque(diffusivite * secondes / metres[1].pow(2))
        FormeEmballage.BARQUETTE -> metres.fold(1.0) { produit, e -> produit * ecartPlaque(diffusivite * secondes / (e * e)) }
        FormeEmballage.BOUDIN -> ecartCylindre(diffusivite * secondes / (metres[0] / 2).pow(2))
    }

    /** Instant où il reste au cœur la part [part] de l'écart de départ. */
    fun instant(part: Double): Double {
        var bas = 0.0
        var haut = metres.min().pow(2) / diffusivite
        while (ecart(haut) > part) haut *= 2
        repeat(80) {
            val milieu = (bas + haut) / 2
            if (ecart(milieu) > part) bas = milieu else haut = milieu
        }
        return (bas + haut) / 2
    }
    // Droite de pénétration entre 30 et 3 % de l'écart de départ : la partie qui stérilise
    val t1 = instant(0.3)
    val t2 = instant(0.03)
    val tau = (t2 - t1) / ln(10.0)
    return Penetration(tau / 60.0, (0.3 * exp(t1 / tau)).coerceIn(1.0, RETARD_MAX))
}

/** Écart au milieu, de 1 à 0, au centre d'une plaque d'épaisseur e ; [fo] = α t / e². */
private fun ecartPlaque(fo: Double): Double {
    var somme = 0.0
    for (n in 0 until 30) {
        val k = 2 * n + 1
        somme += (if (n % 2 == 0) 1 else -1) * exp(-(k * PI).pow(2) * fo) / k
    }
    return (4.0 / PI * somme).coerceIn(0.0, 1.0)
}

/** Racines de J0 et coefficients 2 / (β J1(β)) de la solution au centre d'un cylindre. */
private val RACINES = doubleArrayOf(2.404826, 5.520078, 8.653728, 11.791534, 14.930918)
private val COEFFICIENTS = doubleArrayOf(1.601975, -1.064799, 0.851399, -0.729645, 0.648524)

/** Même écart au centre d'un cylindre infini de rayon R ; [fo] = α t / R². */
private fun ecartCylindre(fo: Double): Double =
        if (fo < 0.015) 1.0 else RACINES.indices.sumOf { COEFFICIENTS[it] * exp(-RACINES[it].pow(2) * fo) }.coerceIn(0.0, 1.0)

// --- D'après des températures mesurées ------------------------------------------------------------

/** Température relevée au cœur, [temps] minutes après le début de l'étape où la mesure commence. */
data class MesureTemperature(val temps: Double, val temperature: Double)

data class LectureMesures(val mesures: List<MesureTemperature>, val lignesIgnorees: Int)

/**
 * Lit « minutes ; °C » par ligne, collé d'un tableur, d'un enregistreur ou saisi. Séparateur :
 * point-virgule, tabulation, espace, ou une virgule seule si les décimales sont des points. Une
 * ligne qui ne donne pas deux nombres est ignorée et comptée ; un titre en première ligne ne
 * l'est pas.
 */
fun lireMesures(texte: String): LectureMesures {
    val mesures = mutableListOf<MesureTemperature>()
    var ignorees = 0
    texte.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, ligne ->
        val champs = ligne.split(';', '\t').let { if (it.size > 1) it else ligne.split(Regex("\\s+")) }
                .let { if (it.size > 1) it else ligne.split(',') }
                .map { it.trim() }.filter { it.isNotEmpty() }
        val nombres = champs.map { it.replace(',', '.').toDoubleOrNull()?.takeIf { v -> v.isFinite() } }
        val temps = nombres.getOrNull(0)
        val temperature = nombres.getOrNull(1)
        if (nombres.size == 2 && temps != null && temperature != null && temps >= 0.0 && temperature in -80.0..300.0) mesures += MesureTemperature(temps, temperature)
        else if (i > 0 || nombres.any { it != null }) ignorees++
    }
    return LectureMesures(mesures.distinctBy { it.temps }.sortedBy { it.temps }, ignorees)
}

/** Minutes équivalentes à [tRef] des températures mesurées, prises linéaires entre deux relevés. */
private fun effet(mesures: List<MesureTemperature>, tRef: Double, z: Double): Double =
        mesures.zipWithNext().sumOf { (a, b) -> tempsEquivalent(b.temps - a.temps, a.temperature, b.temperature, tRef, z) }

/** Les mesures d'un procédé face à son calcul. */
data class ComparaisonMesures(
        /** Relevés, comptés du début du procédé. */
        val mesures: List<MesureTemperature>,
        /** Écart quadratique moyen (°C) entre le calcul et les mesures. */
        val ecart: Double,
        /** L'étape mesurée pasteurise : les deux effets sont des P70, sinon des F0. */
        val pasteurisation: Boolean,
        val effetMesure: Double,
        /** Effet calculé sur la même durée que les mesures. */
        val effetCalcule: Double
)

/** Null sans mesures, ou si leur étape n'est plus dans le procédé. */
fun comparerMesures(procede: ProcedeFabrication, profil: ProfilThermique): ComparaisonMesures? {
    val etape = procede.etapes.indexOfFirst { it.id == procede.etapeMesures }
    if (etape < 0) return null
    val placees = procede.mesures.map { it.copy(temps = profil.bornes[etape] + it.temps) }.filter { it.temps <= profil.dureeTotale + 1e-9 }
    if (placees.isEmpty()) return null
    val pasteurisation = procede.etapes[etape].type == TypeEtape.PASTEURISATION
    val (tRef, z) = referenceEffet(pasteurisation)
    val cumul = profil.cumulEquivalent(tRef, z)
    return ComparaisonMesures(
            placees, sqrt(placees.sumOf { (profil.temperatureA(it.temps) - it.temperature).pow(2) } / placees.size), pasteurisation,
            effet(placees, tRef, z), profil.valeurA(cumul, placees.last().temps) - profil.valeurA(cumul, placees.first().temps)
    )
}

private fun referenceEffet(pasteurisation: Boolean): Pair<Double, Double> =
        if (pasteurisation) ProfilThermique.TREF_P70 to ProfilThermique.Z_P70 else ProfilThermique.TREF_F0 to ProfilThermique.Z_F0

/** Résultat d'un calage : le procédé réglé, et l'écart qui reste avec les mesures. */
data class Calage(
        val procede: ProcedeFabrication,
        /** Étapes dont l'inertie et le retard ont été réglés. */
        val etapesReglees: List<EtapeFabrication>,
        val comparaison: ComparaisonMesures,
        /** Température du cœur au début de la mesure : relevée (null si la mesure commence plus tard) et calculée. */
        val entreeMesuree: Double?,
        val entreeCalculee: Double
)

/** Relevés nécessaires pour régler les deux paramètres d'une étape. */
const val MESURES_MINIMUM = 3

/** Effet (min) sous lequel l'étape ne stérilise ni ne pasteurise : seules les températures comptent. */
private const val EFFET_NEGLIGEABLE = 0.1

/**
 * Règle l'inertie et le facteur de retard de l'étape [etapeId], puis de celles qui suivent tant que
 * les [mesures] les couvrent. L'erreur ajoute aux écarts de température l'écart de valeur
 * stérilisatrice (ou pasteurisatrice), compté comme l'écart de température qui l'expliquerait : ce
 * sont les degrés du palier qui décident de la sécurité et des pertes. Températures du milieu et
 * durées ne changent pas. Null si l'étape n'a pas assez de relevés ou si le procédé n'est pas calculable.
 */
fun calerSurMesures(procede: ProcedeFabrication, etapeId: String, mesures: List<MesureTemperature>): Calage? {
    val premiere = procede.etapes.indexOfFirst { it.id == etapeId }
    if (premiere < 0 || !procede.temperatureInitiale.isFinite()) return null
    // L'inertie à régler peut être illisible : elle est remplacée
    val etapes = procede.etapes.mapIndexed { i, e -> if (i < premiere) e else e.copy(inertie = e.inertie.takeIf { it.isFinite() } ?: 0.0, retard = e.retard.takeIf { it.isFinite() } ?: 1.0) }
    if (etapes.any { erreursEtape(it).isNotEmpty() }) return null

    val (tRef, z) = referenceEffet(etapes[premiere].type == TypeEtape.PASTEURISATION)
    val coeurAvant = ReponseThermique(procede.temperatureInitiale)
    etapes.take(premiere).forEach { parcourir(coeurAvant, it, emptyList()) }
    val entreeCalculee = coeurAvant.temperature
    val entreeMesuree = mesures.firstOrNull()?.takeIf { it.temps <= 1.0 }?.temperature

    val reglees = etapes.toMutableList()
    val changees = mutableListOf<EtapeFabrication>()
    // Le calage part de la température relevée : un écart à l'entrée vient de l'étape d'avant
    val coeur = entreeMesuree?.let { ReponseThermique(it) } ?: coeurAvant
    var debut = 0.0
    for (i in premiere..etapes.lastIndex) {
        val e = etapes[i]
        val fin = debut + e.dureeTotale
        val dedans = mesures.filter { it.temps > debut && it.temps <= fin + 1e-9 }
        if (dedans.size >= MESURES_MINIMUM) {
            val instants = dedans.map { it.temps - debut }
            val voulu = effet(dedans, tRef, z)
            fun erreur(p: Penetration): Double {
                val calculees = parcourir(coeur.copie(), e.copy(inertie = p.inertie, retard = p.retard), instants)
                val moyenne = calculees.indices.sumOf { (calculees[it] - dedans[it].temperature).pow(2) } / calculees.size
                if (voulu < EFFET_NEGLIGEABLE) return moyenne
                val obtenu = effet(dedans.mapIndexed { k, m -> m.copy(temperature = calculees[k]) }, tRef, z)
                return moyenne + (z * log10(obtenu.coerceAtLeast(1e-9) / voulu)).pow(2)
            }
            val meilleure = moindre(::erreur)
            reglees[i] = e.copy(inertie = arrondi(meilleure.inertie, 2), retard = arrondi(meilleure.retard, 2))
            changees += reglees[i]
        }
        if (mesures.none { it.temps > fin }) break
        parcourir(coeur, reglees[i], emptyList())
        debut = fin
    }
    if (changees.firstOrNull()?.id != etapeId) return null

    val resultat = procede.copy(etapes = reglees, mesures = mesures, etapeMesures = etapeId)
    val comparaison = comparerMesures(resultat, simulerProcede(resultat)) ?: return null
    return Calage(resultat, changees, comparaison, entreeMesuree, entreeCalculee)
}

private fun arrondi(x: Double, decimales: Int): Double = 10.0.pow(decimales).let { kotlin.math.round(x * it) / it }

/** Fait vivre l'étape [e] à cet endroit du produit ; températures aux [instants] (min, croissants) depuis son début. */
private fun parcourir(coeur: ReponseThermique, e: EtapeFabrication, instants: List<Double>): DoubleArray {
    val depart = coeur.temperature
    val pente = if (e.montee > 0.0) (e.consigne - depart) / e.montee else 0.0
    coeur.entrer(e.retard)
    val sortie = DoubleArray(instants.size)
    var t = 0.0
    fun jusqua(fin: Double) {
        if (fin <= t) return
        val milieu = if (t < e.montee) depart + pente * t else e.consigne
        if (e.inertie > 0.0) coeur.avancer(fin - t, milieu, if (t < e.montee) pente else 0.0, e.inertie, e.retard)
        else coeur.placer(if (fin < e.montee) depart + pente * fin else e.consigne)
        t = fin
    }
    instants.forEachIndexed { k, instant ->
        if (instant > e.montee) jusqua(e.montee)
        jusqua(instant)
        sortie[k] = coeur.temperature
    }
    if (t < e.montee) jusqua(e.montee)
    jusqua(e.dureeTotale)
    return sortie
}

/** Minimum d'une erreur sur l'inertie (échelle logarithmique) et le retard : une grille, resserrée autour du meilleur point. */
private fun moindre(erreur: (Penetration) -> Double): Penetration {
    var centreX = ln(10.0)
    var centreJ = 2.5
    var demiX = ln(1000.0) / 2 + 1.0
    var demiJ = 2.5
    var meilleure = Penetration(10.0, 1.0)
    var minimum = erreur(meilleure)
    repeat(9) { tour ->
        val n = if (tour == 0) 24 else 8
        for (a in -n..n) for (b in -n..n) {
            val p = Penetration(exp(centreX + demiX * a / n), (centreJ + demiJ * b / n).coerceIn(1.0, RETARD_MAX))
            val x = erreur(p)
            if (x < minimum) {
                minimum = x
                meilleure = p
            }
        }
        centreX = ln(meilleure.inertie)
        centreJ = meilleure.retard
        demiX /= if (tour == 0) 6.0 else 2.5
        demiJ /= if (tour == 0) 6.0 else 2.5
    }
    return meilleure
}
