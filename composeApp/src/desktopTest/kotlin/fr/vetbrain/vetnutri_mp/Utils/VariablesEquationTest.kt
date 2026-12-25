package fr.vetbrain.vetnutri_mp.Utils

import fr.vetbrain.vetnutri_mp.Enumer.VariableKind
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** L'éditeur d'équations reconnaît exactement les variables que le calcul renseigne. */
class VariablesEquationTest {

    private val scriptsLivres: List<String> by lazy {
        val module = File(System.getProperty("user.dir")).let { if (File(it, "src/commonMain").isDirectory) it else File(it, "composeApp") }
        Json.parseToJsonElement(File(module, "src/commonMain/resources/data/vetnutri_export_init.json").readText())
                .jsonObject.getValue("equations").jsonArray
                .map { it.jsonObject.getValue("script").jsonPrimitive.content }
    }

    @Test
    fun equationsLivrees_neCitentQueDesVariablesConnues() {
        assertTrue(scriptsLivres.size > 20)
        val inconnues = scriptsLivres.flatMap { ExpressionEvaluator.extraireVariables(it) }.distinct()
                .filterNot { VariablesEquation.estConnue(it) }
        assertEquals(emptyList(), inconnues)
    }

    @Test
    fun variablesProposees_toutesReconnuesEtNommees() {
        val proposees = VariablesEquation.proposees()
        assertEquals(proposees.size, proposees.map { it.second }.distinct().size)
        for ((libelle, texte) in proposees) {
            assertTrue(VariablesEquation.estConnue(texte), texte)
            assertTrue("($texte)" in libelle, "« $libelle » montre la variable ajoutée")
        }
        // Chaque variable de l'animal figure dans le menu
        assertTrue(proposees.map { it.second }.containsAll(VariableKind.entries.map { it.label }))
    }

    @Test
    fun variableInconnue_signalee() {
        assertFalse(VariablesEquation.estConnue("POIDS_DE_LA_LUNE"))
        assertNull(VariablesEquation.libelle("POIDS_DE_LA_LUNE"))
    }
}
