package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.DataBase.BiblioRefDao
import fr.vetbrain.vetnutri_mp.DataBase.BiblioRefEntity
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

/**
 * Implémentation du repository qui utilise la base de données Room pour persister les références
 * bibliographiques
 */
class DatabaseBiblioRefRepository(private val biblioRefDao: BiblioRefDao) : BiblioRefRepository {
    private val _biblioRefs = MutableStateFlow<List<BiblioRef>>(emptyList())
    private val writeMutex = Mutex()

    // Une lecture à la fois : une lecture plus ancienne ne remplace pas une plus récente
    private val lecture = Mutex()

    // Portée de vie de l'application : le repository est un singleton d'AppContainer.
    private val scope = CoroutineScope(SupervisorJob() + AppDispatchers.IO)

    init {
        // Chargement initial des données depuis la base.
        // (Les références fictives « Dupont 2020 » / « Martin 2021 » qui étaient insérées
        // dans une base vide ont été retirées : elles polluaient les bases de production.)
        scope.launch { refreshFromDatabase() }
    }

    private suspend fun refreshFromDatabase(): Unit = lecture.withLock {
        try {
            // Récupérer toutes les références de la base de données
            val allRefs = biblioRefDao.getAllBiblioRefs()

            // Convertir en objets du domaine
            val dbRefs = allRefs.map { it.toDomain() }
            _biblioRefs.value = dbRefs
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.e("BiblioRefRepository", e.message ?: "Erreur", e)
        }
    }

    override suspend fun getBiblioRefById(uuid: String): BiblioRef? {
        // Essayer d'abord en mémoire pour des raisons de performance
        val inMemoryRef = _biblioRefs.value.find { it.uuid == uuid }
        if (inMemoryRef != null) return inMemoryRef

        // Sinon, aller chercher dans la base de données
        val dbRef = biblioRefDao.getBiblioRefById(uuid)
        return dbRef?.toDomain()
    }

    /**
     * Récupère toutes les références bibliographiques.
     * @return Un flux contenant la liste des références.
     */
    // Le cache ne sert qu'en secours : le donner d'abord ferait d'un `first()` une bibliographie vide
    // (export, import) tant que la première lecture n'est pas finie.
    override fun getAllBiblioRefs(): Flow<List<BiblioRef>> = flow {
        withContext(AppDispatchers.IO) { refreshFromDatabase() }
        emit(_biblioRefs.value)
    }

    override suspend fun insertBiblioRef(biblioRef: BiblioRef) {
        withContext(AppDispatchers.IO) {
            writeMutex.withLock {
                try {
                    val safeRef = if (biblioRef.consistent <= 0) biblioRef.copy(consistent = 1) else biblioRef
                    val entity = safeRef.toEntity()
                    val existingRef = biblioRefDao.getBiblioRefById(safeRef.uuid)
                    if (existingRef != null) {
                        biblioRefDao.updateBiblioRef(entity)
                    } else {
                        biblioRefDao.insertBiblioRef(entity)
                    }
                    refreshFromDatabase()
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.e("BiblioRefRepository", e.message ?: "Erreur", e)
                    throw e
                }
            }
        }
    }

    override suspend fun updateBiblioRef(biblioRef: BiblioRef) {
        withContext(AppDispatchers.IO) {
            writeMutex.withLock {
                try {
                    biblioRefDao.updateBiblioRef(biblioRef.toEntity())
                    refreshFromDatabase()
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.e("BiblioRefRepository", e.message ?: "Erreur", e)
                    throw e
                }
            }
        }
    }

    override suspend fun deleteBiblioRef(biblioRef: BiblioRef) {
        withContext(AppDispatchers.IO) {
            writeMutex.withLock {
                try {
                    biblioRefDao.deleteBiblioRef(biblioRef.toEntity())
                    refreshFromDatabase()
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.e("BiblioRefRepository", e.message ?: "Erreur", e)
                    throw e
                }
            }
        }
    }

    override suspend fun clearAllBiblioRefs(): Int {
        return withContext(AppDispatchers.IO) {
            writeMutex.withLock {
                try {
                    val count = biblioRefDao.getAllBiblioRefs().size
                    if (count > 0) {
                        biblioRefDao.deleteAllBiblioRefs()
                        refreshFromDatabase()
                    }
                    count
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.e("BiblioRefRepository", e.message ?: "Erreur", e)
                    throw e
                }
            }
        }
    }

    /** Conversion d'une entité de base de données en objet du domaine */
    private fun BiblioRefEntity.toDomain(): BiblioRef {
        return BiblioRef(
                uuid = uuid,
                firstAuthor = firstAuthor,
                year = year,
                completeRef = completeRef,
                comments = comments,
                bibtex = bibtex,
                consistent = consistent
        )
    }

    /** Conversion d'un objet du domaine en entité de base de données */
    private fun BiblioRef.toEntity(): BiblioRefEntity {

        val validUuid = if (uuid.isBlank()) genUUID() else uuid
        val validFirstAuthor = if (firstAuthor.isBlank()) "Auteur inconnu" else firstAuthor
        val validYear = if (year <= 0) 2000 else year
        val validCompleteRef =
                if (completeRef.isBlank()) "Référence complète non disponible" else completeRef
        val validComments = comments // Déjà non-nullable
        val validBibtex = bibtex // Déjà non-nullable
        val validConsistent = if (consistent <= 0) 1 else consistent

        return BiblioRefEntity(
                uuid = validUuid,
                firstAuthor = validFirstAuthor,
                year = validYear,
                completeRef = validCompleteRef,
                comments = validComments,
                bibtex = validBibtex,
                consistent = validConsistent
        )
    }
}
