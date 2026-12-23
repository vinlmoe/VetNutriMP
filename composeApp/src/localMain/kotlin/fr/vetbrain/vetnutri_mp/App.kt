package fr.vetbrain.vetnutri_mp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.DataBase.RoomSyncLocalStore
import fr.vetbrain.vetnutri_mp.DataBase.checkIntegrity
import fr.vetbrain.vetnutri_mp.Sync.BasesParEspace
import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Tables dont une écriture justifie une nouvelle sauvegarde automatique : toutes les tables de
 * données, sauf les valeurs nutritionnelles (un demi-million de lignes à l'import du catalogue, que
 * le suivi de Room ralentirait ligne à ligne ; un aliment modifié réécrit aussi sa ligne FOOD).
 */
private val TABLES_SUIVIES_POUR_LA_SAUVEGARDE: Array<String> =
        TablesSynchronisees.tables.map { it.nom }.filter { it != "NUTRIENT_VALUES" }.toTypedArray()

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
        // Compteur des écritures de la base, pour ne sauvegarder que ce qui a changé ; -1 : le
        // suivi de Room a échoué, la sauvegarde repasse alors à chaque fois.
        val ecritures = remember(base) { MutableStateFlow(0L) }
        LaunchedEffect(base) {
            try {
                base.invalidationTracker
                        .createFlow(*TABLES_SUIVIES_POUR_LA_SAUVEGARDE, emitInitialState = false)
                        .collect { ecritures.update { n -> if (n < 0) n else n + 1 } }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("App", "Suivi des écritures de la base indisponible : ${e.message}")
                ecritures.value = -1
            }
        }
        val options = remember(base) {
            OptionsApplication(
                    verifierIntegrite = { base.checkIntegrity() },
                    temoinChangementsBase = { ecritures.value.takeIf { it >= 0 } }
            )
        }
        AppPrincipale(appContainer, options)
    }
}
