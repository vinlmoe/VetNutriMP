package fr.vetbrain.vetnutri_mp.Utils

import kotlin.math.abs

/** Sens d'une contrainte linéaire : somme(coefficients[j] * x[j]) <sense> rhs */
enum class LpConstraintSense {
    LE,
    GE,
    EQ
}

/** Une ligne de contrainte du modèle LP. */
data class LpConstraint(
        val name: String,
        val coefficients: DoubleArray,
        val sense: LpConstraintSense,
        val rhs: Double
)

/** Une variable de décision, avec bornes et coefficient dans la fonction objectif (minimisation). */
data class LpVariable(
        val name: String,
        val lowerBound: Double = 0.0,
        val upperBound: Double = Double.POSITIVE_INFINITY,
        val objectiveCoefficient: Double = 0.0
)

/** Modèle LP complet : minimiser objectiveCoefficient·x sous les contraintes, bornes incluses. */
data class LpModel(val variables: List<LpVariable>, val constraints: List<LpConstraint>)

sealed class LpSolution {
    /** Solution optimale trouvée : une valeur par variable, dans l'ordre de [LpModel.variables]. */
    data class Optimal(val values: DoubleArray, val objectiveValue: Double) : LpSolution()

    /**
     * Aucune solution ne satisfait toutes les contraintes simultanément.
     * [violatedConstraints] contient les noms des [LpConstraint] en conflit.
     */
    data class Infeasible(val violatedConstraints: List<String>) : LpSolution()
}

/**
 * Solveur de programmation linéaire pure-Kotlin (aucune dépendance native), pour des modèles de
 * petite taille (quelques dizaines de variables/contraintes) — utilisé pour l'ajustement de
 * ration sous contraintes MIN/MAX. Implémente un simplex primal à variables bornées
 * (bounded-variable simplex) en une seule boucle de pivotage : une variable artificielle amorce
 * chaque ligne qui n'est pas satisfaite à l'origine, et la somme des artificielles passe avant le
 * coût (comparaison lexicographique). Pas de pénalité Big-M ajoutée au coût : 10¹⁰ dans un double
 * efface les écarts de coût, et le pivotage pouvait partir dans une direction sans limite.
 */
object LinearProgrammingSolver {

    private const val TOLERANCE = 1e-6

    /** Deux limites plus proches que cela sont à égalité. */
    private const val EGALITE = 1e-9

    /** Pivots entre deux recalculs du tableau depuis le modèle : les arrondis ne s'accumulent pas. */
    private const val PIVOTS_AVANT_RECALCUL = 40

    fun solve(model: LpModel, maxIterations: Int = 10_000): LpSolution {
        val tableau = Tableau.build(model)
        return tableau.solve(maxIterations)
    }

    /**
     * Représentation interne en forme standard : chaque contrainte devient une égalité en lui
     * ajoutant une colonne d'écart (slack/surplus) et, si nécessaire, une colonne artificielle.
     * Toutes les colonnes (structurelles + écarts + artificielles) sont des variables bornées
     * `[lb, ub]`, gérées sans ligne supplémentaire dans le tableau.
     */
    private class Tableau(
            val numRows: Int,
            val numCols: Int,
            val a: Array<DoubleArray>, // numRows x numCols
            val rhs: DoubleArray, // numRows
            val lower: DoubleArray, // numCols
            val upper: DoubleArray, // numCols
            val cost: DoubleArray, // numCols (coût réel ; les artificielles se comptent à part)
            val isArtificial: BooleanArray, // numCols
            val colNames: Array<String>,
            val rowNames: Array<String>,
            val structuralCount: Int
    ) {
        // État courant de la résolution
        lateinit var basis: IntArray // numRows -> index de colonne basique de cette ligne
        lateinit var atUpperBound: BooleanArray // numCols -> la variable non basique est-elle à sa borne sup ?
        lateinit var value: DoubleArray // numCols -> valeur courante de chaque variable

        // Modèle d'origine, pour recalculer le tableau
        private val a0 = Array(numRows) { a[it].copyOf() }
        private val rhs0 = rhs.copyOf()
        private var pivotsDepuisRecalcul = 0

        companion object {
            fun build(model: LpModel): Tableau {
                val numStructural = model.variables.size
                // 2 colonnes réservées par contrainte (slack/surplus + artificielle potentielle) :
                // une ligne LE peut elle aussi nécessiter une artificielle si elle est déjà
                // violée à l'origine (ex. un aliment verrouillé dépassant déjà seul une borne
                // MAX), pas seulement les lignes GE/EQ.
                val numExtra = model.constraints.size * 2
                val numRows = model.constraints.size
                val numCols = numStructural + numExtra

                val a = Array(numRows) { DoubleArray(numCols) }
                val rhs = DoubleArray(numRows)
                val lower = DoubleArray(numCols)
                val upper = DoubleArray(numCols) { Double.POSITIVE_INFINITY }
                val cost = DoubleArray(numCols)
                val isArtificial = BooleanArray(numCols)
                val colNames = Array(numCols) { "" }
                val rowNames = Array(numRows) { "" }

                for (j in 0 until numStructural) {
                    val v = model.variables[j]
                    lower[j] = v.lowerBound
                    upper[j] = v.upperBound
                    cost[j] = v.objectiveCoefficient
                    colNames[j] = v.name
                }

                var nextCol = numStructural
                val basisCols = IntArray(numRows)

                for (i in model.constraints.indices) {
                    val c = model.constraints[i]
                    rowNames[i] = c.name
                    for (j in 0 until numStructural) {
                        a[i][j] = c.coefficients.getOrElse(j) { 0.0 }
                    }
                    // Colonne d'écart : +s pour LE, -s (surplus) pour GE, aucune pour EQ.
                    when (c.sense) {
                        LpConstraintSense.LE -> {
                            val slackCol = nextCol++
                            a[i][slackCol] = 1.0
                            lower[slackCol] = 0.0
                            upper[slackCol] = Double.POSITIVE_INFINITY
                            colNames[slackCol] = "slack_${c.name}"
                            // Faisable à l'origine (x=lb) si le slack calculé reste >= 0.
                        }
                        LpConstraintSense.GE -> {
                            val surplusCol = nextCol++
                            a[i][surplusCol] = -1.0
                            lower[surplusCol] = 0.0
                            upper[surplusCol] = Double.POSITIVE_INFINITY
                            colNames[surplusCol] = "surplus_${c.name}"
                        }
                        LpConstraintSense.EQ -> {
                            // Pas de colonne d'écart pour une égalité.
                        }
                    }
                    rhs[i] = c.rhs
                }

                // Deuxième passe : calcule la contribution des variables structurelles à leur
                // borne inférieure, pour voir si la ligne est déjà faisable avec le seul écart
                // naturel, sinon ajoute une variable artificielle.
                for (i in model.constraints.indices) {
                    val c = model.constraints[i]
                    var lhsAtLowerBounds = 0.0
                    for (j in 0 until numStructural) {
                        lhsAtLowerBounds += a[i][j] * lower[j].let { if (it.isFinite()) it else 0.0 }
                    }
                    val neededSlackValue = rhs[i] - lhsAtLowerBounds

                    val slackOrSurplusCol =
                            (numStructural until nextCol).firstOrNull { col ->
                                colNames[col] == "slack_${c.name}" || colNames[col] == "surplus_${c.name}"
                            }

                    val needsArtificial =
                            when (c.sense) {
                                LpConstraintSense.LE -> neededSlackValue < -TOLERANCE
                                LpConstraintSense.GE -> neededSlackValue > TOLERANCE
                                LpConstraintSense.EQ -> abs(neededSlackValue) > TOLERANCE
                            }

                    if (needsArtificial) {
                        val artCol = nextCol++
                        colNames[artCol] = "artificial_${c.name}"
                        isArtificial[artCol] = true
                        lower[artCol] = 0.0
                        upper[artCol] = Double.POSITIVE_INFINITY
                        a[i][artCol] = if (neededSlackValue >= 0) 1.0 else -1.0
                        basisCols[i] = artCol
                    } else if (slackOrSurplusCol != null) {
                        basisCols[i] = slackOrSurplusCol
                    } else {
                        // Ligne EQ exactement satisfaite par les bornes inférieures : toujours
                        // besoin d'une variable de base -> ajoute une artificielle "muette" à 0.
                        val artCol = nextCol++
                        colNames[artCol] = "artificial_${c.name}"
                        isArtificial[artCol] = true
                        lower[artCol] = 0.0
                        upper[artCol] = Double.POSITIVE_INFINITY
                        a[i][artCol] = 1.0
                        basisCols[i] = artCol
                    }

                    // Invariant requis par le reste de l'algorithme (mise à jour des valeurs,
                    // test de ratio, pivotage) : le coefficient de la variable de base choisie
                    // doit valoir exactement 1 dans sa propre ligne. La colonne surplus (GE) et
                    // certaines artificielles ont un coefficient de -1 : on normalise la ligne
                    // entière (et son second membre) en conséquence.
                    val pivotCoeff = a[i][basisCols[i]]
                    if (abs(pivotCoeff - 1.0) > 1e-12) {
                        for (j in 0 until nextCol) {
                            a[i][j] = a[i][j] / pivotCoeff
                        }
                        rhs[i] = rhs[i] / pivotCoeff
                    }
                }

                val finalNumCols = nextCol
                val aFinal =
                        Array(numRows) { i -> DoubleArray(finalNumCols) { j -> a[i][j] } }
                val lowerFinal = DoubleArray(finalNumCols) { j -> lower[j] }
                val upperFinal = DoubleArray(finalNumCols) { j -> upper[j] }
                val costFinal = DoubleArray(finalNumCols) { j -> cost[j] }
                val isArtificialFinal = BooleanArray(finalNumCols) { j -> isArtificial[j] }
                val colNamesFinal = Array(finalNumCols) { j -> colNames[j] }

                val tableau =
                        Tableau(
                                numRows = numRows,
                                numCols = finalNumCols,
                                a = aFinal,
                                rhs = rhs,
                                lower = lowerFinal,
                                upper = upperFinal,
                                cost = costFinal,
                                isArtificial = isArtificialFinal,
                                colNames = colNamesFinal,
                                rowNames = rowNames,
                                structuralCount = numStructural
                        )
                tableau.basis = basisCols
                return tableau
            }
        }

        fun solve(maxIterations: Int): LpSolution {
            // Initialisation : variables non basiques posées à leur borne inférieure finie,
            // sinon 0.0 (les colonnes structurelles de cette app ont toutes une lb finie >= 0).
            value = DoubleArray(numCols)
            atUpperBound = BooleanArray(numCols)
            for (j in 0 until numCols) {
                value[j] = if (lower[j].isFinite()) lower[j] else 0.0
            }
            recomputeBasicValues()

            var iterations = 0
            while (iterations < maxIterations) {
                iterations++
                if (pivotsDepuisRecalcul >= PIVOTS_AVANT_RECALCUL) refactoriser()

                val enteringInfo = selectEnteringColumn()
                        ?: if (pivotsDepuisRecalcul == 0) return classifyOptimal()
                        else {
                            // Optimum confirmé sur un tableau recalculé, sinon on repart de lui
                            refactoriser()
                            selectEnteringColumn() ?: return classifyOptimal()
                        }

                val (enteringCol, increasing) = enteringInfo
                if (!pivotOrBoundFlip(enteringCol, increasing)) {
                    return LpSolution.Infeasible(listOf("__non_convergent__"))
                }
            }

            // Non convergence : traitée comme une infaisabilité générique.
            return LpSolution.Infeasible(listOf("__non_convergent__"))
        }

        /**
         * Reprend le modèle d'origine et y refait l'élimination pour la base courante (pivot
         * partiel), puis les valeurs des variables de base.
         */
        private fun refactoriser() {
            pivotsDepuisRecalcul = 0
            val m = Array(numRows) { a0[it].copyOf() }
            val b = rhs0.copyOf()
            val libre = BooleanArray(numRows) { true }
            val nouvelleBase = IntArray(numRows)
            for (col in basis) {
                var ligne = -1
                for (i in 0 until numRows) if (libre[i] && (ligne == -1 || abs(m[i][col]) > abs(m[ligne][col]))) ligne = i
                // Base devenue singulière aux arrondis près : garder le tableau actuel
                if (abs(m[ligne][col]) < 1e-11) return
                libre[ligne] = false
                nouvelleBase[ligne] = col
                val pivot = m[ligne][col]
                for (j in 0 until numCols) m[ligne][j] /= pivot
                b[ligne] /= pivot
                for (i in 0 until numRows) {
                    val facteur = m[i][col]
                    if (i == ligne || facteur == 0.0) continue
                    for (j in 0 until numCols) m[i][j] -= facteur * m[ligne][j]
                    b[i] -= facteur * b[ligne]
                    m[i][col] = 0.0
                }
            }
            for (i in 0 until numRows) {
                m[i].copyInto(a[i])
                rhs[i] = b[i]
            }
            basis = nouvelleBase
            recomputeBasicValues()
        }

        /** Recalcule value[] des variables de base à partir des non-basiques. */
        private fun recomputeBasicValues() {
            val enBase = BooleanArray(numCols)
            basis.forEach { enBase[it] = true }
            for (i in 0 until numRows) {
                var sum = rhs[i]
                for (j in 0 until numCols) {
                    if (enBase[j]) continue
                    if (value[j] != 0.0) sum -= a[i][j] * value[j]
                }
                // Ne pas supposer que le coefficient de la variable de base dans sa propre ligne
                // vaut 1 : la colonne surplus (GE) ou une artificielle peut valoir -1 (cf.
                // construction ci-dessus), d'où la division plutôt qu'une simple affectation.
                value[basis[i]] = sum / a[i][basis[i]]
            }
        }

        /**
         * Coût réduit de la colonne j, c_j - somme_i(cB_i * a[i][j]) : celui de la somme des
         * artificielles s'il n'est pas nul, sinon celui du coût réel.
         */
        private fun reducedCost(col: Int): Double {
            var infeasibility = if (isArtificial[col]) 1.0 else 0.0
            var reduced = cost[col]
            for (i in 0 until numRows) {
                val basicCol = basis[i]
                if (isArtificial[basicCol]) infeasibility -= a[i][col]
                else if (cost[basicCol] != 0.0) reduced -= cost[basicCol] * a[i][col]
            }
            return if (abs(infeasibility) > TOLERANCE) infeasibility else reduced
        }

        /**
         * Sélectionne la colonne entrante selon le test d'optimalité bornée :
         * - non basique à sa borne inf, candidate si coût réduit < 0 (faire croître la variable réduit le coût)
         * - non basique à sa borne sup, candidate si coût réduit > 0 (faire décroître la variable réduit le coût)
         * Règle de Bland (index le plus petit) pour garantir la terminaison.
         */
        private fun selectEnteringColumn(): Pair<Int, Boolean>? {
            for (j in 0 until numCols) {
                if (basis.contains(j)) continue
                val rc = reducedCost(j)
                val atUpper = atUpperBound[j]
                if (!atUpper && rc < -TOLERANCE) {
                    return Pair(j, true)
                }
                if (atUpper && rc > TOLERANCE) {
                    return Pair(j, false)
                }
            }
            return null
        }

        /**
         * Fait entrer/varier [enteringCol] ([increasing] = true si on l'augmente depuis sa
         * borne inférieure, false si on la diminue depuis sa borne supérieure), en choisissant
         * entre un simple "bound flip" (pas de changement de base) et un pivot classique, selon
         * la plus petite limite atteinte (borne opposée de la variable entrante, ou borne d'une
         * variable de base). Bland's rule pour les égalités de ratio. Renvoie faux si rien ne limite
         * le déplacement (modèle non borné).
         */
        private fun pivotOrBoundFlip(enteringCol: Int, increasing: Boolean): Boolean {
            val direction = if (increasing) 1.0 else -1.0
            val enteringRange =
                    if (increasing) upper[enteringCol] - value[enteringCol]
                    else value[enteringCol] - lower[enteringCol]

            val ratios = DoubleArray(numRows) { Double.POSITIVE_INFINITY }
            for (i in 0 until numRows) {
                val coeff = a[i][enteringCol] * direction
                if (abs(coeff) < TOLERANCE) continue
                val basicCol = basis[i]
                // coeff > 0: la variable de base décroît quand l'entrante croît dans sa
                // direction -> limitée par sa borne inférieure.
                // coeff < 0: la variable de base croît -> limitée par sa borne supérieure.
                val limite = if (coeff > 0) lower[basicCol] else upper[basicCol]
                if (limite.isFinite()) ratios[i] = ((value[basicCol] - limite) / coeff).coerceAtLeast(0.0)
            }
            var minRatio = minOf(enteringRange, ratios.minOrNull() ?: Double.POSITIVE_INFINITY)
            if (minRatio == Double.POSITIVE_INFINITY) return false

            // Égalités : règle de Bland — la variable de base d'index le plus petit, pour éviter le
            // cyclage —, sauf si son pivot est minuscule à côté d'un autre (division instable).
            val candidates = (0 until numRows).filter { ratios[it] <= minRatio + EGALITE }
            val meilleurPivot = candidates.maxOfOrNull { abs(a[it][enteringCol]) } ?: 0.0
            val leavingRow = candidates.filter { abs(a[it][enteringCol]) >= meilleurPivot * 1e-3 }.minByOrNull { basis[it] } ?: -1
            val leavingGoesToUpper = leavingRow != -1 && a[leavingRow][enteringCol] * direction < 0
            if (leavingRow != -1) minRatio = ratios[leavingRow]

            if (leavingRow == -1) {
                // Bound flip pur : l'entrante va jusqu'à sa borne opposée sans qu'aucune
                // variable de base ne devienne limitante.
                applyDelta(enteringCol, direction * minRatio)
                atUpperBound[enteringCol] = increasing
                return true
            }

            // Applique le déplacement à toutes les variables de base + l'entrante.
            applyDelta(enteringCol, direction * minRatio)

            val leavingCol = basis[leavingRow]
            value[leavingCol] = if (leavingGoesToUpper) upper[leavingCol] else lower[leavingCol]
            atUpperBound[leavingCol] = leavingGoesToUpper

            pivotsDepuisRecalcul++
            // Pivot Gauss-Jordan sur (leavingRow, enteringCol).
            val pivotElement = a[leavingRow][enteringCol]
            for (j in 0 until numCols) {
                a[leavingRow][j] = a[leavingRow][j] / pivotElement
            }
            for (i in 0 until numRows) {
                if (i == leavingRow) continue
                val factor = a[i][enteringCol]
                // Un petit coefficient s'élimine aussi : le négliger fausse peu à peu tout le tableau
                if (factor == 0.0) continue
                for (j in 0 until numCols) {
                    a[i][j] -= factor * a[leavingRow][j]
                }
            }
            basis[leavingRow] = enteringCol
            atUpperBound[enteringCol] = false
            return true
        }

        /** Applique un déplacement [delta] à la variable entrante et répercute sur les variables de base via les coefficients de colonne. */
        private fun applyDelta(enteringCol: Int, delta: Double) {
            for (i in 0 until numRows) {
                val coeff = a[i][enteringCol]
                if (coeff != 0.0) {
                    value[basis[i]] -= coeff * delta
                }
            }
            value[enteringCol] += delta
        }

        /** Ligne du modèle pour laquelle cette variable artificielle a été créée. */
        private fun artificialRow(col: Int): Int = (0 until numRows).first { a0[it][col] != 0.0 }

        private fun classifyOptimal(): LpSolution {
            val violated = mutableListOf<String>()
            for (i in 0 until numRows) {
                val col = basis[i]
                if (isArtificial[col] && abs(value[col]) > TOLERANCE) {
                    violated.add(rowNames[artificialRow(col)])
                }
            }
            if (violated.isNotEmpty()) {
                return LpSolution.Infeasible(violated.distinct())
            }

            val values = DoubleArray(structuralCount) { j -> value[j] }
            var objective = 0.0
            for (j in 0 until structuralCount) {
                objective += cost[j] * value[j]
            }
            return LpSolution.Optimal(values, objective)
        }
    }
}
