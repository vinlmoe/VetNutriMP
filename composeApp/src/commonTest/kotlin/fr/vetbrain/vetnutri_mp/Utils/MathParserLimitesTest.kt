package fr.vetbrain.vetnutri_mp.Utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Une équation reçue (fichier, cas, copie) ne peut ni faire déborder la pile ni occuper le calcul. */
class MathParserLimitesTest {

    @Test
    fun imbricationProfondeRefuseeSansDebordement() {
        val profonde = "(".repeat(5000) + "1" + ")".repeat(5000)
        assertNull(ExpressionMathematique.evaluer(profonde))
        assertFalse(ExpressionMathematique.estValide(profonde))
        assertNull(ExpressionMathematique.evaluer("-".repeat(1500) + "1"))
    }

    @Test
    fun expressionTropLongueRefusee() {
        val longue = (1..1200).joinToString("+") { "1" }
        assertNull(ExpressionMathematique.evaluer(longue))
    }

    @Test
    fun expressionsOrdinairesInchangees() {
        assertEquals(8.0, ExpressionMathematique.evaluer("((((2))))*(3+1)"))
        assertEquals(-2.0, ExpressionMathematique.evaluer("--(-2)"))
        val imbriquee = "(".repeat(MathParser.PROFONDEUR_MAX - 1) + "1" + ")".repeat(MathParser.PROFONDEUR_MAX - 1)
        assertEquals(1.0, ExpressionMathematique.evaluer(imbriquee))
    }
}
