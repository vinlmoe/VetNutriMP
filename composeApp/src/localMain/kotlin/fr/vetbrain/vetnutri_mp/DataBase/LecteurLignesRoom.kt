package fr.vetbrain.vetnutri_mp.DataBase

import androidx.room.RoomDatabase
import androidx.room.useReaderConnection
import androidx.sqlite.SQLITE_DATA_BLOB
import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.SQLITE_DATA_TEXT
import androidx.sqlite.SQLiteStatement
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import kotlinx.coroutines.withContext

/**
 * Lecture générique des lignes d'une table Room, sans passer par les DAO ni les entités : chaque
 * ligne devient une map colonne → valeur typée selon le type SQLite stocké (INTEGER → [Long],
 * REAL → [Double], TEXT → [String], NULL → null).
 *
 * Les colonnes suivent l'ordre de la table (celui du schéma Room) et les lignes l'ordre de la clé
 * primaire (puis `rowid` pour départager), ce qui rend la lecture déterministe.
 *
 * N'utilise que des API communes de Room / androidx.sqlite : utilisable tel quel par un futur
 * module de synchronisation.
 */
class LecteurLignesRoom(private val database: RoomDatabase) {

    /** Colonne d'une table : nom, et rang dans la clé primaire (0 = hors clé). */
    data class Colonne(val nom: String, val rangClePrimaire: Int)

    /** Colonnes de [table], dans l'ordre de la table. Liste vide si la table n'existe pas. */
    suspend fun columns(table: String): List<Colonne> = withContext(AppDispatchers.IO) {
        val nom = nomValide(table)
        database.useReaderConnection { connection ->
            connection.usePrepared("PRAGMA table_info(\"$nom\")") { stmt ->
                // table_info : cid, name, type, notnull, dflt_value, pk
                val colonnes = mutableListOf<Pair<Long, Colonne>>()
                while (stmt.step()) {
                    colonnes += stmt.getLong(0) to Colonne(stmt.getText(1), stmt.getLong(5).toInt())
                }
                colonnes.sortedBy { it.first }.map { it.second }
            }
        }
    }

    /**
     * Parcourt les lignes de [table] sans les garder toutes en mémoire. [action] est appelée sur le
     * dispatcher IO, connexion de lecture ouverte : elle ne doit pas relancer de requête Room.
     */
    suspend fun forEachRow(table: String, action: (Map<String, Any?>) -> Unit) {
        val colonnes = columns(table)
        require(colonnes.isNotEmpty()) { "Table inconnue : $table" }
        val nom = nomValide(table)
        val cle = colonnes.filter { it.rangClePrimaire > 0 }.sortedBy { it.rangClePrimaire }
            .map { "\"${it.nom}\"" }
        val ordre = (cle + "rowid").joinToString(", ")
        val selection = colonnes.joinToString(", ") { "\"${it.nom}\"" }
        withContext(AppDispatchers.IO) {
            database.useReaderConnection { connection ->
                connection.usePrepared("SELECT $selection FROM \"$nom\" ORDER BY $ordre") { stmt ->
                    while (stmt.step()) {
                        val ligne = LinkedHashMap<String, Any?>(colonnes.size * 2)
                        colonnes.forEachIndexed { i, colonne -> ligne[colonne.nom] = valeur(stmt, i, nom, colonne.nom) }
                        action(ligne)
                    }
                }
            }
        }
    }

    /** Toutes les lignes de [table] (voir [forEachRow] pour une grande table). */
    suspend fun readRows(table: String): List<Map<String, Any?>> {
        val lignes = mutableListOf<Map<String, Any?>>()
        forEachRow(table) { lignes += it }
        return lignes
    }

    /** Nombre de lignes de [table]. */
    suspend fun count(table: String): Long = withContext(AppDispatchers.IO) {
        val nom = nomValide(table)
        database.useReaderConnection { connection ->
            connection.usePrepared("SELECT COUNT(*) FROM \"$nom\"") { stmt ->
                stmt.step()
                stmt.getLong(0)
            }
        }
    }

    private fun valeur(stmt: SQLiteStatement, index: Int, table: String, colonne: String): Any? =
        when (val type = stmt.getColumnType(index)) {
            SQLITE_DATA_INTEGER -> stmt.getLong(index)
            SQLITE_DATA_FLOAT -> stmt.getDouble(index)
            SQLITE_DATA_TEXT -> stmt.getText(index)
            SQLITE_DATA_NULL -> null
            SQLITE_DATA_BLOB -> error("Colonne BLOB non prise en charge : $table.$colonne")
            else -> error("Type SQLite inattendu ($type) : $table.$colonne")
        }

    private companion object {
        private val NOM_TABLE = Regex("[A-Za-z_][A-Za-z0-9_]*")

        /** Le nom est inséré dans la requête : seuls les identifiants simples sont acceptés. */
        fun nomValide(table: String): String {
            require(NOM_TABLE.matches(table)) { "Nom de table invalide : $table" }
            return table
        }
    }
}
