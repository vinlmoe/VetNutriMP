package fr.vetbrain.vetnutri_mp.Sync

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * La description client des tables synchronisées suit le schéma Room exporté et les métadonnées
 * générées du serveur (server/src/Schema/RoomTables.php) : ordre topologique, clé d'identité,
 * liens d'appartenance (clés étrangères CASCADE).
 */
class TablesSynchroniseesTest {

    private val racine: File = File(System.getProperty("user.dir")).let { d ->
        if (File(d, "composeApp").isDirectory) d else d.parentFile
    }

    private fun entites() = Json.parseToJsonElement(
            File(racine, "composeApp/schemas/fr.vetbrain.vetnutri_mp.DataBase.AppDatabase/$SYNC_ROOM_SCHEMA_VERSION.json").readText()
    ).jsonObject["database"]!!.jsonObject["entities"]!!.jsonArray.map { it.jsonObject }

    @Test
    fun memesTablesEtClesQueLeSchemaRoom() {
        val entites = entites().associateBy { it["tableName"]!!.jsonPrimitive.content }
        assertEquals(entites.keys, TablesSynchronisees.tables.map { it.nom }.toSet())
        for (t in TablesSynchronisees.tables) {
            val pk = entites[t.nom]!!["primaryKey"]!!.jsonObject["columnNames"]!!.jsonArray.map { it.jsonPrimitive.content }
            if (t.nom == "ESPECES_ALIMENTS") assertEquals(listOf("id"), pk) else assertEquals(pk, t.cle, t.nom)
            val parent = t.parent ?: continue
            val fk = entites[t.nom]!!["foreignKeys"]!!.jsonArray.map { it.jsonObject }.firstOrNull {
                it["table"]!!.jsonPrimitive.content == parent.table &&
                        it["columns"]!!.jsonArray.map { c -> c.jsonPrimitive.content } == listOf(parent.colonne)
            }
            requireNotNull(fk) { "clé étrangère ${t.nom}.${parent.colonne} → ${parent.table} absente" }
            assertEquals("CASCADE", fk["onDelete"]!!.jsonPrimitive.content, "${t.nom}.${parent.colonne}")
        }
    }

    @Test
    fun memeOrdreEtMemesClesQueLeServeur() {
        val php = File(racine, "server/src/Schema/RoomTables.php").readText()
        val ordre = Regex("""public const ORDER = \[(.*?)];""").find(php)!!.groupValues[1]
                .split(",").map { it.trim().trim('\'') }
        assertEquals(ordre, TablesSynchronisees.tables.map { it.nom })
        assertEquals(SYNC_ROOM_SCHEMA_VERSION, Regex("""ROOM_VERSION = (\d+);""").find(php)!!.groupValues[1].toInt())
        for (t in TablesSynchronisees.tables) {
            val bloc = php.substringAfter("'${t.nom}' => [").substringBefore("'uniqueIndices'")
            val syncKey = Regex("""'syncKey' => \[(.*?)]""").find(bloc)!!.groupValues[1]
                    .split(",").map { it.trim().trim('\'') }
            assertEquals(syncKey, t.cle, t.nom)
            val catalogue = Regex("""'catalog' => (true|false)""").find(bloc)!!.groupValues[1] == "true"
            assertEquals(catalogue, t.catalogue, t.nom)
        }
    }
}
