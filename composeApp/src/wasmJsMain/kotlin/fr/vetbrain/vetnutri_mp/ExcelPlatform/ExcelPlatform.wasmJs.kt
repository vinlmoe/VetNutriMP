package fr.vetbrain.vetnutri_mp.ExcelPlatform

import fr.vetbrain.vetnutri_mp.Utils.choisirFichiers
import fr.vetbrain.vetnutri_mp.Utils.telechargerTexte

// Version web : CSV choisi dans le navigateur, export téléchargé.

actual suspend fun openCsvFileForImport(): String? =
        choisirFichiers(".csv,text/csv", plusieurs = false)?.firstOrNull()?.contenu

actual suspend fun saveCsvFileForExport(csvContent: String, defaultFileName: String): Boolean {
    telechargerTexte(csvContent, defaultFileName, "text/csv;charset=utf-8")
    return true
}

actual suspend fun openCsvFileWithPreview(): String? = openCsvFileForImport()

actual fun isCsvFileOperationsSupported(): Boolean = true
