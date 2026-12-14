package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.DataBase.SuiviSynchronisation
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Triggers de suivi des modifications (SYNC_PENDING). */
class SuiviSynchronisationTest {

    private val base = BaseDeTest()

    @AfterTest
    fun fermer() = base.close()

    @Test
    fun sansCompteRienNEstNote() = runTest {
        base.aliment("f1", "Croquettes")
        base.animalAvecRation("a1", "c1", "r1", "f1")
        assertEquals(emptyList(), base.attente())
    }

    @Test
    fun insertionMiseAJourSuppression() = runTest {
        base.activerSuivi()
        base.inserer("ANIMALS", "uuid" to "a1", "nom" to "Rex")
        assertEquals(listOf("ANIMALS upsert" to """["a1"]"""), base.attente())

        base.executer("UPDATE ANIMALS SET nom = 'Max' WHERE uuid = 'a1'")
        assertEquals(listOf("ANIMALS upsert" to """["a1"]"""), base.attente())

        base.executer("DELETE FROM ANIMALS WHERE uuid = 'a1'")
        assertEquals(listOf("ANIMALS delete" to """["a1"]"""), base.attente())

        // Réinsertion par un INSERT OR ABORT (stratégie par défaut des DAO Room) : la ligne en
        // attente existante ne fait pas échouer l'écriture de l'utilisateur.
        base.executer("INSERT OR ABORT INTO ANIMALS (uuid, nom, dead, sexId, exam) VALUES ('a1', 'Rex', 0, 0, 0)")
        assertEquals(listOf("ANIMALS upsert" to """["a1"]"""), base.attente())
        base.executer("INSERT OR IGNORE INTO ANIMALS (uuid, nom, dead, sexId, exam) VALUES ('a2', 'Rio', 0, 0, 0)")
        assertEquals(2, base.attente().size)
    }

    @Test
    fun cleComposeeEtCleNaturelle() = runTest {
        base.aliment("f1", "Croquettes")
        base.activerSuivi()
        base.animalAvecRation("a1", "c1", "r1", "f1")
        base.inserer("ESPECES_ALIMENTS", "refAliment" to "f1", "espece" to "CHIEN")
        base.executer("UPDATE NUTRIENT_VALUES SET value = 2.0 WHERE refAliment = 'f1' AND nutrientLabel = 'Énergie'")
        val cles = base.attente().map { it.second }
        assertTrue("""["c1",3]""" in cles, cles.toString())
        assertTrue("""["f1","CHIEN"]""" in cles, cles.toString())
        assertTrue("""["f1","Énergie"]""" in cles, cles.toString())
        // Même texte que la clé calculée par le moteur.
        assertEquals("""["f1","Énergie"]""", CleSync.texte(listOf("f1", "Énergie")))
        assertEquals("""["c1",3]""", CleSync.texte(listOf("c1", 3L)))
    }

    @Test
    fun suppressionEnCascadeNoteLesEnfants() = runTest {
        base.aliment("f1", "Croquettes")
        base.animalAvecRation("a1", "c1", "r1", "f1")
        base.activerSuivi()
        base.executer("DELETE FROM ANIMALS WHERE uuid = 'a1'")
        val attente = base.attente().toSet()
        assertEquals(
                setOf(
                        "ANIMALS delete" to """["a1"]""",
                        "CONSULTATIONS delete" to """["c1"]""",
                        "SUPPLEMENTAL_VARIABLES delete" to """["c1",3]""",
                        "RATIONS delete" to """["r1"]""",
                        "ALIMENTS delete" to """["r1-l1"]"""
                ),
                attente
        )
    }

    @Test
    fun cleModifieeNoteLAncienneCommeSupprimee() = runTest {
        base.activerSuivi()
        base.inserer("ANIMALS", "uuid" to "a1")
        base.executer("DELETE FROM SYNC_PENDING")
        base.executer("UPDATE ANIMALS SET uuid = 'a2' WHERE uuid = 'a1'")
        assertEquals(setOf("ANIMALS delete" to """["a1"]""", "ANIMALS upsert" to """["a2"]"""), base.attente().toSet())
    }

    @Test
    fun changementsRecusNonNotes() = runTest {
        base.activerSuivi()
        base.store.appliquer {
            ecrire("ANIMALS", kotlinx.serialization.json.buildJsonObject {
                put("uuid", kotlinx.serialization.json.JsonPrimitive("a1"))
                put("dead", kotlinx.serialization.json.JsonPrimitive(false))
                put("sexId", kotlinx.serialization.json.JsonPrimitive(0))
                put("exam", kotlinx.serialization.json.JsonPrimitive(false))
            })
        }
        assertEquals(emptyList(), base.attente())
        assertEquals(0L, base.valeur("SELECT applyingRemote FROM SYNC_STATE"))
        // Le drapeau est baissé : une modification de l'utilisateur est de nouveau notée.
        base.executer("UPDATE ANIMALS SET nom = 'Rex'")
        assertEquals(1, base.attente().size)
    }

    @Test
    fun triggersPresents() = runTest {
        val noms = base.lignes("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%'")
                .map { it["name"] as String }.toSet()
        assertEquals(SuiviSynchronisation.nomsTriggers().toSet(), noms)
        assertEquals(29 * 3, noms.size)
    }
}
