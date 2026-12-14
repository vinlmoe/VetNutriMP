package fr.vetbrain.vetnutri_mp.Sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

/**
 * iOS : dossier Caches du bac à sable de l'application, exclu des sauvegardes iCloud et iTunes. Le
 * système peut le vider : il faut alors simplement se reconnecter.
 */
actual object EmplacementSessionSync {
    @OptIn(ExperimentalForeignApi::class)
    actual fun chemin(): String {
        val dossier = NSFileManager.defaultManager.URLForDirectory(
                directory = NSCachesDirectory,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = true,
                error = null,
        )
        return requireNotNull(dossier?.path) + "/sync_session.json"
    }

    actual fun creerFichierPrive(chemin: String) {
        // Le bac à sable de l'application n'est lisible que par elle.
        NSFileManager.defaultManager.createFileAtPath(chemin, contents = null, attributes = null)
    }
}

actual fun creerClientHttpSync(): HttpClient = HttpClient(Darwin) { configurerClientSync() }
