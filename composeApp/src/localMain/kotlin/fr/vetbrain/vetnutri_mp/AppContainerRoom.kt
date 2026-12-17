package fr.vetbrain.vetnutri_mp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.DataBase.RoomSyncLocalStore
import fr.vetbrain.vetnutri_mp.Repository.DatabasePrevisionPoidsRepository
import fr.vetbrain.vetnutri_mp.Repository.PreferencesRepository
import fr.vetbrain.vetnutri_mp.Service.StartupService
import fr.vetbrain.vetnutri_mp.Sync.SyncManager
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Utils.createPreferencesStorage

/** Dépôts des applications installées : ceux de [DepotsDonnees] sur la base Room. */
class RoomRepositories(appDatabase: AppDatabase) : DepotsDonnees(appDatabase)

@Composable
fun rememberAppContainer(appDatabase: AppDatabase, bases: fr.vetbrain.vetnutri_mp.Sync.BasesParEspace<AppDatabase>? = null): AppContainer {
    val depots = remember { RoomRepositories(appDatabase) }
    val fileService = remember { createFileService() }
    val startupService = remember { StartupService(depots.exportImportRepository, fileService) }
    val preferencesRepository = remember { PreferencesRepository(createPreferencesStorage()) }
    val previsionPoidsRepository = remember {
        DatabasePrevisionPoidsRepository(appDatabase.weightForecastLogDao(), createPreferencesStorage())
    }

    // Une instance par base : ses passages tournent sur AppDispatchers.IO dans ce scope, annulé
    // quand l'application quitte la composition (App.kt appelle aussi arreter()).
    val synchronisationScope = rememberCoroutineScope()
    val synchronisation: SynchronisationService = remember(appDatabase) {
        SyncManager(
            store = RoomSyncLocalStore(appDatabase), scope = synchronisationScope,
            basculer = bases?.let { b -> { espace, source -> b.basculer(espace, source) } }
        )
    }

    return AppContainer(
        animalRepository = depots.animalRepository,
        foodRepository = depots.foodRepository,
        consultationRepository = depots.consultationRepository,
        examGradingRepository = depots.examGradingRepository,
        recipeRepository = depots.recipeRepository,
        biblioRefRepository = depots.biblioRefRepository,
        equationRepository = depots.equationRepository,
        conseilRepository = depots.conseilRepository,
        referenceRepository = depots.referenceRepository,
        exportImportRepository = depots.exportImportRepository,
        fileService = fileService,
        startupService = startupService,
        preferencesRepository = preferencesRepository,
        multiRationExplorationRepository = depots.multiRationExplorationRepository,
        previsionPoidsRepository = previsionPoidsRepository,
        synchronisation = synchronisation
    )
}
