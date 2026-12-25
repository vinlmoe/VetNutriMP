package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Liste des référentiels nutritionnels : lecture, duplication, suppression. L'édition est dans [NewReferenceEvViewModel]. */
class ReferenceEvViewModel(private val repository: ReferenceEvRepositoryInterface) : ViewModel() {
    private val _allReferences = MutableStateFlow<List<ReferenceEv>>(emptyList())
    val allReferences: StateFlow<List<ReferenceEv>> = _allReferences.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    init {
        loadAllReferences()
    }

    /** Charge toutes les références depuis le repository */
    fun loadAllReferences() {
        viewModelScope.launch {
            _loading.value = true
            try {
                _allReferences.value = repository.getAll()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signaler(LocalizationKeys.Reference.VM_LOAD_ALL_ERROR_FORMAT, e)
            } finally {
                _loading.value = false
            }
        }
    }

    /** Supprime une référence ; un échec est montré à l'utilisateur. */
    suspend fun deleteReference(referenceId: String) {
        _loading.value = true
        try {
            repository.delete(referenceId)
            loadAllReferences()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            signaler("reference.vm.deleteErrorFormat", e)
        } finally {
            _loading.value = false
        }
    }

    /** Un refus du serveur (version web) est déjà montré par l'enregistrement en ligne. */
    private fun signaler(cle: String, e: Exception) {
        AppLog.w("ReferenceEvViewModel", e.message ?: "Erreur", e)
        if (e !is SyncException) {
            UserErrors.report(translate(cle, e.message ?: translate(LocalizationKeys.General.UNKNOWN_ERROR)))
        }
    }

    /** Duplique une référence en base (copie intégrale sans conserver l'UUID) */
    suspend fun duplicateReference(source: ReferenceEv) {
        _loading.value = true
        try {
            // Créer une nouvelle référence avec un nouvel UUID
            val newUuid = fr.vetbrain.vetnutri_mp.Utils.genUUID()

            val duplicated = ReferenceEv(
                uuid = newUuid,
                nom = source.nom + translate("general.copySuffix"),
                description = source.description,
                maladie = source.maladie,
                nomMaladie = source.nomMaladie,
                nomEnergie = source.nomEnergie,
                consistent = source.consistent,
                espece = source.espece,
                stadePhysio = source.stadePhysio
            )


            // Référencer les équations associées (pas de duplication)
            duplicated.equationBW = source.equationBW
            duplicated.equationBEE = source.equationBEE
            duplicated.equationDEcom = source.equationDEcom
            duplicated.equationDEraw = source.equationDEraw
            duplicated.equationME = source.equationME

            // Référencer les équations nutritionnelles (pas de duplication)
            duplicated.equationsNut = source.equationsNut.toMutableList()

            // Référencer les nutriments avec leurs références bibliographiques existantes

            // MIN
            source.getRefMapMin().forEach { (nutrient, nutRef) ->
                duplicated.definirNutriment(
                    valeur = nutRef.quantite,
                    nutrient = nutrient,
                    niveauRef = nutRef.niveauRelatif,
                    uniteReq = nutRef.uniteReq,
                    biblio = nutRef.biblio, // Référence directe, pas de clonage
                    unitEnum = nutRef.unite
                )
            }
            // MAX
            source.getRefMapMax().forEach { (nutrient, nutRef) ->
                duplicated.definirNutriment(
                    valeur = nutRef.quantite,
                    nutrient = nutrient,
                    niveauRef = nutRef.niveauRelatif,
                    uniteReq = nutRef.uniteReq,
                    biblio = nutRef.biblio, // Référence directe, pas de clonage
                    unitEnum = nutRef.unite
                )
            }
            // OPTIMIN
            source.getRefMapOMin().forEach { (nutrient, nutRef) ->
                duplicated.definirNutriment(
                    valeur = nutRef.quantite,
                    nutrient = nutrient,
                    niveauRef = nutRef.niveauRelatif,
                    uniteReq = nutRef.uniteReq,
                    biblio = nutRef.biblio, // Référence directe, pas de clonage
                    unitEnum = nutRef.unite
                )
            }
            // OPTIMAX
            source.getRefMapOMax().forEach { (nutrient, nutRef) ->
                duplicated.definirNutriment(
                    valeur = nutRef.quantite,
                    nutrient = nutrient,
                    niveauRef = nutRef.niveauRelatif,
                    uniteReq = nutRef.uniteReq,
                    biblio = nutRef.biblio, // Référence directe, pas de clonage
                    unitEnum = nutRef.unite
                )
            }

            // Référencer les coefficients modificateurs (pas de duplication)

            duplicated.modk1.clear()
            duplicated.modk1.addAll(source.modk1) // Référence directe
            duplicated.modk2.clear()
            duplicated.modk2.addAll(source.modk2) // Référence directe
            duplicated.modk3.clear()
            duplicated.modk3.addAll(source.modk3) // Référence directe
            duplicated.modk4.clear()
            duplicated.modk4.addAll(source.modk4) // Référence directe
            duplicated.modk5.clear()
            duplicated.modk5.addAll(source.modk5) // Référence directe

            // Copier les noms des coefficients
            duplicated.nomk1 = source.nomk1
            duplicated.nomk2 = source.nomk2
            duplicated.nomk3 = source.nomk3
            duplicated.nomk4 = source.nomk4
            duplicated.nomk5 = source.nomk5

            if (repository.create(duplicated)) loadAllReferences()
            else UserErrors.report(translate("reference.vm.duplicateError"))
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            signaler("reference.vm.duplicateErrorFormat", e)
        } finally {
            _loading.value = false
        }
    }
}
