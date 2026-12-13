package fr.vetbrain.vetnutri_mp.ExcelPlatform

// Version web : pas d'import ni d'export CSV pour l'instant.

actual suspend fun openCsvFileForImport(): String? = null
actual suspend fun saveCsvFileForExport(csvContent: String, defaultFileName: String): Boolean = false
actual suspend fun openCsvFileWithPreview(): String? = null
actual fun isCsvFileOperationsSupported(): Boolean = false
