package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Data.PoidsChien.ReglagesPrevisionPoids
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.PreferencesStorage
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Calcul de prévision du poids enregistré (traçabilité locale). */
data class CalculPrevisionJournalise(
        val uuid: String,
        val animalUuid: String,
        val createdAt: Long,
        val modelVersion: String,
        val moduleState: String,
        val inputsJson: String,
        val resultsJson: String
)

/** Réglages du module de prévision du poids et journal local de ses calculs. */
interface PrevisionPoidsRepository {
    suspend fun lireReglages(): ReglagesPrevisionPoids
    suspend fun enregistrerReglages(reglages: ReglagesPrevisionPoids)
    suspend fun journaliser(calcul: CalculPrevisionJournalise)
    suspend fun dernierCalcul(animalUuid: String): CalculPrevisionJournalise?
}

/** Implémentation en mémoire (tests). */
class InMemoryPrevisionPoidsRepository(
        private var reglages: ReglagesPrevisionPoids = ReglagesPrevisionPoids()
) : PrevisionPoidsRepository {
    val calculs = mutableListOf<CalculPrevisionJournalise>()

    override suspend fun lireReglages() = reglages
    override suspend fun enregistrerReglages(reglages: ReglagesPrevisionPoids) {
        this.reglages = reglages
    }
    override suspend fun journaliser(calcul: CalculPrevisionJournalise) {
        calculs += calcul
    }
    override suspend fun dernierCalcul(animalUuid: String) = calculs.lastOrNull { it.animalUuid == animalUuid }
}
