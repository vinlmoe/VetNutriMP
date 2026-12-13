package fr.vetbrain.vetnutri_mp.Sync

import androidx.room.Room
import androidx.room.useReaderConnection
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.DataBase.DATABASE_SCHEMA_VERSION
import fr.vetbrain.vetnutri_mp.DataBase.RoomSyncLocalStore
import fr.vetbrain.vetnutri_mp.DataBase.SuiviSynchronisation
import fr.vetbrain.vetnutri_mp.DataBase.getRoomDatabase
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Migration 43 → 44 sur une base v43 construite exactement comme Room l'avait créée (schéma
 * exporté 43.json), avec des données : tables SYNC_* et triggers créés, données intactes, schéma
 * validé par Room ; les tables synchronisées sont identiques entre 43.json et 44.json.
 */
class Migration43to44Test {

    private val dossier: File = Files.createTempDirectory("vetnutri-migration-44").toFile()
    private val chemin = File(dossier, "vetnutri.db").absolutePath
    private val schemas: File = File(System.getProperty("user.dir")).let { d ->
        val module = if (File(d, "src/commonMain").isDirectory) d else File(d, "composeApp")
        File(module, "schemas/fr.vetbrain.vetnutri_mp.DataBase.AppDatabase")
    }

    @AfterTest
    fun nettoyer() {
        dossier.deleteRecursively()
    }

    private fun schema(version: Int) =
            Json.parseToJsonElement(File(schemas, "$version.json").readText()).jsonObject["database"]!!.jsonObject

    private fun creerBaseV43() {
        val base = schema(43)
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite:$chemin").use { c ->
            c.createStatement().use { s ->
                for (e in base["entities"]!!.jsonArray) {
                    val entite = e.jsonObject
                    val table = entite["tableName"]!!.jsonPrimitive.content
                    s.execute(entite["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                    entite["indices"]?.jsonArray?.forEach { i ->
                        s.execute(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                    }
                }
                base["setupQueries"]!!.jsonArray.forEach { s.execute(it.jsonPrimitive.content) }
                inserer(s, base, "ANIMALS", mapOf("uuid" to "'a1'", "nom" to "'Rex'"))
                inserer(s, base, "CONSULTATIONS", mapOf("uuid" to "'c1'", "idAnim" to "'a1'", "weight" to "12.5"))
                s.execute("PRAGMA user_version = 43")
            }
        }
    }

    /** INSERT avec 0 ou '' pour chaque colonne NOT NULL du schéma, puis [valeurs] (SQL littéral). */
    private fun inserer(s: java.sql.Statement, base: kotlinx.serialization.json.JsonObject, table: String, valeurs: Map<String, String>) {
        val entite = base["entities"]!!.jsonArray.map { it.jsonObject }.first { it["tableName"]!!.jsonPrimitive.content == table }
        val colonnes = LinkedHashMap<String, String>()
        for (f in entite["fields"]!!.jsonArray.map { it.jsonObject }) {
            if (f["notNull"]?.jsonPrimitive?.content == "true") {
                colonnes[f["columnName"]!!.jsonPrimitive.content] = if (f["affinity"]!!.jsonPrimitive.content == "TEXT") "''" else "0"
            }
        }
        colonnes.putAll(valeurs)
        s.execute("INSERT INTO $table (" + colonnes.keys.joinToString(", ") + ") VALUES (" + colonnes.values.joinToString(", ") + ")")
    }

    @Test
    fun migrationAvecDonnees() = runTest {
        creerBaseV43()
        val db = getRoomDatabase(Room.databaseBuilder<AppDatabase>(name = chemin), chemin)
        try {
            assertEquals(44, DATABASE_SCHEMA_VERSION)
            val (version, animaux, triggers, tables) = db.useReaderConnection { c ->
                listOf(
                        c.usePrepared("PRAGMA user_version") { it.step(); it.getLong(0) },
                        c.usePrepared("SELECT COUNT(*) FROM CONSULTATIONS WHERE idAnim = 'a1'") { it.step(); it.getLong(0) },
                        c.usePrepared("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%'") { it.step(); it.getLong(0) },
                        c.usePrepared("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name LIKE 'SYNC_%'") { it.step(); it.getLong(0) }
                )
            }
            assertEquals(44L, version)
            assertEquals(1L, animaux, "les données existantes survivent à la migration")
            assertEquals(SuiviSynchronisation.nomsTriggers().size.toLong(), triggers)
            assertEquals(5L, tables) // SYNC_STATE, SYNC_PENDING, SYNC_ROW_META, SYNC_CONFLICTS, SYNC_INBOX
            val etat = RoomSyncLocalStore(db).lireEtat()
            assertEquals(false, etat.trackingEnabled)
            assertNotNull(db.animalDao().getAnimalById("a1"))
            // Sans compte : une modification par le DAO n'est pas notée.
            assertTrue(RoomSyncLocalStore(db).attente(inclureBloquees = true).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun tablesSynchroniseesIdentiquesEntre43Et44() {
        val v43 = schema(43)["entities"]!!.jsonArray.associateBy { it.jsonObject["tableName"]!!.jsonPrimitive.content }
        val v44 = schema(44)["entities"]!!.jsonArray.associateBy { it.jsonObject["tableName"]!!.jsonPrimitive.content }
        assertEquals(v43.keys, v44.keys.filterNot { it.startsWith(TablesSynchronisees.PREFIXE_TABLES_LOCALES) }.toSet())
        v43.forEach { (table, entite) -> assertEquals(entite, v44[table], "table $table modifiée : le serveur attend le schéma 43") }
        // La migration crée les tables locales exactement comme Room (même SQL que 44.json).
        val attendu = schema(44)["entities"]!!.jsonArray.map { it.jsonObject }
                .filter { it["tableName"]!!.jsonPrimitive.content.startsWith("SYNC_") }
                .flatMap { e ->
                    val t = e["tableName"]!!.jsonPrimitive.content
                    listOf(e["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", t)) +
                            e["indices"]?.jsonArray.orEmpty().map { it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", t) }
                }
        assertEquals(attendu.toSet(), SuiviSynchronisation.SQL_TABLES_LOCALES.toSet())
    }
}
