package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.cancel
import fr.vetbrain.vetnutri_mp.Utils.enTexte
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Service.BackupService
import fr.vetbrain.vetnutri_mp.Service.BackupService.BackupMetadata
import fr.vetbrain.vetnutri_mp.Utils.PlatformDispatcher
import fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime

/**
 * Gestion sauvegardes/restauration.
 * - Charge la liste des backups via `BackupService`.
 * - Pilote création, suppression et restauration avec suivi (progress, log, bilan).
 * - Scope dédié (pas de ViewModel Android) sur le dispatcher plateforme.
 */
class BackupRestoreViewModel(
    private val backupService: BackupService,
    private val platformDispatcher: PlatformDispatcher
) : ViewModel() {
    private val coroutineScope: CoroutineScope = kotlinx.coroutines.CoroutineScope(platformDispatcher.provideIODispatcher())
    
    private val _backups = MutableStateFlow<List<BackupMetadata>>(emptyList())
    val backups: StateFlow<List<BackupMetadata>> = _backups.asStateFlow()
    
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    
    private val _isRestoring = MutableStateFlow(false)
    val isRestoring: StateFlow<Boolean> = _isRestoring.asStateFlow()
    
    private val _restoreProgress = MutableStateFlow(0.0)
    val restoreProgress: StateFlow<Double> = _restoreProgress.asStateFlow()
    
    private val _restoreLog = MutableStateFlow<String>("")
    val restoreLog: StateFlow<String> = _restoreLog.asStateFlow()
    
    private val _showRestoreResultDialog = MutableStateFlow<ExportImportRepository.ImportCounts?>(null)
    val showRestoreResultDialog: StateFlow<ExportImportRepository.ImportCounts?> = _showRestoreResultDialog.asStateFlow()
    
    init {
        loadBackups()
    }
    
    /**
     * Charger la liste des sauvegardes disponibles
     */
    fun loadBackups() {
        coroutineScope.launch {
            _isLoading.value = true
            _error.value = null
            
            try {
                val availableBackups = backupService.getAvailableBackups()
                _backups.value = availableBackups
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _error.value = translate("sauvegarde.erreurListe", e.messageLisible())
            } finally {
                _isLoading.value = false
            }
        }
    }
    
    /**
     * Créer une sauvegarde manuelle
     */
    fun createManualBackup() {
        coroutineScope.launch {
            _isLoading.value = true
            _error.value = null
            
            try {
                val result = backupService.createBackup()
                if (result.isSuccess) {
                    loadBackups() // Recharger la liste
                } else {
                    _error.value = translate("sauvegarde.erreurCreation", result.exceptionOrNull().messageLisible())
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _error.value = translate("sauvegarde.erreurCreation", e.messageLisible())
            } finally {
                _isLoading.value = false
            }
        }
    }
    
    /**
     * Restaurer une sauvegarde
     */
    fun restoreBackup(metadata: BackupMetadata) {
        coroutineScope.launch {
            _isRestoring.value = true
            _error.value = null
            _restoreProgress.value = 0.0
            _restoreLog.value = translate("sauvegarde.etape.debut")
            
            try {
                // Simuler le progrès
                _restoreProgress.value = 0.1
                _restoreLog.value = translate("sauvegarde.etape.preparation")
                
                _restoreProgress.value = 0.3
                _restoreLog.value = translate("sauvegarde.etape.lecture")
                
                val result = backupService.restoreBackup(metadata)
                
                _restoreProgress.value = 0.7
                _restoreLog.value = translate("sauvegarde.etape.import")
                
                if (result.isSuccess) {
                    _restoreProgress.value = 1.0
                    _restoreLog.value = translate("sauvegarde.etape.fin")
                    // Afficher le dialog de bilan
                    _showRestoreResultDialog.value = result.getOrNull()
                } else {
                    _error.value = translate("sauvegarde.erreurRestauration", result.exceptionOrNull().messageLisible())
                    _restoreLog.value = translate("commun.erreurDetail", result.exceptionOrNull().messageLisible())
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _error.value = translate("sauvegarde.erreurRestauration", e.messageLisible())
                _restoreLog.value = translate("commun.erreurDetail", e.messageLisible())
            } finally {
                _isRestoring.value = false
            }
        }
    }
    
    /**
     * Fermer le dialog de bilan de restauration
     */
    fun dismissRestoreResultDialog() {
        _showRestoreResultDialog.value = null
    }
    
    /**
     * Supprimer une sauvegarde
     */
    fun deleteBackup(metadata: BackupMetadata) {
        coroutineScope.launch {
            try {
                val result = backupService.deleteBackup(metadata)
                if (result.isSuccess) {
                    loadBackups() // Recharger la liste
                } else {
                    _error.value = translate("sauvegarde.erreurSuppression", result.exceptionOrNull().messageLisible())
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                _error.value = translate("sauvegarde.erreurSuppression", e.messageLisible())
            }
        }
    }
    
    /**
     * Effacer les messages d'erreur
     */
    fun clearError() {
        _error.value = null
    }
    
    /**
     * Formater la taille de fichier en format lisible
     */
    fun formatFileSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes ${translate("unite.octet")}"
            bytes < 1024 * 1024 -> "${bytes / 1024} ${translate("unite.kilooctet")}"
            bytes < 1024 * 1024 * 1024 -> "${bytes / (1024 * 1024)} ${translate("unite.megaoctet")}"
            else -> "${bytes / (1024 * 1024 * 1024)} ${translate("unite.gigaoctet")}"
        }
    }
    
    /**
     * Formater la date en format lisible
     */
    fun formatDate(timestamp: Long): String {
        return try {
            val instant = kotlin.time.Instant.fromEpochMilliseconds(timestamp)
            val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
            val localDateTime = instant.toLocalDateTime(tz)
            "${localDateTime.date.enTexte()} ${localDateTime.hour.toString().padStart(2, '0')}:${localDateTime.minute.toString().padStart(2, '0')}"
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            translate("sauvegarde.dateInconnue")
        }
    }

    // Appelé par le ViewModelStore quand l'écran est quitté (rememberViewModel)
    override fun onCleared() {
        coroutineScope.cancel()
    }
}
