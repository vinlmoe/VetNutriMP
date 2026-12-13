package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Data.EquationSource
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import kotlinx.coroutines.withContext
import fr.vetbrain.vetnutri_mp.Data.Equation
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import kotlin.uuid.ExperimentalUuidApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Interface définissant les opérations disponibles pour la gestion des équations */
interface EquationRepository : EquationSource {
    /**
     * Récupère toutes les équations sous forme de Flow
     * @return Un Flow de liste d'équations
     */
    fun observeAllEquations(): Flow<List<Equation>>

    /**
     * Sauvegarde une équation
     * @param equation L'équation à sauvegarder
     */
    suspend fun saveEquation(equation: Equation)

    /**
     * Met à jour une équation existante
     * @param equation L'équation à mettre à jour
     */
    suspend fun updateEquation(equation: Equation)

    /**
     * Supprime une équation
     * @param uuid L'UUID de l'équation à supprimer
     */
    suspend fun deleteEquation(uuid: String)

    /**
     * Supprime toutes les équations
     * @return Le nombre d'équations supprimées
     */
    suspend fun clearAllEquations(): Int
}

/** Implémentation en mémoire du repository des équations */
class InMemoryEquationRepository : EquationRepository {
    private val _equations = MutableStateFlow<List<Equation>>(emptyList())

    override suspend fun getAllEquations(): List<Equation> = withContext(AppDispatchers.IO) {
        return@withContext _equations.value
    }

    override fun observeAllEquations(): Flow<List<Equation>> {
        return _equations.asStateFlow()
    }

    override suspend fun getEquationById(uuid: String): Equation? = withContext(AppDispatchers.IO) {
        return@withContext _equations.value.find { it.uuid == uuid }
    }

    override suspend fun saveEquation(equation: Equation): Unit = withContext(AppDispatchers.IO) {
        // Création d'une nouvelle liste pour déclencher la réactivité
        val newList = _equations.value.toMutableList()
        newList.add(equation)
        _equations.value = newList
    }

    override suspend fun updateEquation(equation: Equation): Unit = withContext(AppDispatchers.IO) {
        _equations.update { currentList ->
            currentList.map { if (it.uuid == equation.uuid) equation else it }
        }
    }

    override suspend fun deleteEquation(uuid: String): Unit = withContext(AppDispatchers.IO) {
        _equations.update { currentList -> currentList.filter { it.uuid != uuid } }
    }

    override suspend fun clearAllEquations(): Int = withContext(AppDispatchers.IO) {
        val count = _equations.value.size
        _equations.value = emptyList()
        return@withContext count
    }
}
