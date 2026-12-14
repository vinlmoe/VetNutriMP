package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Data.ExplorationEnregistree
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import kotlinx.coroutines.withContext

/** Configurations d'exploration multiration enregistrées (nom, espèce, configuration JSON). */
interface MultiRationExplorationRepository {
    suspend fun getAllExplorations(): List<ExplorationEnregistree>
    suspend fun getExplorationById(uuid: String): ExplorationEnregistree?
    suspend fun saveExploration(exploration: ExplorationEnregistree)
    suspend fun deleteExploration(uuid: String)
}

/** Implémentation en mémoire (tests). */
class InMemoryMultiRationExplorationRepository : MultiRationExplorationRepository {
    private val explorations = mutableMapOf<String, ExplorationEnregistree>()

    override suspend fun getAllExplorations(): List<ExplorationEnregistree> =
            explorations.values.sortedByDescending { it.updatedAt }

    override suspend fun getExplorationById(uuid: String): ExplorationEnregistree? = explorations[uuid]

    override suspend fun saveExploration(exploration: ExplorationEnregistree) {
        explorations[exploration.uuid] = exploration
    }

    override suspend fun deleteExploration(uuid: String) {
        explorations.remove(uuid)
    }
}
