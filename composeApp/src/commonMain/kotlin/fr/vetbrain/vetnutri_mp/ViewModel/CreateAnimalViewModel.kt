package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.avecEspeceDuTroupeau
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import kotlin.uuid.ExperimentalUuidApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

@OptIn(ExperimentalUuidApi::class)
class CreateAnimalViewModel(private val animalRepository: AnimalRepository) : ViewModel() {
    private val _animal = MutableStateFlow(AnimalEv(specieId = Espece.CHIEN.label))
    val animal: StateFlow<AnimalEv> = _animal

    init {
        definirDateAujourdhui()
    }

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving

    private val _saveSuccess = MutableStateFlow(false)
    val saveSuccess: StateFlow<Boolean> = _saveSuccess

    fun updateAnimal(animal: AnimalEv) {
        _animal.value = animal
    }

    fun saveAnimal() {
        viewModelScope.launch {
            try {
                _isSaving.value = true
                // Troupeau : la fiche garde l'espèce du premier groupe (filtres, aliments proposés)
                animalRepository.saveAnimal(_animal.value.avecEspeceDuTroupeau())
                _saveSuccess.value = true
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                if (e is fr.vetbrain.vetnutri_mp.EnLigne.ConflitEnLigneException) {
                    // Version web, fiche modifiée ailleurs : le formulaire reprend la version du
                    // serveur (sinon chaque nouvel essai repartirait de l'ancienne version).
                    animalRepository.getAnimalById(_animal.value.uuid)?.let { _animal.value = it }
                }
                // Enregistrement refusé (serveur de la version web, base) : la saisie reste à l'écran.
                fr.vetbrain.vetnutri_mp.Utils.UserErrors.report(
                        e.message ?: fr.vetbrain.vetnutri_mp.Localization.translate("web.erreur.enregistrement"), e
                )
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun resetSaveStatus() {
        _saveSuccess.value = false
    }

    fun resetAnimal() {
        _animal.value = AnimalEv(specieId = Espece.CHIEN.label)
        definirDateAujourdhui()
    }

    fun definirDateAujourdhui() {
        val today = Clock.System.now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .date
        
        val animalActuel = _animal.value
        _animal.value = animalActuel.copy(birthdate = today)
    }

    suspend fun getRacesBySpecies(specieId: String): List<String> {
        return animalRepository.getRacesBySpecies(specieId)
    }
}
