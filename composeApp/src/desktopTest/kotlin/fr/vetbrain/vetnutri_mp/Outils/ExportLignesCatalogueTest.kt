package fr.vetbrain.vetnutri_mp.Outils

import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.DataBase.DATABASE_SCHEMA_VERSION
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.time.Duration.Companion.minutes

/**
 * Export des lignes Room du catalogue sur le vrai JSON d'initialisation : tables, colonnes et types
 * conformes au schéma Room exporté, sortie identique d'une exécution à l'autre.
 */
class ExportLignesCatalogueTest {

    private val moduleDir: File = File(System.getProperty("user.dir")).let { dir ->
        if (File(dir, "src/commonMain").isDirectory) dir else File(dir, "composeApp")
    }
    private val source = File(moduleDir, "src/commonMain/resources/data/vetnutri_export_init.json")
    private val schema = File(moduleDir, "schemas/fr.vetbrain.vetnutri_mp.DataBase.AppDatabase/$DATABASE_SCHEMA_VERSION.json")
    private val dossier: File = Files.createTempDirectory("export-lignes").toFile()

    @AfterTest
    fun nettoyer() {
        dossier.deleteRecursively()
    }

    private companion object {
        val ENTETE_TABLE = Regex("""^    "(\w+)": \[(\])?,?$""")
    }

    private class ColonneSchema(val nom: String, val affinite: String, val nonNulle: Boolean)

    /** Colonnes de chaque table selon le schéma Room exporté, dans l'ordre du schéma. */
    private fun colonnesDuSchema(): Map<String, List<ColonneSchema>> {
        val entites = Json.parseToJsonElement(schema.readText()).jsonObject["database"]!!.jsonObject["entities"]!!.jsonArray
        return entites.associate { e ->
            val entite = e.jsonObject
            entite["tableName"]!!.jsonPrimitive.content to entite["fields"]!!.jsonArray.map { f ->
                val champ = f.jsonObject
                ColonneSchema(
                    champ["columnName"]!!.jsonPrimitive.content,
                    champ["affinity"]!!.jsonPrimitive.content,
                    champ["notNull"]?.jsonPrimitive?.boolean ?: false
                )
            }
        }
    }

    @Test
    fun exportDuCatalogueInitial_conformeAuSchemaRoomEtDeterministe() = runTest(timeout = 5.minutes) {
        val sortie1 = File(dossier, "a/catalog-rows.json")
        val sortie2 = File(dossier, "b/catalog-rows.json")
        val resume = ExportLignesCatalogue.export(source, sortie1)
        ExportLignesCatalogue.export(source, sortie2)
        assertEquals(-1L, Files.mismatch(sortie1.toPath(), sortie2.toPath()), "Deux exports du même JSON diffèrent")
        assertTrue(File(dossier, "a").listFiles()!!.all { it.name == "catalog-rows.json" }, "Fichier temporaire laissé")

        val init = Json { ignoreUnknownKeys = true; explicitNulls = false }
            .decodeFromString(ApiEnvelope.serializer(), source.readText())
        val schemaRoom = colonnesDuSchema()
        val export = lire(sortie1) { table, valeurs ->
            val colonnes = assertNotNull(schemaRoom[table], "Table absente du schéma Room : $table")
            assertEquals(colonnes.map { it.nom }, valeurs.keys.toList(), "Colonnes de $table")
            for (colonne in colonnes) verifierType(table, colonne, valeurs[colonne.nom]!!)
        }
        assertEquals("vetnutri-room-rows", export.entete["format"]!!.jsonPrimitive.content)
        assertEquals(DATABASE_SCHEMA_VERSION, export.entete["roomVersion"]!!.jsonPrimitive.int)
        assertEquals(init.version, export.entete["sourceVersion"]!!.jsonPrimitive.content)
        assertEquals(ExportLignesCatalogue.TABLES, export.lignesParTable.keys.toList())
        assertEquals(resume.lignesParTable, export.lignesParTable)

        val tables = export.lignesParTable
        assertEquals(init.foods.size.toLong(), tables["FOOD"])
        assertEquals(init.references.size.toLong(), tables["REFERENCE_EV"])
        assertEquals(init.equations.size.toLong(), tables["EQUATIONS"])
        assertTrue(tables.getValue("NUTRIENT_VALUES") > init.foods.size)
    }

    private class Export(val entete: JsonObject, val lignesParTable: Map<String, Long>)

    /**
     * Lecture ligne à ligne (le fichier complet ne tient pas en arbre JSON dans le tas des tests) :
     * une ligne de table par ligne de texte, passée à [verifier] ; le reste du fichier, lignes
     * retirées, doit être un JSON valide avec des tableaux vides.
     */
    private fun lire(fichier: File, verifier: (String, JsonObject) -> Unit = { _, _ -> }): Export {
        val squelette = StringBuilder()
        val lignes = LinkedHashMap<String, Long>()
        var courante: String? = null
        var virguleAttendue = false
        fichier.bufferedReader().useLines { texte ->
            texte.forEach { ligne ->
                val table = ENTETE_TABLE.matchEntire(ligne)
                when {
                    ligne.startsWith("      {") -> {
                        val nom = assertNotNull(courante, "Ligne hors table : ${ligne.take(80)}")
                        val n = lignes.getValue(nom)
                        assertTrue(n == 0L || virguleAttendue, "Virgule manquante avant : ${ligne.take(80)}")
                        virguleAttendue = ligne.endsWith(",")
                        verifier(nom, Json.parseToJsonElement(ligne.trim().removeSuffix(",")).jsonObject)
                        lignes[nom] = n + 1
                    }
                    else -> {
                        if (courante != null && ligne.startsWith("    ]")) {
                            assertTrue(!virguleAttendue, "Virgule après la dernière ligne")
                            courante = null
                        }
                        if (table != null) {
                            courante = table.groupValues[1].takeIf { table.groupValues[2].isEmpty() }
                            lignes[table.groupValues[1]] = 0L
                            virguleAttendue = false
                        }
                        squelette.appendLine(ligne)
                    }
                }
            }
        }
        val entete = Json.parseToJsonElement(squelette.toString()).jsonObject
        assertEquals(lignes.keys, entete["tables"]!!.jsonObject.keys)
        assertTrue(entete["tables"]!!.jsonObject.values.all { it is JsonArray && it.isEmpty() })
        return Export(entete, lignes)
    }

    private fun verifierType(table: String, colonne: ColonneSchema, valeur: JsonElement) {
        val ou = "$table.${colonne.nom}"
        if (valeur is JsonNull) {
            assertTrue(!colonne.nonNulle, "$ou est NOT NULL")
            return
        }
        assertTrue(valeur is JsonPrimitive, "$ou : valeur non scalaire")
        when (colonne.affinite) {
            "TEXT" -> assertTrue(valeur.isString, "$ou : texte attendu, lu $valeur")
            "INTEGER" -> assertTrue(!valeur.isString && valeur.longOrNull != null, "$ou : entier attendu, lu $valeur")
            "REAL" -> assertTrue(
                !valeur.isString && valeur.content.toDoubleOrNull() != null && valeur.content.any { it == '.' || it == 'E' },
                "$ou : réel attendu, lu $valeur"
            )
            else -> error("Affinité inattendue pour $ou : ${colonne.affinite}")
        }
    }

    @Test
    fun exportDUneSourceVide_tablesPresentesEnTableauxVides() = runTest {
        // Une table vide du catalogue reste présente : tableau vide, pas de clé absente
        val sortie = File(dossier, "vide.json")
        val vide = File(dossier, "init-vide.json").apply { writeText("""{"version":"0.0.1","generatedAtEpochMs":0,"animals":[]}""") }
        val resume = ExportLignesCatalogue.export(vide, sortie)
        val tables = Json.parseToJsonElement(sortie.readText()).jsonObject["tables"]!!.jsonObject
        assertEquals(ExportLignesCatalogue.TABLES, tables.keys.toList())
        assertTrue(tables.values.all { it is JsonArray && it.isEmpty() })
        assertTrue(resume.lignesParTable.values.all { it == 0L })
    }
}
