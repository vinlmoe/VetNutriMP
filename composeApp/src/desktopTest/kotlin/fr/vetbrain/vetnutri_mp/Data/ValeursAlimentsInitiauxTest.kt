package fr.vetbrain.vetnutri_mp.Data

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Teneurs des aliments livrés avec l'application. Jusqu'aux données 3.3.19, les aliments du Fichier
 * canadien sur les éléments nutritifs (FCEN) avaient le calcium à la place du fer, le DPA à la place
 * du DHA, l'acide folique ajouté à la place des folates et des fibres comptées deux fois ; la
 * vitamine A du FCEN et de Ciqual était en µg de rétinol dans un champ en UI.
 */
class ValeursAlimentsInitiauxTest {

    private class Fiche(val nom: String, val base: String, val valeurs: Map<String, Double>) {
        operator fun get(label: String): Double? = valeurs[label]
    }

    private companion object {
        const val CIQUAL = "0"
        const val FCEN = "1"

        val fiches: List<Fiche> by lazy {
            val module = File(System.getProperty("user.dir")).let { d ->
                if (File(d, "src/commonMain").isDirectory) d else File(d, "composeApp")
            }
            val texte = File(module, "src/commonMain/resources/data/vetnutri_export_init.json").readText()
            Json.parseToJsonElement(texte).jsonObject.getValue("foods").jsonArray.map { element ->
                val fiche = element.jsonObject
                Fiche(
                    nom = fiche.getValue("name").jsonPrimitive.content,
                    base = fiche["dataB"]?.jsonPrimitive?.content.orEmpty(),
                    valeurs = (fiche["nutrients"] as? JsonObject).orEmpty().mapValues { it.value.jsonPrimitive.double },
                )
            }
        }

        fun fiche(nom: String, base: String = FCEN): Fiche =
            assertNotNull(fiches.firstOrNull { it.nom == nom && it.base == base }, "Aliment absent : $nom")
    }

    @Test
    fun aucuneColonneNEstLaCopieDUneAutre() {
        listOf(CIQUAL, FCEN).forEach { base ->
            val aliments = fiches.filter { it.base == base }
            val labels = aliments.flatMap { it.valeurs.keys }.distinct().sorted()
            labels.forEachIndexed { i, a ->
                labels.drop(i + 1).forEach { b ->
                    val rapports = aliments.mapNotNull { f ->
                        val x = f[a] ?: 0.0
                        val y = f[b] ?: 0.0
                        if (x > 0.0 && y > 0.0) x / y else null
                    }
                    if (rapports.size >= 300) {
                        listOf(0.001, 1.0, 1000.0).forEach { facteur ->
                            val egaux = rapports.count { abs(it / facteur - 1.0) < 1e-3 }
                            assertTrue(
                                egaux < 0.9 * rapports.size,
                                "Base $base : $a recopie $b (facteur $facteur, $egaux aliments sur ${rapports.size})",
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun teneursDuFcenConformesAuFichierDOrigine() {
        val lentilles = fiche("Lentilles, crues")
        assertEquals(6.51, lentilles["FE"])
        assertEquals(479.0, lentilles["VITB9"])
        assertEquals(3.58, assertNotNull(lentilles["THREONINE"]), 0.01)
        val huile = fiche("Huile de poisson, saumon")
        assertEquals(18.232, huile["AG226"])
        assertEquals(31.255, assertNotNull(huile["EPADHA"]), 1e-3)
        assertEquals(21.81, assertNotNull(fiche("Grains céréaliers, son de blé, brut")["ENA"]), 0.01)
    }

    @Test
    fun vitamineAEnUnitesInternationales() {
        assertEquals(100_000.0, fiche("Huile de poisson, foie de morue")["VITA"])
        assertEquals(100_000.0, fiche("Huile de foie de morue", CIQUAL)["VITA"])
        // Le bêta-carotène a sa colonne : un légume n'apporte pas de rétinol
        assertEquals(0.0, fiche("Épinard, cru")["VITA"])
    }

    @Test
    fun lesConstituantsNeDepassentPasCentPourCent() {
        val constituants = listOf("HUMIDITE", "PROTEINE", "LIPIDE", "ENA", "CELLULOSE", "CENDRE")
        listOf(CIQUAL, FCEN).forEach { base ->
            val complets = fiches.filter { f -> f.base == base && constituants.all { it in f.valeurs } }
            val trop = complets.filter { f -> constituants.sumOf { f.valeurs.getValue(it) } > 103.0 }
            assertTrue(
                trop.size < 0.01 * complets.size,
                "Base $base : ${trop.size} aliments sur ${complets.size}, dont ${trop.take(5).map { it.nom }}",
            )
        }
    }

    @Test
    fun lesTextesSontLisibles() {
        val abimes = fiches.filter { '\uFFFD' in it.nom }.map { it.nom }
        assertTrue(abimes.isEmpty(), "Noms abîmés : $abimes")
    }
}
