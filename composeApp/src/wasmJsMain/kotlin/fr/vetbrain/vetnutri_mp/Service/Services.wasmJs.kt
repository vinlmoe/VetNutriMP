package fr.vetbrain.vetnutri_mp.Service

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.PlatformFile.PlatformFile

private fun sansFichiers(): Nothing = throw UnsupportedOperationException(translate("web.indisponible"))

/** Version web : aucun dossier de sauvegarde ni de données. */
actual class FileService {
    actual suspend fun getBackupDirectory(): PlatformFile = PlatformFile("")
    actual suspend fun getDataDirectory(): PlatformFile = PlatformFile("")
    actual suspend fun createDirectoryIfNotExists(directory: PlatformFile): Result<Unit> = Result.failure(UnsupportedOperationException())
    actual suspend fun fileExists(file: PlatformFile): Boolean = false
    actual suspend fun getFileSize(file: PlatformFile): Long = 0L
    actual suspend fun deleteFile(file: PlatformFile): Result<Unit> = Result.success(Unit)
    actual suspend fun listFiles(directory: PlatformFile, pattern: String?): List<PlatformFile> = emptyList()
    actual suspend fun copyFile(source: PlatformFile, destination: PlatformFile): Result<Unit> = runCatching { sansFichiers() }
    actual suspend fun moveFile(source: PlatformFile, destination: PlatformFile): Result<Unit> = runCatching { sansFichiers() }
    actual suspend fun writeText(file: PlatformFile, text: String): Result<Unit> = runCatching { sansFichiers() }
    actual suspend fun readText(file: PlatformFile): Result<String> = runCatching { sansFichiers() }
}

/** Partage jsonbin : pas encore proposé dans la version web (les clés ne doivent pas être publiées). */
actual class JsonShareService {
    actual suspend fun uploadJson(jsonContent: String, options: ShareOptions): Result<ShareLink> =
            Result.failure(UnsupportedOperationException(translate("web.pasDePartage")))

    actual suspend fun downloadJson(binId: String, keyBase64: String?, ivBase64: String?): Result<String> =
            Result.failure(UnsupportedOperationException(translate("web.pasDePartage")))

    actual fun extractBinIdFromUrl(url: String): String? = null

    actual fun parseQrPayload(text: String): JsonBinQrPayload? = null
}

actual fun createJsonShareService(): JsonShareService = JsonShareService()
