package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Interface définissant les opérations possibles sur les références bibliographiques. */
interface BiblioRefRepository {
    suspend fun getBiblioRefById(uuid: String): BiblioRef?
    fun getAllBiblioRefs(): Flow<List<BiblioRef>>
    suspend fun insertBiblioRef(biblioRef: BiblioRef)
    suspend fun updateBiblioRef(biblioRef: BiblioRef)
    suspend fun deleteBiblioRef(biblioRef: BiblioRef)

    /**
     * Vide entièrement la base de données des références bibliographiques
     * @return Le nombre de références bibliographiques supprimées
     */
    suspend fun clearAllBiblioRefs(): Int
}

/**
 * Implémentation en mémoire du repository des références bibliographiques. À utiliser en attendant
 * l'implémentation d'une persistance en base de données.
 */
class InMemoryBiblioRefRepository : BiblioRefRepository {
    private val _biblioRefs = MutableStateFlow<List<BiblioRef>>(emptyList())

    override suspend fun getBiblioRefById(uuid: String): BiblioRef? {
        return _biblioRefs.value.find { it.uuid == uuid }
    }

    override fun getAllBiblioRefs(): Flow<List<BiblioRef>> {
        return _biblioRefs.asStateFlow()
    }

    override suspend fun insertBiblioRef(biblioRef: BiblioRef) {
        _biblioRefs.update { current ->
            val idx = current.indexOfFirst { it.uuid == biblioRef.uuid }
            if (idx >= 0) current.toMutableList().also { it[idx] = biblioRef }
            else current + biblioRef
        }
    }

    override suspend fun updateBiblioRef(biblioRef: BiblioRef) {
        insertBiblioRef(biblioRef)
    }

    override suspend fun deleteBiblioRef(biblioRef: BiblioRef) {
        _biblioRefs.update { current -> current.filter { it.uuid != biblioRef.uuid } }
    }

    override suspend fun clearAllBiblioRefs(): Int {
        var count = 0
        _biblioRefs.update { current -> count = current.size; emptyList() }
        return count
    }
}

/** Implémentation en mémoire du repository avec des données de test */
class TestBiblioRefRepository : BiblioRefRepository {
    // Initialiser avec quelques références de test
    private val _biblioRefs =
            MutableStateFlow<List<BiblioRef>>(
                    listOf(
                            BiblioRef(
                                    uuid = "test-1",
                                    firstAuthor = "Dupont",
                                    year = 2020,
                                    completeRef = "Dupont et al., Etude sur les nutriments, 2020",
                                    comments = "Étude importante",
                                    consistent = 1
                            ),
                            BiblioRef(
                                    uuid = "test-2",
                                    firstAuthor = "Martin",
                                    year = 2021,
                                    completeRef = "Martin J., Nutrition canine, 2021",
                                    comments = "À vérifier",
                                    consistent = 1
                            )
                    )
            )

    override suspend fun getBiblioRefById(uuid: String): BiblioRef? {
        return _biblioRefs.value.find { it.uuid == uuid }
    }

    override fun getAllBiblioRefs(): Flow<List<BiblioRef>> {
        return _biblioRefs.asStateFlow()
    }

    override suspend fun insertBiblioRef(biblioRef: BiblioRef) {
        _biblioRefs.update { current ->
            val idx = current.indexOfFirst { it.uuid == biblioRef.uuid }
            if (idx >= 0) current.toMutableList().also { it[idx] = biblioRef }
            else current + biblioRef
        }
    }

    override suspend fun updateBiblioRef(biblioRef: BiblioRef) {
        insertBiblioRef(biblioRef)
    }

    override suspend fun deleteBiblioRef(biblioRef: BiblioRef) {
        _biblioRefs.update { current -> current.filter { it.uuid != biblioRef.uuid } }
    }

    override suspend fun clearAllBiblioRefs(): Int {
        var count = 0
        _biblioRefs.update { current -> count = current.size; emptyList() }
        return count
    }
}
