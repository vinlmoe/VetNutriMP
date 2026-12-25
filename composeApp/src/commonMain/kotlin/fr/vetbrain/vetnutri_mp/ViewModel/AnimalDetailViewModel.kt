package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.orUserError

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.signalerEchecEnregistrement
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.vetbrain.vetnutri_mp.Data.CalculMetabolique
import fr.vetbrain.vetnutri_mp.Data.*
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ComparaisonNutriment
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationKeyword
import fr.vetbrain.vetnutri_mp.Data.PreferencesEspece
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.RationAggregator
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.RationAnalysisScope
import fr.vetbrain.vetnutri_mp.Enumer.TypeExpressionBesoin
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Ration as RationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.ConsultationRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Repository.FoodRepository
import fr.vetbrain.vetnutri_mp.Repository.PreferencesRepository
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.EquationEvaluator
import fr.vetbrain.vetnutri_mp.Utils.ExpressionEvaluator
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Énumération des différentes sections de la vue détaillée d'un animal */
enum class AnimalDetailSection {
    IDENTIFICATION, // Informations d'identification de l'animal
    CONSULTATIONS, // Liste des consultations
    RATIONS, // Vue des rations
    GRAPHIQUE, // Analyse graphique des rations
    GRAPHIQUE_ALIMENTS, // Analyse graphique des aliments
    EXPORT
}

/**
 * Détails animal (consultations, rations, analyses).
 * - Charge/observe animal, consultations, rations, préférences espèce et références.
 * - Fournit analyses nutritionnelles (cache court terme) et calculs métaboliques.
 * - Gère états d'édition (consultation/ration/animal), imports/export et navigation de section.
 * - Multiplateforme : scope coroutines interne (pas de ViewModel Android).
 */
class AnimalDetailViewModel(
        private val consultationRepository: ConsultationRepository,
        private val animalRepository: AnimalRepository,
        private val referenceRepository: ReferenceEvRepositoryInterface,
        private val preferencesRepository: PreferencesRepository,
        val foodRepository: FoodRepository,
        private val equationRepository: EquationRepository? = null,
        private val recipeRepository: fr.vetbrain.vetnutri_mp.Repository.RecipeRepository? = null,
        private val conseilRepository: fr.vetbrain.vetnutri_mp.Repository.ConseilRepository? = null
) : ViewModel() {
    private val job = SupervisorJob()
    private val viewModelScope = CoroutineScope(AppDispatchers.Main + job)
    private val _animal = MutableStateFlow<AnimalEv?>(null)
    val animal: StateFlow<AnimalEv?> = _animal.asStateFlow()

    /**
     * Préférences de l'application (praticien, nutriments affichés), partagées avec l'écran
     * Paramètres : une modification y est visible ici sans recharger. null avant la première lecture.
     */
    val preferences: StateFlow<PreferencesApplication?> = preferencesRepository.preferencesFlow

    /** Préférences courantes, lues sur le stockage si ce n'est pas encore fait */
    suspend fun getLoadedPreferences(): PreferencesApplication =
            preferencesRepository.getLoadedPreferences()

    /** Enregistre les aliments de [ration] comme nouvelle recette nommée [nom]. */
    suspend fun saveRationAsRecipe(ration: Ration, nom: String) {
        if (!ecritureAutorisee()) return
        val depot = recipeRepository ?: error("dépôt des recettes non fourni")
        val recette = depot.createRecipe(name = nom, espece = ration.espece, description = null)
        depot.replaceAliments(recette.uuid, ration.alimentMutableList)
    }

    /** Recettes de l'utilisateur, pour le dialogue de recettes de l'onglet Rations. */
    val recipeLibrary: RecipeLibrary =
            object : RecipeLibrary {
                private val depot get() = recipeRepository ?: error("dépôt des recettes non fourni")

                override suspend fun loadRecipes(): List<Ration> =
                        depot.getAllRecipes().map { recette ->
                            val aliments =
                                    recette.alimentMutableList.map { aliment ->
                                        aliment.copy(aliment = aliment.refAlimUnif?.let { foodRepository.getFoodById(it) })
                                    }
                            recette.copy(alimentMutableList = aliments.toMutableList())
                        }

                override suspend fun cloneRecipe(recipeId: String) {
                    depot.cloneRecipe(recipeId)
                }

                override suspend fun deleteRecipe(recipeId: String) = depot.deleteRecipe(recipeId)

                override suspend fun createRecipe(name: String) {
                    depot.createRecipe(name, null, null)
                }
            }

    /** Conseils actifs proposés pour l'ordonnance (liste vide sans dépôt de conseils). */
    suspend fun getActiveAdvices(): Result<List<fr.vetbrain.vetnutri_mp.Export.HtmlSection>> =
            conseilRepository?.getConseilsActifs() ?: Result.success(emptyList())

    private val _selectedConsultation = MutableStateFlow<ConsultationEv?>(null)
    val selectedConsultation: StateFlow<ConsultationEv?> = _selectedConsultation.asStateFlow()

    private val _selectedRation = MutableStateFlow<Ration?>(null)
    val selectedRation: StateFlow<Ration?> = _selectedRation.asStateFlow()

    // Périmètre d'analyse : ration unique (défaut) ou agrégat de toutes les rations actuelles /
    // proposées de la consultation, en moyenne pondérée par le coefficient de chaque ration.
    private val _rationAnalysisScope = MutableStateFlow(RationAnalysisScope.RATION_UNIQUE)
    val rationAnalysisScope: StateFlow<RationAnalysisScope> = _rationAnalysisScope.asStateFlow()

    // Ration individuelle à restaurer quand on quitte un périmètre groupé
    private var rationAvantGroupe: Ration? = null

    // --- Troupeau ---------------------------------------------------------------------------
    // Pour un troupeau, les rations sont saisies en quantités pour tout le groupe. Choisir un type
    // d'animaux fait analyser la ration d'un animal de ce type (quantités × Bᵢ / Σ nⱼ·Bⱼ) avec son
    // poids, son référentiel et son K : toute l'analyse de ration existante est ainsi réutilisée.
    // Cette ration par animal est virtuelle (jamais enregistrée) et en lecture seule.

    private val _typeTroupeauAnalyse = MutableStateFlow<String?>(null)
    /** Type d'animaux analysé (null = ration du groupe). */
    val typeTroupeauAnalyse: StateFlow<String?> = _typeTroupeauAnalyse.asStateFlow()

    private val troupeau =
            AnalyseTroupeauConsultation(
                    referenceRepository, equationRepository,
                    { references.availableReferences.value }, viewModelScope
            )
    /** Répartition de la ration du groupe et synthèse des apports de chaque type. */
    val analyseTroupeau: StateFlow<AnalyseTroupeau?> = troupeau.analyse

    /** Apports au troupeau entier comparés aux besoins sommés (calculés une fois par analyse). */
    val apportsTroupeauEntier: StateFlow<List<LigneApportTroupeau>> = troupeau.apportsTroupeauEntier

    /**
     * Consultation utilisée par l'analyse : la consultation sélectionnée, ou pour un troupeau
     * dont un type est analysé, cette consultation vue depuis un animal du type (poids,
     * référentiel, K et variables du type).
     */
    val consultationAnalysee: StateFlow<ConsultationEv?> =
            combine(_selectedConsultation, _typeTroupeauAnalyse, _animal) { c, typeId, a ->
                        consultationPourAnalyse(c, typeId, a)
                    }
                    .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Dernière ration par animal publiée (pour la distinguer d'une ration réelle). */
    private var rationProjeteeTroupeau: Ration? = null

    // Section actuellement sélectionnée dans la vue détaillée
    private val _currentSection = MutableStateFlow(AnimalDetailSection.IDENTIFICATION)
    val currentSection: StateFlow<AnimalDetailSection> = _currentSection.asStateFlow()

    var isEditingConsultation by mutableStateOf(false)
        private set

    var isEditingRation by mutableStateOf(false)
        private set

    var isEditingAnimal by mutableStateOf(false)
        private set

    // État pour l'ajout de poids supplémentaire
    var isAddingWeight by mutableStateOf(false)
        private set

    // Liste de tous les aliments disponibles (StateFlow pour observation par Compose)
    private val _availableFoods = MutableStateFlow<List<AlimentEv>>(emptyList())
    val availableFoods: StateFlow<List<AlimentEv>> = _availableFoods.asStateFlow()

    // État de chargement des aliments (StateFlow pour observation par Compose)
    private val _isLoadingFoods = MutableStateFlow(false)
    val isLoadingFoods: StateFlow<Boolean> = _isLoadingFoods.asStateFlow()

    // Sérialise les enregistrements de consultation : sans cela, deux sauvegardes lancées coup sur
    // coup (ex. éditions rapides d'un plan évolutif) peuvent se terminer dans le désordre et la
    // plus ancienne écraser la plus récente.
    private val consultationSaveMutex = Mutex()
    // Consultation sélectionnée avant la création d'un brouillon : on y revient en cas d'annulation
    private var consultationAvantBrouillon: String? = null
    // StateFlow pour stocker les préférences de l'espèce de l'animal
    private val _speciesPreferences = MutableStateFlow<PreferencesEspece?>(null)
    val speciesPreferences: StateFlow<PreferencesEspece?> = _speciesPreferences.asStateFlow()

    // Dérivé de speciesPreferences — recalculé automatiquement à chaque changement d'espèce
    val typeExpressionBesoin: StateFlow<TypeExpressionBesoin?> = _speciesPreferences
            .map { it?.getTypeExpressionBesoinEnum() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    // Override en mémoire (non sauvegardé) pour l'expression des besoins
    private val _typeExpressionBesoinOverride = MutableStateFlow<TypeExpressionBesoin?>(null)
    val typeExpressionBesoinOverride: StateFlow<TypeExpressionBesoin?> =
            _typeExpressionBesoinOverride.asStateFlow()

    // États en mémoire pour les recherches d'aliments (réinitialisés au changement d'animal)
    private val _addAlimentFilters = MutableStateFlow(FoodSearchFilters())
    val addAlimentFilters: StateFlow<FoodSearchFilters> = _addAlimentFilters.asStateFlow()
    private val _addAlimentSelectedFoodId = MutableStateFlow<String?>(null)
    val addAlimentSelectedFoodId: StateFlow<String?> = _addAlimentSelectedFoodId.asStateFlow()

    private val _analyseSelectionFilters = MutableStateFlow(FoodSearchFilters())
    val analyseSelectionFilters: StateFlow<FoodSearchFilters> =
            _analyseSelectionFilters.asStateFlow()

    // Référentiels et mots-clés proposés dans les consultations
    private val references =
            ReferencesConsultation(referenceRepository, consultationRepository, viewModelScope)
    val availableReferences: StateFlow<List<ReferenceEv>> = references.availableReferences
    val isLoadingReferences: StateFlow<Boolean> = references.isLoadingReferences
    val availableKeywords: StateFlow<List<ConsultationKeyword>> = references.availableKeywords

    // StateFlow pour gérer l'affichage de la vue plein écran de consultation
    private val _showFullScreenEdit = MutableStateFlow(false)
    val showFullScreenEdit: StateFlow<Boolean> = _showFullScreenEdit.asStateFlow()

    // Groupe des calculs métaboliques — mis à jour atomiquement pour éviter les états partiels
    private data class ValeursMetaboliques(
            val referenceUtilisee: ReferenceEv? = null,
            // Poids (kg) réellement utilisé : poids de l'étape pour un plan évolutif
            val poidsCorps: Double? = null,
            val poidsMetabolique: Double? = null,
            val besoinEnergetiqueStandard: Double? = null,
            val besoinEnergetiqueTotal: Double? = null
    )
    private val _valeursMetaboliques = MutableStateFlow(ValeursMetaboliques())

    // API publique inchangée — chaque flow est dérivé du groupe
    val referenceUtilisee: StateFlow<ReferenceEv?> = _valeursMetaboliques
            .map { it.referenceUtilisee }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val poidsMetabolique: StateFlow<Double?> = _valeursMetaboliques
            .map { it.poidsMetabolique }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val besoinEnergetiqueStandard: StateFlow<Double?> = _valeursMetaboliques
            .map { it.besoinEnergetiqueStandard }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val besoinEnergetiqueTotal: StateFlow<Double?> = _valeursMetaboliques
            .map { it.besoinEnergetiqueTotal }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    /**
     * Poids (kg) utilisé pour les besoins de la ration sélectionnée : poids propre de l'étape pour
     * un plan évolutif, sinon poids effectif de la consultation.
     */
    val poidsEffectif: StateFlow<Double?> = _valeursMetaboliques
            .map { it.poidsCorps }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Énergie additionnelle issue des références maladies (calculée via EquationEvaluator)
    private val _energieAdditionnelle = MutableStateFlow(0.0)
    val energieAdditionnelle: StateFlow<Double> = _energieAdditionnelle.asStateFlow()

    // ✨ États pour l'analyse graphique des aliments
    private val _alimentsSelectionnes = MutableStateFlow<List<AlimentEv>>(emptyList())
    val alimentsSelectionnes: StateFlow<List<AlimentEv>> = _alimentsSelectionnes.asStateFlow()

    /** Groupe B (facultatif) comparé aux aliments sélectionnés par des boîtes à moustaches. */
    private val _alimentsGroupeB = MutableStateFlow<List<AlimentEv>>(emptyList())
    val alimentsGroupeB: StateFlow<List<AlimentEv>> = _alimentsGroupeB.asStateFlow()

    /** Comparaison A/B activée par l'utilisateur (désactivée par défaut, pour alléger la vue). */
    private val _comparaisonActive = MutableStateFlow(false)
    val comparaisonActive: StateFlow<Boolean> = _comparaisonActive.asStateFlow()

    fun setComparaisonActive(active: Boolean) {
        _comparaisonActive.value = active
    }

    /** Noms donnés aux groupes A et B (vide = « Groupe A », « Groupe B »). */
    private val _nomGroupeA = MutableStateFlow("")
    val nomGroupeA: StateFlow<String> = _nomGroupeA.asStateFlow()
    private val _nomGroupeB = MutableStateFlow("")
    val nomGroupeB: StateFlow<String> = _nomGroupeB.asStateFlow()

    private val _showAnalyseGraphique = MutableStateFlow(false)
    val showAnalyseGraphique: StateFlow<Boolean> = _showAnalyseGraphique.asStateFlow()

    init {
        // Démarrer automatiquement l'observation des aliments
        loadAvailableFoods()
        viewModelScope.launch { getLoadedPreferences() }
    }

    /**
     * S'abonne au Flow des aliments pour recevoir des mises à jour automatiques quand de nouveaux
     * aliments sont ajoutés ou modifiés
     */
    fun loadAvailableFoods() {
        _isLoadingFoods.value = true

        // S'abonner au Flow réactif des aliments pour des mises à jour automatiques
        // Utiliser onEach + launchIn pour lancer l'observation en arrière-plan
        foodRepository
                .observeAllFoods()
                .onEach { aliments: List<AlimentEv> ->

                    // Convertir en version légère pour l'affichage (sans valMap pour les
                    // performances)
                    _availableFoods.value =
                            aliments.map { aliment: AlimentEv ->
                                aliment.copy(
                                        valMap = mutableMapOf()
                                ) // Vider valMap pour les performances
                            }

                    if (_isLoadingFoods.value) {
                        _isLoadingFoods.value = false
                    }
                }
                .catch { e ->
                    AppLog.e("AnimalDetailViewModel", e.message ?: "Erreur", e)
                    _availableFoods.value = emptyList()
                    _isLoadingFoods.value = false
                }
                .launchIn(viewModelScope)
    }

    /** Charge un aliment complet avec toutes ses données nutritionnelles */
    fun loadCompleteFood(uuid: String, onComplete: (AlimentEv?) -> Unit) {
        viewModelScope.launch {
            try {
                val alimentComplet = foodRepository.getFoodById(uuid)
                onComplete(alimentComplet)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.e("AnimalDetailViewModel", e.message ?: "Erreur", e)
                onComplete(null)
            }
        }
    }

    /** Ajoute un aliment à une ration */
    @OptIn(ExperimentalUuidApi::class)
    fun addAlimentToRation(ration: Ration, aliment: AlimentEv, quantite: Double) {
        if (!ecritureAutorisee()) return
        // Refus sur la ration virtuelle du mode groupé : elle n'existe pas en base
        if (RationAggregator.estRationGroupee(ration.uuid)) return

        viewModelScope.launch {
            try {
                // Si l'aliment n'a pas de valeurs nutritionnelles (car c'est une version légère),
                // récupérer l'aliment complet depuis le repository
                val alimentComplet =
                        if (aliment.valMap.isEmpty()) {
                            // Utiliser la méthode statique du companion object pour éviter le
                            // problème de null
                            val alimentCompletFromRepo = foodRepository.getFoodById(aliment.uuid)
                            alimentCompletFromRepo ?: aliment
                        } else {
                            aliment
                        }

                // Récupérer la version courante de la ration par son UUID (source de vérité)
                val consultationCourante: ConsultationEv? = _selectedConsultation.value
                val rationCourante: Ration =
                        consultationCourante?.rations?.firstOrNull { it.uuid == ration.uuid }
                                ?: ration

                val alimentRation =
                        AlimentRation(
                                uuid = Uuid.random().toString(),
                                aliment = alimentComplet,
                                quantite = quantite,
                                refRation = rationCourante.uuid,
                                refAlimUnif = alimentComplet.uuid
                        )

                // Copie de la ration avec l'aliment ; déjà présent, sa quantité est cumulée (la base
                // n'accepte qu'une ligne par aliment et par ration : une seconde ligne serait perdue)
                val updatedRation =
                        rationCourante.copy(
                                alimentMutableList =
                                        ajouterOuCumulerAliment(rationCourante.alimentMutableList, alimentRation)
                                                .toMutableList()
                        )

                // Mettre à jour la ration dans la consultation
                updateRationInConsultation(updatedRation)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    /**
     * @param consultationASelectionner consultation à ouvrir (ex. ration issue de l'exploration
     * multiration) ; par défaut, la plus récente
     */
    /** Ouvre une copie d'examen (sur sa consultation notée) ou un cas reçu pour avis, en lecture seule. */
    fun openAnimalReadOnly(animalId: String, consultationId: String?, onPret: () -> Unit) {
        // Lecture seule tout de suite : aucune écriture possible pendant le chargement
        _lectureSeule.value = true
        viewModelScope.launch {
            val animal = animalRepository.getAnimalById(animalId)
                    .orUserError(fr.vetbrain.vetnutri_mp.Localization.translate("lectureSeule.animalIntrouvable")) ?: return@launch
            setAnimal(animal, consultationASelectionner = consultationId, lectureSeule = true)
            onPret()
        }
    }

    /**
     * Ouvre la fiche (modifiable) de l'animal [animalId] s'il est dans cette base, sinon appelle
     * [onAbsent] : l'auteur d'un cas retrouve sa propre fiche, sauf supprimée ou gardée ailleurs.
     */
    /**
     * Fiche ouverte relue dans la base (après une synchronisation) : un cas part avec les
     * consultations faites ailleurs depuis l'ouverture (collègue, autre poste). Si [afficher] et
     * qu'aucune édition n'est en cours, la fiche affichée suit quand ses consultations ont changé.
     */
    suspend fun ficheAJour(afficher: Boolean): AnimalEv? {
        val actuelle = _animal.value ?: return null
        val relue = try {
            animalRepository.getAnimalById(actuelle.uuid)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("AnimalDetailViewModel", "Fiche non relue : ${e.message}")
            null
        } ?: return actuelle
        val empreinte = { a: AnimalEv -> a.versionEnLigne to a.consultations.map { it.uuid to it.versionEnLigne }.sortedBy { it.first } }
        if (afficher && empreinte(relue) != empreinte(actuelle) && _animal.value?.uuid == relue.uuid &&
                !isEditingConsultation && !isEditingRation && !isEditingAnimal) {
            setAnimal(relue)
        }
        return relue
    }

    fun openAnimalIfPresent(animalId: String, onAbsent: () -> Unit, onPret: () -> Unit) {
        viewModelScope.launch {
            val animal = animalRepository.getAnimalById(animalId)
            if (animal == null) {
                onAbsent()
            } else {
                setAnimal(animal, lectureSeule = false)
                onPret()
            }
        }
    }

    private val _lectureSeule = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Fiche ouverte en lecture seule (copie d'examen consultée depuis la notation, cas reçu pour avis). */
    val lectureSeule: kotlinx.coroutines.flow.StateFlow<Boolean> = _lectureSeule

    /**
     * Garde de toutes les écritures en base. En lecture seule, l'écriture est ignorée sans
     * message : la fiche enregistre d'elle-même en quittant une édition, et un bandeau permanent
     * indique déjà que rien n'est enregistré.
     */
    private fun ecritureAutorisee(): Boolean {
        if (!_lectureSeule.value) return true
        fr.vetbrain.vetnutri_mp.Utils.AppLog.d("AnimalDetailViewModel", "Écriture ignorée : fiche en lecture seule")
        return false
    }

    /**
     * @param lectureSeule true / false : mode imposé ; null (rechargement interne, ex. après un
     * partage) : le mode courant est gardé pour le même animal.
     */
    fun setAnimal(animal: AnimalEv, consultationASelectionner: String? = null, lectureSeule: Boolean? = null) {
        _lectureSeule.value = lectureSeule ?: (_animal.value?.uuid == animal.uuid && _lectureSeule.value)
        // Rechargement du même animal (ex. après un partage) : garder la consultation et la ration
        // choisies au lieu de revenir à la consultation la plus récente
        val memeAnimal = _animal.value?.uuid == animal.uuid
        val consultationPrecedente = _selectedConsultation.value?.uuid?.takeIf { memeAnimal }
        val rationPrecedente = _selectedRation.value?.uuid?.takeIf { memeAnimal }

        viewModelScope.launch {

            // Réinitialiser les états immédiatement pour éviter toute rémanence
            _selectedRation.value = null
            _selectedConsultation.value = null
            _rationAnalysisScope.value = RationAnalysisScope.RATION_UNIQUE
            rationAvantGroupe = null
            if (!memeAnimal) _typeTroupeauAnalyse.value = null
            rationProjeteeTroupeau = null
            troupeau.effacer()
            isEditingConsultation = false
            isEditingRation = false
            isEditingAnimal = false
            _showFullScreenEdit.value = false
            _typeExpressionBesoinOverride.value = null
            _addAlimentFilters.value = filtresAjoutAliment(animal)
            _addAlimentSelectedFoodId.value = null
            _analyseSelectionFilters.value = FoodSearchFilters()

            // DEBUG: Vérifier l'historique des poids de l'animal reçu

            animal.weightHistory.forEachIndexed { index, weight -> }

            // Conserver une référence à l'animal original
            val originalAnimal =
                    animal.copy(
                            // Assurons-nous de copier les consultations existantes
                            consultations = animal.consultations.map { it.copy() }.toMutableList()
                    )

            // Mettre à jour l'animal dans le ViewModel
            _animal.value = originalAnimal

            // Charger les préférences de l'espèce de l'animal
            // typeExpressionBesoin est dérivé automatiquement de _speciesPreferences
            try {
                preferencesRepository.loadPreferences()
                val preferences = preferencesRepository.getPreferencesForSpecies(animal.getEspece())
                _speciesPreferences.value = preferences
                // Charger aussi les références disponibles pour que les références complémentaires
                // soient prêtes lors de la sélection automatique de consultation
                chargerReferencesDisponibles()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _speciesPreferences.value = null
            }

            // Charger les consultations depuis la base de données
            try {
                val consultations = consultationRepository.getConsultationsForAnimal(animal.uuid)

                // Pour chaque consultation, vérifiez combien de rations et d'aliments elle contient
                consultations.forEachIndexed { i, c ->
                    c.rations.forEachIndexed { j, r ->
                        r.alimentMutableList.forEachIndexed { k, a -> }
                    }
                }

                // Mettre à jour l'animal avec les consultations chargées
                if (consultations.isNotEmpty()) {
                    _animal.update { currentAnimal ->
                        currentAnimal?.copy(consultations = consultations.toMutableList())
                    }

                    // Sélectionner la consultation demandée, la précédente (même animal),
                    // sinon la plus récente
                    val consultationDemandee =
                        consultationASelectionner?.let { uuid ->
                            consultations.firstOrNull { it.uuid == uuid }
                        }
                    val consultationPrecedenteSelectionnee =
                        consultations.firstOrNull { it.uuid == consultationPrecedente }
                    val consultationParDefaut =
                        consultationDemandee
                            ?: consultationPrecedenteSelectionnee
                            ?: consultations.filter { it.date != null }.maxByOrNull { it.date!! }
                            ?: consultations.firstOrNull()

                    if (consultationDemandee != null) {
                        selectConsultation(consultationDemandee)
                    } else if (consultationPrecedenteSelectionnee != null) {
                        selectConsultation(consultationPrecedenteSelectionnee, rationPrecedente)
                    } else if (consultationParDefaut != null) {
                        selectConsultation(consultationParDefaut)
                    }

                } else {
                    // Si aucune consultation n'est chargée, conservons celles qui étaient déjà dans
                    // l'animal
                    val aSelectionner =
                            animal.consultations.firstOrNull { it.uuid == consultationPrecedente }
                                    ?: consultationParDefaut(animal.consultations)
                    aSelectionner?.let { selectConsultation(it, rationPrecedente) }
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                // Gérer les erreurs potentielles lors du chargement des consultations
                AppLog.e("AnimalDetailViewModel", e.message ?: "Erreur", e)
            }
        }
    }

    /**
     * Ajout d'un aliment : les aliments de l'espèce de l'animal d'abord (retirable à l'écran). Un
     * troupeau de plusieurs espèces ne filtre rien.
     */
    private fun filtresAjoutAliment(animal: AnimalEv): FoodSearchFilters {
        val especes = if (animal.estTroupeau) animal.especesTroupeau() else listOf(animal.getEspece())
        return FoodSearchFilters(selectedEspece = especes.singleOrNull()?.takeIf { it != Espece.CH })
    }

    /**
     * Retour sur la fiche depuis un écran qui a pu changer les données (Paramètres : préférences,
     * restauration, retrait de fiches) : l'animal est relu, dans le même mode et sur la même
     * consultation ; [onAbsent] s'il n'est plus dans la base.
     */
    fun relireAnimal(onAbsent: () -> Unit, onPret: () -> Unit) {
        viewModelScope.launch {
            val animal =
                    try {
                        _animal.value?.uuid?.let { animalRepository.getAnimalById(it) }
                    } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        AppLog.e("AnimalDetailViewModel", e.message ?: "Erreur", e)
                        null
                    }
            if (animal == null) {
                onAbsent()
            } else {
                setAnimal(animal)
                onPret()
            }
        }
    }

    fun setTypeExpressionBesoinOverride(typeExpression: TypeExpressionBesoin?) {
        _typeExpressionBesoinOverride.value = typeExpression
    }

    fun setAddAlimentFilters(filters: FoodSearchFilters) {
        _addAlimentFilters.value = filters
    }

    fun setAddAlimentSelectedFoodId(foodId: String?) {
        _addAlimentSelectedFoodId.value = foodId
    }

    fun setAnalyseSelectionFilters(filters: FoodSearchFilters) {
        _analyseSelectionFilters.value = filters
    }

    fun navigateTo(section: AnimalDetailSection) {
        _currentSection.value = section
    }

    /** Consultation sélectionnée par défaut : la plus récente datée, sinon la première. */
    private fun consultationParDefaut(consultations: List<ConsultationEv>): ConsultationEv? =
            consultations.filter { it.date != null }.maxByOrNull { it.date!! }
                    ?: consultations.firstOrNull()

    /**
     * Invariant : dès que l'animal a des consultations, l'une d'elles est sélectionnée. Corrige
     * une sélection vide ou pointant vers une consultation absente (brouillon annulé, suppression).
     */
    private fun assurerConsultationSelectionnee() {
        val consultations = _animal.value?.consultations.orEmpty()
        val selection = _selectedConsultation.value
        if (selection != null && consultations.any { it.uuid == selection.uuid }) return
        val parDefaut =
                consultations.firstOrNull { it.uuid == consultationAvantBrouillon }
                        ?: consultationParDefaut(consultations)
        if (parDefaut != null) {
            selectConsultation(parDefaut)
        } else {
            _selectedConsultation.value = null
            _selectedRation.value = null
            _rationAnalysisScope.value = RationAnalysisScope.RATION_UNIQUE
            rationAvantGroupe = null
        }
    }

    fun selectConsultation(consultation: ConsultationEv, rationPreferee: String? = null) {
        _annulationRation.update { if (it?.consultationId == consultation.uuid) it else null }
        viewModelScope.launch {
            // Assurer que les références sont disponibles avant d'effectuer des calculs dépendants
            if (references.availableReferences.value.isEmpty()) {
                chargerReferencesDisponibles()
            }
            val fullConsultation = consultationRepository.getConsultationById(consultation.uuid)
            _selectedConsultation.value = fullConsultation

            // Afficher des détails de débogage pour s'assurer que les aliments sont bien chargés
            fullConsultation?.rations?.forEachIndexed { index, ration ->
                ration.alimentMutableList.forEachIndexed { alimentIndex, aliment -> }
            }

            if (_rationAnalysisScope.value.estGroupe) {
                // En mode groupé, la ration analysée est recalculée à partir des rations de la
                // consultation fraîchement chargée
                rafraichirRationGroupee()
            } else {
                // Réinitialiser la ration sélectionnée si elle n'appartient pas à la nouvelle consultation
                val currentRation = _selectedRation.value
                val rationBelongsToConsultation = currentRation?.let { ration ->
                    fullConsultation?.rations?.any { it.uuid == ration.uuid } == true
                } ?: false

                // Si la consultation n'a pas de rations, réinitialiser la ration sélectionnée
                if (fullConsultation?.rations.isNullOrEmpty()) {
                    _selectedRation.value = null
                } else if (currentRation != null && !rationBelongsToConsultation) {
                    // Si la ration sélectionnée n'appartient pas à la nouvelle consultation, la réinitialiser
                    _selectedRation.value = null
                }

                // Ration demandée (rechargement de l'animal) si elle appartient à la consultation
                fullConsultation?.rations?.firstOrNull { it.uuid == rationPreferee }?.let {
                    if (_selectedRation.value?.uuid != it.uuid) selectRation(it)
                }

                // Si aucune ration n'est sélectionnée mais qu'il y en a dans la consultation, en
                // sélectionner une
                if (_selectedRation.value == null) {
                    fullConsultation?.rations?.firstOrNull()?.let { selectRation(it) }
                }
            }

            // Calculer automatiquement les valeurs métaboliques pour la consultation sélectionnée
            fullConsultation?.let { consultation -> calculerValeursMetaboliques(consultation) }
            // Plan évolutif : bilan énergétique de chaque étape
            recalculerBilansEtapes()
            // Troupeau : ration par animal recalculée avec les paramètres de cette consultation
            rafraichirTroupeau()
        }
    }

    /**
     * Sélectionne une ration et lance automatiquement son analyse
     *
     * @param ration La ration à sélectionner et analyser
     */
    fun selectRation(ration: Ration) {

        ration.alimentMutableList.forEachIndexed { k, a -> }

        // Sélectionner une ration individuelle fait sortir d'un éventuel périmètre groupé
        _rationAnalysisScope.value = RationAnalysisScope.RATION_UNIQUE
        rationAvantGroupe = null

        _selectedRation.value = copieProfonde(ration)

        // Plan évolutif : chaque étape a son propre poids et ses variables → besoins à recalculer
        _selectedConsultation.value?.takeIf { it.etapesEvolutives.isNotEmpty() }?.let {
            calculerValeursMetaboliques(it)
        }

        // Lancer l'analyse de la ration automatiquement
        analyserRationSelectionnee()
    }

    /**
     * Change le périmètre d'analyse des rations.
     *
     * En mode groupé, la ration analysée n'est plus une ration de la consultation mais une ration
     * virtuelle : la moyenne pondérée de toutes les rations actuelles (ou de toutes les proposées),
     * chacune pesant son coefficient. Cette ration virtuelle n'est jamais persistée et sa
     * composition est en lecture seule.
     *
     * @param scope Le périmètre demandé
     */
    fun setRationAnalysisScope(scope: RationAnalysisScope) {
        if (_rationAnalysisScope.value == scope) return

        if (!scope.estGroupe) {
            _rationAnalysisScope.value = RationAnalysisScope.RATION_UNIQUE
            restaurerRationIndividuelle()
            return
        }

        val agregat = RationAggregator.agreger(_selectedConsultation.value, scope)
        if (agregat == null) {
            // Aucune ration dans ce groupe : on reste sur le mode ration unique
            return
        }

        if (!_rationAnalysisScope.value.estGroupe) {
            rationAvantGroupe = _selectedRation.value
        }
        _rationAnalysisScope.value = scope
        _selectedRation.value = agregat
        analyserRationSelectionnee()
    }

    /**
     * Recalcule la ration virtuelle du périmètre groupé courant.
     *
     * À appeler après tout changement de la consultation sélectionnée ou de ses rations. Si le
     * groupe est devenu vide, on retombe sur le mode ration unique.
     */
    private fun rafraichirRationGroupee() {
        val scope = _rationAnalysisScope.value
        if (!scope.estGroupe) return

        val agregat = RationAggregator.agreger(_selectedConsultation.value, scope)
        if (agregat == null) {
            _rationAnalysisScope.value = RationAnalysisScope.RATION_UNIQUE
            restaurerRationIndividuelle()
            return
        }

        _selectedRation.value = agregat
        analyserRationSelectionnee()
    }

    /** Restaure la ration individuelle sélectionnée avant le passage en mode groupé. */
    private fun restaurerRationIndividuelle() {
        val rations = _selectedConsultation.value?.rations.orEmpty()
        val precedente = rationAvantGroupe
        rationAvantGroupe = null

        val cible =
                rations.firstOrNull { it.uuid == precedente?.uuid }
                        ?: rations.firstOrNull()
        _selectedRation.value = cible?.let { copieProfonde(it) }
        if (cible != null) {
            analyserRationSelectionnee()
        }
    }

    /**
     * Indique si la ration analysée est une ration virtuelle issue d'une agrégation : dans ce cas
     * toute modification de composition doit être refusée (la ration n'existe pas en base).
     */
    private fun estAnalyseGroupee(): Boolean =
            _rationAnalysisScope.value.estGroupe ||
                    _typeTroupeauAnalyse.value != null ||
                    RationAggregator.estRationGroupee(_selectedRation.value?.uuid)

    /** Copie profonde d'une ration (ration + liste d'aliments). */
    private fun copieProfonde(ration: Ration): Ration =
            ration.copy(
                    alimentMutableList =
                            ration.alimentMutableList.map { it.copy() }.toMutableList(),
                    suppVarp = ration.suppVarp.toMutableList()
            )

    /**
     * À appeler après tout changement de ration ou de consultation : en mode troupeau, remplace
     * la ration réelle par celle d'un animal du type analysé et recalcule l'analyse du troupeau.
     * (L'analyse nutritionnelle affichée est calculée par les cartes d'analyse elles-mêmes.)
     */
    fun analyserRationSelectionnee() {
        if (_typeTroupeauAnalyse.value != null && _selectedRation.value !== rationProjeteeTroupeau) {
            projeterRationTroupeau()
        }
        recalculerAnalyseTroupeau()
    }

    /**
     * Ajoute à la ration sélectionnée les aliments d'une recette. Un aliment déjà présent voit sa quantité
     * cumulée, comme lors d'un ajout à la main ; le geste s'annule.
     */
    @OptIn(ExperimentalUuidApi::class)
    fun applyRecipeToRation(recipe: Ration) {
        if (!ecritureAutorisee() || estAnalyseGroupee()) return
        val rationId = _selectedRation.value?.uuid ?: return
        lancerEcriture {
            val complets = recipe.alimentMutableList.map { ligne ->
                ligne to ligne.refAlimUnif?.let { foodRepository.getFoodById(it) }
            }
            // Ration du moment : elle a pu être modifiée pendant la lecture des aliments
            val courante = _selectedConsultation.value?.rations?.firstOrNull { it.uuid == rationId }
                    ?: _selectedRation.value?.takeIf { it.uuid == rationId }
                    ?: return@lancerEcriture
            var aliments = courante.alimentMutableList.toList()
            for ((ligne, complet) in complets) {
                if (complet == null) continue
                aliments = ajouterOuCumulerAliment(
                        aliments,
                        ligne.copy(uuid = Uuid.random().toString(), refRation = rationId, refAlimUnif = complet.uuid, aliment = complet)
                )
            }
            if (aliments != courante.alimentMutableList.toList()) updateRationAliments(courante, aliments, recetteAjoutee = recipe.name)
            val absents = complets.count { it.second == null }
            if (absents > 0) UserErrors.report(translate("recipe.alimentsAbsents", absents.toString()))
        }
    }

    fun startEditingConsultation() {
        isEditingConsultation = true
    }

    /**
     * Fin d'édition après enregistrement. La sélection n'est pas vidée : addConsultation /
     * updateConsultation la mettent à jour avec la consultation enregistrée.
     */
    fun stopEditingConsultation() {
        isEditingConsultation = false
    }

    /**
     * Annulation de l'édition : un brouillon jamais enregistré est abandonné et la sélection revient
     * sur une consultation existante de l'animal.
     */
    fun cancelConsultationEditing() {
        isEditingConsultation = false
        assurerConsultationSelectionnee()
    }

    fun addConsultation(consultation: ConsultationEv) {
        if (!ecritureAutorisee()) return
        // Troupeau : une nouvelle consultation reprend les référentiels et K de la précédente
        if (consultation.parametresTroupeau.isEmpty()) {
            consultation.parametresTroupeau = _animal.value?.parametresTroupeauNouvelleConsultation() ?: mutableListOf()
        }
        viewModelScope.launch {
            try {
                // Assigner l'ID de l'animal à la consultation
                val animalId = _animal.value?.uuid ?: return@launch

                // Vérifier que l'animal existe dans la base de données
                val animalExists = animalRepository.getAnimalById(animalId) != null
                if (!animalExists) {
                    return@launch
                }

                // Créer une copie de la consultation avec l'ID de l'animal
                val consultationToSave = consultation.copy(idAnim = animalId)

                // Sauvegarder la consultation
                consultationRepository.saveConsultation(consultationToSave)

                // Rafraîchir les consultations depuis la base de données
                val updatedConsultations =
                        consultationRepository.getConsultationsForAnimal(animalId)

                // Mettre à jour l'animal avec les consultations rafraîchies
                _animal.update { currentAnimal ->
                    currentAnimal?.copy(consultations = updatedConsultations.toMutableList())
                }

                // Récupérer la consultation complète depuis la base de données
                val savedConsultation =
                        consultationRepository.getConsultationById(consultationToSave.uuid)
                if (savedConsultation != null) {
                    selectConsultation(savedConsultation)
                } else {
                    assurerConsultationSelectionnee()
                }

                // Arrêter le mode édition
                isEditingConsultation = false
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    /** Écriture demandée par l'utilisateur : un échec lui est dit, jamais avalé. */
    private fun lancerEcriture(ecriture: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                ecriture()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    fun updateConsultation(consultation: ConsultationEv) {
        if (!ecritureAutorisee()) return
        // Sélection au moment de la demande : si elle change pendant l'enregistrement (nouvelle
        // modification ou autre consultation), elle ne doit pas être écrasée par cet instantané.
        val selectionAuLancement = _selectedConsultation.value
        viewModelScope.launch {
            try {
                // Vérifier que l'animal existe dans la base de données
                val animalId = consultation.idAnim ?: return@launch
                val animalExists = animalRepository.getAnimalById(animalId) != null

                if (!animalExists) {
                    return@launch
                }

                consultationSaveMutex.withLock {
                    // Sauvegarder la consultation
                    consultationRepository.saveConsultation(consultation)

                    // Rafraîchir les consultations depuis la base de données au lieu de mettre à
                    // jour manuellement
                    val updatedConsultations =
                            consultationRepository.getConsultationsForAnimal(consultation.idAnim)
                    _animal.update { currentAnimal ->
                        currentAnimal?.copy(consultations = updatedConsultations.toMutableList())
                    }
                }

                // Mettre à jour la consultation sélectionnée (sauf modification plus récente)
                if (_selectedConsultation.value === selectionAuLancement ||
                                _selectedConsultation.value == null
                ) {
                    _selectedConsultation.value = consultation
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    /** Reprend exclusivement une ration d'une autre consultation de l'animal courant. */
    fun copyRationFromConsultation(sourceConsultationId: String, rationId: String): Boolean {
        val currentAnimal = _animal.value ?: return false
        val destination = _selectedConsultation.value ?: return false
        if (destination.idAnim != currentAnimal.uuid) return false
        val source = currentAnimal.consultations.firstOrNull {
            it.uuid == sourceConsultationId && it.uuid != destination.uuid &&
                it.idAnim == currentAnimal.uuid
        } ?: return false
        val ration = source.rations.firstOrNull { it.uuid == rationId } ?: return false
        val copied = ration.copyToConsultation(
            destination.uuid,
            (destination.rations.maxOfOrNull { it.number } ?: 0) + 1
        )
        addRationToConsultation(copied)
        selectRation(copied)
        return true
    }

    fun addRationToConsultation(ration: Ration) {
        if (!ecritureAutorisee()) return
        val consultation = _selectedConsultation.value?.copy() ?: return
        val updatedRations = consultation.rations.toMutableList()
        updatedRations.add(ration)
        val updatedConsultation = consultation.copy(rations = updatedRations)
        _selectedConsultation.value = updatedConsultation
        updateConsultation(updatedConsultation)

        // La nouvelle ration entre dans l'un des deux groupes : recalculer l'agrégat si besoin
        rafraichirRationGroupee()
    }

    fun updateRationInConsultation(ration: Ration) {
        if (!ecritureAutorisee()) return
        // Une ration virtuelle (agrégat du mode groupé, ration par animal d'un troupeau) ne doit
        // jamais être persistée
        if (RationAggregator.estRationGroupee(ration.uuid) ||
                        (_typeTroupeauAnalyse.value != null && ration.uuid == rationProjeteeTroupeau?.uuid)
        ) return

        ration.alimentMutableList.forEachIndexed { k, a -> }

        val consultation = _selectedConsultation.value?.copy() ?: return

        val updatedRations = consultation.rations.toMutableList()
        val index = updatedRations.indexOfFirst { it.uuid == ration.uuid }

        if (index >= 0) {
            updatedRations[index] = ration
            val updatedConsultation = consultation.copy(rations = updatedRations)

            _selectedConsultation.value = updatedConsultation

            updateConsultation(updatedConsultation)

            // Plan évolutif : le poids, les variables ou les aliments de l'étape ont pu changer
            if (updatedConsultation.etapesEvolutives.isNotEmpty()) {
                if (_selectedRation.value?.uuid == ration.uuid) {
                    calculerValeursMetaboliques(updatedConsultation)
                }
                recalculerBilansEtapes()
            }
        } else {}
    }

    fun removeRationFromConsultation(ration: Ration) {
        if (!ecritureAutorisee()) return
        val consultation = _selectedConsultation.value?.copy() ?: return
        val updatedRations = consultation.rations.toMutableList()
        // Supprimer une ration supprime aussi le plan évolutif rangé dessous
        updatedRations.removeAll { it.uuid == ration.uuid || it.refRationParente == ration.uuid }
        val updatedConsultation = consultation.copy(rations = updatedRations)

        // Forcer la mise à jour du StateFlow pour notifier l'interface
        _selectedConsultation.value = updatedConsultation

        // Mettre à jour dans la base de données
        updateConsultation(updatedConsultation)
        recalculerBilansEtapes()

        if (_rationAnalysisScope.value.estGroupe) {
            // En mode groupé, l'agrégat doit être recalculé sans la ration supprimée
            rafraichirRationGroupee()
        } else if (_selectedRation.value?.uuid == ration.uuid) {
            // Si la ration supprimée était sélectionnée, sélectionner une autre ration si disponible
            updatedRations.firstOrNull()?.let { selectRation(it) }
                    ?: run { _selectedRation.value = null }
        }

        // Log pour déboguer
    }

    fun deleteConsultation(consultation: ConsultationEv) {
        if (!ecritureAutorisee()) return
        lancerEcriture {
            consultationRepository.deleteConsultation(consultation)

            // Rafraîchir les consultations depuis la base de données
            val updatedConsultations =
                    consultationRepository.getConsultationsForAnimal(consultation.idAnim)
            _animal.update { currentAnimal ->
                currentAnimal?.copy(consultations = updatedConsultations.toMutableList())
            }

            // Désélectionner la consultation supprimée
            if (_selectedConsultation.value?.uuid == consultation.uuid) {
                // Sélectionner une autre consultation si disponible
                updatedConsultations.maxByOrNull { it.date ?: kotlinx.datetime.LocalDate(2000, 1, 1) }?.let {
                    selectConsultation(it)
                } ?: run {
                    _selectedConsultation.value = null
                    _selectedRation.value = null
                    _rationAnalysisScope.value = RationAnalysisScope.RATION_UNIQUE
                    rationAvantGroupe = null
                }
            }
        }
    }

    fun duplicateConsultation(consultation: ConsultationEv) {
        if (!ecritureAutorisee()) return
        viewModelScope.launch {
            try {
                // Date d'aujourd'hui
                val today = kotlin.time.Clock.System.now().toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault()).date
                
                val duplicatedConsultation = consultation.dupliquer(today)

                // Ajouter la consultation dupliquée
                addConsultation(duplicatedConsultation)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    /**
     * Consultation de suivi tirée de [source], ouverte aussitôt dans l'éditeur. Elle n'est enregistrée
     * qu'en quittant l'éditeur, comme toute nouvelle consultation.
     */
    fun creerConsultationDeSuivi(source: ConsultationEv) {
        if (!ecritureAutorisee()) return
        consultationAvantBrouillon = _selectedConsultation.value?.uuid
        val aujourdhui = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val suivi = source.consultationDeSuivi(aujourdhui)
        _consultationSuivie.value = suivi.uuid
        _selectedConsultation.value = suivi
        suivi.rations.firstOrNull()?.let { selectRation(it) } ?: run { _selectedRation.value = null }
        startEditingConsultation()
        openFullScreenEdit()
    }

    private val _consultationSuivie = MutableStateFlow<String?>(null)
    /** Brouillon de consultation de suivi en cours de saisie (son identifiant). */
    val consultationSuivie: StateFlow<String?> = _consultationSuivie.asStateFlow()

    private val _annulationRation = MutableStateFlow<AnnulationRation?>(null)
    /** Dernière suppression ou dernier ajustement encore annulable, proposé dans un message. */
    val annulationRation: StateFlow<AnnulationRation?> = _annulationRation.asStateFlow()

    private fun proposerAnnulation(avant: Ration, apres: Ration, alimentRetire: String? = null, recetteAjoutee: String? = null) {
        val consultation = _selectedConsultation.value ?: return
        _annulationRation.value =
                AnnulationRation(consultation.uuid, avant.uuid, avant.alimentMutableList.toList(), apres.alimentMutableList.toList(), alimentRetire, recetteAjoutee)
    }

    /** Le message a disparu, ou la modification ne peut plus être annulée. */
    fun oublierAnnulation(annulation: AnnulationRation) {
        _annulationRation.update { if (it?.id == annulation.id) null else it }
    }

    /** Annule [annulation] dans la ration telle qu'elle est maintenant (les changements faits depuis sont gardés). */
    fun annulerModification(annulation: AnnulationRation) {
        oublierAnnulation(annulation)
        if (!ecritureAutorisee()) return
        val consultation = _selectedConsultation.value?.takeIf { it.uuid == annulation.consultationId } ?: return
        val ration = consultation.rations.firstOrNull { it.uuid == annulation.rationId } ?: return
        val aliments = annulerModificationRation(annulation.avant, annulation.apres, ration.alimentMutableList)
        val retablie = ration.copy(alimentMutableList = aliments.toMutableList())
        updateRationInConsultation(retablie)
        if (_selectedRation.value?.uuid == retablie.uuid) {
            _selectedRation.value = copieProfonde(retablie)
            analyserRationSelectionnee()
        }
        rafraichirRationGroupee()
        rafraichirTroupeau()
    }

    /**
     * Multiplie les quantités de la ration sélectionnée pour qu'elle couvre [besoin] kcal par jour
     * (proportions gardées). L'énergie est relue sur la ration du moment : une quantité vient peut-être
     * d'être saisie.
     */
    fun ajusterEnergie(besoin: Double?, equationRepository: fr.vetbrain.vetnutri_mp.Repository.EquationRepository) {
        if (!ecritureAutorisee() || estAnalyseGroupee()) return
        viewModelScope.launch {
            try {
                val ration = _selectedRation.value ?: return@launch
                val energie = ration.getDensiteEnergetiqueMoyenne(referenceUtilisee.value, equationRepository) * ration.getQuantiteTotale()
                val aliments = quantitesCouvrantLeBesoin(ration, energie, besoin) ?: return@launch
                // Modifiée ou quittée pendant le calcul : ne rien écraser
                if (_selectedRation.value === ration) updateRationAliments(ration, aliments)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    fun updateAnimal(updatedAnimal: AnimalEv) {
        if (!ecritureAutorisee()) return
        lancerEcriture {

            // Conserver l'UUID et les consultations de l'animal original, mais préserver le jsonbinId de updatedAnimal
            val animalToUpdate =
                    _animal.value?.let { originalAnimal ->
                        updatedAnimal.copy(
                                uuid = originalAnimal.uuid,
                                consultations = originalAnimal.consultations,
                                jsonbinId = updatedAnimal.jsonbinId // IMPORTANT: Préserver le jsonbinId de l'animal mis à jour
                        )
                    }
                            ?: updatedAnimal // Si pas d'animal original, utiliser directement updatedAnimal

            animalRepository.updateAnimal(animalToUpdate)

            // Espèce changée : les aliments proposés à l'ajout suivent la nouvelle
            val filtreEspece = filtresAjoutAliment(animalToUpdate).selectedEspece
            if (_animal.value?.let { filtresAjoutAliment(it).selectedEspece } != filtreEspece) {
                _addAlimentFilters.update { it.copy(selectedEspece = filtreEspece) }
            }

            // Mettre à jour l'animal dans le ViewModel
            _animal.value = animalToUpdate

            // Arrêter le mode édition
            isEditingAnimal = false
            // Troupeau : types modifiés (ou passage individu ↔ troupeau)
            rafraichirTroupeau()
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    fun prepareNewConsultation(date: LocalDate) {
        consultationAvantBrouillon = _selectedConsultation.value?.uuid
        val newConsultation =
                ConsultationEv(
                        uuid = Uuid.random().toString(),
                        date = date,
                        idAnim = _animal.value?.uuid ?: "",
                        parametresTroupeau = _animal.value?.parametresTroupeauNouvelleConsultation() ?: mutableListOf()
                )
        val currentRation =
                Ration(
                        idConsult = newConsultation.uuid,
                        name = translate(RationKeys.CURRENT_NAME),
                        actual = true,
                        number = 1,
                        alimentMutableList = mutableListOf()
                )
        newConsultation.rations.add(currentRation)
        _selectedConsultation.value = newConsultation
        selectRation(currentRation)
    }

    /**
     * Supprime l'animal actuel de la base de données
     *
     * @return true si la suppression a réussi, false sinon
     */
    fun deleteAnimal(): Boolean {
        if (!ecritureAutorisee()) return false
        val animalToDelete = _animal.value ?: return false

        viewModelScope.launch {
            try {
                // Supprimer l'animal de la base de données
                animalRepository.deleteAnimal(animalToDelete)

                // Réinitialiser les états
                _animal.value = null
                _selectedConsultation.value = null
                _currentSection.value = AnimalDetailSection.IDENTIFICATION
                isEditingConsultation = false
                isEditingRation = false
                isEditingAnimal = false
                _showFullScreenEdit.value = false
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
                return@launch
            }
        }

        return true
    }

    /**
     * Met à jour la quantité d'un aliment dans la ration sélectionnée
     *
     * @param alimentUuid UUID de l'aliment à mettre à jour
     * @param newQuantity Nouvelle quantité de l'aliment
     */
    fun updateAlimentQuantity(alimentUuid: String, newQuantity: Double, rationUuid: String? = null) {
        if (!ecritureAutorisee()) return
        if (rationUuid != null && rationUuid != _selectedRation.value?.uuid) {
            // Saisie validée en quittant la ration : elle va à la ration où elle a été tapée
            val ration = _selectedConsultation.value?.rations?.firstOrNull { it.uuid == rationUuid } ?: return
            updateRationInConsultation(
                    ration.copy(
                            alimentMutableList =
                                    ration.alimentMutableList
                                            .map { if (it.uuid == alimentUuid) it.copy(quantite = newQuantity) else it }
                                            .toMutableList()
                    )
            )
            rafraichirRationGroupee()
            rafraichirTroupeau()
            return
        }
        // La ration virtuelle du mode groupé n'existe pas en base : aucune modification possible
        if (estAnalyseGroupee()) return
        val currentRation = _selectedRation.value?.copy() ?: return

        // Créer une nouvelle liste d'aliments avec la quantité mise à jour
        val updatedAliments =
                currentRation
                        .alimentMutableList
                        .map { aliment ->
                            if (aliment.uuid == alimentUuid) {
                                // Créer une copie de l'aliment avec la nouvelle quantité
                                aliment.copy(quantite = newQuantity)
                            } else {
                                aliment
                            }
                        }
                        .toMutableList()

        // Créer une nouvelle ration avec la liste d'aliments mise à jour
        val updatedRation = currentRation.copy(alimentMutableList = updatedAliments)

        // Mettre à jour la ration sélectionnée
        _selectedRation.value = updatedRation

        // Mettre à jour la ration dans la consultation
        updateRationInConsultation(updatedRation)

        // Relancer l'analyse pour tenir compte des modifications
        analyserRationSelectionnee()
    }

    /**
     * Supprime un aliment d'une ration
     *
     * @param alimentUuid UUID de l'aliment à supprimer
     */
    fun removeAlimentFromRation(alimentUuid: String) {
        if (!ecritureAutorisee()) return
        if (estAnalyseGroupee()) return
        val currentRation = _selectedRation.value?.copy() ?: return

        // Créer une nouvelle liste d'aliments sans l'aliment à supprimer
        val updatedAliments =
                currentRation.alimentMutableList.filter { it.uuid != alimentUuid }.toMutableList()

        // Créer une nouvelle ration avec la liste d'aliments mise à jour
        val updatedRation = currentRation.copy(alimentMutableList = updatedAliments)

        // Mettre à jour la ration sélectionnée
        _selectedRation.value = updatedRation

        // Mettre à jour la ration dans la consultation
        updateRationInConsultation(updatedRation)
        currentRation.alimentMutableList.firstOrNull { it.uuid == alimentUuid }?.let {
            proposerAnnulation(currentRation, updatedRation, it.aliment?.nom ?: translate("alimentItem.noNameLabel"))
        }

        // Relancer l'analyse pour tenir compte des modifications
        analyserRationSelectionnee()
    }

    /**
     * Remplace dans la ration sélectionnée des aliments par leur nouvelle version (catalogue
     * synchronisé : [remplacements] = identifiant cité → nouvelle version). Les quantités sont
     * gardées ; si la nouvelle version est déjà dans la ration, les quantités sont cumulées (une
     * seule ligne par aliment).
     */
    fun remplacerAlimentsParNouvelleVersion(remplacements: Map<String, String>) {
        if (remplacements.isEmpty() || estAnalyseGroupee() || !ecritureAutorisee()) return
        val rationId = _selectedRation.value?.uuid ?: return
        viewModelScope.launch {
            try {
                val nouveaux = remplacements.values.toSet().mapNotNull { id ->
                    foodRepository.getFoodById(id)?.let { id to it }
                }.toMap()
                val courante = _selectedConsultation.value?.rations?.firstOrNull { it.uuid == rationId }
                        ?: _selectedRation.value?.takeIf { it.uuid == rationId }
                        ?: return@launch
                var aliments = emptyList<AlimentRation>()
                for (ligne in courante.alimentMutableList) {
                    val nouvel = ligne.refAlimUnif?.let { remplacements[it] }?.let { nouveaux[it] }
                    aliments = ajouterOuCumulerAliment(
                            aliments,
                            if (nouvel == null) ligne else ligne.copy(refAlimUnif = nouvel.uuid, aliment = nouvel)
                    )
                }
                updateRationAliments(courante, aliments, annulable = false)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    /**
     * Récupère une consultation par son identifiant
     *
     * @param consultationId Identifiant de la consultation
     * @return La consultation ou null si elle n'est pas trouvée
     */
    suspend fun getConsultationById(consultationId: String): ConsultationEv? {
        return consultationRepository.getConsultationById(consultationId)
    }

    /**
     * Met à jour une ration existante
     *
     * @param ration Ration à mettre à jour
     */
    fun updateRation(ration: Ration) {
        if (!ecritureAutorisee()) return
        if (RationAggregator.estRationGroupee(ration.uuid) || _typeTroupeauAnalyse.value != null) return

        // Mettre à jour la ration sélectionnée
        _selectedRation.value = ration

        // Mettre à jour la ration dans la consultation
        updateRationInConsultation(ration)

        // Relancer l'analyse pour tenir compte des modifications
        analyserRationSelectionnee()
    }

    /**
     * Duplique une ration existante et tous ses aliments avec de nouveaux UUID
     *
     * @param ration Ration à dupliquer
     */
    @OptIn(ExperimentalUuidApi::class)
    fun duplicateRation(ration: Ration) {
        if (!ecritureAutorisee()) return
        lancerEcriture {
            // Obtenir la consultation courante
            val currentConsultation = _selectedConsultation.value ?: return@lancerEcriture

            // Créer une copie de la ration avec un nouveau UUID et un nom indiquant qu'il s'agit
            // d'une copie
            val duplicatedRation =
                    ration.copy(
                            uuid = Uuid.random().toString(),
                            // Étape de plan : nom fixe déduit de ses variables
                            name =
                                    if (ration.refRationParente != null)
                                            PlanEvolutif.nomAutomatique(
                                                    ration.poids,
                                                    ration.suppVarp,
                                                    ration.nomLibre
                                            )
                                    else translate(RationKeys.DUPLICATED_NAME_FORMAT, ration.name),
                            alimentMutableList =
                                    mutableListOf(), // Liste vide temporaire, nous allons la remplir
                            // juste après
                            // Poids et variables d'étape recopiés (liste indépendante)
                            suppVarp = ration.suppVarp.toMutableList()
                            )

            // Duplicater chaque aliment avec un nouveau UUID
            val duplicatedAliments =
                    ration.alimentMutableList.map { aliment ->
                        aliment.copy(
                                uuid = Uuid.random().toString(),
                                refRation =
                                        duplicatedRation
                                                .uuid // Référence au nouveau UUID de la ration
                        )
                    }

            // Ajouter les aliments dupliqués à la ration dupliquée
            duplicatedRation.alimentMutableList.addAll(duplicatedAliments)

            // Créer une copie de la liste des rations et y ajouter la ration dupliquée
            val updatedRations = currentConsultation.rations.toMutableList()
            updatedRations.add(duplicatedRation)

            // Créer une copie de la consultation avec la liste mise à jour
            val updatedConsultation = currentConsultation.copy(rations = updatedRations)

            // Mettre à jour le StateFlow avec la nouvelle consultation
            _selectedConsultation.value = updatedConsultation

            // Sélectionner la ration dupliquée
            _selectedRation.value = duplicatedRation

            // Sauvegarder les modifications dans la base de données
            consultationRepository.saveConsultation(updatedConsultation)
        }
    }

    /**
     * Met à jour la liste des aliments dans une ration
     *
     * @param ration Ration à mettre à jour
     * @param aliments Nouvelle liste d'aliments
     */
    fun updateRationAliments(ration: Ration, aliments: List<AlimentRation>, annulable: Boolean = true, recetteAjoutee: String? = null) {
        if (!ecritureAutorisee()) return
        if (RationAggregator.estRationGroupee(ration.uuid) || estAnalyseGroupee()) return
        // Créer une nouvelle liste avec de nouveaux objets pour forcer la recomposition
        val newAliments = aliments.map { it.copy() }.toMutableList()
        
        // Créer une copie de la ration avec la liste d'aliments mise à jour
        val updatedRation = ration.copy(alimentMutableList = newAliments)

        // Mettre à jour la ration sélectionnée pour rafraîchir l'UI
        _selectedRation.value = updatedRation

        // Mettre à jour la ration dans la consultation
        updateRationInConsultation(updatedRation)
        if (annulable) proposerAnnulation(ration, updatedRation, recetteAjoutee = recetteAjoutee)

        // Relancer l'analyse pour garantir la recomposition complète des sections dépendantes
        analyserRationSelectionnee()
    }

    // === MÉTHODES POUR LES RÉFÉRENCES NUTRITIONNELLES ===

    fun chargerReferencesDisponibles() = references.chargerReferencesDisponibles()

    fun chargerMotsClesConsultation() = references.chargerMotsClesConsultation()

    fun ajouterMotCleConsultation(keyword: ConsultationKeyword) =
            references.ajouterMotCleConsultation(keyword)

    /**
     * Ajoute une référence de maladie à une consultation
     *
     * @param consultationId L'ID de la consultation
     * @param referenceId L'ID de la référence de maladie à ajouter
     */
    fun ajouterReferenceMaladie(consultationId: String, referenceId: String) {
        if (!ecritureAutorisee()) return
        viewModelScope.launch {
            try {
                val animalActuel = _animal.value
                if (animalActuel != null) {
                    val consultation = animalActuel.consultations.find { it.uuid == consultationId }
                    if (consultation != null) {
                        consultation.ajouterReferenceMaladie(referenceId)
                        updateConsultation(consultation)
                    }
                }
            } catch (e: Exception) { e.rethrowIfCancellation(); signalerEchecEnregistrement(e) }
        }
    }

    /**
     * Supprime une référence de maladie d'une consultation
     *
     * @param consultationId L'ID de la consultation
     * @param referenceId L'ID de la référence de maladie à supprimer
     */
    fun supprimerReferenceMaladie(consultationId: String, referenceId: String) {
        if (!ecritureAutorisee()) return
        viewModelScope.launch {
            try {
                val animalActuel = _animal.value
                if (animalActuel != null) {
                    val consultation = animalActuel.consultations.find { it.uuid == consultationId }
                    if (consultation != null) {
                        consultation.supprimerReferenceMaladie(referenceId)
                        updateConsultation(consultation)
                    }
                }
            } catch (e: Exception) { e.rethrowIfCancellation(); signalerEchecEnregistrement(e) }
        }
    }

    /** Ouvre la vue plein écran d'édition de consultation */
    fun openFullScreenEdit() {
        _showFullScreenEdit.value = true
    }

    /** Ferme la vue plein écran d'édition de consultation */
    fun closeFullScreenEdit() {
        _showFullScreenEdit.value = false
    }

    /** Prépare l'édition d'une consultation en plein écran */
    fun editConsultationFullScreen(consultation: ConsultationEv) {
        if (!ecritureAutorisee()) return
        selectConsultation(consultation)
        startEditingConsultation()
        openFullScreenEdit()
    }

    /** Prépare la création d'une nouvelle consultation en plein écran */
    fun createNewConsultationFullScreen() {
        if (!ecritureAutorisee()) return
        val currentMoment = Clock.System.now()
        val localDateTime = currentMoment.toLocalDateTime(TimeZone.currentSystemDefault())
        val currentDate = localDateTime.date
        prepareNewConsultation(currentDate)
        startEditingConsultation()
        openFullScreenEdit()
    }

    /** Sauvegarde depuis la vue plein écran et ferme */
    fun saveFromFullScreen(consultation: ConsultationEv) {
        if (!ecritureAutorisee()) return
        viewModelScope.launch {
            try {
                // S'assurer que l'UUID est valide et unique
                var consultationToSave = consultation
                if (consultation.uuid.isEmpty()) {
                    // Générer un nouvel UUID unique avec timestamp pour éviter les conflits
                    consultationToSave =
                            consultation.copy(uuid = fr.vetbrain.vetnutri_mp.Utils.genUniqueUUID())
                }

                // Vérifier si la consultation existe déjà dans la base de données
                val existingConsultation =
                        consultationRepository.getConsultationById(consultationToSave.uuid)

                if (existingConsultation == null) {
                    // Nouvelle consultation (n'existe pas encore en base)
                    addConsultation(consultationToSave)
                } else {
                    // Mise à jour d'une consultation existante
                    updateConsultation(consultationToSave)
                }
                stopEditingConsultation()
                closeFullScreenEdit()

                // Recalculer les valeurs métaboliques après la sauvegarde
                calculerValeursMetaboliques(consultationToSave)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    // ===== PLAN ÉVOLUTIF (une ration par étape) =====

    private val _bilansEtapes = MutableStateFlow<Map<String, BilanEtape>>(emptyMap())
    /** Bilans par UUID d'étape, pour la synthèse du plan évolutif. */
    val bilansEtapes: StateFlow<Map<String, BilanEtape>> = _bilansEtapes.asStateFlow()

    /**
     * Ajoute une étape au plan évolutif rangé sous [parent] (le plan est créé à la première
     * étape) : copie des aliments de la ration parente, poids et variables propres, nom fixe.
     *
     * @param poids poids de l'étape ; null = poids réel de la consultation
     * @param libelle nom libre de l'étape (ex. « Croissance ») ; null ou vide = aucun
     */
    fun ajouterEtape(
            parent: Ration,
            poids: Double?,
            suppVarp: List<SupplementalvariableP>,
            libelle: String? = null
    ) {
        if (!ecritureAutorisee()) return
        val consultation = _selectedConsultation.value ?: return
        val racine = PlanEvolutif.parentDe(consultation, parent)
        val etape = PlanEvolutif.nouvelleEtape(racine, poids, suppVarp, libelle)
        enregistrerRationsPlan(consultation, consultation.rations + etape, selection = etape)
    }

    /**
     * Modifie le poids, les variables propres et le nom libre d'une étape, puis recalcule ses
     * besoins.
     *
     * @param poidsReel nouveau poids réel de la consultation, enregistré dans la même opération
     * @param libelle nom libre de l'étape ; par défaut celui de [etape] (inchangé)
     */
    fun mettreAJourEtape(
            etape: Ration,
            poids: Double?,
            suppVarp: List<SupplementalvariableP>,
            poidsReel: Double? = null,
            libelle: String? = etape.nomLibre
    ) {
        val courante =
                _selectedConsultation.value?.rations?.firstOrNull { it.uuid == etape.uuid } ?: etape
        val majEtape =
                courante.copy(
                        poids = poids,
                        suppVarp = suppVarp.toMutableList(),
                        nomLibre = PlanEvolutif.libelleNormalise(libelle),
                        // Nom fixe, déduit du nom libre, du poids et des variables de l'étape
                        name = PlanEvolutif.nomAutomatique(poids, suppVarp, libelle)
                )
        if (_selectedRation.value?.uuid == etape.uuid) {
            _selectedRation.value = copieProfonde(majEtape)
        }
        // Poids réel modifié en même temps : un seul enregistrement de la consultation
        val consultation = _selectedConsultation.value
        if (poidsReel != null && consultation != null && poidsReel != consultation.weight) {
            _selectedConsultation.value = consultation.copy(weight = poidsReel)
        }
        updateRationInConsultation(majEtape)
        if (_selectedRation.value?.uuid == etape.uuid) analyserRationSelectionnee()
    }

    /** Modifie la masse d'un ingrédient dans une étape (tableau de synthèse). */
    fun mettreAJourQuantiteEtape(etape: Ration, refAlimUnif: String, quantite: Double) {
        val courante =
                _selectedConsultation.value?.rations?.firstOrNull { it.uuid == etape.uuid } ?: etape
        val majEtape = PlanEvolutif.avecQuantite(courante, refAlimUnif, quantite)
        if (_selectedRation.value?.uuid == etape.uuid) {
            _selectedRation.value = copieProfonde(majEtape)
        }
        updateRationInConsultation(majEtape)
        if (_selectedRation.value?.uuid == etape.uuid) analyserRationSelectionnee()
    }

    /**
     * Ajoute aux autres étapes (à 0 g) les aliments de [source] qui leur manquent.
     *
     * @return le nombre d'aliments ajoutés
     */
    fun propagerAlimentsEtape(source: Ration): Int {
        if (!ecritureAutorisee()) return 0
        val consultation = _selectedConsultation.value ?: return 0
        val courante = consultation.rations.firstOrNull { it.uuid == source.uuid } ?: source
        val (rations, ajouts) = PlanEvolutif.propagerAliments(consultation, courante)
        if (ajouts > 0) enregistrerRationsPlan(consultation, rations, selection = null)
        return ajouts
    }

    private fun enregistrerRationsPlan(
            consultation: ConsultationEv,
            rations: List<Ration>,
            selection: Ration?
    ) {
        val majConsultation = consultation.copy(rations = rations.toMutableList())
        _selectedConsultation.value = majConsultation
        updateConsultation(majConsultation)
        selection?.let { selectRation(it) }
        recalculerBilansEtapes()
    }

    /** Recalcule le bilan énergétique de chaque étape du plan de la consultation sélectionnée. */
    fun recalculerBilansEtapes() {
        val consultation = _selectedConsultation.value
        if (consultation == null || consultation.etapesEvolutives.isEmpty()) {
            _bilansEtapes.value = emptyMap()
            return
        }
        val maladies =
                consultation.referencesMaladies.mapNotNull { id ->
                    references.availableReferences.value.firstOrNull { it.uuid == id }
                }
        viewModelScope.launch {
            try {
                val reference = obtenirReferenceActiveConsultation(consultation)
                // Analyse de tous les nutriments de chaque étape : hors du thread UI
                _bilansEtapes.value = withContext(AppDispatchers.Default) {
                    BilanPlanEvolutif.calculer(consultation, reference, maladies, equationRepository)
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.e("AnimalDetailViewModel", e.message ?: "Erreur", e)
            }
        }
    }

    // ===== MÉTHODES DE CALCUL MÉTABOLIQUE =====

    /**
     * Calcule l'énergie additionnelle issue des références maladies et met à jour le StateFlow.
     * Doit être appelée depuis la View quand les dépendances changent.
     */
    fun updateEnergieAdditionnelle(
            referencesMaladies: List<ReferenceEv>,
            consultation: ConsultationEv,
            ration: Ration,
            referenceEv: ReferenceEv? = null
    ) {
        if (!ecritureAutorisee()) return
        viewModelScope.launch(AppDispatchers.IO) {
            val bee = _valeursMetaboliques.value.besoinEnergetiqueStandard ?: return@launch
            val mw = _valeursMetaboliques.value.poidsMetabolique ?: return@launch
            val beK = _valeursMetaboliques.value.besoinEnergetiqueTotal ?: return@launch
            // Plan évolutif : poids et variables de l'étape
            val consultationEtape = VariablesEtape.consultationPourEtape(consultation, ration)
            val add = EquationEvaluator.calculerEnergieAdditionnelle(
                    referencesMaladies = referencesMaladies,
                    poidsCorps = consultationEtape.effectiveWeight?.toDouble()
                            ?: consultationEtape.weight?.toDouble() ?: 0.0,
                    besoinEnergetiqueApresK = beK,
                    besoinEnergetiqueStandard = bee,
                    poidsMetabolique = mw,
                    variablesSupp = consultationEtape.suppVarp,
                    ration = ration,
                    referenceEv = referenceEv,
                    equationRepository = equationRepository
            )
            _energieAdditionnelle.value = add
        }
    }

    /**
     * Calcule les valeurs métaboliques (poids métabolique, BEE) pour une consultation donnée.
     *
     * Plan évolutif : si la ration sélectionnée est une étape du plan, les calculs utilisent le
     * poids et les variables propres à cette étape (voir [VariablesEtape]).
     *
     * @param consultation La consultation pour laquelle calculer les valeurs
     */
    fun calculerValeursMetaboliques(consultation: ConsultationEv) {
        // Relire l'étape depuis la consultation pour disposer de son poids/variables à jour
        val rationSelectionnee =
                _selectedRation.value?.uuid?.let { uuid ->
                    consultation.rations.firstOrNull { it.uuid == uuid }
                }
        val consultationEtape =
                projeterPourTypeTroupeau(VariablesEtape.consultationPourEtape(consultation, rationSelectionnee))
        // Troupeau : la synthèse dépend aussi des K1…K5 et des paramètres de la consultation
        recalculerAnalyseTroupeau(consultation)

        viewModelScope.launch {
            try {

                // 1. Charger la référence appropriée
                val reference = obtenirReferenceActiveConsultation(consultationEtape)

                if (reference == null) {
                    resetCalculsMetaboliques()
                    return@launch
                }

                // 2-4. Calculer toutes les valeurs puis mettre à jour atomiquement (évite
                // les recompositions intermédiaires avec état partiel)
                val poidsMetabolique = calculerPoidsMetabolique(consultationEtape, reference)
                val bee = calculerBesoinEnergetiqueStandard(consultationEtape, reference)
                val besoinTotal = bee?.let { calculerBesoinEnergetiqueTotal(consultationEtape, it) }

                _valeursMetaboliques.value = ValeursMetaboliques(
                        referenceUtilisee = reference,
                        poidsCorps = consultationEtape.effectiveWeight,
                        poidsMetabolique = poidsMetabolique,
                        besoinEnergetiqueStandard = bee,
                        besoinEnergetiqueTotal = besoinTotal
                )
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.e("AnimalDetailViewModel", e.message ?: "Erreur", e)
                resetCalculsMetaboliques()
            }
        }
    }

    /** Calcule le poids métabolique en utilisant l'équation BW de la référence */
    private fun calculerPoidsMetabolique(
            consultation: ConsultationEv,
            reference: ReferenceEv
    ): Double? {
        val poids = consultation.effectiveWeight ?: return null
        return CalculMetabolique.poidsMetabolique(poids, reference, consultation.suppVarp)
    }

    /** Calcule le besoin énergétique standard en utilisant l'équation BEE de la référence */
    private fun calculerBesoinEnergetiqueStandard(
            consultation: ConsultationEv,
            reference: ReferenceEv
    ): Double? {
        val poids = consultation.effectiveWeight ?: return null
        return CalculMetabolique.besoinEnergetiqueStandard(poids, reference, consultation.suppVarp)
    }

    /** Besoin énergétique total : BEE × K1…K5 × coefficient d'ajustement */
    private fun calculerBesoinEnergetiqueTotal(consultation: ConsultationEv, bee: Double): Double =
            bee * RationAnalysisCalculations.calculerCoefficientGlobal(consultation)

    /**
     * Obtient la référence active pour une consultation (générale ou première référence de maladie)
     */
    private suspend fun obtenirReferenceActiveConsultation(
            consultation: ConsultationEv
    ): ReferenceEv? {
        return try {
            // Priorité 1: Référence générale
            consultation.referenceGeneraleId?.let { referenceId ->
                val reference = referenceRepository.getReferenceEvById(referenceId)
                if (reference != null) {
                    return reference
                }
            }

            // Priorité 2: Première référence de maladie
            consultation.referencesMaladies.firstOrNull()?.let { referenceId ->
                val reference = referenceRepository.getReferenceEvById(referenceId)
                if (reference != null) {
                    return reference
                }
            }

            null
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            null
        }
    }

    /** Remet à zéro tous les calculs métaboliques */
    private fun resetCalculsMetaboliques() {
        _valeursMetaboliques.value = ValeursMetaboliques()
    }

    /** Recalcule les valeurs métaboliques quand une consultation est sélectionnée */
    private fun recalculerValeursMetaboliques() {
        _selectedConsultation.value?.let { consultation ->
            calculerValeursMetaboliques(consultation)
        }
    }

    /** Met à jour le coefficient d'ajustement et recalcule les valeurs métaboliques */
    fun updateCoefficientAjustement(consultationId: String, nouveauCoefficient: Double) {
        if (!ecritureAutorisee()) return
        // Troupeau : le K affiché est celui du type analysé
        parametresTypeAnalyse()?.let { p ->
            updateParametresTroupeau(p.copy(k = nouveauCoefficient))
            return
        }
        viewModelScope.launch {
            try {
                val animalActuel = _animal.value
                if (animalActuel != null) {
                    val consultation = animalActuel.consultations.find { it.uuid == consultationId }
                    if (consultation != null) {
                        val consultationMiseAJour =
                                consultation.copy(coefficientAjustement = nouveauCoefficient)
                        updateConsultation(consultationMiseAJour)

                        // Recalculer les valeurs métaboliques
                        calculerValeursMetaboliques(consultationMiseAJour)
                    }
                }
            } catch (e: Exception) { e.rethrowIfCancellation(); signalerEchecEnregistrement(e) }
        }
    }

    /** Met à jour le poids actuel et le poids idéal d'une consultation puis recalcule. */
    fun updateConsultationWeights(
            consultationId: String,
            currentWeight: Double,
            idealWeight: Double
    ) {
        if (!ecritureAutorisee()) return
        // Troupeau : le poids affiché est le poids moyen du type analysé
        parametresTypeAnalyse()?.let { p ->
            updateParametresTroupeau(p.copy(poids = currentWeight))
            return
        }
        viewModelScope.launch {
            try {
                val animalActuel = _animal.value
                if (animalActuel != null) {
                    val consultation = animalActuel.consultations.find { it.uuid == consultationId }
                    if (consultation != null) {
                        val consultationMiseAJour =
                                consultation.copy(
                                        weight = currentWeight,
                                        idealWeight = idealWeight
                                )
                        updateConsultation(consultationMiseAJour)
                        calculerValeursMetaboliques(consultationMiseAJour)
                    }
                }
            } catch (e: Exception) { e.rethrowIfCancellation(); signalerEchecEnregistrement(e) }
        }
    }

    /** Met à jour un coefficient K spécifique (K1-K5) et recalcule les valeurs métaboliques */
    fun updateCoefficient(
            consultationId: String,
            coefficientType: String,
            nouveauCoefficient: Double,
            description: String?
    ) {
        if (!ecritureAutorisee()) return
        viewModelScope.launch {
            try {
                val animalActuel = _animal.value
                if (animalActuel != null) {
                    val consultation = animalActuel.consultations.find { it.uuid == consultationId }
                    if (consultation != null) {
                        val consultationMiseAJour =
                                when (coefficientType) {
                                    "k1" ->
                                            consultation.copy(
                                                    k1Value = nouveauCoefficient,
                                                    k1Id = description
                                            )
                                    "k2" ->
                                            consultation.copy(
                                                    k2Value = nouveauCoefficient,
                                                    k2Id = description
                                            )
                                    "k3" ->
                                            consultation.copy(
                                                    k3Value = nouveauCoefficient,
                                                    k3Id = description
                                            )
                                    "k4" ->
                                            consultation.copy(
                                                    k4Value = nouveauCoefficient,
                                                    k4Id = description
                                            )
                                    "k5" ->
                                            consultation.copy(
                                                    k5Value = nouveauCoefficient,
                                                    k5Id = description
                                            )
                                    else -> {
                                        return@launch
                                    }
                                }

                        updateConsultation(consultationMiseAJour)

                        // Recalculer les valeurs métaboliques
                        calculerValeursMetaboliques(consultationMiseAJour)
                    }
                }
            } catch (e: Exception) { e.rethrowIfCancellation(); signalerEchecEnregistrement(e) }
        }
    }

    /**
     * Récupère un aliment complet (avec valeurs nutritionnelles) depuis le repository
     * @param uuid L'identifiant de l'aliment
     * @return AlimentEv complet ou null si non trouvé
     */
    suspend fun getAlimentComplet(uuid: String): AlimentEv? {
        return foodRepository.getFoodById(uuid)
    }

    /** Aliments complets (valeurs nutritionnelles comprises) en quelques requêtes groupées, par UUID. */
    suspend fun getAlimentsComplets(uuids: List<String>): Map<String, AlimentEv> =
        foodRepository.getFoodsByUuids(uuids)

    // MARK: - Gestion des poids supplémentaires

    /** Active le mode d'ajout de poids */
    fun startAddingWeight() {
        isAddingWeight = true
    }

    /** Désactive le mode d'ajout de poids */
    fun stopAddingWeight() {
        isAddingWeight = false
    }

    /**
     * Ajoute un nouveau poids à l'animal
     * @param date La date de la mesure
     * @param weight Le poids en kg
     */
    fun addWeight(date: LocalDate, weight: Double) {
        if (!ecritureAutorisee()) return
        modifierHistoriquePoids(quitterModeAjout = true) { animal, historique ->
            historique + WeightDate(refAnimal = animal.uuid, date = date, value = weight)
        }
    }

    /**
     * Supprime un poids de l'historique
     * @param weightUuid L'UUID du poids à supprimer
     */
    fun deleteWeight(weightUuid: String) {
        modifierHistoriquePoids(quitterModeAjout = false) { _, historique ->
            historique.filterNot { it.uuid == weightUuid }
        }
    }

    /**
     * Enregistre l'historique de poids transformé par [transformation], puis met à jour l'animal et
     * la consultation sélectionnée.
     */
    private fun modifierHistoriquePoids(
            quitterModeAjout: Boolean,
            transformation: (AnimalEv, List<WeightDate>) -> List<WeightDate>
    ) {
        if (!ecritureAutorisee()) return
        viewModelScope.launch {
            try {
                val animalActuel = _animal.value ?: return@launch
                val updatedAnimal =
                        animalActuel.copy(
                                weightHistory =
                                        transformation(animalActuel, animalActuel.weightHistory)
                                                .toMutableList()
                        )
                animalRepository.updateAnimal(updatedAnimal)
                _animal.update { updatedAnimal }
                _selectedConsultation.value?.let { courante ->
                    updatedAnimal.consultations.find { it.uuid == courante.uuid }?.let {
                        _selectedConsultation.value = it
                    }
                }
                if (quitterModeAjout) isAddingWeight = false
            } catch (e: Exception) { e.rethrowIfCancellation(); signalerEchecEnregistrement(e) }
        }
    }

    // ✨ Méthodes pour l'analyse graphique des aliments

    /** Définit la liste des aliments sélectionnés pour l'analyse graphique */
    fun setAlimentsSelectionnes(aliments: List<AlimentEv>) {
        _alimentsSelectionnes.value = aliments
    }

    /** Nomme le groupe A ou B ([groupeA] = false pour B) */
    fun setNomGroupe(groupeA: Boolean, nom: String) {
        if (groupeA) _nomGroupeA.value = nom else _nomGroupeB.value = nom
    }

    /** Définit le groupe B de la comparaison */
    fun setAlimentsGroupeB(aliments: List<AlimentEv>) {
        _alimentsGroupeB.value = aliments
    }

    /** Affiche l'analyse graphique avec les aliments sélectionnés */
    fun showAnalyseGraphique() {
        _showAnalyseGraphique.value = true
    }

    /** Cache l'analyse graphique */
    fun hideAnalyseGraphique() {
        _showAnalyseGraphique.value = false
    }

    /** Lance l'analyse graphique avec une liste d'aliments */
    fun lancerAnalyseGraphique(aliments: List<AlimentEv>) {
        setAlimentsSelectionnes(aliments)
        showAnalyseGraphique()
    }

    /** Charge les nutriments spécifiés pour une liste d'aliments depuis la base de données */
    suspend fun loadNutrientsForFoods(
            foodUuids: List<String>,
            nutrients: List<fr.vetbrain.vetnutri_mp.Enumer.Nutrient>
    ): Map<String, Map<fr.vetbrain.vetnutri_mp.Enumer.Nutrient, Double>> {
            return foodRepository.loadNutrientsForFoods(foodUuids, nutrients)
    }

    // --- Troupeau ---------------------------------------------------------------------------

    private fun consultationPourAnalyse(c: ConsultationEv?, typeId: String?, a: AnimalEv?): ConsultationEv? {
        if (c == null || typeId == null) return c
        val type = a?.typesTroupeau?.firstOrNull { it.id == typeId } ?: return c
        return c.pourTypeTroupeau(c.parametresType(type))
    }

    /** Consultation vue depuis un animal du type analysé (inchangée hors mode type). */
    private fun projeterPourTypeTroupeau(consultation: ConsultationEv): ConsultationEv =
            consultationPourAnalyse(consultation, _typeTroupeauAnalyse.value, _animal.value) ?: consultation

    /** Paramètres du type analysé dans la consultation sélectionnée, null hors mode type. */
    private fun parametresTypeAnalyse(): ParametresTypeTroupeau? {
        val typeId = _typeTroupeauAnalyse.value ?: return null
        val type = _animal.value?.typesTroupeau?.firstOrNull { it.id == typeId } ?: return null
        return _selectedConsultation.value?.parametresType(type)
    }

    /** Ration réelle du groupe correspondant à la ration affichée (ou agrégat du mode groupé). */
    private fun rationGroupeTroupeau(): Ration? {
        val consultation = _selectedConsultation.value
        val scope = _rationAnalysisScope.value
        if (scope.estGroupe) return RationAggregator.agreger(consultation, scope)
        val courante = _selectedRation.value ?: return null
        if (courante !== rationProjeteeTroupeau) return courante
        return consultation?.rations?.firstOrNull { it.uuid == courante.uuid }
    }

    /**
     * Remplace la ration affichée par la ration d'un animal du type analysé. Si la répartition
     * n'est pas calculable (référentiel ou poids manquant), revient à la ration du groupe.
     */
    private fun projeterRationTroupeau() {
        val typeId = _typeTroupeauAnalyse.value ?: return
        val source = rationGroupeTroupeau() ?: return
        val types = _animal.value?.typesTroupeau
        val consultation = _selectedConsultation.value
        val facteur =
                if (types != null && consultation != null)
                        facteursRepartitionTroupeau(types, consultation, troupeau.referencesParId())?.get(typeId)
                else null
        val type = types?.firstOrNull { it.id == typeId }
        if (facteur == null || type == null) {
            quitterTypeTroupeau(source)
            return
        }
        val projetee = rationParAnimalTroupeau(source, facteur, type.nom.ifBlank { "type" })
        rationProjeteeTroupeau = projetee
        _selectedRation.value = projetee
    }

    private fun quitterTypeTroupeau(source: Ration?) {
        _typeTroupeauAnalyse.value = null
        rationProjeteeTroupeau = null
        _selectedRation.value =
                if (source == null || _rationAnalysisScope.value.estGroupe) source else copieProfonde(source)
    }

    /**
     * Choisit le type d'animaux analysé (null = ration du groupe). L'analyse de ration, les
     * besoins et les graphiques sont alors ceux d'un animal de ce type.
     */
    fun selectTypeTroupeau(typeId: String?) {
        if (_typeTroupeauAnalyse.value == typeId) return
        val types = _animal.value?.typesTroupeau ?: return
        if (typeId != null && types.none { it.id == typeId }) return
        val source = rationGroupeTroupeau()
        if (typeId == null) {
            quitterTypeTroupeau(source)
        } else {
            _typeTroupeauAnalyse.value = typeId
            rationProjeteeTroupeau = null
            // La ration du groupe est projetée par analyserRationSelectionnee
            _selectedRation.value = source
        }
        _selectedConsultation.value?.let { calculerValeursMetaboliques(it) }
        if (_selectedRation.value != null) analyserRationSelectionnee() else recalculerAnalyseTroupeau()
    }

    /** Après un changement de consultation ou de paramètres : reprojeter et réanalyser. */
    private fun rafraichirTroupeau() {
        val typeId = _typeTroupeauAnalyse.value
        if (_animal.value?.estTroupeau != true) {
            if (typeId != null) quitterTypeTroupeau(rationGroupeTroupeau())
            troupeau.effacer()
            return
        }
        if (typeId != null) {
            if (_animal.value?.typesTroupeau?.none { it.id == typeId } != false) {
                selectTypeTroupeau(null)
                return
            }
            projeterRationTroupeau()
        }
        _selectedConsultation.value?.let { calculerValeursMetaboliques(it) }
        if (_selectedRation.value != null) analyserRationSelectionnee() else recalculerAnalyseTroupeau()
    }

    /** Recalcule la répartition et la synthèse par type de la ration du groupe affichée. */
    private fun recalculerAnalyseTroupeau(consultation: ConsultationEv? = _selectedConsultation.value) =
            troupeau.recalculer(_animal.value?.typesTroupeau, consultation, rationGroupeTroupeau())

    /** Modifie l'effectif, le poids, le référentiel, K ou les variables d'un type pour la consultation. */
    fun updateParametresTroupeau(parametres: ParametresTypeTroupeau) {
        if (!ecritureAutorisee()) return
        val consultation = _selectedConsultation.value ?: return
        val miseAJour = consultation.avecParametresType(parametres)
        _selectedConsultation.value = miseAJour
        updateConsultation(miseAJour)
        rafraichirTroupeau()
    }

    /**
     * Multiplie toutes les quantités de la ration du groupe pour couvrir exactement le besoin
     * énergétique du groupe (proportions entre aliments conservées).
     */
    fun ajusterRationTroupeauEnergie(): Boolean {
        if (_typeTroupeauAnalyse.value != null || _rationAnalysisScope.value.estGroupe) return false
        val analyse = troupeau.analyse.value ?: return false
        val ration = _selectedRation.value ?: return false
        // Analyse encore en cours pour une autre ration : son facteur ne s'applique pas à celle-ci
        if (analyse.rationId != ration.uuid) return false
        val facteur = analyse.facteurAjustementEnergie ?: return false
        if (!facteur.isFinite() || facteur <= 0.0) return false
        val ajustee = rationAjusteeTroupeau(ration, facteur)
        updateRation(ajustee)
        proposerAnnulation(ration, ajustee)
        return true
    }

    // Appelé par le ViewModelStore quand l'écran est quitté (rememberViewModel)
    override fun onCleared() {
        viewModelScope.cancel()
    }
}
