package fr.vetbrain.vetnutri_mp.Data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Comparaison de deux états d'une fiche ([ComparaisonFiche]) et revue d'une proposition par
 * l'administrateur ([RevueProposition]) : écarts retenus, écartés, retouchés.
 */
class RevuePropositionTest {

    private fun food(nom: String, marque: String = "Marque") = buildJsonObject {
        put("uuid", "f-1"); put("nameDef", nom); put("brand", marque); put("price", 12.0); put("imageRef", JsonNull)
    }

    private fun valeur(libelle: String, v: Double) = buildJsonObject {
        put("refAliment", "f-1"); put("nutrientLabel", libelle); put("value", v)
    }

    private fun espece(nom: String, id: Int? = null) = buildJsonObject {
        put("id", id?.let { JsonPrimitive(it) } ?: JsonNull); put("refAliment", "f-1"); put("espece", nom)
    }

    private val actuelle: LignesFiche = mapOf(
            "FOOD" to listOf(food("Croquettes")),
            "NUTRIENT_VALUES" to listOf(valeur("Calcium", 1.0), valeur("Phosphore", 0.8), valeur("Sodium", 0.3)),
            "ESPECES_ALIMENTS" to listOf(espece("chien", 4))
    )

    /** Nom corrigé, calcium corrigé, zinc ajouté, sodium retiré, chat ajouté. */
    private val proposee: LignesFiche = mapOf(
            "FOOD" to listOf(food("Croquettes adulte")),
            "NUTRIENT_VALUES" to listOf(valeur("Calcium", 1.2), valeur("Phosphore", 0.8), valeur("Zinc", 12.0)),
            "ESPECES_ALIMENTS" to listOf(espece("chien"), espece("chat"))
    )

    private fun valeurDe(lignes: LignesFiche, libelle: String): Double? =
            lignes["NUTRIENT_VALUES"].orEmpty().firstOrNull { it["nutrientLabel"]!!.jsonPrimitive.content == libelle }
                    ?.get("value")?.jsonPrimitive?.double

    @Test
    fun comparerNeRetientQueLesVraisEcarts() {
        val ecarts = ComparaisonFiche.comparer("FOOD", actuelle, proposee)
        assertEquals(
                setOf("FOOD/nameDef", "NUTRIENT_VALUES/value", "NUTRIENT_VALUES/AJOUTEE", "NUTRIENT_VALUES/RETIREE", "ESPECES_ALIMENTS/AJOUTEE"),
                ecarts.map { it.table + "/" + (it.colonne ?: it.nature.name) }.toSet()
        )
        assertEquals(5, ecarts.size, "l'identifiant local de l'espèce (id) et le prix 12 / 12.0 ne sont pas des écarts")
        // 12 et 12.0 se valent, nul et absent aussi
        assertTrue(ComparaisonFiche.memeValeur(JsonPrimitive(12), JsonPrimitive(12.0)))
        assertTrue(ComparaisonFiche.memeValeur(JsonNull, null))
        assertFalse(ComparaisonFiche.memeValeur(JsonPrimitive("12"), JsonPrimitive(12)))
        assertTrue(ComparaisonFiche.comparer("FOOD", actuelle, actuelle).isEmpty())
    }

    @Test
    fun appliquerLesEcartsDonneLEtatCompare() {
        val ecarts = ComparaisonFiche.comparer("FOOD", actuelle, proposee)
        val obtenue = ComparaisonFiche.appliquer("FOOD", actuelle, ecarts)
        assertTrue(ComparaisonFiche.comparer("FOOD", obtenue, proposee).isEmpty())
        // et leurs inverses ramènent à l'état de départ
        val retour = ComparaisonFiche.appliquer("FOOD", proposee, ecarts.map(ComparaisonFiche::inverse))
        assertTrue(ComparaisonFiche.comparer("FOOD", retour, actuelle).isEmpty())
    }

    @Test
    fun ecartsDUneSaisieAppliquesALaFicheEnregistree() {
        // La fiche enregistrée a une colonne que la conversion de l'écran ne connaît pas : elle est gardée.
        val enregistree = actuelle + ("FOOD" to listOf(JsonObject(food("Croquettes") + ("colonneServeur" to JsonPrimitive("gardée")))))
        val ouverte = mapOf("FOOD" to listOf(food("Croquettes")), "NUTRIENT_VALUES" to listOf(valeur("Calcium", 1.0)))
        val saisie = mapOf("FOOD" to listOf(food("Croquettes")), "NUTRIENT_VALUES" to listOf(valeur("Calcium", 1.4)))
        val ecarts = ComparaisonFiche.comparer("FOOD", ouverte, saisie)
        assertEquals(1, ecarts.size)
        val proposee = ComparaisonFiche.appliquer("FOOD", enregistree, ecarts)
        assertEquals(1.4, valeurDe(proposee, "Calcium"))
        assertEquals(0.8, valeurDe(proposee, "Phosphore"), "le reste de la fiche est repris tel quel")
        assertEquals("gardée", proposee["FOOD"]!!.single()["colonneServeur"]!!.jsonPrimitive.content)
    }

    private fun revue() = RevueProposition.construire("FOOD", "f-1", proposee, ComparaisonFiche.comparer("FOOD", actuelle, proposee))

    private fun RevueProposition.cellule(table: String, nature: NatureCellule, colonne: String? = null) =
            cellules.single { it.table == table && it.nature == nature && (colonne == null || it.colonne == colonne) }

    @Test
    fun laRevueMontreTouteLaFicheAvecLAvantEtLApres() {
        val revue = revue()
        assertEquals(5, revue.changees.size)
        val nom = revue.cellule("FOOD", NatureCellule.MODIFIEE)
        assertEquals("Croquettes", nom.avant!!.jsonPrimitive.content)
        assertEquals("Croquettes adulte", nom.apres!!.jsonPrimitive.content)
        // Colonnes inchangées présentes, sans l'identifiant de la fiche
        assertTrue(revue.cellules.any { it.table == "FOOD" && it.colonne == "brand" && !it.changee })
        assertTrue(revue.cellules.none { it.table == "FOOD" && it.colonne == "uuid" })
        // Table enfant : les écarts d'abord, puis l'inchangé ; une ligne retirée garde sa valeur d'avant
        val valeurs = revue.parTable.single { it.first == "NUTRIENT_VALUES" }.second
        assertEquals(listOf(true, true, true, false), valeurs.map { it.changee })
        assertEquals(0.3, revue.cellule("NUTRIENT_VALUES", NatureCellule.RETIREE).avant!!.jsonPrimitive.double)
        // Une espèce ne vaut que par sa présence
        assertNull(revue.cellule("ESPECES_ALIMENTS", NatureCellule.AJOUTEE).colonne)
        // Sans décision : la proposition telle quelle
        assertFalse(revue.retouchee(emptyMap()))
        assertFalse(revue.rienRetenu(emptyMap()))
    }

    @Test
    fun chaqueEcartSEcarteOuSeRetouche() {
        val revue = revue()
        val calcium = revue.cellule("NUTRIENT_VALUES", NatureCellule.MODIFIEE)
        val zinc = revue.cellule("NUTRIENT_VALUES", NatureCellule.AJOUTEE)
        val sodium = revue.cellule("NUTRIENT_VALUES", NatureCellule.RETIREE)
        val nom = revue.cellule("FOOD", NatureCellule.MODIFIEE)
        val decisions = mapOf(
                calcium.index to DecisionCellule(retouche = JsonPrimitive(1.15)), // retouché
                zinc.index to DecisionCellule(retenue = false),                    // ajout écarté
                sodium.index to DecisionCellule(retenue = false),                  // retrait écarté
                nom.index to DecisionCellule(retenue = false)                      // nom gardé
        )
        assertTrue(revue.retouchee(decisions))
        assertEquals(3, revue.ecartees(decisions))
        assertEquals(1, revue.retouchees(decisions))
        val finale = revue.lignes(decisions)
        assertEquals("Croquettes", finale["FOOD"]!!.single()["nameDef"]!!.jsonPrimitive.content)
        assertEquals(1.15, valeurDe(finale, "Calcium"))
        assertNull(valeurDe(finale, "Zinc"))
        assertEquals(0.3, valeurDe(finale, "Sodium"))
        assertEquals(2, finale["ESPECES_ALIMENTS"]!!.size, "l'espèce ajoutée, non décidée, reste retenue")

        val contenu = revue.contenu(decisions)
        assertEquals("FOOD", contenu["table"]!!.jsonPrimitive.content)
        assertEquals("f-1", contenu["rowId"]!!.jsonPrimitive.content)
        assertEquals(3, contenu["rows"]!!.jsonObject["NUTRIENT_VALUES"]!!.jsonArray.size)

        // Une retouche égale à la proposition n'en est pas une ; une retouche d'un écart écarté est ignorée
        assertFalse(revue.retouchee(mapOf(calcium.index to DecisionCellule(retouche = JsonPrimitive(1.2)))))
        assertEquals(1.0, valeurDe(revue.lignes(mapOf(calcium.index to DecisionCellule(false, JsonPrimitive(9.0)))), "Calcium"))
    }

    @Test
    fun toutEcarterNeLaisseRienAAccepter() {
        val revue = revue()
        val decisions = revue.changees.associate { it.index to DecisionCellule(retenue = false) }
        assertTrue(revue.rienRetenu(decisions))
        assertTrue(ComparaisonFiche.comparer("FOOD", revue.lignes(decisions), actuelle).isEmpty(), "on retrouve la fiche actuelle")
    }

    @Test
    fun ficheNouvelleSesColonnesNeSEcartentPasSeules() {
        val revue = RevueProposition.construire("FOOD", "f-1", proposee, ComparaisonFiche.comparer("FOOD", emptyMap(), proposee))
        val colonnes = revue.cellules.filter { it.table == "FOOD" }
        assertTrue(colonnes.all { it.nature == NatureCellule.AJOUTEE && !it.refusable && it.retouchable })
        assertTrue(revue.cellules.filter { it.table == "NUTRIENT_VALUES" }.all { it.refusable })
        // Écarter une colonne non refusable ne fait rien ; la retoucher, si
        val nom = colonnes.single { it.colonne == "nameDef" }
        assertFalse(revue.retouchee(mapOf(nom.index to DecisionCellule(retenue = false))))
        val finale = revue.lignes(mapOf(nom.index to DecisionCellule(retouche = JsonPrimitive("Croquettes senior"))))
        assertEquals("Croquettes senior", finale["FOOD"]!!.single()["nameDef"]!!.jsonPrimitive.content)
        assertFalse(revue.rienRetenu(revue.changees.associate { it.index to DecisionCellule(retenue = false) }))
    }

    @Test
    fun valeurSaisieGardeLeTypeDeLaColonne() {
        assertEquals(JsonPrimitive(1.25), RevueProposition.valeurSaisie(" 1,25 ", JsonPrimitive(1.2)))
        assertEquals(JsonPrimitive(1L), RevueProposition.valeurSaisie("1", JsonPrimitive(0)))
        assertNull(RevueProposition.valeurSaisie("beaucoup", JsonPrimitive(1.2)), "texte refusé dans une colonne numérique")
        assertNull(RevueProposition.valeurSaisie("", JsonPrimitive(1.2)))
        assertEquals(JsonPrimitive("12"), RevueProposition.valeurSaisie("12", JsonPrimitive("Marque")), "un texte reste un texte")
        assertEquals(JsonNull, RevueProposition.valeurSaisie(" ", JsonNull))
        assertEquals(JsonPrimitive("image.png"), RevueProposition.valeurSaisie("image.png", null))
    }
}
