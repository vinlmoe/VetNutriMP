package fr.vetbrain.vetnutri_mp.DataBase

import androidx.room.PooledConnection
import androidx.room.RoomDatabase
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import androidx.sqlite.SQLITE_DATA_BLOB
import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.SQLITE_DATA_TEXT
import androidx.sqlite.SQLiteStatement
import fr.vetbrain.vetnutri_mp.Sync.CleSync
import fr.vetbrain.vetnutri_mp.Sync.ConflitSync
import fr.vetbrain.vetnutri_mp.Sync.EcritureLocale
import fr.vetbrain.vetnutri_mp.Sync.EtatSyncLocal
import fr.vetbrain.vetnutri_mp.Sync.MetaLigne
import fr.vetbrain.vetnutri_mp.Sync.ModificationLocale
import fr.vetbrain.vetnutri_mp.Sync.OperationSync
import fr.vetbrain.vetnutri_mp.Sync.RecueEnInstance
import fr.vetbrain.vetnutri_mp.Sync.SyncLocalStore
import fr.vetbrain.vetnutri_mp.Sync.TableSync
import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.TimeStamp
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Accès de la synchronisation à la base Room, en SQL générique (aucun DAO) : lecture et écriture
 * des lignes des tables synchronisées au format de l'API, suivi local (SYNC_*).
 *
 * Les écritures reçues passent par [appliquer] : une transaction IMMEDIATE dans laquelle
 * `SYNC_STATE.applyingRemote` est levé (les triggers ne notent rien) puis baissé ; une erreur
 * annule tout, drapeau compris. Une mise à jour se fait par `INSERT … ON CONFLICT DO UPDATE` et
 * jamais par `INSERT OR REPLACE`, qui supprimerait la ligne et ses enfants (cascade).
 */
class RoomSyncLocalStore(private val database: RoomDatabase) : SyncLocalStore {

    /** Colonne d'une table : nom, affinité SQLite déclarée, rang dans la clé primaire. */
    private data class Colonne(val nom: String, val type: String, val rangCle: Int) {
        val entiere: Boolean get() = type.uppercase().contains("INT")
        val reelle: Boolean get() = type.uppercase().let { it.contains("REAL") || it.contains("FLOA") || it.contains("DOUB") }
    }

    private val colonnesParTable = HashMap<String, List<Colonne>>()

    private suspend fun colonnes(connection: PooledConnection, table: String): List<Colonne> {
        colonnesParTable[table]?.let { return it }
        require(TablesSynchronisees.estSynchronisee(table) || table.startsWith(TablesSynchronisees.PREFIXE_TABLES_LOCALES)) {
            "Table non synchronisée : $table"
        }
        val lues = connection.usePrepared("PRAGMA table_info(`$table`)") { stmt ->
            val liste = mutableListOf<Pair<Long, Colonne>>()
            while (stmt.step()) liste += stmt.getLong(0) to Colonne(stmt.getText(1), stmt.getText(2), stmt.getLong(5).toInt())
            liste.sortedBy { it.first }.map { it.second }
        }
        require(lues.isNotEmpty()) { "Table absente : $table" }
        colonnesParTable[table] = lues
        return lues
    }

    // --- État -----------------------------------------------------------------------------

    override suspend fun lireEtat(): EtatSyncLocal = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c -> lireEtat(c) }
    }

    private suspend fun lireEtat(c: PooledConnection): EtatSyncLocal =
            c.usePrepared(
                    "SELECT serverUrl, accountId, accountEmail, accountName, workspaceId, workspaceName, workspaceType, " +
                            "workspaceRole, trackingEnabled, initialUploadDone, lastRevision, catalogVersion, catalogSha256, " +
                            "catalogForceReload, visibleFingerprint, lastSyncAt, lastError FROM SYNC_STATE WHERE id = 1"
            ) { s ->
                if (!s.step()) return@usePrepared EtatSyncLocal()
                EtatSyncLocal(
                        serverUrl = s.texte(0), accountId = s.texte(1), accountEmail = s.texte(2),
                        accountName = s.texte(3), workspaceId = s.texte(4), workspaceName = s.texte(5),
                        workspaceType = s.texte(6), workspaceRole = s.texte(7),
                        trackingEnabled = s.getLong(8) == 1L, initialUploadDone = s.getLong(9) == 1L,
                        lastRevision = s.getLong(10), catalogVersion = if (s.isNull(11)) null else s.getLong(11).toInt(),
                        catalogSha256 = s.texte(12), catalogForceReload = s.getLong(13) == 1L,
                        visibleFingerprint = s.texte(14), lastSyncAt = if (s.isNull(15)) null else s.getLong(15),
                        lastError = s.texte(16)
                )
            }

    override suspend fun modifierEtat(transformation: (EtatSyncLocal) -> EtatSyncLocal): EtatSyncLocal =
            withContext(AppDispatchers.IO) {
                database.useWriterConnection { t ->
                    t.immediateTransaction {
                        execute(SuiviSynchronisation.SQL_ETAT_INITIAL)
                        val nouvel = transformation(lireEtat(this))
                        usePrepared(
                                "UPDATE SYNC_STATE SET serverUrl = ?, accountId = ?, accountEmail = ?, accountName = ?, " +
                                        "workspaceId = ?, workspaceName = ?, workspaceType = ?, workspaceRole = ?, " +
                                        "trackingEnabled = ?, initialUploadDone = ?, lastRevision = ?, catalogVersion = ?, " +
                                        "catalogSha256 = ?, catalogForceReload = ?, visibleFingerprint = ?, lastSyncAt = ?, " +
                                        "lastError = ?, applyingRemote = 0 WHERE id = 1"
                        ) { s ->
                            lier(s, listOf(
                                    nouvel.serverUrl, nouvel.accountId, nouvel.accountEmail, nouvel.accountName,
                                    nouvel.workspaceId, nouvel.workspaceName, nouvel.workspaceType, nouvel.workspaceRole,
                                    if (nouvel.trackingEnabled) 1L else 0L, if (nouvel.initialUploadDone) 1L else 0L,
                                    nouvel.lastRevision, nouvel.catalogVersion?.toLong(), nouvel.catalogSha256,
                                    if (nouvel.catalogForceReload) 1L else 0L, nouvel.visibleFingerprint,
                                    nouvel.lastSyncAt, nouvel.lastError
                            ))
                            s.step()
                        }
                        nouvel
                    }
                }
            }

    // --- Modifications en attente ----------------------------------------------------------

    override suspend fun attente(inclureBloquees: Boolean): List<ModificationLocale> = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c ->
            c.usePrepared(
                    "SELECT tableName, rowKey, op, changedAt, blockedCode, blockedMessage, attempts FROM SYNC_PENDING" +
                            (if (inclureBloquees) "" else " WHERE blockedCode IS NULL") + " ORDER BY changedAt, tableName, rowKey"
            ) { s ->
                val liste = mutableListOf<ModificationLocale>()
                while (s.step()) liste += modification(s)
                liste
            }
        }
    }

    private fun modification(s: SQLiteStatement) = ModificationLocale(
            table = s.getText(0), cle = s.getText(1), op = s.getText(2), changedAt = s.getLong(3),
            blockedCode = s.texte(4), blockedMessage = s.texte(5), attempts = s.getLong(6).toInt()
    )

    override suspend fun compterAttente(): Pair<Int, Int> = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c ->
            c.usePrepared(
                    "SELECT COUNT(*), COALESCE(SUM(CASE WHEN blockedCode IS NULL THEN 0 ELSE 1 END), 0) FROM SYNC_PENDING"
            ) { s -> s.step(); (s.getLong(0) - s.getLong(1)).toInt() to s.getLong(1).toInt() }
        }
    }

    override suspend fun bloquerSiInchangee(modification: ModificationLocale, code: String, message: String): Boolean =
            ecrireSimple(
                    "UPDATE SYNC_PENDING SET blockedCode = ?, blockedMessage = ?, attempts = attempts + 1 " +
                            "WHERE tableName = ? AND rowKey = ? AND changedAt = ? AND op = ?",
                    listOf(code, message, modification.table, modification.cle, modification.changedAt, modification.op)
            ) > 0

    override suspend fun debloquerTout(): Int = ecrireSimple(
            "UPDATE SYNC_PENDING SET blockedCode = NULL, blockedMessage = NULL WHERE blockedCode IS NOT NULL", emptyList()
    )

    override suspend fun retirerAttenteSiInchangee(modification: ModificationLocale): Boolean = ecrireSimple(
            "DELETE FROM SYNC_PENDING WHERE tableName = ? AND rowKey = ? AND changedAt = ? AND op = ?",
            listOf(modification.table, modification.cle, modification.changedAt, modification.op)
    ) > 0

    private suspend fun ecrireSimple(sql: String, valeurs: List<Any?>): Int = withContext(AppDispatchers.IO) {
        database.useWriterConnection { t ->
            t.immediateTransaction {
                usePrepared(sql) { s -> lier(s, valeurs); s.step() }
                changements(this)
            }
        }
    }

    override suspend fun nettoyerAttentePartagee(): Int = withContext(AppDispatchers.IO) {
        database.useWriterConnection { t ->
            t.immediateTransaction {
                var total = 0
                for (table in TablesSynchronisees.tables) {
                    val condition = conditionRacine(table, PORTEES_LECTURE_SEULE) ?: continue
                    execute("DELETE FROM SYNC_PENDING WHERE tableName = '${table.nom}' AND $condition")
                    total += changements(this)
                }
                total
            }
        }
    }

    /**
     * Condition SQL sur `SYNC_PENDING.rowKey` : la ligne (table du catalogue) appartient à une fiche
     * racine dont la méta a l'une des [portees]. Null pour une table de données d'espace.
     */
    private fun conditionRacine(table: TableSync, portees: String): String? {
        val racine = TablesSynchronisees.racineCatalogue(table.nom) ?: return null
        val metas = "(SELECT rowKey FROM SYNC_ROW_META WHERE tableName = '${racine.nom}' AND scope IN $portees)"
        val parent = table.parent
        return when {
            parent == null -> "rowKey IN $metas"
            parent.colonne in table.cle ->
                "json_array(json_extract(rowKey, '$[${table.cle.indexOf(parent.colonne)}]')) IN $metas"
            else -> "rowKey IN (SELECT json_array(" + table.cle.joinToString(", ") { "T.`$it`" } +
                    ") FROM `${table.nom}` T WHERE json_array(T.`${parent.colonne}`) IN $metas)"
        }
    }

    override suspend fun marquerToutEnAttente(): Int = withContext(AppDispatchers.IO) {
        database.useWriterConnection { t ->
            t.immediateTransaction {
                var total = 0
                val maintenant = TimeStamp()
                // Ordre topologique : un parent est classé (ancien espace ou non) avant ses enfants.
                for (table in TablesSynchronisees.tables) {
                    val cle = cleSql(table)
                    val racine = TablesSynchronisees.racineCatalogue(table.nom)
                    val parent = table.parent
                    if (racine == null && parent != null) {
                        // Ligne rattachée à une ligne d'un ancien espace (consultation créée hors
                        // association pour un animal de cet espace…) : elle en fait partie.
                        execute(
                                "INSERT OR IGNORE INTO SYNC_ROW_META (tableName, rowKey, scope, workspaceId) " +
                                        "SELECT '${table.nom}', $cle, M.scope, M.workspaceId FROM `${table.nom}` T " +
                                        "JOIN SYNC_ROW_META M ON M.tableName = '${parent.table}' " +
                                        "AND M.rowKey = json_array(T.`${parent.colonne}`) AND M.scope IN $PORTEES_ANCIENNES"
                        )
                    }
                    val filtre = when {
                        racine == null -> " WHERE $cle NOT IN (SELECT rowKey FROM SYNC_ROW_META " +
                                "WHERE tableName = '${table.nom}' AND scope IN $PORTEES_ANCIENNES)"
                        racine.nom == table.nom -> " WHERE $cle NOT IN (SELECT rowKey FROM SYNC_ROW_META " +
                                "WHERE tableName = '${table.nom}' AND scope IN $PORTEES_HORS_ESPACE)"
                        else -> " WHERE json_array(T.`${parent!!.colonne}`) NOT IN (SELECT rowKey FROM SYNC_ROW_META " +
                                "WHERE tableName = '${racine.nom}' AND scope IN $PORTEES_HORS_ESPACE)"
                    }
                    usePrepared(
                            "INSERT OR IGNORE INTO SYNC_PENDING (tableName, rowKey, op, changedAt, blockedCode, blockedMessage, attempts) " +
                                    "SELECT '${table.nom}', $cle, 'upsert', ?, NULL, NULL, 0 FROM `${table.nom}` T$filtre"
                    ) { s -> s.bindLong(1, maintenant); s.step() }
                    total += changements(this)
                }
                total
            }
        }
    }

    override suspend fun nettoyerAttenteOrpheline(): Int = withContext(AppDispatchers.IO) {
        database.useWriterConnection { t ->
            t.immediateTransaction {
                var total = 0
                // Ligne en attente dont la ligne parente n'existe plus sur l'appareil (reste d'une
                // ration ou d'une fiche supprimée sans cascade) : invisible dans l'application, et le
                // serveur la refuserait à chaque passage (`parent_missing`). Elle est retirée.
                for (table in TablesSynchronisees.tables) {
                    val parent = table.parent ?: continue
                    val cleParent = TablesSynchronisees.requise(parent.table).cle.singleOrNull() ?: continue
                    val cle = "json_array(" + table.cle.joinToString(", ") { "`$it`" } + ")"
                    execute(
                            "DELETE FROM `${table.nom}` WHERE $cle IN (SELECT rowKey FROM SYNC_PENDING " +
                                    "WHERE tableName = '${table.nom}' AND op = 'upsert') " +
                                    "AND `${parent.colonne}` NOT IN (SELECT `$cleParent` FROM `${parent.table}`)"
                    )
                    val retirees = changements(this)
                    total += retirees
                    if (retirees > 0) {
                        AppLog.w("SyncStore", "$retirees ligne(s) orpheline(s) de ${table.nom} retirée(s) : " +
                                "ligne parente absente de ${parent.table}.")
                    }
                }
                for (table in TablesSynchronisees.tables) {
                    val absente = "tableName = '${table.nom}' AND op = 'upsert' AND rowKey NOT IN " +
                            "(SELECT ${cleSql(table)} FROM `${table.nom}` T)"
                    // Connue du serveur : la ligne disparue y sera supprimée.
                    execute(
                            "UPDATE SYNC_PENDING SET op = 'delete', blockedCode = NULL, blockedMessage = NULL WHERE $absente " +
                                    "AND rowKey IN (SELECT rowKey FROM SYNC_ROW_META WHERE tableName = '${table.nom}' " +
                                    "AND scope = 'workspace' AND rowVersion IS NOT NULL)"
                    )
                    total += changements(this)
                    execute("DELETE FROM SYNC_PENDING WHERE $absente")
                    total += changements(this)
                }
                total
            }
        }
    }

    override suspend fun reprendreAncienEspace(espace: String): Int = withContext(AppDispatchers.IO) {
        database.useWriterConnection { t ->
            t.immediateTransaction {
                // Jamais envoyées : redeviennent de simples lignes de l'appareil (envoyées comme créations).
                usePrepared(
                        "DELETE FROM SYNC_ROW_META WHERE scope = '${TablesSynchronisees.PORTEE_ANCIEN_ESPACE}' " +
                                "AND workspaceId = ? AND rowVersion IS NULL"
                ) { s -> s.bindText(1, espace); s.step() }
                var total = changements(this)
                for ((ancienne, portee) in listOf(
                        TablesSynchronisees.PORTEE_ANCIEN_ESPACE to TablesSynchronisees.PORTEE_ESPACE,
                        TablesSynchronisees.PORTEE_ANCIEN_GROUPE to TablesSynchronisees.PORTEE_GROUPE
                )) {
                    usePrepared("UPDATE SYNC_ROW_META SET scope = ?, workspaceId = NULL WHERE scope = ? AND workspaceId = ?") { s ->
                        s.bindText(1, portee); s.bindText(2, ancienne); s.bindText(3, espace); s.step()
                    }
                    total += changements(this)
                }
                total
            }
        }
    }

    override suspend fun compterDonneesAnciensEspaces(): Int = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c ->
            var total = 0
            for (table in TablesSynchronisees.tables) {
                total += c.usePrepared(
                        "SELECT COUNT(*) FROM `${table.nom}` T WHERE ${cleSql(table)} IN (SELECT rowKey FROM SYNC_ROW_META " +
                                "WHERE tableName = '${table.nom}' AND scope IN $PORTEES_ANCIENNES)"
                ) { s -> s.step(); s.getLong(0).toInt() }
            }
            total
        }
    }

    override suspend fun supprimerDonneesAnciensEspaces(): Int {
        val cles = withContext(AppDispatchers.IO) {
            database.useReaderConnection { c ->
                TablesSynchronisees.tables.reversed().flatMap { table ->
                    c.usePrepared(
                            "SELECT rowKey FROM SYNC_ROW_META WHERE tableName = '${table.nom}' AND scope IN $PORTEES_ANCIENNES"
                    ) { s ->
                        val liste = mutableListOf<Pair<String, String>>()
                        while (s.step()) liste += table.nom to s.getText(0)
                        liste
                    }
                }
            }
        }
        return appliquer {
            var supprimees = 0
            for ((table, cle) in cles) {
                val def = TablesSynchronisees.requise(table)
                val ligne = lire(table, cle)
                if (ligne == null) {
                    supprimerMeta(table, cle)
                    continue
                }
                // Fiche encore citée par une donnée de l'appareil : gardée.
                val id = if (def.catalogue && def.parent == null) CleSync.valeurs(cle).singleOrNull()?.toString() else null
                if (id != null && estCitee(table, id)) continue
                try {
                    essayer { supprimer(table, cle) }
                    supprimerMeta(table, cle)
                    supprimees++
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.w("RoomSyncLocalStore", "Ligne d'un ancien espace gardée ($table) : ${e.message}")
                }
            }
            supprimees
        }
    }

    override suspend fun compterRecuesEnInstance(): Int = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c -> c.usePrepared("SELECT COUNT(*) FROM SYNC_INBOX") { s -> s.step(); s.getLong(0).toInt() } }
    }

    // --- Lectures --------------------------------------------------------------------------

    override suspend fun lireLigne(table: String, cle: String): JsonObject? = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c -> lire(c, table, cle) }
    }

    override suspend fun lireEnfants(table: String, colonne: String, valeur: String): List<JsonObject> =
            withContext(AppDispatchers.IO) { database.useReaderConnection { c -> lireOu(c, table, colonne, valeur) } }

    override suspend fun meta(table: String, cle: String): MetaLigne? = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c -> lireMeta(c, table, cle) }
    }

    override suspend fun metas(portee: String, table: String): List<MetaLigne> = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c ->
            c.usePrepared("$SELECT_META WHERE scope = ? AND tableName = ?") { s ->
                s.bindText(1, portee); s.bindText(2, table)
                val liste = mutableListOf<MetaLigne>()
                while (s.step()) liste += meta(s)
                liste
            }
        }
    }

    override suspend fun conflits(): List<ConflitSync> = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c ->
            c.usePrepared(
                    "SELECT id, tableName, rowKey, kind, kept, discardedRowJson, discardedDeleted, detail, createdAt, seen " +
                            "FROM SYNC_CONFLICTS ORDER BY createdAt DESC, id DESC"
            ) { s ->
                val liste = mutableListOf<ConflitSync>()
                while (s.step()) liste += ConflitSync(
                        s.getLong(0), s.getText(1), s.getText(2), s.getText(3), s.getText(4), s.texte(5),
                        s.getLong(6) == 1L, s.texte(7), s.getLong(8), s.getLong(9) == 1L
                )
                liste
            }
        }
    }

    override suspend fun compterLignes(table: String): Int = withContext(AppDispatchers.IO) {
        TablesSynchronisees.requise(table)
        database.useReaderConnection { c -> c.usePrepared("SELECT COUNT(*) FROM `$table`") { s -> s.step(); s.getLong(0).toInt() } }
    }

    override suspend fun marquerConflitsVus() {
        ecrireSimple("UPDATE SYNC_CONFLICTS SET seen = 1 WHERE seen = 0", emptyList())
    }

    override suspend fun estCitee(table: String, uuid: String): Boolean = withContext(AppDispatchers.IO) {
        database.useReaderConnection { c -> estCitee(c, table, uuid) }
    }

    private suspend fun estCitee(c: PooledConnection, table: String, uuid: String): Boolean {
        val requetes = when (table) {
            "FOOD" -> listOf(
                    "SELECT 1 FROM ALIMENTS WHERE refAlimUnif = ? LIMIT 1",
                    "SELECT 1 FROM ALIMENTS_RECETTES WHERE refAlimUnif = ? LIMIT 1"
            )
            "REFERENCE_EV" -> listOf(
                    "SELECT 1 FROM CONSULTATIONS WHERE referenceGeneraleId = ? LIMIT 1",
                    "SELECT 1 FROM CONSULTATIONS WHERE instr(referencesMaladiesJson, ?) > 0 LIMIT 1",
                    "SELECT 1 FROM CONSULTATIONS WHERE instr(herdParamsJson, ?) > 0 LIMIT 1"
            )
            "EQUATIONS" -> listOf("SELECT 1 FROM REFERENCE_EV_EQUATIONS WHERE equationId = ? LIMIT 1")
            "BIBLIO_REFS" -> listOf(
                    "SELECT 1 FROM EQUATIONS WHERE bibRef = ? LIMIT 1",
                    "SELECT 1 FROM ALIMENT_BIBLIO_REFS WHERE biblioRefUuid = ? LIMIT 1",
                    "SELECT 1 FROM REFERENCE_EV_NUTRIENTS WHERE biblioRefId = ? LIMIT 1"
            )
            "CUSTOM_NUTRIENTS" -> listOf("SELECT 1 FROM NUTRIENT_VALUES WHERE nutrientLabel = ? LIMIT 1")
            else -> emptyList()
        }
        return requetes.any { sql -> c.usePrepared(sql) { s -> s.bindText(1, uuid); s.step() } }
    }

    // --- Application des changements -------------------------------------------------------

    override suspend fun <R> appliquer(bloc: suspend EcritureLocale.() -> R): R = withContext(AppDispatchers.IO) {
        database.useWriterConnection { t ->
            t.immediateTransaction {
                execute(SuiviSynchronisation.SQL_ETAT_INITIAL)
                execute("UPDATE SYNC_STATE SET applyingRemote = 1 WHERE id = 1")
                val resultat = Ecriture(this).bloc()
                execute("UPDATE SYNC_STATE SET applyingRemote = 0 WHERE id = 1")
                resultat
            }
        }
    }

    override fun changementsAttente(): Flow<Unit> =
            database.invalidationTracker.createFlow("SYNC_PENDING", emitInitialState = false).map { }

    override suspend fun reinitialiser(garderServeur: Boolean) = withContext(AppDispatchers.IO) {
        database.useWriterConnection { t ->
            t.immediateTransaction {
                execute(SuiviSynchronisation.SQL_ETAT_INITIAL)
                val ancien = lireEtat(this).workspaceId
                if (ancien != null) {
                    // Lignes de l'appareil pas encore envoyées : elles appartiennent à l'espace quitté.
                    for (table in TablesSynchronisees.tables) {
                        val horsEspace = conditionRacine(table, PORTEES_LECTURE_SEULE)?.let { " AND NOT ($it)" }.orEmpty()
                        usePrepared(
                                "INSERT OR IGNORE INTO SYNC_ROW_META (tableName, rowKey, scope, workspaceId) " +
                                        "SELECT tableName, rowKey, '${TablesSynchronisees.PORTEE_ANCIEN_ESPACE}', ? FROM SYNC_PENDING " +
                                        "WHERE tableName = '${table.nom}' AND op = 'upsert'$horsEspace"
                        ) { s -> s.bindText(1, ancien); s.step() }
                    }
                    for ((portee, ancienne) in listOf(
                            TablesSynchronisees.PORTEE_ESPACE to TablesSynchronisees.PORTEE_ANCIEN_ESPACE,
                            TablesSynchronisees.PORTEE_GROUPE to TablesSynchronisees.PORTEE_ANCIEN_GROUPE
                    )) {
                        usePrepared("UPDATE SYNC_ROW_META SET scope = ?, workspaceId = ? WHERE scope = ?") { s ->
                            s.bindText(1, ancienne); s.bindText(2, ancien); s.bindText(3, portee); s.step()
                        }
                    }
                }
                execute("DELETE FROM SYNC_PENDING")
                execute("DELETE FROM SYNC_INBOX")
                execute(
                        "UPDATE SYNC_STATE SET accountId = NULL, accountEmail = NULL, accountName = NULL, " +
                                "workspaceId = NULL, workspaceName = NULL, workspaceType = NULL, workspaceRole = NULL, " +
                                "trackingEnabled = 0, applyingRemote = 0, initialUploadDone = 0, lastRevision = 0, " +
                                "visibleFingerprint = NULL, lastError = NULL" +
                                (if (garderServeur) "" else ", serverUrl = NULL") + " WHERE id = 1"
                )
            }
        }
    }

    private inner class Ecriture(private val c: PooledConnection) : EcritureLocale {

        override suspend fun lire(table: String, cle: String): JsonObject? = lire(c, table, cle)

        override suspend fun lireEnfants(table: String, colonne: String, valeur: String): List<JsonObject> =
                lireOu(c, table, colonne, valeur)

        override suspend fun ecrire(table: String, ligne: JsonObject): String {
            val def = TablesSynchronisees.requise(table)
            val cols = colonnes(c, table)
            val valeurs = LinkedHashMap<String, Any?>()
            for (col in cols) {
                if (col.nom in def.colonnesIgnorees) continue
                if (!ligne.containsKey(col.nom)) continue
                valeurs[col.nom] = versLocal(ligne[col.nom], col)
            }
            val cleValeurs = def.cle.map { nom ->
                require(valeurs.containsKey(nom)) { "Colonne de clé absente : $table.$nom" }
                valeurs[nom]
            }
            val noms = valeurs.keys.toList()
            val listeCols = noms.joinToString(", ") { "`$it`" }
            val marques = noms.joinToString(", ") { "?" }
            if (def.colonnesIgnorees.isNotEmpty()) {
                // Clé naturelle sans index unique (ESPECES_ALIMENTS) : la ligne est remplacée.
                supprimerParCle(table, def, cleValeurs)
                c.usePrepared("INSERT INTO `$table` ($listeCols) VALUES ($marques)") { s ->
                    lier(s, noms.map { valeurs[it] }); s.step()
                }
            } else {
                val pk = cols.filter { it.rangCle > 0 }.sortedBy { it.rangCle }.map { it.nom }
                val autres = noms.filter { it !in pk }
                val miseAJour = if (autres.isEmpty()) "DO NOTHING"
                else "DO UPDATE SET " + autres.joinToString(", ") { "`$it` = excluded.`$it`" }
                c.usePrepared(
                        "INSERT INTO `$table` ($listeCols) VALUES ($marques) ON CONFLICT(" +
                                pk.joinToString(", ") { "`$it`" } + ") $miseAJour"
                ) { s -> lier(s, noms.map { valeurs[it] }); s.step() }
            }
            return CleSync.texte(cleValeurs)
        }

        private suspend fun supprimerParCle(table: String, def: TableSync, valeurs: List<Any?>): Int {
            c.usePrepared(
                    "DELETE FROM `$table` WHERE " + def.cle.joinToString(" AND ") { "`$it` = ?" }
            ) { s -> lier(s, valeurs); s.step() }
            return changements(c)
        }

        override suspend fun supprimer(table: String, cle: String): Boolean =
                supprimerParCle(table, TablesSynchronisees.requise(table), CleSync.valeurs(cle)) > 0

        override suspend fun supprimerOu(table: String, colonne: String, valeur: String): Int {
            colonnes(c, table).first { it.nom == colonne }
            c.usePrepared("DELETE FROM `$table` WHERE `$colonne` = ?") { s -> s.bindText(1, valeur); s.step() }
            return changements(c)
        }

        override suspend fun remplacerReference(
                table: String,
                colonne: String,
                ancienne: String,
                nouvelle: String,
                dansTexte: Boolean
        ): List<String> {
            val def = TablesSynchronisees.requise(table)
            colonnes(c, table).first { it.nom == colonne }
            val condition = if (dansTexte) "instr(`$colonne`, ?) > 0" else "`$colonne` = ?"
            val cles = c.usePrepared(
                    "SELECT json_array(" + def.cle.joinToString(", ") { "`$it`" } + ") FROM `$table` WHERE $condition"
            ) { s ->
                s.bindText(1, ancienne)
                val liste = mutableListOf<String>()
                while (s.step()) liste += s.getText(0)
                liste
            }
            if (cles.isEmpty()) return cles
            val affectation = if (dansTexte) "replace(`$colonne`, ?, ?)" else "?"
            c.usePrepared("UPDATE `$table` SET `$colonne` = $affectation WHERE $condition") { s ->
                if (dansTexte) {
                    s.bindText(1, ancienne); s.bindText(2, nouvelle); s.bindText(3, ancienne)
                } else {
                    s.bindText(1, nouvelle); s.bindText(2, ancienne)
                }
                s.step()
            }
            return cles
        }

        override suspend fun ecrireMeta(meta: MetaLigne) {
            c.usePrepared(
                    "INSERT INTO SYNC_ROW_META (tableName, rowKey, scope, rowVersion, serverVersion, deprecated, " +
                            "remplacePar, serverRowJson, workspaceId) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) " +
                            "ON CONFLICT(tableName, rowKey) DO UPDATE SET scope = excluded.scope, " +
                            "rowVersion = excluded.rowVersion, serverVersion = excluded.serverVersion, " +
                            "deprecated = excluded.deprecated, remplacePar = excluded.remplacePar, " +
                            "serverRowJson = excluded.serverRowJson, workspaceId = excluded.workspaceId"
            ) { s ->
                lier(s, listOf(
                        meta.table, meta.cle, meta.portee, meta.rowVersion, meta.serverVersion?.toLong(),
                        meta.deprecated?.let { if (it) 1L else 0L }, meta.remplacePar, meta.serverRowJson,
                        meta.workspaceId
                ))
                s.step()
            }
        }

        override suspend fun supprimerMeta(table: String, cle: String) {
            c.usePrepared("DELETE FROM SYNC_ROW_META WHERE tableName = ? AND rowKey = ?") { s ->
                s.bindText(1, table); s.bindText(2, cle); s.step()
            }
        }

        override suspend fun meta(table: String, cle: String): MetaLigne? = lireMeta(c, table, cle)

        override suspend fun marquerAttente(table: String, cle: String, op: String, changedAt: Long) {
            retirerAttente(table, cle)
            c.usePrepared(
                    "INSERT INTO SYNC_PENDING (tableName, rowKey, op, changedAt, blockedCode, blockedMessage, attempts) " +
                            "VALUES (?, ?, ?, ?, NULL, NULL, 0)"
            ) { s -> lier(s, listOf(table, cle, op, changedAt)); s.step() }
        }

        override suspend fun retirerAttente(table: String, cle: String) {
            c.usePrepared("DELETE FROM SYNC_PENDING WHERE tableName = ? AND rowKey = ?") { s ->
                s.bindText(1, table); s.bindText(2, cle); s.step()
            }
        }

        override suspend fun attente(table: String, cle: String): ModificationLocale? = c.usePrepared(
                "SELECT tableName, rowKey, op, changedAt, blockedCode, blockedMessage, attempts FROM SYNC_PENDING " +
                        "WHERE tableName = ? AND rowKey = ?"
        ) { s -> s.bindText(1, table); s.bindText(2, cle); if (s.step()) modification(s) else null }

        override suspend fun noterConflit(
                table: String,
                cle: String,
                type: String,
                gardee: String,
                ligneEcartee: JsonObject?,
                suppressionEcartee: Boolean,
                detail: String?
        ) {
            c.usePrepared(
                    "INSERT INTO SYNC_CONFLICTS (tableName, rowKey, kind, kept, discardedRowJson, discardedDeleted, " +
                            "detail, createdAt, seen) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)"
            ) { s ->
                lier(s, listOf(
                        table, cle, type, gardee, ligneEcartee?.toString(), if (suppressionEcartee) 1L else 0L,
                        detail, TimeStamp()
                ))
                s.step()
            }
        }

        override suspend fun <R> essayer(bloc: suspend EcritureLocale.() -> R): R {
            val nom = "sync_essai_${++profondeurEssai}"
            c.execute("SAVEPOINT $nom")
            try {
                val resultat = bloc()
                c.execute("RELEASE $nom")
                return resultat
            } catch (e: Throwable) {
                try {
                    c.execute("ROLLBACK TO $nom")
                    c.execute("RELEASE $nom")
                } catch (annulation: Exception) {
                    annulation.rethrowIfCancellation()
                    AppLog.w("RoomSyncLocalStore", "Point de reprise non annulé : ${annulation.message}")
                }
                throw e
            } finally {
                profondeurEssai--
            }
        }

        override suspend fun doublons(table: String, ligne: JsonObject): List<String> {
            val def = TablesSynchronisees.requise(table)
            val cols = colonnes(c, table).associateBy { it.nom }
            val propre = def.cle.map { versLocal(ligne[it], cols.getValue(it)) }
            val resultat = LinkedHashSet<String>()
            for (index in indexUniques(c, table)) {
                val valeurs = index.map { nom -> cols[nom]?.let { versLocal(ligne[nom], it) } }
                if (valeurs.any { it == null }) continue // NULL n'entre jamais en conflit
                c.usePrepared(
                        "SELECT ${cleSql(def)} FROM `$table` T WHERE " + index.joinToString(" AND ") { "T.`$it` = ?" } +
                                " AND NOT (" + def.cle.joinToString(" AND ") { "T.`$it` IS ?" } + ")"
                ) { s ->
                    lier(s, valeurs + propre)
                    while (s.step()) resultat += s.getText(0)
                }
            }
            return resultat.toList()
        }

        override suspend fun estCitee(table: String, uuid: String): Boolean = estCitee(c, table, uuid)

        override suspend fun mettreEnInstance(table: String, cle: String, changeJson: String, revision: Long?, erreur: String?) {
            c.usePrepared(
                    "INSERT INTO SYNC_INBOX (tableName, rowKey, changeJson, revision, error, attempts, receivedAt) " +
                            "VALUES (?, ?, ?, ?, ?, 1, ?) ON CONFLICT(tableName, rowKey) DO UPDATE SET " +
                            "changeJson = excluded.changeJson, revision = excluded.revision, error = excluded.error, " +
                            "attempts = SYNC_INBOX.attempts + 1"
            ) { s -> lier(s, listOf(table, cle, changeJson, revision, erreur, TimeStamp())); s.step() }
        }

        override suspend fun retirerInstance(table: String, cle: String) {
            c.usePrepared("DELETE FROM SYNC_INBOX WHERE tableName = ? AND rowKey = ?") { s ->
                s.bindText(1, table); s.bindText(2, cle); s.step()
            }
        }

        override suspend fun enInstance(): List<RecueEnInstance> = c.usePrepared(
                "SELECT tableName, rowKey, changeJson, revision, error, attempts FROM SYNC_INBOX ORDER BY revision, tableName, rowKey"
        ) { s ->
            val liste = mutableListOf<RecueEnInstance>()
            while (s.step()) liste += RecueEnInstance(
                    s.getText(0), s.getText(1), s.getText(2), if (s.isNull(3)) null else s.getLong(3), s.texte(4), s.getLong(5).toInt()
            )
            liste
        }
    }

    /** Profondeur des points de reprise ouverts (noms distincts s'ils s'imbriquent). */
    private var profondeurEssai = 0

    private val indexUniquesParTable = HashMap<String, List<List<String>>>()

    /** Index uniques de [table] autres que la clé primaire (colonnes de chacun). */
    private suspend fun indexUniques(c: PooledConnection, table: String): List<List<String>> {
        indexUniquesParTable[table]?.let { return it }
        val noms = c.usePrepared("PRAGMA index_list(`$table`)") { s ->
            val liste = mutableListOf<String>()
            // Colonnes : seq, name, unique, origin, partial
            while (s.step()) if (s.getLong(2) == 1L && s.getText(3) != "pk") liste += s.getText(1)
            liste
        }
        val index = noms.map { nom ->
            c.usePrepared("PRAGMA index_info(`$nom`)") { s ->
                val cols = mutableListOf<Pair<Long, String>>()
                while (s.step()) cols += s.getLong(0) to s.getText(2)
                cols.sortedBy { it.first }.map { it.second }
            }
        }
        indexUniquesParTable[table] = index
        return index
    }

    // --- Outils SQL ------------------------------------------------------------------------

    private suspend fun lire(c: PooledConnection, table: String, cle: String): JsonObject? {
        val def = TablesSynchronisees.requise(table)
        return lireRequete(c, table, " WHERE " + def.cle.joinToString(" AND ") { "`$it` = ?" }, CleSync.valeurs(cle))
                .firstOrNull()
    }

    private suspend fun lireOu(c: PooledConnection, table: String, colonne: String, valeur: String): List<JsonObject> {
        colonnes(c, table).first { it.nom == colonne }
        return lireRequete(c, table, " WHERE `$colonne` = ? ORDER BY rowid", listOf(valeur))
    }

    private suspend fun lireRequete(c: PooledConnection, table: String, suite: String, valeurs: List<Any?>): List<JsonObject> {
        val def = TablesSynchronisees.requise(table)
        val cols = colonnes(c, table)
        return c.usePrepared("SELECT " + cols.joinToString(", ") { "`${it.nom}`" } + " FROM `$table`" + suite) { s ->
            lier(s, valeurs)
            val liste = mutableListOf<JsonObject>()
            while (s.step()) {
                liste += JsonObject(cols.mapIndexed { i, col ->
                    col.nom to if (col.nom in def.colonnesIgnorees) JsonNull else versJson(s, i, table, col.nom)
                }.toMap(LinkedHashMap()))
            }
            liste
        }
    }

    private suspend fun lireMeta(c: PooledConnection, table: String, cle: String): MetaLigne? =
            c.usePrepared("$SELECT_META WHERE tableName = ? AND rowKey = ?") { s ->
                s.bindText(1, table); s.bindText(2, cle)
                if (s.step()) meta(s) else null
            }

    private fun meta(s: SQLiteStatement) = MetaLigne(
            table = s.getText(0), cle = s.getText(1), portee = s.getText(2),
            rowVersion = if (s.isNull(3)) null else s.getLong(3),
            serverVersion = if (s.isNull(4)) null else s.getLong(4).toInt(),
            deprecated = if (s.isNull(5)) null else s.getLong(5) == 1L,
            remplacePar = s.texte(6), serverRowJson = s.texte(7), workspaceId = s.texte(8)
    )

    private companion object {
        const val SELECT_META = "SELECT tableName, rowKey, scope, rowVersion, serverVersion, deprecated, remplacePar, " +
                "serverRowJson, workspaceId FROM SYNC_ROW_META"

        /** Portées en lecture seule (catalogue partagé, fiches de groupe). */
        const val PORTEES_LECTURE_SEULE = "('shared', 'group')"

        /** Portées des lignes d'anciens espaces. */
        const val PORTEES_ANCIENNES = "('former_workspace', 'former_group')"

        /** Portées des lignes qui ne sont pas des données de l'espace associé. */
        const val PORTEES_HORS_ESPACE = "('shared', 'group', 'former_workspace', 'former_group')"

        /** Clé d'identité d'une ligne de l'alias `T`, au format de SYNC_PENDING.rowKey. */
        fun cleSql(table: TableSync): String = "json_array(" + table.cle.joinToString(", ") { "T.`$it`" } + ")"

        fun SQLiteStatement.texte(i: Int): String? = if (isNull(i)) null else getText(i)

        suspend fun PooledConnection.execute(sql: String) {
            usePrepared(sql) { it.step() }
        }

        suspend fun changements(c: PooledConnection): Int =
                c.usePrepared("SELECT changes()") { s -> s.step(); s.getLong(0).toInt() }

        fun lier(s: SQLiteStatement, valeurs: List<Any?>) {
            valeurs.forEachIndexed { i, v ->
                val index = i + 1
                when (v) {
                    null -> s.bindNull(index)
                    is Long -> s.bindLong(index, v)
                    is Int -> s.bindLong(index, v.toLong())
                    is Double -> s.bindDouble(index, v)
                    is Boolean -> s.bindLong(index, if (v) 1L else 0L)
                    else -> s.bindText(index, v.toString())
                }
            }
        }

        fun versJson(s: SQLiteStatement, i: Int, table: String, colonne: String): JsonElement =
                when (val type = s.getColumnType(i)) {
                    SQLITE_DATA_INTEGER -> JsonPrimitive(s.getLong(i))
                    SQLITE_DATA_FLOAT -> s.getDouble(i).let {
                        check(it.isFinite()) { "Valeur non finie : $table.$colonne" }
                        JsonPrimitive(it)
                    }
                    SQLITE_DATA_TEXT -> JsonPrimitive(s.getText(i))
                    SQLITE_DATA_NULL -> JsonNull
                    SQLITE_DATA_BLOB -> error("Colonne BLOB non prise en charge : $table.$colonne")
                    else -> error("Type SQLite inattendu ($type) : $table.$colonne")
                }

        /** Valeur de l'API vers la valeur SQLite, selon l'affinité de la colonne. */
        fun versLocal(valeur: JsonElement?, colonne: Colonne): Any? {
            if (valeur == null || valeur is JsonNull) return null
            val p = valeur as? JsonPrimitive ?: return valeur.toString()
            p.booleanOrNull?.takeIf { !p.isString }?.let { return if (it) 1L else 0L }
            if (p.isString) return p.content
            return when {
                colonne.entiere -> p.content.toLongOrNull() ?: p.content.toDoubleOrNull()?.toLong()
                colonne.reelle -> p.content.toDoubleOrNull()
                else -> p.content
            }
        }
    }
}
