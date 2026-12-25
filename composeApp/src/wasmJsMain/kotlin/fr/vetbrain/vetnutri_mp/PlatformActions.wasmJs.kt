package fr.vetbrain.vetnutri_mp

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.FichierJson
import fr.vetbrain.vetnutri_mp.Export.DocumentType
import fr.vetbrain.vetnutri_mp.Export.ExportData
import fr.vetbrain.vetnutri_mp.Service.FileService
import fr.vetbrain.vetnutri_mp.Export.HtmlDocumentBuilder
import fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository
import fr.vetbrain.vetnutri_mp.Utils.ImportUtils
import fr.vetbrain.vetnutri_mp.Utils.choisirFichiers
import fr.vetbrain.vetnutri_mp.Utils.imprimerHtml
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.telechargerTexte
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalListViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ImportViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.LegacyMigrationViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SettingsViewModel
import kotlinx.serialization.json.Json

// Version web : pas de fichiers locaux. Les fichiers à importer sont choisis dans le navigateur
// (<input type="file">, Utils/FichiersNavigateur), les exports sont téléchargés, les documents PDF
// passent par la boîte d'impression du navigateur. La migration de l'ancienne version et la remise
// à zéro de la base n'existent pas (aucune base sur le poste).

/** Tâches lancées par un clic (import de fichier) : elles survivent à la fermeture d'un dialogue. */
private val tachesFichiers = CoroutineScope(SupervisorJob() + Dispatchers.Default)

private suspend fun unFichierJson(): String? = choisirFichiers(".json,application/json", plusieurs = false)?.firstOrNull()?.contenu

class WebPlatform : Platform {
    override val name: String = "Web (Kotlin/Wasm)"
}

actual fun getPlatform(): Platform = WebPlatform()

/** Import d'animaux (JSON). [clearFoodsBeforeImport] est ignoré : la base partagée est gérée par le serveur. */
actual fun importAnimalsFromFile(viewModel: AnimalListViewModel, clearFoodsBeforeImport: Boolean) {
    tachesFichiers.launch {
        val contenu = unFichierJson() ?: return@launch
        viewModel.importAnimalsFromJson(contenu)
    }
}

actual fun importFoodsFromFile(viewModel: SettingsViewModel) {
    tachesFichiers.launch {
        val contenu = unFichierJson() ?: return@launch
        runCatching { ImportUtils.importFoodsFromJson(contenu) }
                .onSuccess { aliments -> if (aliments.isNotEmpty()) viewModel.importFoodsFromList(aliments) }
                .onFailure { e ->
                    viewModel.setImportResult(SettingsViewModel.ImportResult.Error(translate("import.erreurLectureFichier", e.messageLisible())))
                }
    }
}

actual fun importNutritionalRequirementsFromFile(viewModel: ImportViewModel) {
    tachesFichiers.launch {
        val contenu = choisirFichiers(".json,application/json", plusieurs = false)?.firstOrNull()?.contenu
        if (contenu == null) return@launch // choix annulé : rien à signaler
        viewModel.importNutritionalRequirementsFromJson(contenu)
    }
}

actual fun importApiFromFile(viewModel: SettingsViewModel) {
    tachesFichiers.launch {
        val contenu = unFichierJson()
        if (contenu == null) return@launch // choix annulé : rien à signaler
        viewModel.startApiImport()
        try {
            val depot = ExportImportRepository(
                    animalRepository = viewModel.animalRepository,
                    foodRepository = viewModel.foodRepository,
                    equationRepository = viewModel.equationRepository,
                    referenceRepository = viewModel.referenceEvRepository,
                    biblioRepository = viewModel.biblioRefRepository,
                    consultationRepository = viewModel.consultationRepository,
                    recipeRepository = viewModel.recipeRepository,
                    conseilRepository = viewModel.conseilRepository
            )
            viewModel.appendApiImportLog(translate("import.lectureTerminee"))
            val nombres = depot.importerFichier(
                    apiJson = contenu,
                    listener = ExportImportRepository.ImportProgressListener(
                            onProgress = { viewModel.updateApiImportProgress(it) },
                            onLog = { viewModel.appendApiImportLog(it) }
                    )
            )
            nombres.requireComplete()
            viewModel.updateApiImportProgress(1.0)
            viewModel.setImportResult(
                    SettingsViewModel.ImportResult.Success(
                            count = nombres.animals + nombres.foods + nombres.equations + nombres.references + nombres.conseils,
                            importedCount = nombres.animals + nombres.foods,
                            updatedCount = 0,
                            deletedCount = 0,
                            errorCount = 0,
                            nonResolvedNutrients = 0,
                            conseils = nombres.conseils
                    )
            )
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            viewModel.appendApiImportLog(translate("commun.erreurDetail", e.messageLisible()))
            viewModel.setImportResult(SettingsViewModel.ImportResult.Error(e.messageLisible()))
        } finally {
            viewModel.finishApiImport()
        }
    }
}

actual suspend fun exportJsonToFile(content: String, defaultFileName: String): Boolean {
    telechargerTexte(content, defaultFileName, "application/json")
    return true
}

actual suspend fun exportApiEnvelopeToFile(envelope: ApiEnvelope, defaultFileName: String): Boolean =
        exportJsonToFile(Json.encodeToString(ApiEnvelope.serializer(), envelope), defaultFileName)

actual suspend fun openJsonFileContent(): String? = unFichierJson()
actual suspend fun openImageFileBase64(): String? = fr.vetbrain.vetnutri_mp.Utils.choisirImageBase64()

/** Lot de copies (notation d'examen) : plusieurs fichiers JSON choisis d'un coup. */
actual suspend fun openJsonFilesContent(): List<FichierJson>? = choisirFichiers(".json,application/json", plusieurs = true)
actual fun performDatabaseFactoryReset(): String? = translate("web.pasDeBase")
/** PDF : document imprimé par le navigateur (« Enregistrer au format PDF »). */
actual suspend fun exportPdfDocument(documentType: DocumentType, data: ExportData, defaultFileName: String): Boolean {
    imprimerHtml(HtmlDocumentBuilder.buildHtml(documentType, data))
    return true
}
actual fun createFileService(): FileService = FileService()

actual fun detectLegacyV2DbFolder(): String? = null
actual suspend fun browseLegacyV2DbFolder(): String? = null
actual suspend fun previewLegacyV2Migration(dbFolderPath: String): LegacyMigrationViewModel.MigrationCounts =
        LegacyMigrationViewModel.MigrationCounts()
actual suspend fun runLegacyV2Migration(
        dbFolderPath: String,
        onLog: suspend (String) -> Unit
): LegacyMigrationViewModel.MigrationResult = LegacyMigrationViewModel.MigrationResult(
        imported = LegacyMigrationViewModel.MigrationCounts(),
        skipped = LegacyMigrationViewModel.MigrationCounts(),
        errors = listOf(translate("web.pasDeMigration"))
)
