package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import androidx.compose.runtime.mutableStateOf
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Service.CrossRefService
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** ViewModel pour la gestion des références bibliographiques */
class BiblioRefViewModel(private val repository: BiblioRefRepository) : ViewModel() {
    // Utilisation du dispatcher de la plateforme
    private val dispatcher = AppDispatchers.Main
    private val job = SupervisorJob()
    private val viewModelScope = CoroutineScope(dispatcher + job)

    /** Relectures demandées (enregistrement, duplication, suppression, retour sur l'écran). */
    private val relectures = MutableStateFlow(0)

    /** Toutes les références, relues à chaque demande, par premier auteur puis par année. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val allBiblioRefs: StateFlow<List<BiblioRef>> =
            relectures
                    .flatMapLatest { repository.getAllBiblioRefs() }
                    .map { refs -> refs.sortedWith(compareBy({ Recherche.normaliser(it.firstAuthor) }, { it.year })) }
                    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // État pour l'édition d'une référence bibliographique
    private val _currentBiblioRef = MutableStateFlow(BiblioRef())
    val currentBiblioRef: StateFlow<BiblioRef> = _currentBiblioRef

    // États pour les champs d'édition
    val firstAuthor = mutableStateOf("")
    val year = mutableStateOf("")
    val completeRef = mutableStateOf("")
    val comments = mutableStateOf("")
    val bibtex = mutableStateOf("")

    // État de validation du formulaire
    val isValid = mutableStateOf(false)

    // État de l'opération en cours
    private val _actionInProgress = MutableStateFlow(false)
    val actionInProgress: StateFlow<Boolean> = _actionInProgress

    // Message d'erreur ou de succès
    private val _operationMessage = MutableStateFlow<String?>(null)
    val operationMessage: StateFlow<String?> = _operationMessage

    // État DOI
    private val _doiLoading = MutableStateFlow(false)
    val doiLoading: StateFlow<Boolean> = _doiLoading

    private val _doiError = MutableStateFlow("")
    val doiError: StateFlow<String> = _doiError

    /** Force le rechargement des références depuis le repository */
    fun refreshBiblioRefs() {
        relectures.update { it + 1 }
    }

    /** Charge une référence bibliographique par son ID */
    suspend fun loadBiblioRefById(biblioRefId: String) {
        _actionInProgress.value = true

        try {
            val biblioRef = repository.getBiblioRefById(biblioRefId)

            if (biblioRef != null) {
                _currentBiblioRef.value = biblioRef

                // Initialiser les champs d'édition
                firstAuthor.value = biblioRef.firstAuthor
                year.value = if (biblioRef.year > 1800) biblioRef.year.toString() else ""
                completeRef.value = biblioRef.completeRef
                comments.value = biblioRef.comments
                bibtex.value = biblioRef.bibtex

                // Vérifier la validité
                validateForm()
            } else {
                _operationMessage.value = translate("biblioRef.vm.introuvable", "$biblioRefId")
                
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            _operationMessage.value = translate("biblioRef.vm.erreurLecture", e.messageLisible())
            AppLog.e("BiblioRefViewModel", e.message ?: "Erreur", e)
        } finally {
            _actionInProgress.value = false
        }
    }

    /** Initialise le ViewModel avec une nouvelle référence ou une référence existante */
    fun initForEdit(biblioRef: BiblioRef? = null) {
        val refToEdit = biblioRef ?: BiblioRef()
        _currentBiblioRef.value = refToEdit

        // Initialiser les champs d'édition
        firstAuthor.value = refToEdit.firstAuthor
        year.value = if (refToEdit.year > 1800) refToEdit.year.toString() else ""
        completeRef.value = refToEdit.completeRef
        comments.value = refToEdit.comments
        bibtex.value = refToEdit.bibtex

        // Vérifier la validité initiale
        validateForm()
    }

    /** Valide le formulaire */
    fun validateForm() {
        isValid.value =
                firstAuthor.value.isNotBlank() &&
                        year.value.isNotBlank() &&
                        completeRef.value.isNotBlank()
    }

    /** Met à jour la valeur du champ auteur */
    fun updateFirstAuthor(value: String) {
        firstAuthor.value = value
        validateForm()
    }

    /** Met à jour la valeur du champ année */
    fun updateYear(value: String) {
        // Accepter uniquement les chiffres
        if (value.isEmpty() || value.all { it.isDigit() }) {
            year.value = value
        }
        validateForm()
    }

    /** Met à jour la valeur du champ référence complète */
    fun updateCompleteRef(value: String) {
        completeRef.value = value
        validateForm()
    }

    /** Met à jour la valeur du champ commentaires */
    fun updateComments(value: String) {
        comments.value = value
    }

    /** Pré-remplit le formulaire depuis un DOI via l'API CrossRef */
    fun importFromDoi(doi: String) {
        if (doi.isBlank()) return
        viewModelScope.launch {
            _doiLoading.value = true
            _doiError.value = ""
            try {
                val result = CrossRefService.importDoi(doi)
                firstAuthor.value = result.firstAuthor
                year.value = if (result.year > 0) result.year.toString() else year.value
                completeRef.value = result.completeRef
                validateForm()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _doiError.value = translate("biblioRef.doiIntrouvable")
            } finally {
                _doiLoading.value = false
            }
        }
    }

    /** Efface le message d'erreur DOI */
    fun clearDoiError() {
        _doiError.value = ""
    }

    /** Enregistre la référence saisie. [onSaved] seulement si c'est fait : après un échec, la saisie reste à l'écran. */
    fun saveBiblioRef(onSaved: () -> Unit = {}) {
        if (!isValid.value) {
            return
        }

        _actionInProgress.value = true

        // Créer une nouvelle instance de BiblioRef avec les valeurs du formulaire
        val biblioRefToSave =
                if (_currentBiblioRef.value.uuid.isBlank()) {
                    // Nouvelle référence avec un UUID généré
                    BiblioRef(
                            uuid = genUUID(),
                            firstAuthor = firstAuthor.value,
                            year = year.value.toIntOrNull() ?: 1800,
                            completeRef = completeRef.value,
                            comments = comments.value,
                            bibtex = bibtex.value,
                            consistent = 1 // Supposé cohérent lors de la création par l'utilisateur
                    )
                } else {
                    // Mise à jour d'une référence existante
                    BiblioRef(
                            uuid = _currentBiblioRef.value.uuid,
                            firstAuthor = firstAuthor.value,
                            year = year.value.toIntOrNull() ?: 1800,
                            completeRef = completeRef.value,
                            comments = comments.value,
                            bibtex = bibtex.value,
                            consistent =
                                    1 // Supposé cohérent lors de la mise à jour par l'utilisateur
                    )
                }

        // Log pour le débogage

        viewModelScope.launch {
            try {
                // Déterminer s'il s'agit d'une création ou d'une mise à jour
                val isNewReference = _currentBiblioRef.value.uuid.isBlank()

                // Toujours utiliser insertBiblioRef qui gère correctement la création et la mise à
                // jour avec onConflictStrategy.REPLACE
                repository.insertBiblioRef(biblioRefToSave)

                // Forcer le rafraîchissement des références pour mettre à jour la liste
                refreshBiblioRefs()

                // Réinitialiser le formulaire après sauvegarde
                initForEdit()
                _operationMessage.value = translate(if (isNewReference) "biblioRef.vm.ajoutee" else "biblioRef.vm.modifiee")
                onSaved()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _operationMessage.value = translate("commun.erreurDetail", e.messageLisible())
                AppLog.e("BiblioRefViewModel", e.message ?: "Erreur", e)
            } finally {
                _actionInProgress.value = false
            }
        }
    }

    /** Sauvegarde directe d'une référence déjà construite (utile pour duplication) */
    fun saveBiblioRefDuplicated(biblioRef: BiblioRef) {
        viewModelScope.launch {
            try {
                // Créer une duplication complète avec un nouvel UUID
                val duplicated = BiblioRef(
                    uuid = genUUID(),
                    firstAuthor = biblioRef.firstAuthor + translate("general.copySuffix"),
                    year = biblioRef.year,
                    completeRef = biblioRef.completeRef,
                    comments = biblioRef.comments,
                    bibtex = biblioRef.bibtex,
                    consistent = biblioRef.consistent
                )
                repository.insertBiblioRef(duplicated)
                refreshBiblioRefs()
                _operationMessage.value = translate("biblioRef.vm.dupliquee")
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _operationMessage.value = translate("commun.erreurDetail", e.messageLisible())
            }
        }
    }

    /** Supprime une référence bibliographique */
    fun deleteBiblioRef(biblioRef: BiblioRef) {
        _actionInProgress.value = true

        viewModelScope.launch {
            try {
                repository.deleteBiblioRef(biblioRef)
                refreshBiblioRefs()
                _operationMessage.value = translate("biblioRef.vm.supprimee")

                // Réinitialiser le formulaire si la référence supprimée était en cours d'édition
                if (_currentBiblioRef.value.uuid == biblioRef.uuid) {
                    initForEdit()
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _operationMessage.value = translate("commun.erreurDetail", e.messageLisible())
                AppLog.e("BiblioRefViewModel", e.message ?: "Erreur", e)
            } finally {
                _actionInProgress.value = false
            }
        }
    }

    /** Efface le message d'opération */
    fun clearOperationMessage() {
        _operationMessage.value = null
    }

    // Appelé par le ViewModelStore quand l'écran est quitté (rememberViewModel)

    override fun onCleared() {
        viewModelScope.cancel()
    }
}
