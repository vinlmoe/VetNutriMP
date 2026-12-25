package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.enTexte
import fr.vetbrain.vetnutri_mp.Utils.lireDate
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.avecEspeceDuTroupeau
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.Sex
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import kotlin.uuid.ExperimentalUuidApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@OptIn(ExperimentalUuidApi::class)
class CreateAnimalViewModel(private val animalRepository: AnimalRepository) : ViewModel() {
    private val _animal = MutableStateFlow(nouvelAnimal())
    val animal: StateFlow<AnimalEv> = _animal

    private val _texteDateNaissance = MutableStateFlow("")
    /** Date de naissance telle que tapée (facultative : vide pour un nouvel animal). */
    val texteDateNaissance: StateFlow<String> = _texteDateNaissance

    private val _dateInvalide = MutableStateFlow(false)
    val dateInvalide: StateFlow<Boolean> = _dateInvalide

    private val _nomManquant = MutableStateFlow(false)
    /** Enregistrement refusé faute de nom ; redevient faux dès qu'un nom est saisi. */
    val nomManquant: StateFlow<Boolean> = _nomManquant

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving

    private val _saveSuccess = MutableStateFlow(false)
    val saveSuccess: StateFlow<Boolean> = _saveSuccess

    fun updateAnimal(animal: AnimalEv) {
        _animal.value = animal
        if (animal.nom.isNotBlank()) _nomManquant.value = false
    }

    /** Remplit le formulaire avec [animal] et efface les erreurs de la saisie précédente. */
    fun ouvrirAnimal(animal: AnimalEv) {
        _animal.value = animal
        _texteDateNaissance.value = animal.birthdate?.enTexte() ?: ""
        _dateInvalide.value = false
        _nomManquant.value = false
    }

    /** Date tapée : un texte illisible ne garde pas l'ancienne date et bloque l'enregistrement. */
    fun saisirDateNaissance(texte: String) {
        val date = lireDate(texte)
        _texteDateNaissance.value = texte
        _dateInvalide.value = date == null && texte.isNotBlank()
        _animal.value = _animal.value.copy(birthdate = date)
    }

    /** Enregistre si la saisie est valide ; sinon l'erreur s'affiche sous le champ en cause. */
    fun saveAnimal() {
        val saisie = _animal.value
        _nomManquant.value = saisie.nom.isBlank()
        // Un troupeau n'a pas de champ de date : une date illisible tapée avant le choix ne bloque pas
        if (_nomManquant.value || (_dateInvalide.value && !saisie.estTroupeau)) return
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
                    animalRepository.getAnimalById(_animal.value.uuid)?.let { ouvrirAnimal(it) }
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
        ouvrirAnimal(nouvelAnimal())
    }

    suspend fun getRacesBySpecies(specieId: String): List<String> {
        return animalRepository.getRacesBySpecies(specieId)
    }
}

/** Fiche vierge : le sexe reste « non précisé » tant qu'il n'est pas choisi. */
private fun nouvelAnimal() = AnimalEv(specieId = Espece.CHIEN.label, sexId = Sex.ID_NON_PRECISE)
