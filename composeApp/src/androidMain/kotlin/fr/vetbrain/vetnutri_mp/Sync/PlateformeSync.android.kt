package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Localization.AndroidContext
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import java.io.File

/** Android : dossier privé de l'application exclu des sauvegardes automatiques. */
actual object EmplacementSessionSync {
    actual fun chemin(): String = File(AndroidContext.appContext.noBackupFilesDir, "sync_session.json").absolutePath

    actual fun creerFichierPrive(chemin: String) {
        // Le dossier de l'application n'est lisible que par elle.
        File(chemin).createNewFile()
    }
}

actual fun creerClientHttpSync(): HttpClient = HttpClient(Android) { configurerClientSync() }
