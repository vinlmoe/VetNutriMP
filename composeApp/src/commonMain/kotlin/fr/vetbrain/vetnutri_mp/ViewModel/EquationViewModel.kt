package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Data.Equation
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.CustomNutrient
import fr.vetbrain.vetnutri_mp.Enumer.CustomNutrientRegistry
import fr.vetbrain.vetnutri_mp.Enumer.EquationKind
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMin
import fr.vetbrain.vetnutri_mp.Enumer.NutrientResolver
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Enumer.VariableKind
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.ExpressionEvaluator
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.VariablesEquation
import fr.vetbrain.vetnutri_mp.Utils.genUUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ViewModel pour gérer les équations
 *
 * @param equationRepository Repository pour accéder aux équations
 * @param biblioRepository Repository pour accéder aux références bibliographiques
 * @param referenceRepository Repository pour accéder aux références
 */
class EquationViewModel(
        private val equationRepository: EquationRepository,
        private val biblioRepository: BiblioRefRepository,
        private val referenceRepository: ReferenceEvRepositoryInterface
) : ViewModel() {
    private val coroutineScope = viewModelScope

    // État d'édition
    private val _currentEquation = MutableStateFlow(Equation())
    val currentEquation: StateFlow<Equation> = _currentEquation.asStateFlow()

    // Liste des références bibliographiques
    private val _biblioRefs = MutableStateFlow<List<BiblioRef>>(emptyList())
    val biblioRefs: StateFlow<List<BiblioRef>> = _biblioRefs.asStateFlow()

    // État de sélection d'une référence bibliographique
    private val _selectedBiblioRef = MutableStateFlow<BiblioRef?>(null)

    // Ce qui a empêché une opération ; une réussite se voit à l'écran et ne dit rien
    private val _operationMessage = MutableStateFlow<String?>(null)
    val operationMessage: StateFlow<String?> = _operationMessage.asStateFlow()

    // État indiquant si une sauvegarde a été effectuée avec succès
    private val _saveSuccessful = MutableStateFlow(false)
    val saveSuccessful: StateFlow<Boolean> = _saveSuccessful.asStateFlow()

    // État de chargement
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    // Liste des équations disponibles
    private val _equations = MutableStateFlow<List<Equation>>(emptyList())
    val equations: StateFlow<List<Equation>> = _equations.asStateFlow()

    // Toutes les références disponibles (pour l'assignation multi-références)
    private val _allReferences = MutableStateFlow<List<ReferenceEv>>(emptyList())
    val allReferences: StateFlow<List<ReferenceEv>> = _allReferences.asStateFlow()

    // Références à associer/dissocier lors de la prochaine sauvegarde (cas d'une équation
    // pas encore enregistrée, où l'association ne peut pas encore être persistée)
    private val _pendingReferenceUuids = MutableStateFlow<Set<String>>(emptySet())
    val pendingReferenceUuids: StateFlow<Set<String>> = _pendingReferenceUuids.asStateFlow()

    // Variables d'état privées
    private val _unrecognizedVariables = MutableStateFlow<List<String>>(emptyList())
    val unrecognizedVariables: StateFlow<List<String>> = _unrecognizedVariables.asStateFlow()

    // Variables reconnues (calculées dynamiquement à partir du script)
    val recognizedVariables: StateFlow<List<String>> =
            currentEquation
                    .map { equation ->
                        if (equation.equationScript.isBlank()) {
                            emptyList()
                        } else {
                            val variablesUtilisees =
                                    ExpressionEvaluator.extraireVariables(equation.equationScript)
                            variablesUtilisees.mapNotNull { VariablesEquation.libelle(it) }
                        }
                    }
                    .stateIn(
                            scope = viewModelScope,
                            started = SharingStarted.WhileSubscribed(5000),
                            initialValue = emptyList()
                    )

    init {
        loadEquations()
        loadBiblioRefs()
        loadAllReferences()
    }

    /** Charge la liste des équations disponibles */
    fun loadEquations() {
        coroutineScope.launch(AppDispatchers.IO) {
            try {
                _isLoading.value = true
                _operationMessage.value = null

                // Charger toutes les équations du repository
                val equationsList = equationRepository.getAllEquations()
                _equations.value = equationsList
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _operationMessage.value = message("equation.vm.loadErrorFormat", e)
                AppLog.e("EquationViewModel", e.message ?: "Erreur", e)
            } finally {
                _isLoading.value = false
            }
        }
    }

    /** Charge toutes les références nutritionnelles pour l'assignation multi-références */
    fun loadAllReferences() {
        coroutineScope.launch(AppDispatchers.IO) {
            try {
                _allReferences.value = referenceRepository.getAll()
            } catch (ignored: Exception) { ignored.rethrowIfCancellation(); AppLog.d("EquationViewModel", "Exception ignorée : ${ignored.message}") }
        }
    }

    /** Charge les références bibliographiques */
    fun loadBiblioRefs() {
        coroutineScope.launch {
            try {
                biblioRepository.getAllBiblioRefs().collect { refs -> _biblioRefs.value = refs }
            } catch (e: Exception) { e.rethrowIfCancellation(); AppLog.d("EquationViewModel", "Exception ignorée : ${e.message}") }
        }
    }

    /** Duplique une équation (tous les champs conservés, nouvel UUID) et l'enregistre */
    fun duplicateEquation(source: Equation) {
        coroutineScope.launch(AppDispatchers.IO) {
            try {
                // Créer une duplication complète de l'équation avec un nouvel UUID
                val duplicated =
                        source.copy(
                                uuid = genUUID(),
                                name = source.name + translate("general.copySuffix"),
                                // Conserver tous les autres champs :
                                description = source.description,
                                equationScript = source.equationScript,
                                bib = source.bib, // Garder la même référence bibliographique
                                specie = source.specie,
                                kind = source.kind,
                                nutrient = source.nutrient,
                                consistent = source.consistent,
                                variables =
                                        source.variables
                                                .toMutableList(), // Copier la liste des variables
                                correctionFactor = source.correctionFactor,
                                ratio = source.ratio,
                                creationDate =
                                        source.creationDate, // Garder la date de création originale
                                lastUpdate = source.lastUpdate // Garder la dernière mise à jour
                                // originale
                                )

                equationRepository.saveEquation(duplicated)
                loadEquations()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _operationMessage.value = message("equation.vm.duplicateErrorFormat", e)
            }
        }
    }

    /** Crée une nouvelle équation */
    fun createNewEquation() {
        _currentEquation.value = Equation()
        _pendingReferenceUuids.value = emptySet()
        _unrecognizedVariables.value = emptyList()
    }

    /**
     * Associe/dissocie en attente une référence pour une équation pas encore enregistrée.
     * L'association réelle sera persistée lors de l'appel à `saveCurrentEquation()`.
     */
    fun togglePendingReferenceAssociation(referenceUuid: String) {
        val current = _pendingReferenceUuids.value
        _pendingReferenceUuids.value =
                if (referenceUuid in current) current - referenceUuid else current + referenceUuid
    }

    /** Charge une équation par son ID */
    fun loadEquation(equationId: String) {
        _isLoading.value = true
        coroutineScope.launch {
            try {
                val equation = equationRepository.getEquationById(equationId)
                if (equation != null) {
                    _currentEquation.value = equation
                    _unrecognizedVariables.value =
                            ExpressionEvaluator.extraireVariables(equation.equationScript)
                                    .filterNot { VariablesEquation.estConnue(it) }
                } else {
                    _operationMessage.value = translate("equation.vm.notFound")
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _operationMessage.value = message("equation.vm.loadErrorFormat", e)
            } finally {
                _isLoading.value = false
            }
        }
    }

    /** Met à jour le nom de l'équation */
    fun updateName(name: String) {
        val currentValue = _currentEquation.value
        _currentEquation.value = currentValue.copy(name = name)
    }

    /** Met à jour la description de l'équation */
    fun updateDescription(description: String) {
        val currentValue = _currentEquation.value
        _currentEquation.value = currentValue.copy(description = description)
    }

    /** Met à jour le type de l'équation */
    fun updateKind(kind: EquationKind) {
        val currentValue = _currentEquation.value
        _currentEquation.value = currentValue.copy(kind = kind)
    }

    /** Met à jour le script de l'équation */
    fun updateEquationScript(script: String) {
        val currentValue = _currentEquation.value
        _currentEquation.value = currentValue.copy(equationScript = script)

        // Analyser le script pour détecter automatiquement les variables utilisées
        analyzeScriptForVariables(script)
    }

    /** Met à jour le flag ratio de l'équation */
    fun updateRatio(ratio: Boolean) {
        val currentValue = _currentEquation.value
        _currentEquation.value = currentValue.copy(ratio = ratio)
    }

    /** Analyse le script pour détecter et gérer automatiquement les variables */
    private fun analyzeScriptForVariables(script: String) {
        // Utiliser le nouveau parser pour extraire les variables
        val variablesUtilisees = ExpressionEvaluator.extraireVariables(script)

        // Récupérer toutes les variables VariableKind possibles
        val allVariableKinds = VariableKind.entries

        // Créer une liste des variables détectées qui correspondent à VariableKind
        val detectedVariables = mutableListOf<VariableKind>()
        val unrecognizedVars = mutableListOf<String>()

        // Classer les variables trouvées
        variablesUtilisees.forEach { variable ->
            val correspondingVariableKind =
                    allVariableKinds.find { it.label == variable || it.variable == variable }
            if (correspondingVariableKind != null) {
                detectedVariables.add(correspondingVariableKind)
            } else {
                // Vérifier si c'est une variable de nutriment
                if (!VariablesEquation.estNutriment(variable)) {
                    unrecognizedVars.add(variable)
                }
            }
        }

        // Mettre à jour la liste des variables de l'équation
        val currentValue = _currentEquation.value
        _currentEquation.value = currentValue.copy(variables = detectedVariables.toMutableList())

        // Mettre à jour la liste des variables non reconnues
        _unrecognizedVariables.value = unrecognizedVars
    }

    /** Met à jour la note bibliographique */
    fun updateBibNote(note: String) {
        val currentValue = _currentEquation.value
        val updatedBib = currentValue.bib.copy(comments = note)
        _currentEquation.value = currentValue.copy(bib = updatedBib)
    }

    /** Met à jour l'espèce d'application de l'équation */
    fun updateSpecie(specie: Espece?) {
        val currentValue = _currentEquation.value
        _currentEquation.value = currentValue.copy(specie = specie)
    }

    /**
     * Met à jour le nutriment associé à l'équation (pour les types NEED et COMPLEMENTARY_NUTRIENT)
     */
    fun updateNutrient(nutrient: Nutrient?) {
        val currentValue = _currentEquation.value
        _currentEquation.value = currentValue.copy(nutrient = nutrient)
    }

    /** Vérifie si le type d'équation actuel nécessite un nutriment */
    fun isNutrientRequired(): Boolean {
        val currentValue = _currentEquation.value
        return currentValue.kind == EquationKind.NEED ||
                currentValue.kind == EquationKind.COMPLEMENTARY_NUTRIENT
    }

    /** Obtient la liste de tous les nutriments disponibles */
    fun getAllNutrients(): List<Nutrient> {
        val nutrientsMain = NutrientMain.entries.toList()
        val nutrientsLipides = NutrientLipid.entries.toList()
        val nutrientsVitamines = NutrientVitam.entries.toList()
        val nutrientsMacro = NutrientMacro.entries.toList()
        val nutrientsMin = NutrientMin.entries.toList()
        val acideAmines = AAEnum.entries.toList()
        val nutrientAnalysis = NutrientAnalysis.entries.toList()

        return nutrientsMain +
                nutrientsLipides +
                nutrientsVitamines +
                nutrientsMacro +
                nutrientsMin +
                nutrientAnalysis +
                acideAmines +
                CustomNutrientRegistry.all()
    }

    /** Efface le message d'opération */
    fun clearOperationMessage() {
        _operationMessage.value = null
        _saveSuccessful.value = false
    }

    /**
     * Associe ou dissocie une équation de la liste equationsNut d'une référence.
     * Persiste le changement et rafraîchit allReferences.
     */
    fun toggleEquationForReference(equation: Equation, reference: ReferenceEv) {
        coroutineScope.launch(AppDispatchers.IO) {
            try {
                val isAssociated = reference.equationsNut.any { it.uuid == equation.uuid }
                val updated = reference.deepCopy()
                if (isAssociated) {
                    updated.equationsNut = ArrayList(updated.equationsNut.filter { it.uuid != equation.uuid })
                } else {
                    val list = ArrayList(updated.equationsNut)
                    list.add(equation)
                    updated.equationsNut = list
                }
                referenceRepository.update(updated)
                loadAllReferences()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _operationMessage.value = message("equation.vm.referencesErrorFormat", e)
            }
        }
    }

    /** Sauvegarde l'équation courante, retourne true si succès, false sinon */
    fun saveCurrentEquation(): Boolean {

        val equation = _currentEquation.value

        // Valider les données
        if (equation.name.isBlank()) {
            _operationMessage.value = translate("equation.vm.nameRequired")
            return false
        }

        if (equation.description.isBlank()) {
            _operationMessage.value = translate("equation.vm.descriptionRequired")
            return false
        }

        if (equation.equationScript.isBlank()) {
            _operationMessage.value = translate("equation.vm.scriptRequired")
            return false
        }

        // Vérifier si la bibliographie est renseignée
        if (equation.bib.completeRef.isBlank()) {
            _operationMessage.value = translate("equation.vm.biblioRequired")
            return false
        }

        // Valider la cohérence de l'équation
        val isConsistent = validerCoherenceEquation(equation.equationScript)

        // Mettre à jour le champ consistent de l'équation
        val equationToSave = equation.copy(consistent = isConsistent)
        _currentEquation.value = equationToSave

        coroutineScope.launch {
            _isLoading.value = true
            try {
                equationRepository.saveEquation(equationToSave)

                // Appliquer les associations de références en attente (cas d'une création)
                val pendingUuids = _pendingReferenceUuids.value
                if (pendingUuids.isNotEmpty()) {
                    val referencesToAssociate =
                            _allReferences.value.filter { it.uuid in pendingUuids }
                    referencesToAssociate.forEach { reference ->
                        toggleEquationForReference(equationToSave, reference)
                    }
                    _pendingReferenceUuids.value = emptySet()
                }

                _saveSuccessful.value = true
                // Recharger immédiatement les listes utilisées par les écrans d'édition
                loadEquations()
                loadBiblioRefs()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _operationMessage.value = message("equation.vm.saveErrorFormat", e)
                _saveSuccessful.value = false
            } finally {
                _isLoading.value = false
            }
        }

        return true
    }

    /**
     * Valide la cohérence d'une équation en vérifiant que toutes les variables sont reconnues et
     * que l'expression est évaluable
     */
    private fun validerCoherenceEquation(script: String): Boolean {
        if (script.isBlank()) {
            return false
        }

        try {
            // Extraire les variables de l'expression
            val variablesInExpression = ExpressionEvaluator.extraireVariables(script)

            // Vérifier les références circulaires selon le type d'équation
            val equation = _currentEquation.value
            val hasCircularReference =
                    when (equation.kind) {
                        EquationKind.ENERGYNEED -> {
                            // Interdire BE et BEE dans les équations de besoin énergétique
                            val forbiddenVars =
                                    variablesInExpression.filter { it in setOf("BE", "BEE") }
                            if (forbiddenVars.isNotEmpty()) {
                                UserErrors.report(translate("equation.vm.circulaireEnergie"))
                                true
                            } else false
                        }
                        EquationKind.MW -> {
                            // Interdire MW dans les équations de poids métabolique
                            val forbiddenVars = variablesInExpression.filter { it == "MW" }
                            if (forbiddenVars.isNotEmpty()) {
                                UserErrors.report(translate("equation.vm.circulairePoids"))
                                true
                            } else false
                        }
                        else -> false
                    }

            if (hasCircularReference) {
                return false
            }

            // Vérifier que toutes les variables sont reconnues
            val unrecognizedVariables =
                    variablesInExpression.filterNot { VariablesEquation.estConnue(it) }

            if (unrecognizedVariables.isNotEmpty()) {
                return false
            }

            // Tester l'évaluabilité de l'expression avec des valeurs par défaut
            val testVariables = mutableMapOf<String, Double>()
            variablesInExpression.forEach { variable ->
                testVariables[variable] =
                        when (variable) {
                            "BW" -> 25.0
                            "BEE" -> 400.0
                            "MW" -> 15.0
                            "iBW" -> 20.0
                            "AW" -> 30.0
                            "L" -> 6.0
                            "wG" -> 8.0
                            "wL" -> 4.0
                            else -> {
                                // Pour les variables de nutriments, utiliser une valeur par défaut
                                if (VariablesEquation.estNutriment(variable)) {
                                    10.0
                                } else {
                                    // Pour les variables VariableKind
                                    1.0
                                }
                            }
                        }
            }

            // Tenter d'évaluer l'expression
            val result = ExpressionEvaluator.evaluer(script, testVariables)
            val isEvaluable = result != null && !result.isNaN() && result.isFinite()

            return isEvaluable
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            return false
        }
    }

    /** Supprime une équation par son identifiant */
    fun deleteEquationById(equationId: String) {
        if (equationId.isEmpty()) {
            return
        }

        coroutineScope.launch {
            _isLoading.value = true
            try {
                equationRepository.deleteEquation(equationId)
                loadEquations()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _operationMessage.value = message("equation.vm.deleteErrorFormat", e)
            } finally {
                _isLoading.value = false
            }
        }
    }

    /** Sélectionne une référence bibliographique existante */
    fun selectBiblioRef(biblioRef: BiblioRef?) {
        _selectedBiblioRef.value = biblioRef
        _currentEquation.value = _currentEquation.value.copy(bib = biblioRef ?: BiblioRef())
    }

    private fun message(cle: String, e: Exception): String =
            translate(cle, e.message ?: translate("general.unknownError"))
}
