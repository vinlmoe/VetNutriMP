package fr.vetbrain.vetnutri_mp.Sync

import androidx.room.Room
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.DataBase.RoomSyncLocalStore
import fr.vetbrain.vetnutri_mp.DataBase.SuiviSynchronisation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Base Room en mémoire avec le suivi de synchronisation, et accès SQL bruts pour les tests
 * (insertions avec valeurs par défaut des colonnes NOT NULL : les triggers voient des écritures
 * ordinaires, comme celles des DAO).
 */
class BaseDeTest : AutoCloseable {
    val db: AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .addCallback(SuiviSynchronisation.callback)
            .build()
    val store = RoomSyncLocalStore(db)

    override fun close() = db.close()

    /**
     * Annule [scope], attend que ses tâches soient finies, puis ferme la base. Fermer pendant qu'un
     * passage de synchronisation prépare encore une requête fait planter SQLite (SIGSEGV), et avec
     * lui toute la JVM des tests.
     */
    fun fermerApres(scope: CoroutineScope) {
        runBlocking { withTimeout(10_000) { scope.coroutineContext.job.cancelAndJoin() } }
        close()
    }

    private suspend fun colonnes(table: String): List<Triple<String, String, Boolean>> = db.useReaderConnection { c ->
        c.usePrepared("PRAGMA table_info(`$table`)") { s ->
            val l = mutableListOf<Triple<String, String, Boolean>>()
            while (s.step()) l += Triple(s.getText(1), s.getText(2), s.getLong(3) == 1L)
            l
        }
    }

    suspend fun inserer(table: String, vararg valeurs: Pair<String, Any?>) {
        val donnees = LinkedHashMap<String, Any?>()
        for ((nom, type, nonNul) in colonnes(table)) {
            if (nom == "id" && table == "ESPECES_ALIMENTS") continue
            if (nonNul) donnees[nom] = if (type.contains("INT") || type.contains("REAL")) 0L else ""
        }
        valeurs.forEach { donnees[it.first] = it.second }
        executer(
                "INSERT INTO `$table` (" + donnees.keys.joinToString(", ") { "`$it`" } + ") VALUES (" +
                        donnees.keys.joinToString(", ") { "?" } + ")",
                donnees.values.toList()
        )
    }

    suspend fun executer(sql: String, valeurs: List<Any?> = emptyList()) {
        db.useWriterConnection { t ->
            t.usePrepared(sql) { s ->
                valeurs.forEachIndexed { i, v ->
                    when (v) {
                        null -> s.bindNull(i + 1)
                        is Long -> s.bindLong(i + 1, v)
                        is Int -> s.bindLong(i + 1, v.toLong())
                        is Double -> s.bindDouble(i + 1, v)
                        is Boolean -> s.bindLong(i + 1, if (v) 1 else 0)
                        else -> s.bindText(i + 1, v.toString())
                    }
                }
                s.step()
            }
        }
    }

    suspend fun lignes(sql: String, vararg valeurs: Any?): List<Map<String, Any?>> = db.useReaderConnection { c ->
        c.usePrepared(sql) { s ->
            valeurs.forEachIndexed { i, v ->
                when (v) {
                    null -> s.bindNull(i + 1)
                    is Long -> s.bindLong(i + 1, v)
                    is Int -> s.bindLong(i + 1, v.toLong())
                    else -> s.bindText(i + 1, v.toString())
                }
            }
            val l = mutableListOf<Map<String, Any?>>()
            while (s.step()) {
                l += (0 until s.getColumnCount()).associate { i ->
                    s.getColumnName(i) to when (s.getColumnType(i)) {
                        SQLITE_DATA_NULL -> null
                        SQLITE_DATA_INTEGER -> s.getLong(i)
                        SQLITE_DATA_FLOAT -> s.getDouble(i)
                        else -> s.getText(i)
                    }
                }
            }
            l
        }
    }

    suspend fun valeur(sql: String, vararg valeurs: Any?): Any? = lignes(sql, *valeurs).firstOrNull()?.values?.firstOrNull()

    suspend fun attente(): List<Pair<String, String>> =
            lignes("SELECT tableName, rowKey, op FROM SYNC_PENDING ORDER BY tableName, rowKey")
                    .map { "${it["tableName"]} ${it["op"]}" to it["rowKey"] as String }

    suspend fun activerSuivi() = executer("UPDATE SYNC_STATE SET trackingEnabled = 1 WHERE id = 1")

    // --- Données d'exemple ---

    suspend fun aliment(uuid: String, nom: String, calcium: Double = 1.0, date: String = "2026-01-01") {
        inserer("FOOD", "uuid" to uuid, "nameDef" to nom, "name" to nom, "version" to 1L, "lastUpdateDate" to date)
        inserer("NUTRIENT_VALUES", "refAliment" to uuid, "nutrientLabel" to "Calcium", "value" to calcium)
        inserer("NUTRIENT_VALUES", "refAliment" to uuid, "nutrientLabel" to "Énergie", "value" to 350.0)
    }

    suspend fun animalAvecRation(animal: String, consultation: String, ration: String, aliment: String) {
        inserer("ANIMALS", "uuid" to animal, "nom" to "Rex")
        inserer("CONSULTATIONS", "uuid" to consultation, "idAnim" to animal, "weight" to 12.5, "referenceGeneraleId" to "ref-1")
        inserer("SUPPLEMENTAL_VARIABLES", "idConsult" to consultation, "variableKind" to 3L, "value" to 1.5)
        inserer("RATIONS", "uuid" to ration, "idConsult" to consultation, "name" to "Ration A")
        inserer("ALIMENTS", "uuid" to "$ration-l1", "refAlimUnif" to aliment, "refRation" to ration, "quantity" to 100.0)
    }
}
