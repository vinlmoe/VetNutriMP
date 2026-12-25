package fr.vetbrain.vetnutri_mp.Utils

import fr.vetbrain.vetnutri_mp.Localization.translate
import kotlin.math.*

/**
 * Parser d'expressions mathématiques pour VetNutriMP Supporte les opérations arithmétiques de base,
 * les fonctions mathématiques et les variables
 */
class MathParser {

    companion object {
        /** Longueur maximale d'une expression, espaces retirés. */
        const val LONGUEUR_MAX = 2000

        /** Niveaux d'imbrication (parenthèses, signes, fonctions) admis. */
        const val PROFONDEUR_MAX = 64
    }

    private var variables: Map<String, Double> = emptyMap()
    private var position: Int = 0
    private var expression: String = ""
    private var profondeur: Int = 0

    /**
     * Évalue une expression mathématique avec les variables fournies
     *
     * @param expr L'expression mathématique à évaluer
     * @param vars Les variables à utiliser dans l'évaluation
     * @return Le résultat de l'évaluation
     * @throws MathParserException En cas d'erreur de syntaxe ou d'évaluation
     */
    fun evaluer(expr: String, vars: Map<String, Double> = emptyMap()): Double {
        this.expression = expr.replace(" ", "") // Supprimer les espaces
        // Remplacer les valeurs null par 0 pour éviter les erreurs dans les calculs
        this.variables = vars.mapValues { (_, value) -> 
            if (value.isNaN() || value.isInfinite()) 0.0 else value 
        }
        this.position = 0
        this.profondeur = 0

        if (expression.isEmpty()) {
            throw MathParserException(translate("equation.erreur.vide"))
        }
        // Une équation peut venir d'un fichier ou d'un cas reçu : ni longueur ni imbrication sans
        // borne, sinon quelques milliers de parenthèses font déborder la pile (erreur qui n'est
        // pas une Exception et arrêtait l'application).
        if (expression.length > LONGUEUR_MAX) {
            throw MathParserException(translate("equation.erreur.tropLongue", "$LONGUEUR_MAX"))
        }

        val result = parseExpression()

        if (position < expression.length) {
            throw MathParserException(
                    translate("equation.erreur.finInattendue", expression.substring(position))
            )
        }

        return result
    }

    /**
     * Vérifie si une expression est syntaxiquement valide
     *
     * @param expr L'expression à vérifier
     * @param vars Les variables disponibles
     * @return true si l'expression est valide, false sinon
     */
    fun estValide(expr: String, vars: Map<String, Double> = emptyMap()): Boolean {
        return try {
            evaluer(expr, vars)
            true
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            false
        }
    }

    /**
     * Extrait toutes les variables utilisées dans une expression
     *
     * @param expr L'expression à analyser
     * @return Liste des noms de variables trouvées
     */
    fun extraireVariables(expr: String): List<String> {
        val variables = mutableSetOf<String>()
        val cleanExpr = expr.replace(" ", "")
        var i = 0

        while (i < cleanExpr.length) {
            if (cleanExpr[i].isLetter()) {
                val start = i
                while (i < cleanExpr.length &&
                        (cleanExpr[i].isLetterOrDigit() || cleanExpr[i] == '_')) {
                    i++
                }
                val variable = cleanExpr.substring(start, i)

                // Vérifier que ce n'est pas une fonction mathématique
                if (!estFonctionMathematique(variable)) {
                    variables.add(variable)
                }
            } else {
                i++
            }
        }

        return variables.toList()
    }

    // Parsing des expressions
    private fun parseExpression(): Double {
        return parseComparison()
    }

    private fun parseComparison(): Double {
        var result = parseArithmetic()

        while (position < expression.length) {
            when {
                currentChar() == '>' && peek() == '=' -> {
                    nextChar()
                    nextChar()
                    result = if (result >= parseArithmetic()) 1.0 else 0.0
                }
                currentChar() == '<' && peek() == '=' -> {
                    nextChar()
                    nextChar()
                    result = if (result <= parseArithmetic()) 1.0 else 0.0
                }
                currentChar() == '=' && peek() == '=' -> {
                    nextChar()
                    nextChar()
                    result = if (result == parseArithmetic()) 1.0 else 0.0
                }
                currentChar() == '!' && peek() == '=' -> {
                    nextChar()
                    nextChar()
                    result = if (result != parseArithmetic()) 1.0 else 0.0
                }
                currentChar() == '>' -> {
                    nextChar()
                    result = if (result > parseArithmetic()) 1.0 else 0.0
                }
                currentChar() == '<' -> {
                    nextChar()
                    result = if (result < parseArithmetic()) 1.0 else 0.0
                }
                else -> break
            }
        }

        return result
    }

    private fun parseArithmetic(): Double {
        var result = parseTerm()

        while (position < expression.length) {
            when (currentChar()) {
                '+' -> {
                    nextChar()
                    result += parseTerm()
                }
                '-' -> {
                    nextChar()
                    result -= parseTerm()
                }
                else -> break
            }
        }

        return result
    }

    private fun parseTerm(): Double {
        var result = parseFactor()

        while (position < expression.length) {
            when (currentChar()) {
                '*' -> {
                    nextChar()
                    result *= parseFactor()
                }
                '/' -> {
                    nextChar()
                    val divisor = parseFactor()
                    if (divisor == 0.0) {
                        throw MathParserException(translate("equation.erreur.divisionZero"))
                    }
                    result /= divisor
                }
                else -> break
            }
        }

        return result
    }

    private fun parseFactor(): Double {
        var result = parseBase()

        while (position < expression.length) {
            when (currentChar()) {
                '^' -> {
                    nextChar()
                    result = result.pow(parseBase())
                }
                else -> break
            }
        }

        return result
    }

    private fun parseBase(): Double {
        if (++profondeur > PROFONDEUR_MAX) {
            throw MathParserException(translate("equation.erreur.tropImbriquee", "$PROFONDEUR_MAX"))
        }
        try {
            return parseBaseSansCompte()
        } finally {
            profondeur--
        }
    }

    private fun parseBaseSansCompte(): Double {
        // Gestion du signe unaire
        if (currentChar() == '-') {
            nextChar()
            return -parseBase()
        }

        if (currentChar() == '+') {
            nextChar()
            return parseBase()
        }

        // Parenthèses
        if (currentChar() == '(') {
            nextChar()
            val result = parseExpression()
            if (currentChar() != ')') {
                throw MathParserException(translate("equation.erreur.parenthese"))
            }
            nextChar()
            return result
        }

        // Nombres
        if (currentChar().isDigit() || currentChar() == '.') {
            return parseNumber()
        }

        // Variables et fonctions
        if (currentChar().isLetter()) {
            return parseVariableOrFunction()
        }

        throw MathParserException(translate("equation.erreur.caractere", "${currentChar()}"))
    }

    private fun parseNumber(): Double {
        val start = position

        while (position < expression.length && (currentChar().isDigit() || currentChar() == '.')) {
            position++
        }

        val numberStr = expression.substring(start, position)
        return numberStr.toDoubleOrNull()
                ?: throw MathParserException(translate("equation.erreur.nombre", numberStr))
    }

    private fun parseVariableOrFunction(): Double {
        val start = position

        while (position < expression.length &&
                (currentChar().isLetterOrDigit() || currentChar() == '_')) {
            position++
        }

        val name = expression.substring(start, position)

        // Vérifier si c'est une fonction
        if (position < expression.length && currentChar() == '(') {
            return parseFunction(name)
        }

        // C'est une variable - retourner 0.0 si la variable n'est pas définie (au lieu de lever une exception)
        return variables[name] ?: 0.0
    }

    private fun parseFunction(functionName: String): Double {
        nextChar() // Consommer '('
        skipWhitespace()

        val args = mutableListOf<Double>()

        if (currentChar() != ')') {
            // Cas spécial pour IF qui peut utiliser des points-virgules OU des virgules
            if (functionName.lowercase() == "if") {
                args.add(parseExpression())
                skipWhitespace()

                // Détecter le séparateur utilisé (virgule ou point-virgule)
                val separator =
                        when (currentChar()) {
                            ',' -> ','
                            ';' -> ';'
                            else -> null
                        }

                if (separator != null) {
                    while (currentChar() == separator) {
                        nextChar()
                        skipWhitespace()
                        args.add(parseExpression())
                        skipWhitespace()
                    }
                }
            } else {
                // Fonctions normales avec des virgules
                args.add(parseExpression())
                skipWhitespace()

                while (currentChar() == ',') {
                    nextChar()
                    skipWhitespace()
                    args.add(parseExpression())
                    skipWhitespace()
                }
            }
        }

        if (currentChar() != ')') {
            throw MathParserException(
                    translate("equation.erreur.parentheseFonction", functionName)
            )
        }
        nextChar()

        return evaluerFonction(functionName, args)
    }

    private fun evaluerFonction(name: String, args: List<Double>): Double {
        return when (name.lowercase()) {
            "if" -> {
                verifierNombreArguments(name, args, 3)
                val condition = args[0]
                val siVrai = args[1]
                val siFaux = args[2]
                // En mathématiques, toute valeur non-nulle est vraie
                if (condition != 0.0) siVrai else siFaux
            }
            "sin" -> {
                verifierNombreArguments(name, args, 1)
                sin(args[0])
            }
            "cos" -> {
                verifierNombreArguments(name, args, 1)
                cos(args[0])
            }
            "tan" -> {
                verifierNombreArguments(name, args, 1)
                tan(args[0])
            }
            "asin" -> {
                verifierNombreArguments(name, args, 1)
                asin(args[0])
            }
            "acos" -> {
                verifierNombreArguments(name, args, 1)
                acos(args[0])
            }
            "atan" -> {
                verifierNombreArguments(name, args, 1)
                atan(args[0])
            }
            "sqrt" -> {
                verifierNombreArguments(name, args, 1)
                if (args[0] < 0) {
                    throw MathParserException(translate("equation.erreur.racineNegative"))
                }
                sqrt(args[0])
            }
            "abs" -> {
                verifierNombreArguments(name, args, 1)
                abs(args[0])
            }
            "ln" -> {
                verifierNombreArguments(name, args, 1)
                if (args[0] <= 0) {
                    throw MathParserException(translate("equation.erreur.logarithme"))
                }
                ln(args[0])
            }
            "log" -> {
                verifierNombreArguments(name, args, 1)
                if (args[0] <= 0) {
                    throw MathParserException(translate("equation.erreur.logarithme"))
                }
                log10(args[0])
            }
            "exp" -> {
                verifierNombreArguments(name, args, 1)
                exp(args[0])
            }
            "pow" -> {
                verifierNombreArguments(name, args, 2)
                args[0].pow(args[1])
            }
            "min" -> {
                if (args.isEmpty()) {
                    throw MathParserException(translate("equation.erreur.sansArgument", "min"))
                }
                args.minOrNull()!!
            }
            "max" -> {
                if (args.isEmpty()) {
                    throw MathParserException(translate("equation.erreur.sansArgument", "max"))
                }
                args.maxOrNull()!!
            }
            "floor" -> {
                verifierNombreArguments(name, args, 1)
                floor(args[0])
            }
            "ceil" -> {
                verifierNombreArguments(name, args, 1)
                ceil(args[0])
            }
            "round" -> {
                verifierNombreArguments(name, args, 1)
                round(args[0])
            }
            else -> throw MathParserException(translate("equation.erreur.fonctionInconnue", name))
        }
    }

    private fun verifierNombreArguments(functionName: String, args: List<Double>, expected: Int) {
        if (args.size != expected) {
            throw MathParserException(
                    translate("equation.erreur.nombreValeurs", functionName, "$expected", "${args.size}")
            )
        }
    }

    private fun estFonctionMathematique(name: String): Boolean {
        val fonctions =
                setOf(
                        "if",
                        "sin",
                        "cos",
                        "tan",
                        "asin",
                        "acos",
                        "atan",
                        "sqrt",
                        "abs",
                        "ln",
                        "log",
                        "exp",
                        "pow",
                        "min",
                        "max",
                        "floor",
                        "ceil",
                        "round"
                )
        return fonctions.contains(name.lowercase())
    }

    // Utilitaires de navigation dans l'expression
    private fun currentChar(): Char {
        return if (position < expression.length) expression[position] else '\u0000'
    }

    private fun nextChar() {
        position++
    }

    private fun skipWhitespace() {
        while (position < expression.length && currentChar().isWhitespace()) {
            position++
        }
    }

    private fun peek(): Char {
        return if (position + 1 < expression.length) expression[position + 1] else '\u0000'
    }
}

/** Exception levée lors d'erreurs de parsing ou d'évaluation d'expressions mathématiques */
class MathParserException(message: String) : Exception(message)

/**
 * Point d'entrée des évaluations. Un [MathParser] garde son état de lecture (expression, position,
 * variables) : une instance partagée faisait échouer ou fausser les évaluations lancées en même
 * temps sur plusieurs threads (analyse du troupeau et de la ration, par exemple). Une instance par
 * appel, peu coûteuse, et aucun cache partagé.
 */
object ExpressionMathematique {
    fun evaluer(expression: String, variables: Map<String, Double> = emptyMap()): Double? {
        return try {
            MathParser().evaluer(expression, variables)
        } catch (ignored: Exception) {
            ignored.rethrowIfCancellation()
            null
        }
    }

    fun estValide(expression: String, variables: Map<String, Double> = emptyMap()): Boolean {
        return MathParser().estValide(expression, variables)
    }

    fun extraireVariables(expression: String): List<String> {
        return MathParser().extraireVariables(expression)
    }
}
