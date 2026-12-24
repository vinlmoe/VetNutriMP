package fr.vetbrain.vetnutri_mp.Utils

import fr.vetbrain.vetnutri_mp.Localization.translate
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.filechooser.FileNameExtensionFilter

/** Classe utilitaire pour la gestion des fichiers sur la plateforme desktop */
object FileUtils {
    private const val LAST_SAVE_DIR_KEY = "last_save_directory"
    private val preferencesStorage: PreferencesStorage = createPreferencesStorage()
    // Lecture et écriture du dossier en arrière-plan : les dialogues s'ouvrent sur le thread de l'interface
    private val scope = CoroutineScope(SupervisorJob() + AppDispatchers.IO)
    @Volatile private var lastSaveDirectory: File? = null

    init {
        scope.launch {
            val saved = preferencesStorage.getString(LAST_SAVE_DIR_KEY, "")
            if (lastSaveDirectory == null && saved.isNotBlank()) lastSaveDirectory = File(saved)
        }
    }

    private fun applyLastDirectory(fileChooser: JFileChooser) {
        val dir = lastSaveDirectory
        if (dir != null && dir.exists() && dir.isDirectory) {
            fileChooser.currentDirectory = dir
        }
    }

    private fun rememberDirectory(file: File?) {
        val dir = if (file?.isDirectory == true) file else file?.parentFile
        if (dir != null && dir.exists() && dir.isDirectory) {
            lastSaveDirectory = dir
            scope.launch { preferencesStorage.saveString(LAST_SAVE_DIR_KEY, dir.absolutePath) }
        }
    }
    /**
     * Ouvre une boîte de dialogue pour sélectionner un fichier JSON
     *
     * @return Le contenu du fichier sélectionné ou null si aucun fichier n'est sélectionné
     */
    fun openJsonFileDialog(): String? {
        val fileChooser =
                JFileChooser().apply {
                    dialogTitle = translate("fichier.importerJson")
                    fileFilter = FileNameExtensionFilter(translate("fichier.typeJson"), "json")
                }

        return if (fileChooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            try {
                File(fileChooser.selectedFile.absolutePath).readText()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                UserErrors.report(translate("fichier.illisible"), e)
                null
            }
        } else {
            null
        }
    }

    /**
     * Choix de plusieurs fichiers JSON, ou d'un dossier (tous ses .json, sans sous-dossiers).
     * null si l'utilisateur annule.
     */
    fun openJsonFilesDialog(): List<File>? {
        val fileChooser =
                JFileChooser().apply {
                    dialogTitle = translate("fichier.importerJsons")
                    fileFilter = FileNameExtensionFilter(translate("fichier.typeJson"), "json")
                    isMultiSelectionEnabled = true
                    fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
                    applyLastDirectory(this)
                }
        if (fileChooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
        val choisis = fileChooser.selectedFiles.takeIf { it.isNotEmpty() } ?: arrayOf(fileChooser.selectedFile)
        return choisis.filterNotNull().flatMap { f ->
            if (f.isDirectory) f.listFiles { x -> x.isFile && x.name.endsWith(".json", ignoreCase = true) }?.sortedBy { it.name }.orEmpty()
            else listOf(f)
        }
    }

    /** Nom proposé : sans caractère interdit dans un nom de fichier (« 23/12/2026 » désignerait des dossiers). */
    internal fun nomPropose(nom: String, extension: String): String {
        val propre = nom.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) '-' else it }.joinToString("").trim()
        return avecExtension(propre.ifEmpty { "vetnutri" }, extension)
    }

    internal fun avecExtension(nom: String, extension: String): String =
            if (nom.endsWith(".$extension", ignoreCase = true)) nom else "$nom.$extension"

    /**
     * « Enregistrer sous », sur l'EDT : confirme avant de remplacer un fichier, et dit un échec d'écriture, à ne pas
     * confondre avec une annulation. Vrai si le fichier est écrit.
     */
    fun enregistrer(titre: String, nom: String, extension: String, description: String, ecriture: (File) -> Unit): Boolean {
        val selecteur =
                object : JFileChooser() {
                    fun cible(): File = selectedFile.let { File(it.parentFile, avecExtension(it.name, extension)) }

                    override fun approveSelection() {
                        if (cible().exists()) {
                            val reponse = JOptionPane.showConfirmDialog(
                                    this, translate("fichier.remplacer", cible().name), titre, JOptionPane.YES_NO_OPTION
                            )
                            if (reponse != JOptionPane.YES_OPTION) return
                        }
                        super.approveSelection()
                    }
                }
        selecteur.dialogTitle = titre
        selecteur.fileFilter = FileNameExtensionFilter(description, extension)
        applyLastDirectory(selecteur)
        selecteur.selectedFile = File(nomPropose(nom, extension))
        if (selecteur.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return false
        return ecrire(selecteur.cible(), ecriture)
    }

    internal fun ecrire(fichier: File, ecriture: (File) -> Unit): Boolean =
            try {
                ecriture(fichier)
                rememberDirectory(fichier)
                true
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                UserErrors.report(translate("fichier.ecritureImpossible", fichier.name, e.messageLisible()), e)
                false
            }

    /** Enregistre un document PDF à l'endroit choisi. */
    fun saveBinaryFileDialog(bytes: ByteArray, defaultFileName: String = "document.pdf"): Boolean =
            enregistrer(translate("fichier.enregistrer"), defaultFileName, "pdf", translate("fichier.typePdf")) { it.writeBytes(bytes) }

    /**
     * Lit le contenu d'un fichier JSON à partir d'un chemin spécifié
     *
     * @param path Le chemin du fichier à lire
     * @return Le contenu du fichier ou null en cas d'erreur
     */
    fun readJsonFile(path: String): String? {
        return try {
            File(path).readText()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            null
        }
    }

    /** Enregistre un texte JSON à l'endroit choisi. */
    fun saveJsonFileDialog(content: String, defaultFileName: String): Boolean =
            enregistrer(translate("fichier.exporterJson"), defaultFileName, "json", translate("fichier.typeJson")) { it.writeText(content) }

    /** Enregistre un gros export JSON, écrit au fil de l'eau par [writeTo]. */
    fun saveJsonFileDialogStream(defaultFileName: String, writeTo: (OutputStream) -> Unit): Boolean =
            enregistrer(translate("fichier.exporterJson"), defaultFileName, "json", translate("fichier.typeJson")) { fichier ->
                fichier.outputStream().use(writeTo)
            }
}
