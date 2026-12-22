package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.Reflevel
import fr.vetbrain.vetnutri_mp.Enumer.UnitReqEnum
import fr.vetbrain.vetnutri_mp.Utils.LinearProgrammingSolver
import fr.vetbrain.vetnutri_mp.Utils.LpConstraint
import fr.vetbrain.vetnutri_mp.Utils.LpConstraintSense
import fr.vetbrain.vetnutri_mp.Utils.LpModel
import fr.vetbrain.vetnutri_mp.Utils.LpSolution
import fr.vetbrain.vetnutri_mp.Utils.LpVariable
import kotlin.math.abs

/**
 * Formule d'un aliment complet : part de chaque matière première pour que le produit fini couvre,
 * à énergie égale, les seuils de tous les profils (référentiel × poids × K). Calcul pur.
 */

/** Comment la formule est choisie parmi celles qui respectent les seuils. */
enum class ModeFormule {
    /** La plus proche des parts souhaitées. */
    PROCHE_RECETTE,
    /** La moins chère pour 1000 kcal (tous les prix sont nécessaires). */
    MOINDRE_COUT,
    /** Les parts souhaitées telles quelles, ramenées à 100 % : aucun seuil n'est recherché. */
    RECETTE_FIXE
}

/** Matière première : bornes et part souhaitée en % du mélange de départ, avant eau et séchage. */
data class MatierePremiere(
        val aliment: AlimentEv,
        val minPct: Double = 0.0,
        val maxPct: Double = 100.0,
        val ciblePct: Double? = null,
        val prixKg: Double? = null,
        /** Rang de l'étape où elle entre : elle ne subit pas la chaleur des étapes d'avant. */
        val etape: Int = 0
) {
    val nom: String
        get() = aliment.nom ?: aliment.uuid
}

/**
 * Seuil du produit fini, pour 1000 kcal (ou rapport entre deux nutriments), le plus exigeant des
 * profils du référentiel.
 */
data class SeuilFormule(
        val nutriment: Nutrient,
        val niveau: Reflevel,
        val valeur: Double,
        val ratio: Boolean,
        val reference: ReferenceEv,
        /** Profil qui impose ce seuil. */
        val poids: Double,
        val k: Double
) {
    val minimum: Boolean
        get() = niveau == Reflevel.MIN || niveau == Reflevel.OPTIMIN
    /** Minimum et maximum passent avant les seuils optimaux. */
    val prioritaire: Boolean
        get() = niveau == Reflevel.MIN || niveau == Reflevel.MAX
}

/**
 * Seuils d'un référentiel ramenés à 1000 kcal ingérées, le plus exigeant sur la grille poids × K.
 *
 * Un animal qui mange K × BEE doit trouver son besoin dans cette énergie : à K faible la densité
 * minimale monte, à K élevé la densité maximale descend.
 */
fun seuilsPourMilleKcal(
        reference: ReferenceEv,
        poids: List<Double>,
        coefficientsK: List<Double>,
        besoinsIgnores: Set<String> = emptySet(),
        ignorerOptimax: Boolean = true
): List<SeuilFormule> {
    data class Profil(val poids: Double, val k: Double, val bee: Double, val metabolique: Double?)
    val profils = poids.flatMap { p ->
        val bee = CalculMetabolique.besoinEnergetiqueStandard(p, reference)
        if (bee == null || !bee.isFinite() || bee <= 0.0) throw FabricationException("beeAbsente", listOf(reference.nom))
        val metabolique = CalculMetabolique.poidsMetabolique(p, reference)
        coefficientsK.map { k -> Profil(p, k, bee, metabolique) }
    }
    return nutrimentsAvecSeuil(reference).filter { it.label !in besoinsIgnores }.flatMap { n ->
        val ratio = estNutrimentAnalysisRatio(n)
        Reflevel.entries.mapNotNull { niveau ->
            if (!reference.contientNutriment(n, niveau)) return@mapNotNull null
            if (ignorerOptimax && niveau == Reflevel.OPTIMAX) return@mapNotNull null
            val brut = reference.obtenirNutriment(n, niveau)
            val unite = UnitReqEnum.getById(reference.obtenirUniteNutriment(n, niveau))
            val candidats = profils.mapNotNull { p ->
                val valeur = if (ratio) brut
                else calculerBesoinAbsolu(brut, unite, p.bee, p.poids, p.metabolique)?.let { it / (p.bee * p.k) * 1000.0 }
                valeur?.takeIf { it.isFinite() && it >= 0.0 }?.let { SeuilFormule(n, niveau, it, ratio, reference, p.poids, p.k) }
            }
            if (niveau == Reflevel.MIN || niveau == Reflevel.OPTIMIN) candidats.maxByOrNull { it.valeur }
            else candidats.minByOrNull { it.valeur }
        }
    }
}

/**
 * Ligne du programme linéaire : Σ xᵢ·[coefficients]ᵢ ≥ 0, [echelle] étant la valeur du seuil pour
 * un mélange moyen (l'écart s'exprime donc en fraction du seuil).
 */
internal data class LigneFormule(val nom: String, val coefficients: DoubleArray, val echelle: Double, val prioritaire: Boolean)

/**
 * Seuil sur une teneur : (teneur − seuil × énergie) ≥ 0 pour un minimum, l'inverse pour un maximum.
 * [teneurs] et [energies] pour 100 g de matière première, pertes de fabrication comprises.
 */
internal fun ligneTeneur(nom: String, seuil: Double, minimum: Boolean, prioritaire: Boolean, teneurs: DoubleArray, energies: DoubleArray): LigneFormule? {
    if (minimum && seuil <= 0.0) return null
    val energieMoyenne = energies.filter { it > 0.0 }.let { if (it.isEmpty()) return null else it.average() }
    val echelle = (seuil * energieMoyenne / 1000.0).takeIf { it > 1e-12 } ?: teneurs.maxOf { abs(it) }.takeIf { it > 0.0 } ?: return null
    val signe = if (minimum) 1.0 else -1.0
    return LigneFormule(nom, DoubleArray(teneurs.size) { signe * (teneurs[it] - seuil * energies[it] / 1000.0) }, echelle, prioritaire)
}

/** Seuil sur un rapport numérateur / dénominateur, linéaire une fois multiplié par le dénominateur. */
internal fun ligneRatio(nom: String, seuil: Double, minimum: Boolean, prioritaire: Boolean, numerateur: DoubleArray, denominateur: DoubleArray): LigneFormule? {
    if (seuil <= 0.0) return null
    val moyenne = denominateur.filter { it > 0.0 }.let { if (it.isEmpty()) return null else it.average() }
    val signe = if (minimum) 1.0 else -1.0
    return LigneFormule(nom, DoubleArray(numerateur.size) { signe * (numerateur[it] - seuil * denominateur[it]) }, seuil * moyenne, prioritaire)
}

/**
 * Vrai si un mélange permis par les bornes respecte ce seuil, pris seul. Un minimum que rien ne peut
 * atteindre (iode absent des matières…) ne doit pas peser sur la formule : l'approcher de 1 à 2 %
 * coûterait tout le reste, puisqu'il est prioritaire.
 */
internal fun atteignable(ligne: LigneFormule, matieres: List<MatierePremiere>): Boolean {
    var reste = 1.0 - matieres.sumOf { it.minPct } / 100.0
    var meilleur = matieres.indices.sumOf { ligne.coefficients[it] * matieres[it].minPct / 100.0 }
    for (i in matieres.indices.sortedByDescending { ligne.coefficients[it] }) {
        val ajout = minOf(reste, (matieres[i].maxPct - matieres[i].minPct) / 100.0)
        if (ajout <= 0.0) continue
        meilleur += ajout * ligne.coefficients[i]
        reste -= ajout
    }
    return meilleur >= -1e-9 * ligne.echelle
}

/** Écart à un minimum ou un maximum : passe avant tout le reste. */
private const val PENALITE_PRIORITAIRE = 1000.0
/** Écart à un seuil optimal : passe avant la recette souhaitée et le prix. */
private const val PENALITE_OPTIMALE = 50.0
/** Répartition des matières sans part souhaitée : simple départage. */
private const val POIDS_REPARTITION = 0.05

/**
 * Parts (somme 1) qui respectent au mieux les [lignes]. Il y a toujours une solution : un seuil
 * inatteignable est approché, les minimums et maximums d'abord. [couts] : coût de chaque matière
 * dans l'objectif (mode moindre coût), null en mode proche de la recette.
 */
internal fun optimiserParts(matieres: List<MatierePremiere>, lignes: List<LigneFormule>, couts: DoubleArray?): DoubleArray {
    val n = matieres.size
    val variables = mutableListOf<LpVariable>()
    matieres.forEachIndexed { i, m ->
        variables += LpVariable("x$i", m.minPct / 100.0, m.maxPct / 100.0, couts?.get(i) ?: 0.0)
    }
    val contraintes = mutableListOf<Triple<Map<Int, Double>, LpConstraintSense, Double>>()
    contraintes += Triple((0 until n).associateWith { 1.0 }, LpConstraintSense.EQ, 1.0)
    lignes.forEach { l ->
        val ecart = variables.size
        variables += LpVariable("e$ecart", 0.0, Double.POSITIVE_INFINITY, if (l.prioritaire) PENALITE_PRIORITAIRE else PENALITE_OPTIMALE)
        contraintes += Triple(
                (0 until n).associateWith { l.coefficients[it] / l.echelle }.filterValues { it != 0.0 } + (ecart to 1.0),
                LpConstraintSense.GE, 0.0
        )
    }
    if (couts == null) {
        // Écart à la part souhaitée : x ≤ cible + plus et x ≥ cible − moins
        matieres.forEachIndexed { i, m ->
            val cible = m.ciblePct?.div(100.0) ?: return@forEachIndexed
            val plus = variables.size
            variables += LpVariable("p$i", 0.0, Double.POSITIVE_INFINITY, 1.0)
            variables += LpVariable("m$i", 0.0, Double.POSITIVE_INFINITY, 1.0)
            contraintes += Triple(mapOf(i to 1.0, plus to -1.0), LpConstraintSense.LE, cible)
            contraintes += Triple(mapOf(i to 1.0, plus + 1 to 1.0), LpConstraintSense.GE, cible)
        }
        val libres = matieres.indices.filter { matieres[it].ciblePct == null }
        if (libres.isNotEmpty()) {
            val plafond = variables.size
            variables += LpVariable("t", 0.0, Double.POSITIVE_INFINITY, POIDS_REPARTITION)
            libres.forEach { contraintes += Triple(mapOf(it to -1.0, plafond to 1.0), LpConstraintSense.GE, 0.0) }
        }
    }
    val modele = LpModel(variables, contraintes.mapIndexed { i, (coefficients, sens, membre) ->
        LpConstraint("c$i", DoubleArray(variables.size) { coefficients[it] ?: 0.0 }, sens, membre)
    })
    return when (val solution = LinearProgrammingSolver.solve(modele)) {
        is LpSolution.Optimal -> {
            val parts = DoubleArray(n) { solution.values[it].coerceIn(matieres[it].minPct / 100.0, matieres[it].maxPct / 100.0) }
            // Jamais de formule fausse à l'écran, même si le solveur s'égarait
            if (abs(parts.sum() - 1.0) > 1e-4 || parts.any { !it.isFinite() }) throw FabricationException("sansSolution")
            // Résidus de calcul : une part de 10⁻⁹ n'est pas une matière de la formule
            DoubleArray(n) { if (parts[it] < 1e-8) 0.0 else parts[it] }
        }
        is LpSolution.Infeasible -> throw FabricationException("sansSolution")
    }
}
