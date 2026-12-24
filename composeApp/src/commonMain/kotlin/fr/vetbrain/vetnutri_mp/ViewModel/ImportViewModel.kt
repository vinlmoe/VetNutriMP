package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.ImportUtils
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Import de données (animaux, références nutritionnelles).
 * - Orchestration multiplateforme sans `ViewModel` Android, scope AppDispatchers.Main.
 * - Délègue l'import animaux à `AnimalListViewModel` et expose messages/flags d'état.
 * - Peut purger les aliments avant import selon le flag `shouldClearFoodsBeforeImport`.
 */
class ImportViewModel(
        private val animalListViewModel: AnimalListViewModel,
        val referenceRepository: ReferenceEvRepositoryInterface? = null,
        val equationRepository: EquationRepository? = null,
        val biblioRefRepository: BiblioRefRepository? = null,
        private val synchronisation: SynchronisationService? = null
) : ViewModel() {
    // Scope des coroutines pour les opérations suspend
    private val job = SupervisorJob()
    private val coroutineScope = CoroutineScope(AppDispatchers.Main + job)

    // Flag pour indiquer si les aliments doivent être supprimés avant l'importation
    var shouldClearFoodsBeforeImport: Boolean = false

    val isImporting: StateFlow<Boolean> = animalListViewModel.isImportingAnimals

    private val _isImportingNutritionalRequirements = MutableStateFlow(false)
    val isImportingNutritionalRequirements: StateFlow<Boolean> =
            _isImportingNutritionalRequirements.asStateFlow()

    private val _nutritionalRequirementImportResultMessage = MutableStateFlow<String?>(null)
    val nutritionalRequirementImportResultMessage: StateFlow<String?> =
            _nutritionalRequirementImportResultMessage.asStateFlow()

    /**
     * Importe des références nutritionnelles à partir d'une chaîne JSON avec sauvegarde automatique
     *
     * @param jsonContent Le contenu JSON à désérialiser (.vbnr.json format)
     */
    internal fun pickNutritionalRequirementsFile() {
        fr.vetbrain.vetnutri_mp.launchJsonFileImport(
            coroutineScope, ::setNutritionalRequirementImportError
        ) { content -> importNutritionalRequirementsFromJson(content) }
    }

    fun importNutritionalRequirementsFromJson(jsonContent: String) {
        _isImportingNutritionalRequirements.value = true
        _nutritionalRequirementImportResultMessage.value = translate("settings.importRunning")

        coroutineScope.launch {
            try {
                // Vider les résolutions problématiques précédentes
                ImportUtils.clearResolutionsProblematiques()

                // Utiliser la version suspend avec sauvegarde automatique
                val references =
                        ImportUtils.importNutritionalRequirementsFromJson(
                                jsonContent = jsonContent,
                                referenceRepository = referenceRepository,
                                equationRepository = equationRepository,
                                biblioRefRepository = biblioRefRepository,
                                sauvegarderEnBase = true // Sauvegarde automatique activée
                        )

                if (references.isNotEmpty()) {
                    val nonReconnus = ImportUtils.nutrimentsNonReconnus()
                    _nutritionalRequirementImportResultMessage.value =
                            buildList {
                                add(translate("importReferentiels.succes", "${references.size}"))
                                add("")
                                references.forEachIndexed { index, ref ->
                                    val stade = if (ref.maladie) ref.nomMaladie else ref.stadePhysio.translateEnum()
                                    add(translate("importReferentiels.ligne", "${index + 1}", ref.nom, ref.espece.translateEnum(), stade))
                                    add(translate("importReferentiels.detail", "${nombreEquations(ref)}", "${ref.getAllBiblioRefs().size}"))
                                }
                                add("")
                                add(
                                        if (nonReconnus.isEmpty()) translate("importReferentiels.nutrimentsOk")
                                        else translate("importReferentiels.nutrimentsProblemes", nonReconnus.joinToString(", "))
                                )
                            }.joinToString("\n")
                } else {
                    _nutritionalRequirementImportResultMessage.value =
                            translate("importReferentiels.vide")
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.e("ImportViewModel", e.message ?: "Erreur", e)
                _nutritionalRequirementImportResultMessage.value =
                        translate("importReferentiels.erreur", e.messageLisible())
            } finally {
                _isImportingNutritionalRequirements.value = false
            }
        }
    }

    private fun nombreEquations(ref: ReferenceEv): Int =
            listOfNotNull(ref.equationBEE, ref.equationBW, ref.equationDEcom, ref.equationDEraw).size + ref.equationsNut.size

    /** Réinitialise les résultats d'importation */
    fun resetImportResult() {
        _nutritionalRequirementImportResultMessage.value = null
        animalListViewModel.resetImportResult()
    }

    /**
     * Définit une erreur d'importation pour les références nutritionnelles
     *
     * @param message Le message d'erreur à afficher
     */
    fun setNutritionalRequirementImportError(message: String) {
        _nutritionalRequirementImportResultMessage.value = "❌ $message"
        _isImportingNutritionalRequirements.value = false
    }

    /**
     * Vrai quand l'appareil est associé à un espace : la base d'aliments est alors gérée par le
     * serveur de synchronisation et ne doit pas être vidée avant un import.
     */
    suspend fun catalogueGereParLeServeur(): Boolean =
            try {
                synchronisation?.catalogueGereParLeServeur() == true
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("ImportViewModel", "État de la synchronisation illisible : ${e.message}")
                false
            }

    /** Délègue l'importation des animaux à la fonction de plateforme spécifique */
    fun importAnimalsFromFileUI() {
        val viderAliments = shouldClearFoodsBeforeImport
        shouldClearFoodsBeforeImport = false
        if (!viderAliments) {
            fr.vetbrain.vetnutri_mp.importAnimalsFromFile(animalListViewModel, clearFoodsBeforeImport = false)
            return
        }
        coroutineScope.launch {
            if (catalogueGereParLeServeur()) {
                UserErrors.report(translate("erreur.actionImpossible", translate("catalogue.verrouille")))
                return@launch
            }
            fr.vetbrain.vetnutri_mp.importAnimalsFromFile(animalListViewModel, clearFoodsBeforeImport = true)
        }
    }

    /**
     * Délègue l'importation des références nutritionnelles à la fonction de plateforme spécifique
     */
    fun importNutritionalRequirementsFromFileUI() {
        fr.vetbrain.vetnutri_mp.importNutritionalRequirementsFromFile(this)
    }

    // Appelé par le ViewModelStore quand l'écran est quitté (rememberViewModel)

    override fun onCleared() {
        coroutineScope.cancel()
    }
}
