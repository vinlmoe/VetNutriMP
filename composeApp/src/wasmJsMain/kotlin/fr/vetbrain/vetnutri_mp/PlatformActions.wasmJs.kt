package fr.vetbrain.vetnutri_mp

import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.FichierJson
import fr.vetbrain.vetnutri_mp.Export.DocumentType
import fr.vetbrain.vetnutri_mp.Export.ExportData
import fr.vetbrain.vetnutri_mp.Service.FileService
import fr.vetbrain.vetnutri_mp.Utils.telechargerTexte
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalListViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ImportViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.LegacyMigrationViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SettingsViewModel
import kotlinx.serialization.json.Json

// Version web : pas de fichiers locaux. Les exports JSON sont téléchargés par le navigateur ; les
// imports de fichiers, la migration de l'ancienne version et la remise à zéro de la base n'existent pas.

class WebPlatform : Platform {
    override val name: String = "Web (Kotlin/Wasm)"
}

actual fun getPlatform(): Platform = WebPlatform()

actual fun importAnimalsFromFile(viewModel: AnimalListViewModel, clearFoodsBeforeImport: Boolean) {}
actual fun importFoodsFromFile(viewModel: SettingsViewModel) {}
actual fun importNutritionalRequirementsFromFile(viewModel: ImportViewModel) {}
actual fun importApiFromFile(viewModel: SettingsViewModel) {}

actual suspend fun exportJsonToFile(content: String, defaultFileName: String): Boolean {
    telechargerTexte(content, defaultFileName, "application/json")
    return true
}

actual suspend fun exportApiEnvelopeToFile(envelope: ApiEnvelope, defaultFileName: String): Boolean =
        exportJsonToFile(Json.encodeToString(ApiEnvelope.serializer(), envelope), defaultFileName)

actual suspend fun openJsonFileContent(): String? = null
actual suspend fun openJsonFilesContent(): List<FichierJson>? = null
actual fun performDatabaseFactoryReset(): String? = "Pas de base locale dans la version web."
actual suspend fun exportPdfDocument(documentType: DocumentType, data: ExportData, defaultFileName: String): Boolean = false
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
        errors = listOf("Migration de l'ancienne version indisponible dans la version web.")
)
