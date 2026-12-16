package fr.vetbrain.vetnutri_mp

import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Export.DocumentType
import fr.vetbrain.vetnutri_mp.Export.ExportData
import fr.vetbrain.vetnutri_mp.Service.FileService
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalListViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ImportViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SettingsViewModel

// Déclarations communes aux plateformes (sorties de App.kt, propre aux applications installées,
// pour que la version web en fournisse aussi une implémentation).
// Fonctions d'importation de fichiers - implémentées par plateforme spécifique
expect fun importAnimalsFromFile(viewModel: AnimalListViewModel, clearFoodsBeforeImport: Boolean)
expect fun importFoodsFromFile(viewModel: SettingsViewModel)
expect fun importNutritionalRequirementsFromFile(viewModel: ImportViewModel)
expect fun importApiFromFile(viewModel: SettingsViewModel)
expect suspend fun exportJsonToFile(content: String, defaultFileName: String): Boolean
expect suspend fun exportApiEnvelopeToFile(envelope: ApiEnvelope, defaultFileName: String): Boolean
expect suspend fun openJsonFileContent(): String?
/** Choix d'une image PNG ou JPEG (logo d'un espace) : son contenu en base64, ou null si l'utilisateur annule. */
expect suspend fun openImageFileBase64(): String?
/**
 * Choix de plusieurs fichiers JSON (sur desktop, aussi d'un dossier : tous ses .json). null si
 * l'utilisateur annule ; un fichier illisible est rendu avec un contenu vide.
 */
expect suspend fun openJsonFilesContent(): List<fr.vetbrain.vetnutri_mp.Data.FichierJson>?
expect fun performDatabaseFactoryReset(): String?
expect suspend fun exportPdfDocument(
    documentType: DocumentType,
    data: ExportData,
    defaultFileName: String
): Boolean
expect fun createFileService(): FileService
