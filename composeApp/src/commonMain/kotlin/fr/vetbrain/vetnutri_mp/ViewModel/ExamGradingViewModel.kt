package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Utils.signalerEchecEnregistrement
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.orUserError
import fr.vetbrain.vetnutri_mp.Localization.translate
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.vetbrain.vetnutri_mp.Data.*
import fr.vetbrain.vetnutri_mp.PlatformFile.PlatformFile
import fr.vetbrain.vetnutri_mp.Repository.ExamGradingRepository
import fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository
import fr.vetbrain.vetnutri_mp.Service.FileService
import fr.vetbrain.vetnutri_mp.Service.createJsonShareService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlinx.datetime.toLocalDateTime
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import fr.vetbrain.vetnutri_mp.Utils.Recherche

class ExamGradingViewModel(
    private val repository: ExamGradingRepository,
    private val exportImportRepository: ExportImportRepository,
    private val fileService: FileService,
    /** Copies remises en ligne : fiches déjà connues (citées, pas réécrites) et anciennes remises retirées. */
    private val foodRepository: fr.vetbrain.vetnutri_mp.Repository.FoodRepository? = null,
    private val referenceRepository: fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface? = null,
    private val animalRepository: fr.vetbrain.vetnutri_mp.Repository.AnimalRepository? = null
) : ViewModel() {
    enum class ExamAnalysisMetricId {
        WEIGHT_KG,
        BEC_KCAL,
        ENERGY_INTAKE_KCAL,
        ENERGY_DENSITY_KCAL_100,
        PROTEIN_G
    }

    data class HistogramBin(
        val from: Double,
        val to: Double,
        val count: Int
    )

    data class MetricDistribution(
        val metricId: ExamAnalysisMetricId,
        val label: String,
        val values: List<Double>,
        val count: Int,
        val min: Double,
        val p10: Double,
        val median: Double,
        val p90: Double,
        val max: Double,
        val suggestedLow: Double,
        val suggestedHigh: Double,
        val histogram: List<HistogramBin>
    )

    private val _rule = MutableStateFlow<ExamGradingRuleSet?>(null)
    val rule: StateFlow<ExamGradingRuleSet?> = _rule.asStateFlow()

    private val _grades = MutableStateFlow<List<ExamGrade>>(emptyList())
    val grades: StateFlow<List<ExamGrade>> = _grades.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _isImportingBins = MutableStateFlow(false)
    val isImportingBins: StateFlow<Boolean> = _isImportingBins.asStateFlow()

    private val _importProgress = MutableStateFlow(0.0)
    val importProgress: StateFlow<Double> = _importProgress.asStateFlow()

    private val _importLogs = MutableStateFlow<List<String>>(emptyList())
    val importLogs: StateFlow<List<String>> = _importLogs.asStateFlow()

    private val _lastImportSession = MutableStateFlow<ExamCopyImportSession?>(null)
    val lastImportSession: StateFlow<ExamCopyImportSession?> = _lastImportSession.asStateFlow()
    private val _importSessionHistory = MutableStateFlow<List<ExamCopyImportSession>>(emptyList())
    val importSessionHistory: StateFlow<List<ExamCopyImportSession>> = _importSessionHistory.asStateFlow()

    private val _ruleSnapshotHistory = MutableStateFlow<List<RuleSnapshotEntry>>(emptyList())
    val ruleSnapshotHistory: StateFlow<List<RuleSnapshotEntry>> = _ruleSnapshotHistory.asStateFlow()
    private val _metricDistributions = MutableStateFlow<List<MetricDistribution>>(emptyList())
    val metricDistributions: StateFlow<List<MetricDistribution>> = _metricDistributions.asStateFlow()

    private val _statistiques = MutableStateFlow<StatistiquesNotes?>(null)
    /** Statistiques des notes et réussite par critère (null sans note). */
    val statistiques: StateFlow<StatistiquesNotes?> = _statistiques.asStateFlow()

    private val _pointsBareme = MutableStateFlow(0.0)
    /** Total des points que le barème peut attribuer (critères actifs et configurés). */
    val pointsDisponibles: StateFlow<Double> = _pointsBareme.asStateFlow()

    private fun publierRegle(rule: ExamGradingRuleSet?) {
        _rule.value = rule
        _pointsBareme.value = rule?.let { pointsBareme(it) } ?: 0.0
        _statistiques.value = statistiquesNotes(_grades.value, rule)
    }

    private fun publierNotes(grades: List<ExamGrade>) {
        _grades.value = grades
        _statistiques.value = statistiquesNotes(grades, _rule.value)
    }

    companion object {
        /** Rôles d'enseignant dans une école (copies, notes, publication). */
        val ROLES_ENSEIGNANT = setOf("responsable", "veterinaire")
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun clearMessage() { _message.value = null }

    // --- État de l'écran, gardé quand on ouvre une copie puis qu'on revient -----------------

    private val _examIdCourant = MutableStateFlow("")
    val examIdCourant: StateFlow<String> = _examIdCourant.asStateFlow()
    private val _exerciseIdCourant = MutableStateFlow("")
    val exerciseIdCourant: StateFlow<String> = _exerciseIdCourant.asStateFlow()
    private val _etape = MutableStateFlow(0)
    /** Étape affichée (0 = copies … 3 = notes). */
    val etape: StateFlow<Int> = _etape.asStateFlow()
    private val _copieOuverte = MutableStateFlow<String?>(null)
    /** Copie dont le détail est déplié à l'étape Notes. */
    val copieOuverte: StateFlow<String?> = _copieOuverte.asStateFlow()

    /** Examen dont le barème et les notes sont en mémoire : le recharger effacerait les modifications. */
    private var examCharge: Pair<String, String>? = null

    fun choisirExamen(examId: String, exerciseId: String) {
        _examIdCourant.value = examId
        _exerciseIdCourant.value = exerciseId
    }

    fun choisirEtape(etape: Int) { _etape.value = etape }

    fun basculerCopie(studentId: String) {
        _copieOuverte.value = if (_copieOuverte.value == studentId) null else studentId
    }

    /** Charge le barème et les notes de l'examen, sauf s'il est déjà chargé (retour d'une copie). */
    fun chargerExamenSiNouveau(examId: String, exerciseId: String) {
        val cle = examId.trim() to exerciseId.trim()
        if (cle.first.isEmpty() || cle.second.isEmpty() || cle == examCharge) return
        examCharge = cle
        _copieOuverte.value = null
        _metricDistributions.value = emptyList()
        loadRule(cle.first, cle.second)
        loadGrades(cle.first, cle.second)
    }

    // --- Sauvegarde et reprise d'une notation -------------------------------------------------

    private val _sauvegardeEnCours = MutableStateFlow(false)
    val sauvegardeEnCours: StateFlow<Boolean> = _sauvegardeEnCours.asStateFlow()

    /**
     * Fichier de notation de l'examen courant : barème et ses versions, notes, dernier import et
     * copies (animaux, consultations, aliments et référentiels liés). null en cas d'échec.
     */
    suspend fun dossierNotationJson(animalIds: Set<String>): String? {
        val examId = _examIdCourant.value.trim()
        val exerciseId = _exerciseIdCourant.value.trim()
        if (examId.isEmpty() || exerciseId.isEmpty()) {
            _message.value = translate("notation.message.idsManquants")
            return null
        }
        _sauvegardeEnCours.value = true
        return try {
            val copiesJson = if (animalIds.isEmpty()) null else exportImportRepository.exportWithSelection(
                    ExportImportRepository.ExportSelectionOptions(
                            includeAnimals = true, includeFoods = false, includeRations = false, includeRecipes = false,
                            includeEquations = false, includeConseils = false, includeLinkedFromAnimals = true,
                            animalIds = animalIds
                    )
            )
            encoderDossierNotation(DossierNotation(
                    enregistreLeEpochMs = Clock.System.now().toEpochMilliseconds(),
                    examId = examId, exerciseId = exerciseId,
                    bareme = _rule.value, baremesPrecedents = _ruleSnapshotHistory.value,
                    notes = _grades.value, sessionImport = _lastImportSession.value, copiesJson = copiesJson
            ))
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            _message.value = translate("notation.message.sauvegardeImpossible", e.messageLisible())
            null
        } finally {
            _sauvegardeEnCours.value = false
        }
    }

    fun signalerSauvegarde(ok: Boolean) {
        _message.value = if (ok) translate("notation.message.sauvegardeFaite") else translate("notation.message.sauvegardeAnnulee")
    }

    /**
     * Reprend une notation sauvegardée : copies importées dans la base, barème et notes
     * enregistrés, versions du barème et dernier import restaurés, examen sélectionné.
     */
    fun restaurerDossier(texte: String, onCopiesImportees: () -> Unit) {
        val dossier = decoderDossierNotation(texte)
        if (dossier == null) {
            _message.value = translate("notation.message.dossierInvalide")
            return
        }
        viewModelScope.launch {
            _sauvegardeEnCours.value = true
            try {
                dossier.copiesJson?.let { exportImportRepository.importerSansReecrireLesFiches(it).requireComplete() }
                dossier.bareme?.let { repository.saveRule(it) }
                if (dossier.notes.isNotEmpty()) repository.saveGrades(dossier.notes)
                dossier.baremesPrecedents.forEach { ecrireSnapshot(it) }
                dossier.sessionImport?.let { saveImportSession(it) }
                // L'examen restauré devient l'examen courant, rechargé depuis la base
                examCharge = null
                choisirExamen(dossier.examId, dossier.exerciseId)
                chargerExamenSiNouveau(dossier.examId, dossier.exerciseId)
                _message.value = translate("notation.message.dossierRestaure", dossier.examId, dossier.exerciseId,
                        dossier.notes.size.toString(), formatDateDossier(dossier.enregistreLeEpochMs))
                onCopiesImportees()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _message.value = translate("notation.message.restaurationImpossible", e.messageLisible())
            } finally {
                _sauvegardeEnCours.value = false
            }
        }
    }

    private suspend fun ecrireSnapshot(entry: RuleSnapshotEntry) {
        val examDir = getExamCacheDirectory(entry.rule.examId, entry.rule.exerciseId)
        val file = PlatformFile.create("${examDir.absolutePath}/rule_snapshot_${sanitizeFileName(entry.snapshotId)}.json")
        fileService.writeText(file, json.encodeToString(RuleSnapshotEntry.serializer(), entry))
    }

    private fun formatDateDossier(epochMs: Long): String =
            try {
                val d = kotlin.time.Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault())
                "${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}/${d.year} " +
                        "${d.hour.toString().padStart(2, '0')}:${d.minute.toString().padStart(2, '0')}"
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                "?"
            }

    fun loadRule(examId: String, exerciseId: String) {
        viewModelScope.launch {
            val existing = repository.getRule(examId, exerciseId)
            publierRegle(existing ?: defaultRule(examId, exerciseId))
            loadSavedImportSession(examId, exerciseId)
            loadImportSessionHistory(examId, exerciseId)
            loadRuleSnapshotHistory(examId, exerciseId)
        }
    }

    fun updateRule(rule: ExamGradingRuleSet) {
        publierRegle(rule)
    }

    fun saveRule() {
        val current = _rule.value ?: return
        viewModelScope.launch {
            try {
                repository.saveRule(current)
                saveRuleSnapshot(current)
                loadRuleSnapshotHistory(current.examId, current.exerciseId)
                _message.value = translate("notation.message.regleEnregistree")
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    fun selectImportSession(sessionId: String) {
        val picked = _importSessionHistory.value.firstOrNull { it.sessionId == sessionId } ?: return
        _lastImportSession.value = picked
        _message.value = translate("notation.message.sessionChargee", picked.successCount.toString(), picked.total.toString())
    }

    fun selectRuleSnapshot(snapshotId: String) {
        val picked = _ruleSnapshotHistory.value.firstOrNull { it.snapshotId == snapshotId } ?: return
        publierRegle(picked.rule)
        _message.value = translate("notation.message.grilleChargee")
    }

    fun computeGrades(items: List<CrossConsultationAnalysisViewModel.ConsultationItem>, examId: String, exerciseId: String) {
        val ruleSet = _rule.value ?: defaultRule(examId, exerciseId)
        publierRegle(ruleSet)
        val perAnimal = items.groupBy { it.animalId }
        val latestByAnimal = perAnimal.values.mapNotNull { consultations ->
            consultations.maxByOrNull { it.rawDate ?: kotlinx.datetime.LocalDate(1900, 1, 1) }
        }
        // Clé d'enregistrement unique par copie, même sans numéro d'étudiant ou en doublon
        val identifiants = identifiantsCopies(latestByAnimal.map { it.animalId to it.studentIdentifier })
        // Notes manuelles déjà saisies conservées au recalcul
        val manuelles = _grades.value.associate { it.animalId to it.manualScore }
        val grades = latestByAnimal.map { latest ->
            val detail = evaluate(ruleSet, latest)
            val autoScore = noteAutomatique(detailTotal(detail), ruleSet)
            val manuelle = manuelles[latest.animalId]
            ExamGrade(
                examId = examId,
                exerciseId = exerciseId,
                studentId = identifiants[latest.animalId] ?: latest.animalId,
                animalId = latest.animalId,
                animalName = latest.animalName,
                consultationId = latest.consultationId,
                autoScore = autoScore,
                manualScore = manuelle,
                finalScore = manuelle ?: autoScore,
                detail = detail
            )
        }.sortedBy { it.animalName.lowercase() }
        publierNotes(grades)
        _message.value = translate("notation.message.notesCalculees", grades.size.toString())
    }


    fun runRmdLikeAnalysis(items: List<CrossConsultationAnalysisViewModel.ConsultationItem>) {
        val perAnimalLatest = items
            .groupBy { it.animalId }
            .values
            .mapNotNull { consultations ->
                consultations.maxByOrNull { it.rawDate ?: kotlinx.datetime.LocalDate(1900, 1, 1) }
            }
        if (perAnimalLatest.isEmpty()) {
            _metricDistributions.value = emptyList()
            _message.value = translate("notation.message.aucuneCopie")
            return
        }

        val distributions = buildList {
            addDistribution(perAnimalLatest, ExamAnalysisMetricId.WEIGHT_KG, translate("auto.viewmodel.examgradingviewmodel.poids_utilise_kg")) { item ->
                firstProposedOrAny(item)?.animalWeightKg
            }?.let(::add)
            addDistribution(perAnimalLatest, ExamAnalysisMetricId.BEC_KCAL, translate("auto.viewmodel.examgradingviewmodel.bec_kcal_j")) { item ->
                firstProposedOrAny(item)?.beeKcal
            }?.let(::add)
            addDistribution(perAnimalLatest, ExamAnalysisMetricId.ENERGY_INTAKE_KCAL, translate("auto.viewmodel.examgradingviewmodel.apport_energie_ration_kcal")) { item ->
                firstProposedOrAny(item)?.energyTotalKcal
            }?.let(::add)
            addDistribution(perAnimalLatest, ExamAnalysisMetricId.ENERGY_DENSITY_KCAL_100, translate("auto.viewmodel.examgradingviewmodel.densite_energie_kcal_100g")) { item ->
                firstProposedOrAny(item)?.energyDensity
            }?.let(::add)
            addDistribution(perAnimalLatest, ExamAnalysisMetricId.PROTEIN_G, translate("auto.viewmodel.examgradingviewmodel.proteines_ration_g")) { item ->
                firstProposedOrAny(item)?.proteins
            }?.let(::add)
        }

        _metricDistributions.value = distributions
        _message.value = translate("notation.message.analyseTerminee", perAnimalLatest.size.toString())
    }

    fun applyAnalysisMetricAsCriterion(
        metricId: ExamAnalysisMetricId,
        min: Double?,
        max: Double?,
        points: Double = 0.6
    ) {
        val current = _rule.value ?: return
        val mapped = mapAnalysisMetric(metricId) ?: return
        val criterionId = "analysis_${metricId.name}"
        val nextCriterion = FlexibleCriterionRule(
            id = criterionId,
            label = mapped.label,
            enabled = true,
            metric = mapped.metricKind,
            rationScope = mapped.scope,
            min = min,
            max = max,
            points = points
        )
        val updatedCriteria = current.customCriteria
            .filterNot { it.id == criterionId } + nextCriterion
        publierRegle(current.copy(customCriteria = updatedCriteria))
        _message.value = translate("notation.message.critereApplique", mapped.label)
    }

    fun applyNutrientCriterion(
        nutrientLabel: String,
        min: Double?,
        max: Double?,
        points: Double = 0.6,
        scope: RationScope = RationScope.FIRST_PROPOSED
    ) {
        val current = _rule.value ?: return
        val label = nutrientLabel.trim()
        if (label.isBlank()) return
        val criterionId = "analysis_nutrient_${label.lowercase().replace(Regex("[^a-z0-9]+"), "_")}"
        val criterion = FlexibleCriterionRule(
            id = criterionId,
            label = translate("auto.viewmodel.examgradingviewmodel.nutrient_label", label),
            enabled = true,
            metric = FlexibleMetricKind.NUTRIENT_TOTAL,
            rationScope = scope,
            nutrientLabel = label,
            min = min,
            max = max,
            points = points
        )
        val updatedCriteria = current.customCriteria.filterNot { it.id == criterionId } + criterion
        publierRegle(current.copy(customCriteria = updatedCriteria))
        _message.value = translate("notation.message.critereApplique", label)
    }

    /** [studentId] est unique par copie (voir [identifiantsCopies]). */
    fun updateManualScore(studentId: String, manualScore: Double?) {
        publierNotes(_grades.value.map { grade ->
            if (grade.studentId == studentId) {
                val finalScore = manualScore ?: grade.autoScore
                grade.copy(manualScore = manualScore, finalScore = finalScore)
            } else grade
        })
    }

    fun saveGrades() {
        viewModelScope.launch {
            try {
                repository.saveGrades(_grades.value)
                _message.value = translate("notation.message.notesEnregistrees", _grades.value.size.toString())
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _message.value = translate("notation.message.erreur", e.messageLisible())
            }
        }
    }

    fun loadGrades(examId: String, exerciseId: String) {
        viewModelScope.launch {
            publierNotes(repository.getGrades(examId, exerciseId).sortedBy { it.animalName.lowercase() })
        }
    }

    fun importFromMoodleCsv(
        csvContent: String,
        examId: String,
        exerciseId: String,
        sourceFileName: String = "moodle.csv",
        forceRefresh: Boolean = false,
        offlineOnly: Boolean = false,
        onCompleted: (() -> Unit)? = null
    ) {
        if (examId.isBlank() || exerciseId.isBlank()) {
            _message.value = translate("notation.message.idsManquants")
            return
        }
        viewModelScope.launch {
            _isImportingBins.value = true
            _importProgress.value = 0.0
            _importLogs.value = emptyList()
            appendImportLog(translate("notation.log.lecture"))
            try {
                val rows = parseMoodleCsv(csvContent)
                if (rows.isEmpty()) {
                    _message.value = translate("notation.message.aucunBin")
                    _isImportingBins.value = false
                    return@launch
                }
                appendImportLog(translate("notation.log.copiesTrouvees", rows.size.toString()))

                val shareService = createJsonShareService()
                val entries = mutableListOf<ExamCopyImportEntry>()
                val total = rows.size.coerceAtLeast(1)

                val examDir = getExamCacheDirectory(examId, exerciseId)
                fileService.createDirectoryIfNotExists(examDir)
                val binsDir = PlatformFile.create("${examDir.absolutePath}/bins")
                fileService.createDirectoryIfNotExists(binsDir)

                rows.forEachIndexed { index, row ->
                    _importProgress.value = (index.toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
                    val now = Clock.System.now().toEpochMilliseconds()
                    try {
                        val binId = shareService.extractBinIdFromUrl(row.binId) ?: row.binId.trim()
                        val cacheFile = PlatformFile.create("${binsDir.absolutePath}/${sanitizeFileName(binId)}.json")

                        val cachedText = if (!forceRefresh && fileService.fileExists(cacheFile)) {
                            fileService.readText(cacheFile).getOrNull()?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }

                        val recordJson: String
                        val fromCache: Boolean
                        if (cachedText != null) {
                            recordJson = normalizeJsonBinPayload(cachedText)
                            fromCache = true
                            appendImportLog(translate("notation.log.cache", binId))
                        } else {
                            if (offlineOnly) {
                                throw IllegalStateException(translate("notation.log.absentCache"))
                            }
                            appendImportLog(translate("notation.log.telechargement", binId))
                            val downloaded = shareService.downloadJson(binId).getOrElse { throw it }
                            recordJson = normalizeJsonBinPayload(downloaded)
                            fromCache = false
                            fileService.writeText(cacheFile, recordJson)
                        }

                        exportImportRepository.importerSansReecrireLesFiches(recordJson).requireComplete()
                        entries += ExamCopyImportEntry(
                            nom = row.nom,
                            prenom = row.prenom,
                            email = row.email,
                            binId = binId,
                            success = true,
                            fromCache = fromCache,
                            importedAtEpochMs = now
                        )
                    } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        entries += ExamCopyImportEntry(
                            nom = row.nom,
                            prenom = row.prenom,
                            email = row.email,
                            binId = row.binId,
                            success = false,
                            fromCache = false,
                            error = e.message ?: translate("notation.log.erreurInconnue"),
                            importedAtEpochMs = now
                        )
                        appendImportLog(translate("notation.log.erreurCopie", row.binId, e.messageLisible()))
                    }
                    _importProgress.value = ((index + 1).toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
                }

                val session = ExamCopyImportSession(
                    sessionId = Clock.System.now().toEpochMilliseconds().toString(),
                    examId = examId,
                    exerciseId = exerciseId,
                    sourceFileName = sourceFileName,
                    importedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
                    forceRefresh = forceRefresh,
                    offlineOnly = offlineOnly,
                    entries = entries
                )
                saveImportSession(session)
                _lastImportSession.value = session
                loadImportSessionHistory(examId, exerciseId)

                val ok = session.successCount
                val ko = session.errorCount
                _message.value = translate("notation.message.importTermine", ok.toString(), ko.toString())
                appendImportLog(translate("notation.message.importTermine", ok.toString(), ko.toString()))
                onCompleted?.invoke()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _message.value = translate("notation.message.importImpossible", e.messageLisible())
                appendImportLog(translate("notation.message.importImpossible", e.messageLisible()))
            } finally {
                _isImportingBins.value = false
            }
        }
    }

    /**
     * Importe un lot de fichiers JSON (une copie, ou plusieurs animaux, par fichier ; enveloppe
     * jsonbin acceptée). Avec [rattacher], les copies sans identifiant d'examen sont rattachées à
     * l'examen courant. Le lot est enregistré comme une session d'import (comme le CSV Moodle).
     */
    fun importerLotJson(
            fichiers: List<FichierJson>,
            examId: String,
            exerciseId: String,
            rattacher: Boolean,
            onCompleted: (() -> Unit)? = null
    ) {
        if (examId.isBlank() || exerciseId.isBlank()) {
            _message.value = translate("notation.message.idsManquants")
            return
        }
        if (fichiers.isEmpty()) return
        viewModelScope.launch {
            _isImportingBins.value = true
            _importProgress.value = 0.0
            _importLogs.value = emptyList()
            appendImportLog(translate("notation.log.lotJson", fichiers.size.toString()))
            val entries = mutableListOf<ExamCopyImportEntry>()
            var rattaches = 0
            var autreExamen = 0
            try {
                fichiers.forEachIndexed { index, fichier ->
                    val now = Clock.System.now().toEpochMilliseconds()
                    val copie = preparerCopieJson(fichier, examId, exerciseId, rattacher)
                    val erreur = copie.erreur ?: try {
                        exportImportRepository.importerSansReecrireLesFiches(copie.json!!).requireComplete()
                        null
                    } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        e.message ?: translate("notation.log.erreurInconnue")
                    }
                    if (erreur == null) {
                        rattaches += copie.rattaches
                        autreExamen += copie.autreExamen
                        appendImportLog(translate("notation.log.fichierImporte", fichier.nom, copie.animaux.toString()))
                    } else {
                        appendImportLog(translate("notation.log.erreurCopie", fichier.nom, erreur))
                    }
                    entries += ExamCopyImportEntry(
                            nom = fichier.nom.substringBeforeLast('.'), binId = fichier.nom,
                            success = erreur == null, error = erreur.orEmpty(), importedAtEpochMs = now
                    )
                    _importProgress.value = ((index + 1).toDouble() / fichiers.size).coerceIn(0.0, 1.0)
                }
                val session = ExamCopyImportSession(
                        sessionId = Clock.System.now().toEpochMilliseconds().toString(),
                        examId = examId, exerciseId = exerciseId,
                        sourceFileName = translate("notation.lotJsonSource", fichiers.size.toString()),
                        importedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
                        entries = entries
                )
                saveImportSession(session)
                _lastImportSession.value = session
                loadImportSessionHistory(examId, exerciseId)
                _message.value = translate("notation.message.lotJsonTermine", session.successCount.toString(), session.errorCount.toString(),
                        rattaches.toString()) + if (autreExamen > 0) " " + translate("notation.message.lotJsonAutreExamen", autreExamen.toString()) else ""
                onCompleted?.invoke()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _message.value = translate("notation.message.importImpossible", e.messageLisible())
            } finally {
                _isImportingBins.value = false
            }
        }
    }

    // --- Copies remises en ligne (examen publié dans une école) -------------------------------

    /**
     * Examen en ligne de l'école qui porte les identifiants de l'examen courant. [dansEspaceOuvert] :
     * l'école est l'espace ouvert (version web) ou associé (application) ; sinon les copies, avec
     * l'identité des étudiants, ne sont ni chargées ni notées ici (elles iraient dans un autre espace).
     */
    data class ExamenEnLigneTrouve(
            val ecoleId: String,
            val ecoleNom: String,
            val examen: fr.vetbrain.vetnutri_mp.Examens.ExamenEnLigne,
            val dansEspaceOuvert: Boolean = true
    )

    private val _examenEnLigne = MutableStateFlow<ExamenEnLigneTrouve?>(null)
    val examenEnLigne: StateFlow<ExamenEnLigneTrouve?> = _examenEnLigne.asStateFlow()
    private val _rechercheEnLigne = MutableStateFlow(false)
    /** Recherche de l'examen en ligne ou envoi des notes en cours. */
    val operationEnLigne: StateFlow<Boolean> = _rechercheEnLigne.asStateFlow()

    /**
     * Cherche, dans les écoles dont le compte est enseignant (vétérinaire ou responsable), l'examen
     * en ligne qui porte les identifiants [examId] / [exerciseId] (casse ignorée). L'école de
     * l'espace ouvert ([espaceOuvertId] : espace de la page web ou associé à l'application) passe
     * d'abord ; un examen trouvé dans une autre école est signalé ([ExamenEnLigneTrouve.dansEspaceOuvert]
     * faux) sans permettre d'en charger les copies ici.
     */
    fun chercherExamenEnLigne(
            service: fr.vetbrain.vetnutri_mp.Examens.ServiceExamens,
            examId: String,
            exerciseId: String,
            espaceOuvertId: String?
    ) {
        val e = examId.trim()
        val x = exerciseId.trim()
        if (e.isEmpty() || x.isEmpty()) { _examenEnLigne.value = null; return }
        viewModelScope.launch {
            _rechercheEnLigne.value = true
            try {
                _examenEnLigne.value = service.ecolesEnseignant()
                        .filter { it.role in ROLES_ENSEIGNANT }
                        .sortedByDescending { it.id == espaceOuvertId }
                        .firstNotNullOfOrNull { ecole ->
                            service.examens(ecole.id).firstOrNull {
                                it.examCode.trim().equals(e, true) && it.exerciseCode.trim().equals(x, true)
                            }?.let { ExamenEnLigneTrouve(ecole.id, ecole.name, it, dansEspaceOuvert = ecole.id == espaceOuvertId) }
                        }
            } catch (ex: Exception) {
                ex.rethrowIfCancellation()
                fr.vetbrain.vetnutri_mp.Utils.AppLog.w("ExamGradingViewModel", "Examen en ligne non trouvé : ${ex.message}")
                _examenEnLigne.value = null
                _message.value = translate("notation.enLigne.erreur", ex.message ?: "")
            } finally {
                _rechercheEnLigne.value = false
            }
        }
    }

    /**
     * Charge les copies remises de l'examen en ligne dans la base (comme le lot JSON) : chaque copie
     * est rattachée à l'examen sous des identifiants propres à sa remise ([preparerCopieRemise]) ;
     * une copie déjà chargée n'est pas réécrite, celle d'une remise précédente est retirée.
     */
    fun chargerCopiesEnLigne(service: fr.vetbrain.vetnutri_mp.Examens.ServiceExamens, onCompleted: (() -> Unit)? = null) {
        val trouve = _examenEnLigne.value.orUserErrorEnLigne() ?: return
        if (!trouve.dansEspaceOuvert) {
            _message.value = translate("notation.enLigne.autreEspace", trouve.ecoleNom)
            return
        }
        val examId = _examIdCourant.value.trim()
        val exerciseId = _exerciseIdCourant.value.trim()
        if (examId.isEmpty() || exerciseId.isEmpty()) {
            _message.value = translate("notation.message.idsManquants")
            return
        }
        viewModelScope.launch {
            _isImportingBins.value = true
            _importProgress.value = 0.0
            _importLogs.value = emptyList()
            val entries = mutableListOf<ExamCopyImportEntry>()
            var dejaChargees = 0
            try {
                val copies = service.copiesRemises(trouve.ecoleId, trouve.examen.id, avecCopies = true)
                appendImportLog(translate("notation.enLigne.copiesRecues", copies.size.toString()))
                val animaux = animalRepository?.getAllAnimals().orEmpty()
                copies.forEachIndexed { index, copie ->
                    val now = Clock.System.now().toEpochMilliseconds()
                    val nom = copie.displayName.orEmpty()
                    val erreur = try {
                        val (aliments, references) = fichesCiteesParCopie(copie.copy)
                        val prete = preparerCopieRemise(copie, examId, exerciseId,
                                alimentsConnus = aliments.filter { id -> foodRepository?.getFoodById(id) != null }.toSet(),
                                referencesConnues = references.filter { id -> referenceRepository?.getReferenceEvById(id) != null }.toSet())
                        when {
                            prete.erreur != null -> prete.erreur
                            animaux.any { it.uuid == prete.animalId } -> { dejaChargees++; null }
                            else -> {
                                importerCopieComplete(prete)
                                // Remise précédente du même étudiant : retirée une fois la nouvelle importée
                                animaux.filter { remiseDeLAnimal(it.uuid) == copie.id && it.uuid != prete.animalId }
                                        .forEach { ancienne -> animalRepository?.deleteAnimal(ancienne) }
                                null
                            }
                        }
                    } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        e.message ?: translate("notation.log.erreurInconnue")
                    }
                    appendImportLog(if (erreur == null) translate("notation.enLigne.copieChargee", identifiantEtudiant(copie), copie.attempt.toString())
                            else translate("notation.log.erreurCopie", identifiantEtudiant(copie), erreur))
                    entries += ExamCopyImportEntry(
                            nom = nom, email = copie.email.orEmpty(), binId = copie.id,
                            success = erreur == null, error = erreur.orEmpty(), importedAtEpochMs = now
                    )
                    _importProgress.value = ((index + 1).toDouble() / copies.size.coerceAtLeast(1)).coerceIn(0.0, 1.0)
                }
                val session = ExamCopyImportSession(
                        sessionId = Clock.System.now().toEpochMilliseconds().toString(),
                        examId = examId, exerciseId = exerciseId,
                        sourceFileName = translate("notation.enLigne.source", trouve.ecoleNom),
                        importedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
                        entries = entries
                )
                saveImportSession(session)
                _lastImportSession.value = session
                loadImportSessionHistory(examId, exerciseId)
                _message.value = translate("notation.enLigne.chargementTermine", session.successCount.toString(),
                        session.errorCount.toString(), dejaChargees.toString())
                onCompleted?.invoke()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _message.value = translate("notation.enLigne.erreur", e.messageLisible())
            } finally {
                _isImportingBins.value = false
            }
        }
    }

    /** Fiches de lecture importées (cas ouverts dans la fiche animal) : animal, aliments, référentiels. */
    private class FicheDeLecture(val animalId: String, val aliments: List<String>, val references: List<String>)
    private val fichesDeLecture = mutableMapOf<String, FicheDeLecture>()
    private val verrouCas = kotlinx.coroutines.sync.Mutex()

    /**
     * Importe un cas reçu pour avis ([fr.vetbrain.vetnutri_mp.Data.preparerCasRecu]) : même import
     * sûr qu'une copie d'examen (aucune fiche du compte réécrite), sans rattachement à un examen.
     * [lecture] faux : « Dupliquer dans ma base », fiche ordinaire gardée. [lecture] vrai : fiche
     * de lecture, à ouvrir en lecture seule dans la fiche animal ; elle remplace celle d'une
     * ouverture précédente (un cas vivant a pu changer) et se retire par [retirerFichesDeLecture].
     * [onFini] reçoit l'identifiant de l'animal créé (ou déjà présent), ou l'erreur.
     */
    fun importerCasRecu(
            casId: String,
            contenu: String,
            lecture: Boolean = false,
            /** Titre du cas : nom du duplicata d'un animal anonymisé. */
            titre: String? = null,
            /** Compte et espace qui importent ([fr.vetbrain.vetnutri_mp.Data.numeroDansLeCas]). */
            lecteur: String? = null,
            /** Duplicata déplacé d'un autre espace : un duplicata déjà là n'est pas une réussite (rien à retirer au départ). */
            deplacement: Boolean = false,
            onFini: (animalId: String?, erreur: String?) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val animalId = verrouCas.withLock {
                    val (aliments, references) = fichesCiteesParCopie(contenu)
                    val prete = fr.vetbrain.vetnutri_mp.Data.preparerCasRecu(
                            casId, contenu,
                            // Une seule lecture pour tous les aliments cités (en ligne : un appel, pas un par aliment)
                            alimentsConnus = foodRepository?.getFoodsByUuids(aliments.toList())?.keys.orEmpty(),
                            referencesConnues = references.filter { id -> referenceRepository?.getReferenceEvById(id) != null }.toSet(),
                            lecture = lecture,
                            titreDuCas = titre,
                            lecteur = lecteur
                    )
                    if (prete.erreur != null) return@launch onFini(null, prete.erreur)
                    if (lecture) {
                        // Ancienne fiche de lecture retirée et nouvelle importée en un seul enregistrement
                        exportImportRepository.groupe.grouper {
                            retirerFicheDeLecture(casId, prete.animalId)
                            importerCopieComplete(prete)
                        }
                        val importe = json.decodeFromString(fr.vetbrain.vetnutri_mp.Data.ApiEnvelope.serializer(), prete.json!!)
                        fichesDeLecture[casId] = FicheDeLecture(
                                prete.animalId.orEmpty(), importe.foods.map { it.uuid }, importe.references.map { it.uuid }
                        )
                    } else if (prete.animalId?.let { animalRepository?.getAnimalById(it) } == null) {
                        exportImportRepository.groupe.grouper { importerCopieComplete(prete) }
                    } else if (deplacement) {
                        return@launch onFini(null, translate("cas.deplacer.dejaLa"))
                    }
                    prete.animalId
                }
                onFini(animalId, null)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                onFini(null, e.message ?: translate("cas.erreur"))
            }
        }
    }

    /**
     * Exporte la fiche [animalId] telle qu'elle est dans la base, avec la version lue (version web) :
     * départ du déplacement d'un duplicata vers un autre espace. [onFini] : fiche lue et export, ou erreur.
     */
    fun exporterFiche(
            animalId: String,
            exporter: suspend (fr.vetbrain.vetnutri_mp.Data.AnimalEv) -> String,
            onFini: (animal: fr.vetbrain.vetnutri_mp.Data.AnimalEv?, export: String?, erreur: String?) -> Unit
    ) {
        viewModelScope.launch {
            try {
                val animal = animalRepository?.getAnimalById(animalId)
                if (animal == null) onFini(null, null, translate("cas.illisible"))
                else onFini(animal, exporter(animal), null)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                onFini(null, null, e.message ?: translate("cas.erreur"))
            }
        }
    }

    /** Retire la fiche de lecture d'un cas : l'animal, puis les aliments et référentiels importés avec lui. */
    private suspend fun retirerFicheDeLecture(casId: String, animalId: String?) {
        val fiche = fichesDeLecture.remove(casId)
        (fiche?.animalId ?: animalId)?.let { id -> animalRepository?.getAnimalById(id)?.let { animalRepository.deleteAnimal(it) } }
        fiche ?: return
        // Fiches propres au cas (identifiants préfixés) : aucune autre fiche du compte ne les cite
        fiche.aliments.forEach { id ->
            try {
                foodRepository?.deleteFood(id)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                fr.vetbrain.vetnutri_mp.Utils.AppLog.w("ExamGradingViewModel", "Aliment d'une fiche de lecture non retiré : ${e.message}")
            }
        }
        fiche.references.forEach { id ->
            try {
                referenceRepository?.deleteReferenceEv(id)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                fr.vetbrain.vetnutri_mp.Utils.AppLog.w("ExamGradingViewModel", "Référentiel d'une fiche de lecture non retiré : ${e.message}")
            }
        }
    }

    /**
     * Retire des fiches de lecture restées dans la base ([fr.vetbrain.vetnutri_mp.Data.fichesDeLectureRestees]),
     * sauf celle d'un cas ouvert en ce moment ; [onFini] : liste à relire.
     */
    fun retirerAnimaux(animalIds: List<String>, onFini: () -> Unit = {}) {
        viewModelScope.launch {
            var retire = false
            try {
                verrouCas.withLock {
                    val ouvertes = fichesDeLecture.values.map { it.animalId }.toSet()
                    val aRetirer = animalIds.filter { it !in ouvertes }
                    if (aRetirer.isNotEmpty()) exportImportRepository.groupe.grouper {
                        aRetirer.forEach { id -> animalRepository?.getAnimalById(id)?.let { animalRepository.deleteAnimal(it); retire = true } }
                    }
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                fr.vetbrain.vetnutri_mp.Utils.AppLog.w("ExamGradingViewModel", "Fiche de lecture restée non retirée : ${e.message}")
            }
            if (retire) onFini()
        }
    }

    /** Retire les fiches de lecture des cas ouverts (fiche animal quittée) ; [onFini] : liste à relire. */
    fun retirerFichesDeLecture(onFini: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                verrouCas.withLock {
                    if (fichesDeLecture.isNotEmpty()) {
                        exportImportRepository.groupe.grouper {
                            fichesDeLecture.keys.toList().forEach { casId -> retirerFicheDeLecture(casId, null) }
                        }
                    }
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                fr.vetbrain.vetnutri_mp.Utils.AppLog.w("ExamGradingViewModel", "Fiche de lecture non retirée : ${e.message}")
            }
            onFini()
        }
    }

    /**
     * Importe une copie remise préparée ; en cas d'import partiel (fiche refusée, erreur), l'animal
     * déjà créé est retiré pour que le chargement suivant réessaie la copie au lieu de la compter
     * « déjà chargée » avec un référentiel ou un aliment manquant. Lève l'erreur de l'import.
     */
    private suspend fun importerCopieComplete(prete: fr.vetbrain.vetnutri_mp.Data.CopieRemisePreparee) {
        try {
            exportImportRepository.importAll(prete.json!!).requireComplete()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            try {
                prete.animalId?.let { animalRepository?.getAnimalById(it) }?.let { animalRepository?.deleteAnimal(it) }
            } catch (retrait: Exception) {
                retrait.rethrowIfCancellation()
                fr.vetbrain.vetnutri_mp.Utils.AppLog.w("ExamGradingViewModel", "Copie partielle non retirée : ${retrait.message}")
            }
            throw e
        }
    }

    /**
     * Envoie les notes des copies remises en ligne puis les publie ([publier]) ; ou les dépublie.
     * Chaque note porte la remise notée : une note d'une remise précédente (l'étudiant a rendu une
     * nouvelle copie depuis le chargement) est signalée au retour. La publication attend la
     * clôture de l'examen (refusée par le serveur avant). [libelle] nomme un critère du barème
     * (détail montré à l'étudiant).
     */
    fun publierNotesEnLigne(
            service: fr.vetbrain.vetnutri_mp.Examens.ServiceExamens,
            publier: Boolean,
            libelle: (CritereBareme) -> String
    ) {
        val trouve = _examenEnLigne.value.orUserErrorEnLigne() ?: return
        if (!trouve.dansEspaceOuvert) {
            _message.value = translate("notation.enLigne.autreEspace", trouve.ecoleNom)
            return
        }
        viewModelScope.launch {
            _rechercheEnLigne.value = true
            try {
                val examen = if (publier) {
                    val notes = notesAPublier(_grades.value, _rule.value, libelle)
                    if (notes.isEmpty()) {
                        _message.value = translate("notation.enLigne.aucuneNote")
                        return@launch
                    }
                    val enregistrees = service.enregistrerNotes(trouve.ecoleId, trouve.examen.id, notes)
                    val perimees = if (enregistrees.outdated > 0) " " + translate("notation.enLigne.notesPerimees", enregistrees.outdated.toString()) else ""
                    if (enregistrees.exam.open) {
                        // Remises encore acceptées : notes enregistrées, publication après la clôture
                        _examenEnLigne.value = trouve.copy(examen = enregistrees.exam)
                        _message.value = translate("notation.enLigne.notesEnregistreesExamenOuvert", enregistrees.saved.toString()) + perimees
                        return@launch
                    }
                    service.publierNotes(trouve.ecoleId, trouve.examen.id, true).also {
                        _message.value = translate("notation.enLigne.notesPubliees", notes.size.toString()) + perimees
                    }
                } else {
                    service.publierNotes(trouve.ecoleId, trouve.examen.id, false).also {
                        _message.value = translate("notation.enLigne.notesDepubliees")
                    }
                }
                _examenEnLigne.value = trouve.copy(examen = examen)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _message.value = translate("notation.enLigne.erreur", e.messageLisible())
            } finally {
                _rechercheEnLigne.value = false
            }
        }
    }

    private fun ExamenEnLigneTrouve?.orUserErrorEnLigne(): ExamenEnLigneTrouve? =
            orUserError(translate("erreur.raison.examenSansCorrespondance"))

    private fun defaultRule(examId: String, exerciseId: String): ExamGradingRuleSet {
        return ExamGradingRuleSet(
            examId = examId,
            exerciseId = exerciseId,
            label = exerciseId,
            autoScoreMax = 20.0,
            ingredientRule = IngredientRule(points = 5),
            rationQuantityRule = MinMaxPointsRule(points = 5),
            energyDensityRule = MinMaxPointsRule(points = 5),
            nutrientRules = emptyList(),
            referenceRule = ReferenceRule(points = 0),
            adviceRule = AdviceRule(points = 3),
            customCriteria = emptyList()
        )
    }

    private suspend fun getExamCacheDirectory(examId: String, exerciseId: String): PlatformFile {
        val dataDir = fileService.getDataDirectory()
        val root = PlatformFile.create("${dataDir.absolutePath}/exam_grading_cache")
        fileService.createDirectoryIfNotExists(root)
        val examDir = PlatformFile.create("${root.absolutePath}/${sanitizeFileName(examId)}_${sanitizeFileName(exerciseId)}")
        fileService.createDirectoryIfNotExists(examDir)
        return examDir
    }

    private suspend fun saveImportSession(session: ExamCopyImportSession) {
        val examDir = getExamCacheDirectory(session.examId, session.exerciseId)
        val sessionId = if (session.sessionId.isBlank()) session.importedAtEpochMs.toString() else session.sessionId
        val withId = session.copy(sessionId = sessionId)
        val latestFile = PlatformFile.create("${examDir.absolutePath}/import_session.json")
        val snapshotFile = PlatformFile.create("${examDir.absolutePath}/import_session_${sessionId}.json")
        val payload = json.encodeToString(ExamCopyImportSession.serializer(), withId)
        fileService.writeText(latestFile, payload)
        fileService.writeText(snapshotFile, payload)
    }

    private suspend fun loadSavedImportSession(examId: String, exerciseId: String) {
        val examDir = getExamCacheDirectory(examId, exerciseId)
        val sessionFile = PlatformFile.create("${examDir.absolutePath}/import_session.json")
        if (!fileService.fileExists(sessionFile)) {
            _lastImportSession.value = null
            return
        }
        val content = fileService.readText(sessionFile).getOrNull()
        if (content.isNullOrBlank()) {
            _lastImportSession.value = null
            return
        }
        _lastImportSession.value = runCatching {
            json.decodeFromString(ExamCopyImportSession.serializer(), content)
        }.getOrNull()
    }

    private suspend fun loadImportSessionHistory(examId: String, exerciseId: String) {
        val examDir = getExamCacheDirectory(examId, exerciseId)
        val files = fileService.listFiles(examDir).filter {
            it.name.startsWith("import_session_") && it.name.endsWith(".json")
        }
        val sessions = files.mapNotNull { file ->
            val content = fileService.readText(file).getOrNull() ?: return@mapNotNull null
            runCatching {
                json.decodeFromString(ExamCopyImportSession.serializer(), content)
                    .let { session ->
                        if (session.sessionId.isBlank()) {
                            session.copy(sessionId = file.name.removePrefix("import_session_").removeSuffix(".json"))
                        } else session
                    }
            }.getOrNull()
        }.sortedByDescending { it.importedAtEpochMs }
        _importSessionHistory.value = sessions.take(20)
    }

    private suspend fun saveRuleSnapshot(rule: ExamGradingRuleSet) {
        val examDir = getExamCacheDirectory(rule.examId, rule.exerciseId)
        val snapshotId = Clock.System.now().toEpochMilliseconds().toString()
        val entry = RuleSnapshotEntry(
            snapshotId = snapshotId,
            savedAtEpochMs = Clock.System.now().toEpochMilliseconds(),
            rule = rule
        )
        val file = PlatformFile.create("${examDir.absolutePath}/rule_snapshot_${snapshotId}.json")
        fileService.writeText(file, json.encodeToString(RuleSnapshotEntry.serializer(), entry))
    }

    private suspend fun loadRuleSnapshotHistory(examId: String, exerciseId: String) {
        val examDir = getExamCacheDirectory(examId, exerciseId)
        val files = fileService.listFiles(examDir).filter {
            it.name.startsWith("rule_snapshot_") && it.name.endsWith(".json")
        }
        val snapshots = files.mapNotNull { file ->
            val content = fileService.readText(file).getOrNull() ?: return@mapNotNull null
            runCatching {
                json.decodeFromString(RuleSnapshotEntry.serializer(), content)
            }.getOrNull()
        }.sortedByDescending { it.savedAtEpochMs }
        _ruleSnapshotHistory.value = snapshots.take(20)
    }

    private fun parseMoodleCsv(csvContent: String): List<ExamCsvRow> {
        val cleaned = csvContent.removePrefix("\uFEFF")
        val rows = splitCsvRows(cleaned)
        if (rows.isEmpty()) return emptyList()

        val delimiter = detectDelimiter(rows.first())
        val headers = parseCsvLine(rows.first(), delimiter).map { normalizeHeader(it) }
        val binIndex = headers.indexOfFirst { header ->
            header == "bin_id" ||
                header.startsWith("reponse") ||
                header.startsWith("réponse") ||
                (header.contains("reponse") && header.contains("1")) ||
                (header.contains("réponse") && header.contains("1"))
        }
        if (binIndex < 0) return emptyList()

        val nomIndex = headers.indexOfFirst { it.contains("nom de famille") || it == "nom" }
        val prenomIndex = headers.indexOfFirst { it.contains("prénom") || it.contains("prenom") }
        val emailIndex = headers.indexOfFirst { it.contains("courriel") || it.contains("email") }

        return rows.drop(1).mapNotNull { rowText ->
            val values = parseCsvLine(rowText, delimiter)
            val bin = values.getOrNull(binIndex)?.trim().orEmpty().trim('"')
            if (bin.isBlank()) return@mapNotNull null
            ExamCsvRow(
                nom = values.getOrNull(nomIndex)?.trim().orEmpty().trim('"'),
                prenom = values.getOrNull(prenomIndex)?.trim().orEmpty().trim('"'),
                email = values.getOrNull(emailIndex)?.trim().orEmpty().trim('"'),
                binId = bin
            )
        }
    }

    private fun splitCsvRows(csvContent: String): List<String> {
        if (csvContent.isBlank()) return emptyList()
        val rows = mutableListOf<String>()
        val currentRow = StringBuilder()
        var inQuotes = false
        var i = 0

        while (i < csvContent.length) {
            val char = csvContent[i]
            when (char) {
                '"' -> {
                    if (inQuotes && i + 1 < csvContent.length && csvContent[i + 1] == '"') {
                        currentRow.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                        currentRow.append(char)
                    }
                }
                '\n' -> {
                    if (inQuotes) currentRow.append(char)
                    else {
                        rows.add(currentRow.toString())
                        currentRow.clear()
                    }
                }
                '\r' -> {
                    if (inQuotes) currentRow.append(char)
                    else {
                        rows.add(currentRow.toString())
                        currentRow.clear()
                        if (i + 1 < csvContent.length && csvContent[i + 1] == '\n') i++
                    }
                }
                else -> currentRow.append(char)
            }
            i++
        }

        if (currentRow.isNotEmpty()) rows.add(currentRow.toString())
        return rows.filter { it.isNotBlank() }
    }

    private fun detectDelimiter(headerLine: String): Char {
        val commaCount = countCharOutsideQuotes(headerLine, ',')
        val semicolonCount = countCharOutsideQuotes(headerLine, ';')
        return if (semicolonCount > commaCount) ';' else ','
    }

    private fun countCharOutsideQuotes(text: String, target: Char): Int {
        var inQuotes = false
        var count = 0
        for (c in text) {
            if (c == '"') inQuotes = !inQuotes
            if (!inQuotes && c == target) count++
        }
        return count
    }

    private fun parseCsvLine(line: String, delimiter: Char): List<String> {
        val values = mutableListOf<String>()
        val currentValue = StringBuilder()
        var inQuotes = false
        var i = 0

        while (i < line.length) {
            val char = line[i]
            when {
                char == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        currentValue.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                char == delimiter && !inQuotes -> {
                    values.add(currentValue.toString())
                    currentValue.clear()
                }
                else -> currentValue.append(char)
            }
            i++
        }

        values.add(currentValue.toString())
        return values
    }

    private fun normalizeHeader(value: String): String {
        return value
            .removePrefix("\uFEFF")
            .trim()
            .lowercase()
            .replace("\"", "")
    }

    private fun sanitizeFileName(value: String): String {
        return value.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }

    private fun normalizeJsonBinPayload(rawJson: String): String {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) return trimmed

        val parsed = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return trimmed
        val root = parsed as? JsonObject ?: return trimmed
        val record = root["record"] ?: return trimmed
        return when (record) {
            is JsonPrimitive -> record.content
            else -> json.encodeToString(JsonElement.serializer(), record)
        }
    }

    private fun appendImportLog(message: String) {
        _importLogs.value = (_importLogs.value + message).takeLast(300)
    }

    private data class MetricMapping(
        val label: String,
        val metricKind: FlexibleMetricKind,
        val scope: RationScope
    )

    private fun mapAnalysisMetric(metricId: ExamAnalysisMetricId): MetricMapping? {
        return when (metricId) {
            ExamAnalysisMetricId.WEIGHT_KG -> MetricMapping(
                label = translate("auto.viewmodel.examgradingviewmodel.poids_utilise_kg"),
                metricKind = FlexibleMetricKind.ANIMAL_WEIGHT_KG,
                scope = RationScope.FIRST_PROPOSED
            )
            ExamAnalysisMetricId.BEC_KCAL -> MetricMapping(
                label = translate("auto.viewmodel.examgradingviewmodel.bec_kcal_j"),
                metricKind = FlexibleMetricKind.BEE_KCAL,
                scope = RationScope.FIRST_PROPOSED
            )
            ExamAnalysisMetricId.ENERGY_INTAKE_KCAL -> MetricMapping(
                label = translate("auto.viewmodel.examgradingviewmodel.apport_energie_ration_kcal"),
                metricKind = FlexibleMetricKind.ENERGY_INTAKE_KCAL,
                scope = RationScope.FIRST_PROPOSED
            )
            ExamAnalysisMetricId.ENERGY_DENSITY_KCAL_100 -> MetricMapping(
                label = translate("auto.viewmodel.examgradingviewmodel.densite_energie_kcal_100g"),
                metricKind = FlexibleMetricKind.ENERGY_DENSITY,
                scope = RationScope.FIRST_PROPOSED
            )
            ExamAnalysisMetricId.PROTEIN_G -> MetricMapping(
                label = translate("auto.viewmodel.examgradingviewmodel.proteines_ration_g"),
                metricKind = FlexibleMetricKind.PROTEIN_INTAKE_G,
                scope = RationScope.FIRST_PROPOSED
            )
        }
    }

    private fun firstProposedOrAny(item: CrossConsultationAnalysisViewModel.ConsultationItem): CrossConsultationAnalysisViewModel.RationSummary? {
        return item.rations.firstOrNull { !it.actual } ?: item.rations.firstOrNull()
    }

    private fun addDistribution(
        items: List<CrossConsultationAnalysisViewModel.ConsultationItem>,
        metricId: ExamAnalysisMetricId,
        label: String,
        valueExtractor: (CrossConsultationAnalysisViewModel.ConsultationItem) -> Double?
    ): MetricDistribution? {
        val values = items.mapNotNull(valueExtractor).filter { it.isFinite() }.sorted()
        if (values.isEmpty()) return null
        val min = values.first()
        val max = values.last()
        val p10 = percentile(values, 0.10)
        val median = percentile(values, 0.50)
        val p90 = percentile(values, 0.90)
        val suggestedLow = median * 0.9
        val suggestedHigh = median * 1.1
        return MetricDistribution(
            metricId = metricId,
            label = label,
            values = values,
            count = values.size,
            min = min,
            p10 = p10,
            median = median,
            p90 = p90,
            max = max,
            suggestedLow = suggestedLow,
            suggestedHigh = suggestedHigh,
            histogram = buildHistogram(values, 10)
        )
    }

    private fun percentile(sortedValues: List<Double>, p: Double): Double {
        if (sortedValues.isEmpty()) return Double.NaN
        if (sortedValues.size == 1) return sortedValues.first()
        val clamped = p.coerceIn(0.0, 1.0)
        val index = clamped * (sortedValues.size - 1)
        val low = index.toInt()
        val high = (low + 1).coerceAtMost(sortedValues.lastIndex)
        if (low == high) return sortedValues[low]
        val weight = index - low
        return sortedValues[low] * (1.0 - weight) + sortedValues[high] * weight
    }

    private fun buildHistogram(sortedValues: List<Double>, binsCount: Int): List<HistogramBin> {
        if (sortedValues.isEmpty()) return emptyList()
        val min = sortedValues.first()
        val max = sortedValues.last()
        if (min == max) {
            return listOf(HistogramBin(from = min, to = max, count = sortedValues.size))
        }
        val width = (max - min) / binsCount.toDouble()
        val counts = IntArray(binsCount)
        sortedValues.forEach { v ->
            val idx = (((v - min) / width).toInt()).coerceIn(0, binsCount - 1)
            counts[idx]++
        }
        return (0 until binsCount).map { idx ->
            val from = min + idx * width
            val to = if (idx == binsCount - 1) max else (from + width)
            HistogramBin(from = from, to = to, count = counts[idx])
        }
    }

    private fun evaluate(
        rule: ExamGradingRuleSet,
        item: CrossConsultationAnalysisViewModel.ConsultationItem
    ): ExamGradeDetail {
        // Comparaisons de textes sans casse, accents ni ligatures (« oeuf » = « œuf »)
        val ingredientSet = item.rations.flatMap { it.ingredients }.map { Recherche.normaliser(it.name) }.toSet()

        val ingredientOk =
            if (!rule.ingredientRule.enabled) false
            else {
                val required = rule.ingredientRule.required.map { Recherche.normaliser(it) }.filter { it.isNotBlank() }
                val forbidden = rule.ingredientRule.forbidden.map { Recherche.normaliser(it) }.filter { it.isNotBlank() }
                val requiredOk = required.isEmpty() || required.all { ingredientSet.contains(it) }
                val forbiddenOk = forbidden.isEmpty() || forbidden.none { ingredientSet.contains(it) }
                requiredOk && forbiddenOk && (required.isNotEmpty() || forbidden.isNotEmpty())
            }
        val ingredientPoints = if (ingredientOk) rule.ingredientRule.points else 0

        val rationQuantity = item.totalRationQuantity
        val rationOk =
            if (!rule.rationQuantityRule.enabled) false
            else {
                val min = rule.rationQuantityRule.min
                val max = rule.rationQuantityRule.max
                val hasBound = min != null || max != null
                if (!hasBound) false
                else (min == null || rationQuantity >= min) && (max == null || rationQuantity <= max)
            }
        val rationPoints = if (rationOk) rule.rationQuantityRule.points else 0

        val totalQty = item.rations.sumOf { it.quantity }
        val energyDensity =
            if (totalQty > 0.0) item.rations.sumOf { it.energyDensity * it.quantity } / totalQty else null
        val energyOk =
            if (!rule.energyDensityRule.enabled) false
            else {
                val min = rule.energyDensityRule.min
                val max = rule.energyDensityRule.max
                val hasBound = min != null || max != null
                if (!hasBound || energyDensity == null) false
                else (min == null || energyDensity >= min) && (max == null || energyDensity <= max)
            }
        val energyPoints = if (energyOk) rule.energyDensityRule.points else 0

        val nutrientTotals = mutableMapOf<String, Double>()
        item.rations.forEach { ration ->
            ration.nutrientValues.forEach { (label, value) ->
                nutrientTotals[label] = (nutrientTotals[label] ?: 0.0) + value
            }
        }
        val nutrientResults = rule.nutrientRules.map { ruleItem ->
            val value = nutrientTotals[ruleItem.nutrientLabel] ?: 0.0
            val ok =
                if (!ruleItem.enabled) false
                else {
                    val min = ruleItem.min
                    val max = ruleItem.max
                    val hasBound = min != null || max != null
                    if (!hasBound) false
                    else (min == null || value >= min) && (max == null || value <= max)
                }
            NutrientResult(
                nutrientLabel = ruleItem.nutrientLabel,
                value = value,
                ok = ok,
                points = if (ok) ruleItem.points else 0
            )
        }

        val referenceOk =
            if (!rule.referenceRule.enabled) false
            else {
                val allowed = rule.referenceRule.allowedReferenceIds.map { it.trim() }.filter { it.isNotBlank() }
                allowed.isNotEmpty() && item.referenceId != null && allowed.contains(item.referenceId)
            }
        val referencePoints = if (referenceOk) rule.referenceRule.points else 0

        val adviceText = Recherche.normaliser(item.adviceText)
        val adviceOk =
            if (!rule.adviceRule.enabled) false
            else {
                val required = rule.adviceRule.requiredWords.map { Recherche.normaliser(it) }.filter { it.isNotBlank() }
                val forbidden = rule.adviceRule.forbiddenWords.map { Recherche.normaliser(it) }.filter { it.isNotBlank() }
                val requiredOk = required.isEmpty() || required.all { adviceText.contains(it) }
                val forbiddenOk = forbidden.isEmpty() || forbidden.none { adviceText.contains(it) }
                requiredOk && forbiddenOk && (required.isNotEmpty() || forbidden.isNotEmpty())
            }
        val advicePoints = if (adviceOk) rule.adviceRule.points else 0

        val customCriteriaResults = rule.customCriteria.map { criterion ->
            evaluateCustomCriterion(criterion, item)
        }

        return ExamGradeDetail(
            ingredientOk = ingredientOk,
            ingredientPoints = ingredientPoints,
            rationQuantity = rationQuantity,
            rationOk = rationOk,
            rationPoints = rationPoints,
            energyDensity = energyDensity,
            energyOk = energyOk,
            energyPoints = energyPoints,
            nutrientResults = nutrientResults,
            referenceId = item.referenceId,
            referenceOk = referenceOk,
            referencePoints = referencePoints,
            adviceOk = adviceOk,
            advicePoints = advicePoints,
            customCriteriaResults = customCriteriaResults
        )
    }

    private fun detailTotal(detail: ExamGradeDetail): Double {
        val nutrientPoints = detail.nutrientResults.sumOf { it.points }
        val customPoints = detail.customCriteriaResults.sumOf { it.pointsAwarded }
        return (detail.ingredientPoints + detail.rationPoints + detail.energyPoints + nutrientPoints + detail.referencePoints + detail.advicePoints).toDouble() + customPoints
    }

    private fun evaluateCustomCriterion(
        criterion: FlexibleCriterionRule,
        item: CrossConsultationAnalysisViewModel.ConsultationItem
    ): FlexibleCriterionResult {
        val criterionId = criterion.id.ifBlank { "${criterion.metric.name}:${criterion.label}" }
        if (!criterion.enabled) {
            return FlexibleCriterionResult(
                id = criterionId,
                label = criterion.label,
                metric = criterion.metric,
                rationScope = criterion.rationScope
            )
        }

        val rations = selectRationsByScope(item, criterion.rationScope)
        val ingredientText = rations.flatMap { ration -> ration.ingredients }.joinToString(" | ") { ingredient -> ingredient.name }
        val adviceText = item.adviceText
        val referenceId = item.referenceId.orEmpty()

        return when (criterion.metric) {
            FlexibleMetricKind.TOTAL_RATION_QUANTITY -> {
                val value = rations.sumOf { it.quantity }
                buildNumericResult(criterionId, criterion, value)
            }
            FlexibleMetricKind.ENERGY_DENSITY -> {
                val totalQty = rations.sumOf { it.quantity }
                val value = if (totalQty > 0.0) rations.sumOf { it.energyDensity * it.quantity } / totalQty else null
                buildNumericResult(criterionId, criterion, value)
            }
            FlexibleMetricKind.BEE_KCAL -> {
                val value = rations.mapNotNull { it.beeKcal }.firstOrNull()
                buildNumericResult(criterionId, criterion, value)
            }
            FlexibleMetricKind.ENERGY_INTAKE_KCAL -> {
                val value = rations.sumOf { it.energyTotalKcal }
                buildNumericResult(criterionId, criterion, value)
            }
            FlexibleMetricKind.PROTEIN_INTAKE_G -> {
                val value = rations.sumOf { it.proteins }
                buildNumericResult(criterionId, criterion, value)
            }
            FlexibleMetricKind.ANIMAL_WEIGHT_KG -> {
                val value = rations.map { it.animalWeightKg }.firstOrNull()
                buildNumericResult(criterionId, criterion, value)
            }
            FlexibleMetricKind.NUTRIENT_TOTAL -> {
                val nutrient = criterion.nutrientLabel.trim()
                val value = if (nutrient.isBlank()) null else rations.sumOf { it.nutrientValues[nutrient] ?: 0.0 }
                buildNumericResult(criterionId, criterion, value)
            }
            FlexibleMetricKind.RATION_COUNT -> {
                val value = rations.size.toDouble()
                buildNumericResult(criterionId, criterion, value)
            }
            FlexibleMetricKind.INGREDIENT_KEYWORDS -> {
                buildTextResult(criterionId, criterion, ingredientText)
            }
            FlexibleMetricKind.ADVICE_KEYWORDS -> {
                buildTextResult(criterionId, criterion, adviceText)
            }
            FlexibleMetricKind.REFERENCE_ID -> {
                buildTextResult(criterionId, criterion, referenceId, exactTokenMatch = true)
            }
        }
    }

    private fun selectRationsByScope(
        item: CrossConsultationAnalysisViewModel.ConsultationItem,
        scope: RationScope
    ): List<CrossConsultationAnalysisViewModel.RationSummary> {
        return when (scope) {
            RationScope.ALL -> item.rations
            RationScope.CURRENT_ONLY -> item.rations.filter { it.actual }
            RationScope.PROPOSED_ONLY -> item.rations.filter { !it.actual }
            RationScope.FIRST_PROPOSED -> item.rations.firstOrNull { !it.actual }?.let { listOf(it) } ?: emptyList()
        }
    }

    private fun buildNumericResult(
        id: String,
        criterion: FlexibleCriterionRule,
        value: Double?
    ): FlexibleCriterionResult {
        val hasBounds = criterion.min != null || criterion.max != null
        val ok = if (!hasBounds || value == null || !value.isFinite()) {
            false
        } else {
            (criterion.min == null || value >= criterion.min) &&
                (criterion.max == null || value <= criterion.max)
        }
        return FlexibleCriterionResult(
            id = id,
            label = criterion.label,
            metric = criterion.metric,
            rationScope = criterion.rationScope,
            measuredNumber = value,
            measuredText = value?.toString().orEmpty(),
            ok = ok,
            pointsAwarded = if (ok) criterion.points else 0.0
        )
    }

    private fun buildTextResult(
        id: String,
        criterion: FlexibleCriterionRule,
        sourceText: String,
        exactTokenMatch: Boolean = false
    ): FlexibleCriterionResult {
        val normalizedText = Recherche.normaliser(sourceText)
        val includes = criterion.includes.map { Recherche.normaliser(it) }.filter { it.isNotBlank() }
        val excludes = criterion.excludes.map { Recherche.normaliser(it) }.filter { it.isNotBlank() }
        val includesOk =
            when {
                includes.isEmpty() -> true
                criterion.requireAllIncludes -> includes.all { tokenMatch(normalizedText, it, exactTokenMatch) }
                else -> includes.any { tokenMatch(normalizedText, it, exactTokenMatch) }
            }
        val excludesOk = excludes.none { tokenMatch(normalizedText, it, exactTokenMatch) }
        val hasCondition = includes.isNotEmpty() || excludes.isNotEmpty()
        val ok = hasCondition && includesOk && excludesOk
        return FlexibleCriterionResult(
            id = id,
            label = criterion.label,
            metric = criterion.metric,
            rationScope = criterion.rationScope,
            measuredText = sourceText,
            ok = ok,
            pointsAwarded = if (ok) criterion.points else 0.0
        )
    }

    private fun tokenMatch(text: String, token: String, exactTokenMatch: Boolean): Boolean {
        return if (exactTokenMatch) text.trim() == token else text.contains(token)
    }
}
