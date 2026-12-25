package fr.vetbrain.vetnutri_mp.DataBase

import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.time.Clock
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM

private val DB_EXTENSIONS = listOf("", "-wal", "-shm")

/**
 * Copie les fichiers DB (+ WAL/SHM) en .bak avant toute migration.
 * Appelé systématiquement au démarrage, avant que Room n'ouvre la base.
 *
 * Un .bak existant n'est jamais remplacé par une base sans animaux (vide, ou illisible) : après une
 * perte de base, le démarrage suivant écraserait sinon la dernière copie utile.
 */
fun backupDatabaseFiles(dbPath: String) {
    val fs = FileSystem.SYSTEM
    if (fs.exists("$dbPath.bak".toPath()) && (readAnimalCount(dbPath) ?: 0) == 0) return
    for (ext in DB_EXTENSIONS) {
        try {
            val src = "$dbPath$ext".toPath()
            if (fs.exists(src)) {
                fs.copy(src, "$dbPath$ext.bak".toPath())
            }
        } catch (ignored: Exception) { ignored.rethrowIfCancellation(); AppLog.d("DatabaseGuard", "Exception ignorée : ${ignored.message}") }
    }
}

/**
 * Force une première lecture SQLite avant la construction paresseuse de Room.
 *
 * `RoomDatabase.Builder.build()` n'ouvre pas immédiatement la connexion : sans ce contrôle,
 * une corruption n'est découverte qu'au premier appel DAO, hors du `try/catch` d'initialisation.
 */
fun isDatabaseReadable(dbPath: String): Boolean {
    val path = dbPath.toPath()
    if (!FileSystem.SYSTEM.exists(path)) return true

    return try {
        BundledSQLiteDriver().open(dbPath).use { connection ->
            connection.prepare("PRAGMA schema_version").use { statement ->
                statement.step()
            }
        }
        true
    } catch (ignored: Exception) {
        ignored.rethrowIfCancellation()
        false
    }
}

/**
 * Déplace les fichiers DB corrompus vers .corrupt.<epoch> et laisse le chemin principal libre.
 * Room crée ensuite une base vide propre. Le .bak reste disponible pour restauration manuelle.
 */
fun rotateCorruptDatabaseFiles(dbPath: String) {
    setAsideDatabaseFiles(dbPath, "corrupt")
}

/**
 * Déplace les fichiers DB (+ WAL/SHM) vers `<fichier>.<tag>.<epoch>` sans jamais les supprimer.
 *
 * @return les chemins qui n'ont pas pu être déplacés (vide si tout a réussi)
 */
fun setAsideDatabaseFiles(dbPath: String, tag: String): List<String> {
    val fs = FileSystem.SYSTEM
    val ts = Clock.System.now().epochSeconds
    val failures = mutableListOf<String>()
    for (ext in DB_EXTENSIONS) {
        val src = "$dbPath$ext".toPath()
        try {
            if (fs.exists(src)) {
                fs.atomicMove(src, "$dbPath$ext.$tag.$ts".toPath())
            }
        } catch (ignored: Exception) {
            ignored.rethrowIfCancellation()
            failures += src.toString()
        }
    }
    return failures
}

/** Fichier dont la présence demande de mettre la base de côté à la prochaine ouverture. */
private fun demandeDeMiseDeCote(dbPath: String) = "$dbPath.reset-demande".toPath()

/**
 * Android et iOS : l'application ne peut pas se relancer elle-même et la base est encore ouverte ;
 * elle sera mise de côté à la prochaine ouverture ([appliquerMiseDeCoteDemandee]).
 */
fun demanderMiseDeCote(dbPath: String) {
    FileSystem.SYSTEM.write(demandeDeMiseDeCote(dbPath)) { writeUtf8("reset") }
}

/** Met la base de côté si [demanderMiseDeCote] l'a demandé ; la demande ne vaut qu'une fois. */
fun appliquerMiseDeCoteDemandee(dbPath: String) {
    val demande = demandeDeMiseDeCote(dbPath)
    if (!FileSystem.SYSTEM.exists(demande)) return
    if (setAsideDatabaseFiles(dbPath, "reset").isEmpty()) FileSystem.SYSTEM.delete(demande)
}

/**
 * Nombre d'animaux d'un fichier de base existant, lu directement en SQLite (avant Room).
 *
 * @return null si le fichier n'existe pas, est illisible ou n'a pas de table ANIMALS
 */
fun readAnimalCount(dbPath: String): Int? {
    if (!FileSystem.SYSTEM.exists(dbPath.toPath())) return null
    return try {
        BundledSQLiteDriver().open(dbPath).use { connection ->
            connection.prepare("SELECT COUNT(*) FROM ANIMALS").use { statement ->
                if (statement.step()) statement.getLong(0).toInt() else null
            }
        }
    } catch (ignored: Exception) {
        ignored.rethrowIfCancellation()
        null
    }
}

/**
 * Version de schéma (PRAGMA user_version, écrite par Room) d'un fichier de base existant.
 *
 * @return null si le fichier n'existe pas ou n'est pas lisible
 */
fun readDatabaseVersion(dbPath: String): Int? {
    if (!FileSystem.SYSTEM.exists(dbPath.toPath())) return null
    return try {
        BundledSQLiteDriver().open(dbPath).use { connection ->
            connection.prepare("PRAGMA user_version").use { statement ->
                if (statement.step()) statement.getLong(0).toInt() else null
            }
        }
    } catch (ignored: Exception) {
        ignored.rethrowIfCancellation()
        null
    }
}

/** Chemin d'une base mise de côté pour une version de schéma donnée. */
fun parkedDatabasePath(dbPath: String, version: Int): String = "$dbPath.v$version"

/** Déplace les fichiers (+ WAL/SHM) de [from] vers [to], sans jamais écraser une cible existante. */
private fun moveDatabaseFiles(from: String, to: String) {
    val fs = FileSystem.SYSTEM
    val ts = Clock.System.now().epochSeconds
    for (ext in DB_EXTENSIONS) {
        try {
            val src = "$from$ext".toPath()
            if (!fs.exists(src)) continue
            val dst = "$to$ext".toPath()
            // Une cible existante est elle-même conservée (renommée), jamais supprimée
            if (fs.exists(dst)) fs.atomicMove(dst, "$to$ext.old.$ts".toPath())
            fs.atomicMove(src, dst)
        } catch (ignored: Exception) { ignored.rethrowIfCancellation(); AppLog.d("DatabaseGuard", "Exception ignorée : ${ignored.message}") }
    }
}

/**
 * Protège les données lorsqu'une application (ou une branche de développement) plus ancienne ouvre
 * une base créée par une version plus récente. Room ne sait pas « rétrograder » un schéma : sans
 * cette protection, la base était vidée, puis la sauvegarde .bak écrasée au démarrage suivant.
 *
 * - Base plus récente que l'application : elle est mise de côté sous `<db>.v<N>` (intacte).
 * - Base mise de côté pour la version de l'application (`<db>.v<app>`) alors que la base courante
 *   est absente ou plus ancienne : elle est restaurée, et la base courante mise de côté à son tour.
 *
 * Aucune donnée n'est supprimée : chaque version retrouve sa propre base.
 *
 * @return un message décrivant l'opération, ou null si rien n'a été fait
 */
fun protectDatabaseAgainstVersionChange(dbPath: String, appVersion: Int): String? {
    val fs = FileSystem.SYSTEM
    val current = readDatabaseVersion(dbPath)
    val parkedForApp = parkedDatabasePath(dbPath, appVersion)
    val hasParkedForApp = fs.exists(parkedForApp.toPath())

    return when {
        current != null && current > appVersion -> {
            moveDatabaseFiles(dbPath, parkedDatabasePath(dbPath, current))
            if (hasParkedForApp) moveDatabaseFiles(parkedForApp, dbPath)
            "Base de version $current mise de côté (${parkedDatabasePath(dbPath, current)})" +
                    if (hasParkedForApp) " ; base de version $appVersion restaurée" else ""
        }
        hasParkedForApp && (current == null || current < appVersion) -> {
            if (current != null) moveDatabaseFiles(dbPath, parkedDatabasePath(dbPath, current))
            moveDatabaseFiles(parkedForApp, dbPath)
            "Base de version $appVersion restaurée" +
                    if (current != null) " ; base de version $current mise de côté" else ""
        }
        else -> null
    }
}
