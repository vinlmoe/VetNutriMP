package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.DataBase.getDatabasePath
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions

/** Desktop : à côté de la base (~/.vetnutri_mp/data), lisible par le seul utilisateur. */
actual object EmplacementSessionSync {
    actual fun chemin(): String = File(File(getDatabasePath()).parentFile, "sync_session.json").absolutePath

    actual fun creerFichierPrive(chemin: String) {
        val fichierSession = Paths.get(chemin)
        val posix = FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
        if (!posix) {
            // Windows : pas de droits POSIX ; le dossier du profil reste privé à l'utilisateur.
            Files.createFile(fichierSession)
            val fichier = fichierSession.toFile()
            fichier.setReadable(false, false)
            fichier.setReadable(true, true)
            fichier.setWritable(false, false)
            fichier.setWritable(true, true)
            return
        }
        fichierSession.parent?.let { dossier ->
            try {
                Files.setPosixFilePermissions(dossier, PosixFilePermissions.fromString("rwx------"))
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.d("SessionSync", "Droits du dossier de session inchangés : ${e.message}")
            }
        }
        // Créé directement en 0600 : jamais lisible par un autre compte, même un instant.
        Files.createFile(fichierSession, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
    }
}

actual fun creerClientHttpSync(): HttpClient = HttpClient(OkHttp) { configurerClientSync() }
