package fr.vetbrain.vetnutri_mp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.DataBase.RoomSyncLocalStore
import fr.vetbrain.vetnutri_mp.DataBase.checkIntegrity
import fr.vetbrain.vetnutri_mp.Sync.BasesParEspace

/** Bases locales d'un appareil : la base de l'appareil, puis une par autre espace ouvert ([BasesParEspace]). */
fun basesParEspace(principale: AppDatabase, cheminPrincipal: String, ouvrir: suspend (chemin: String) -> AppDatabase) =
        BasesParEspace(principale, cheminPrincipal, ouvrir, { RoomSyncLocalStore(it) })

/**
 * Applications installées : l'application commune sur la base Room ouverte. Avec [bases], changer
 * d'espace ouvre la base de l'autre espace : toute l'application (dépôts, synchronisation,
 * écrans) est reconstruite sur elle, comme la version web à chaque espace.
 */
@Composable
fun App(appDatabase: AppDatabase, bases: BasesParEspace<AppDatabase>? = null) {
    val base = bases?.courante?.collectAsState()?.value ?: appDatabase
    key(base) {
        val appContainer = rememberAppContainer(base, bases)
        val options = remember(base) { OptionsApplication(verifierIntegrite = { base.checkIntegrity() }) }
        AppPrincipale(appContainer, options)
    }
}
