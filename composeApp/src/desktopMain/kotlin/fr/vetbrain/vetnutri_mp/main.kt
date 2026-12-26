package fr.vetbrain.vetnutri_mp

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import fr.vetbrain.vetnutri_mp.Components.LocalOutilDocuments
import fr.vetbrain.vetnutri_mp.DataBase.getDatabaseBuilder
import fr.vetbrain.vetnutri_mp.DataBase.getDatabasePath
import fr.vetbrain.vetnutri_mp.DataBase.getRoomDatabase
import fr.vetbrain.vetnutri_mp.DataBase.setAsideDatabaseFiles
import fr.vetbrain.vetnutri_mp.ExcelPlatform.runSwingDialog
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Modules.FenetreModules
import fr.vetbrain.vetnutri_mp.Modules.InstallationModules
import fr.vetbrain.vetnutri_mp.Modules.LienDocuments
import fr.vetbrain.vetnutri_mp.Modules.OutilBureau
import fr.vetbrain.vetnutri_mp.Repository.DatabaseAnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseFoodRepository
import fr.vetbrain.vetnutri_mp.Utils.FileUtils
import fr.vetbrain.vetnutri_mp.Utils.ImportUtils
import fr.vetbrain.vetnutri_mp.Service.LegacyV2Detector
import fr.vetbrain.vetnutri_mp.Service.previewV2Migration
import fr.vetbrain.vetnutri_mp.Service.runV2Migration
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalListViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ImportViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.LegacyMigrationViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SettingsViewModel
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import javax.swing.filechooser.FileFilter
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.encodeToStream
import kotlin.system.exitProcess

// Configuration du gestionnaire d'exceptions pour desktop (accessible globalement)
private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
    AppLog.e("main", throwable.message ?: "Erreur", throwable)
}

private var appScope: CoroutineScope? = null
private var desktopAppDatabase: fr.vetbrain.vetnutri_mp.DataBase.AppDatabase? = null

private fun restartCurrentDesktopProcess(): Result<Unit> {
    return runCatching {
        val command = ProcessHandle.current().info().command().orElse(null)
            ?: error("Commande de lancement introuvable")
        val args = ProcessHandle.current().info().arguments().orElse(emptyArray())
        ProcessBuilder(listOf(command) + args)
            .directory(File(System.getProperty("user.dir")))
            .start()
    }.map { Unit }
}

private fun chooseFileOnEdt(dialogTitle: String, fileFilter: FileFilter): File? {
    var selectedFile: File? = null
    val openChooser = {
        val chooser =
                JFileChooser().apply {
                    this.dialogTitle = dialogTitle
                    this.fileFilter = fileFilter
                }
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            selectedFile = chooser.selectedFile
        }
    }
    if (javax.swing.SwingUtilities.isEventDispatchThread()) {
        openChooser()
    } else {
        javax.swing.SwingUtilities.invokeAndWait { openChooser() }
    }
    return selectedFile
}

private fun createExtensionFilter(description: String, vararg extensions: String): FileFilter =
        object : FileFilter() {
            override fun accept(f: File): Boolean {
                if (f.isDirectory) return true
                val name = f.name.lowercase()
                return extensions.any { extension -> name.endsWith(".${extension.lowercase()}") }
            }

            override fun getDescription(): String = description
        }

// L'entrée principale de l'application
suspend fun main(args: Array<String> = emptyArray()) {
    
    // Initialisation de la localisation
    LocalizationManager.initialize()

    // Initialisation de la base de données
    val appDatabase = getRoomDatabase(getDatabaseBuilder(), getDatabasePath())
    desktopAppDatabase = appDatabase
    // Une base par espace : celle de l'appareil, puis une par autre espace ouvert (rouverte au lancement)
    val basesDesEspaces = basesParEspace(appDatabase, getDatabasePath()) { chemin ->
        getRoomDatabase(androidx.room.Room.databaseBuilder<fr.vetbrain.vetnutri_mp.DataBase.AppDatabase>(name = chemin), chemin)
    }.also { it.demarrer() }

    // Création du repository des animaux
    val animalRepository = DatabaseAnimalRepository(appDatabase.animalDao(), appDatabase.foodDao())
    val foodRepository =
            DatabaseFoodRepository(
                appDatabase.foodDao(),
                appDatabase.nutrientValueDao(),
                appDatabase.customNutrientDao(),
                appDatabase.alimentBiblioRefDao(),
                appDatabase.biblioRefDao()
            )

    // Vérifier si nous avons des arguments en ligne de commande
    if (args.isNotEmpty()) {
        when (args[0]) {
            "import-ani" -> {
                if (args.size <= 1) {
                    exitProcess(1)
                }
                val fileName = args[1]
                val file = File(fileName)
                val absoluteFile =
                        if (file.isAbsolute) file
                        else File(System.getProperty("user.dir"), fileName)

                if (!absoluteFile.exists()) {
                    exitProcess(1)
                }

                val jsonContent = withContext(Dispatchers.IO) { absoluteFile.readText() }
                val importResult = ImportUtils.importAnimalsFromJson(jsonContent)

                if (importResult.animals.isNotEmpty()) {
                    if (importResult.foods.isNotEmpty()) {
                        foodRepository.importFoods(importResult.foods)
                    }
                    animalRepository.importAnimals(importResult.animals)
                }
                exitProcess(0)
            }
            "import-food" -> {
                if (args.size <= 1) {
                    exitProcess(1)
                }
                val fileName = args[1]
                val file = File(fileName)
                val absoluteFile =
                        if (file.isAbsolute) file
                        else File(System.getProperty("user.dir"), fileName)

                if (!absoluteFile.exists()) {
                    exitProcess(1)
                }

                val jsonContent = withContext(Dispatchers.IO) { absoluteFile.readText() }
                val foodsJson = ImportUtils.importFoodsFromJson(jsonContent)

                if (foodsJson.isNotEmpty()) {
                    foodRepository.importFoods(foodsJson)
                }
                exitProcess(0)
            }
            "import-ref" -> {
                if (args.size <= 1) {
                    exitProcess(1)
                }
                val fileName = args[1]
                val file = File(fileName)
                val absoluteFile =
                        if (file.isAbsolute) file
                        else File(System.getProperty("user.dir"), fileName)

                if (!absoluteFile.exists()) {
                    exitProcess(1)
                }

                try {
                    ImportUtils.clearResolutionsProblematiques()
                    val jsonContent = withContext(Dispatchers.IO) { absoluteFile.readText() }
                    ImportUtils.importNutritionalRequirementsFromJson(
                            jsonContent = jsonContent,
                            sauvegarderEnBase = false
                    )
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.e("main", e.message ?: "Erreur", e)
                    exitProcess(1)
                }
                exitProcess(0)
            }
            else -> {
                exitProcess(1)
            }
        }
    } else {
        // Lancement normal de l'application avec interface graphique
        appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

        // Word, PowerPoint et LaTeX demandent leurs valeurs à la base de l'espace ouvert, jamais à une autre
        val lienDocuments = LienDocuments(LienDocuments.dossierParDefaut()) { basesDesEspaces.courante.value }
        val installationModules = InstallationModules()
        val reponseAuxDocuments = appScope?.launch { lienDocuments.surveiller() }
        val outilDocuments = OutilBureau(lienDocuments, installationModules) { faire -> appScope?.launch { faire() } }

        application {
            // Vérification de l'existence du fichier d'importation par défaut
            val defaultImportFile = File("animaux_import.json")
            if (defaultImportFile.exists()) {
                appScope?.launch {
                    val jsonContent = withContext(Dispatchers.IO) { defaultImportFile.readText() }
                    val importResult = ImportUtils.importAnimalsFromJson(jsonContent)
                    if (importResult.animals.isNotEmpty()) {
                        animalRepository.importAnimals(importResult.animals)
                    }
                }
            }

            // Les modules installés suivent la version et la langue du logiciel
            LaunchedEffect(LocalizationManager.currentLocale) { withContext(Dispatchers.IO) { installationModules.mettreAJour() } }
            val fermeture = rememberCoroutineScope()
            var ferme by remember { mutableStateOf(false) }

            Window(
                    onCloseRequest = {
                        if (!ferme) {
                            ferme = true
                            fermeture.launch {
                                // Un document qui attend une réponse la reçoit avant l'arrêt
                                withTimeoutOrNull(2_000) { reponseAuxDocuments?.cancelAndJoin() }
                                appScope?.cancel()
                                exitApplication()
                            }
                        }
                    },
                    visible = !ferme,
                    icon = painterResource("icon.png"),
                    title = "VetNutri",
                    state = rememberWindowState(width = 1200.dp, height = 800.dp)
            ) {
                CompositionLocalProvider(LocalOutilDocuments provides outilDocuments) {
                    App(appDatabase, basesDesEspaces)
                }
            }
            if (!ferme) FenetreModules(lienDocuments)
        }
    }
}

actual fun performDatabaseFactoryReset(): String? {
    return try {
        appScope?.cancel()
        desktopAppDatabase?.close()
        desktopAppDatabase = null

        // La base n'est jamais supprimée : elle est mise de côté (<db>.reset.<epoch>) pour rester
        // récupérable, et le .bak n'est pas remplacé par la base vide qui la suivra.
        val failures = setAsideDatabaseFiles(getDatabasePath(), "reset")

        if (failures.isNotEmpty()) {
            return translate("bureau.baseNonEcartee", failures.joinToString(", "))
        }

        val restartResult = restartCurrentDesktopProcess()
        if (restartResult.isFailure) {
            return translate("bureau.redemarrageImpossible", restartResult.exceptionOrNull().messageLisible())
        }

        exitProcess(0)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        e.messageLisible()
    }
}

/**
 * Importe les animaux à partir d'un fichier JSON. Cette fonction est spécifique à la plateforme
 * desktop.
 */
actual fun importAnimalsFromFile(
        viewModel: AnimalListViewModel,
        clearFoodsBeforeImport: Boolean
) {
    (appScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)).launch {
    val selectedFile =
            chooseFileOnEdt(
                    dialogTitle = translate("fichier.choisirAnimaux"),
                    fileFilter = FileNameExtensionFilter(translate("fichier.typeJson"), "json")
            ) ?: return@launch

        if (clearFoodsBeforeImport) {
            val clearError = runCatching { viewModel.getFoodRepository()?.clearAllFoods() }.exceptionOrNull()
            if (clearError != null) {
                viewModel.setImportError(
                        translate("import.erreurSuppressionAliments", clearError.messageLisible())
                )
                return@launch
            }
        }

        runCatching { selectedFile.readText() }
                .onSuccess { jsonContent -> viewModel.importAnimalsFromJson(jsonContent) }
                .onFailure { error ->
                    viewModel.setImportError(
                            translate("import.erreurLectureFichier", error.messageLisible())
                    )
                }
    }
}

/**
 * Importe les aliments à partir d'un fichier JSON. Cette fonction est spécifique à la plateforme
 * desktop.
 */
actual fun importFoodsFromFile(viewModel: SettingsViewModel) {
    (appScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)).launch {
    val selectedFile =
            chooseFileOnEdt(
                    dialogTitle = translate("fichier.choisirJson"),
                    fileFilter = createExtensionFilter(translate("fichier.typeJson"), "json")
            ) ?: return@launch

        runCatching { selectedFile.readText() }
                .mapCatching { jsonContent -> ImportUtils.importFoodsFromJson(jsonContent) }
                .onSuccess { foodsJson ->
                    if (foodsJson.isNotEmpty()) {
                        viewModel.importFoodsFromList(foodsJson)
                    }
                }
                .onFailure { error ->
                    viewModel.setImportResult(
                            SettingsViewModel.ImportResult.Error(
                                    translate("import.erreurLectureFichier", error.messageLisible())
                            )
                    )
                }
    }
}

/**
 * Importe les références nutritionnelles à partir d'un fichier .vbnr.json. Cette fonction est
 * spécifique à la plateforme desktop.
 */
actual fun importNutritionalRequirementsFromFile(viewModel: ImportViewModel) {
    (appScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)).launch {
    val selectedFile =
            chooseFileOnEdt(
                    dialogTitle = translate("fichier.choisirReferentiels"),
                    fileFilter = createExtensionFilter(
                            translate("fichier.typeReferentiels"),
                            "vbnr.json",
                            "json"
                    )
            )

    if (selectedFile == null) return@launch // choix annulé : rien à signaler

    // Lecture sur IO puis délégation au ViewModel pour centraliser l'état d'import.
        try {
            val jsonContent = withContext(Dispatchers.IO) { selectedFile.readText() }
            withContext(Dispatchers.Main) {
                viewModel.importNutritionalRequirementsFromJson(jsonContent)
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            viewModel.setNutritionalRequirementImportError(
                    translate("import.erreurLectureFichier", e.messageLisible())
            )
        }
    }
}

/** Importe des données au nouveau format API (enveloppe) depuis un fichier – Desktop. */
actual fun importApiFromFile(viewModel: SettingsViewModel) {
    (appScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)).launch {
    val selectedFile =
            chooseFileOnEdt(
                    dialogTitle = translate("fichier.choisirExportApi"),
                    fileFilter = createExtensionFilter(translate("fichier.typeJson"), "json")
            )

    if (selectedFile == null) return@launch // choix annulé : rien à signaler

    viewModel.startApiImport()
        try {
            val content = withContext(Dispatchers.IO) { selectedFile.readText() }
            val exportRepo =
                    fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository(
                            animalRepository = viewModel.animalRepository,
                            foodRepository = viewModel.foodRepository,
                            equationRepository = viewModel.equationRepository,
                            referenceRepository = viewModel.referenceEvRepository,
                            biblioRepository = viewModel.biblioRefRepository,
                            consultationRepository = viewModel.consultationRepository,
                            recipeRepository = viewModel.recipeRepository,
                            conseilRepository = viewModel.conseilRepository
                    )
            // Découper l'import en étapes et mettre à jour la progression/logs via callbacks
            // simples
            viewModel.appendApiImportLog(translate("import.lectureTerminee"))
            val counts = withContext(Dispatchers.IO) {
                exportRepo.importAll(
                        apiJson = content,
                        listener =
                                fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository
                                        .ImportProgressListener(
                                                onProgress = { p ->
                                                    viewModel.updateApiImportProgress(p)
                                                },
                                                onLog = { msg ->
                                                    viewModel.appendApiImportLog(msg)
                                                }
                                        )
                )
            }
            counts.requireComplete()
            viewModel.updateApiImportProgress(1.0)
            val total = counts.animals + counts.foods + counts.equations + counts.references + counts.conseils
            viewModel.setImportResult(
                    SettingsViewModel.ImportResult.Success(
                            count = total,
                            importedCount = counts.animals + counts.foods,
                            updatedCount = 0,
                            deletedCount = 0,
                            errorCount = 0,
                            nonResolvedNutrients = 0,
                            conseils = counts.conseils
                    )
            )
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            viewModel.appendApiImportLog(translate("commun.erreurDetail", e.messageLisible()))
            viewModel.setImportResult(
                    SettingsViewModel.ImportResult.Error(e.messageLisible())
            )
        } finally {
            viewModel.finishApiImport()
        }
    }
}

@Suppress("UNUSED_PARAMETER")
actual suspend fun exportJsonToFile(content: String, defaultFileName: String): Boolean =
        // Jamais de boîte modale ouverte directement depuis une coroutine Compose (voir runSwingDialog)
        runSwingDialog {
            fr.vetbrain.vetnutri_mp.Utils.FileUtils.saveJsonFileDialog(content = content, defaultFileName = defaultFileName)
        }

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalSerializationApi::class)
actual suspend fun exportApiEnvelopeToFile(
    envelope: fr.vetbrain.vetnutri_mp.Data.ApiEnvelope,
    defaultFileName: String
): Boolean {
    return runSwingDialog {
        fr.vetbrain.vetnutri_mp.Utils.FileUtils.saveJsonFileDialogStream(defaultFileName = defaultFileName) { stream ->
            val json = fr.vetbrain.vetnutri_mp.Utils.createExportJson()
            json.encodeToStream(fr.vetbrain.vetnutri_mp.Data.ApiEnvelope.serializer(), envelope, stream)
        }
    }
}

actual suspend fun openJsonFilesContent(): List<fr.vetbrain.vetnutri_mp.Data.FichierJson>? {
    // La boîte modale ne doit pas tourner dans la coroutine Compose appelante : sa boucle
    // d'événements réentrerait dans le dispatcher Compose en cours (CoroutinesInternalError)
    val choisis = runSwingDialog { fr.vetbrain.vetnutri_mp.Utils.FileUtils.openJsonFilesDialog() } ?: return null
    return withContext(Dispatchers.IO) {
        choisis.map { f ->
            val contenu = try {
                f.readText()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                fr.vetbrain.vetnutri_mp.Utils.AppLog.w("main", "Lecture impossible : ${f.name}", e)
                ""
            }
            fr.vetbrain.vetnutri_mp.Data.FichierJson(f.name, contenu)
        }
    }
}

actual suspend fun openImageFileBase64(): String? = runSwingDialog {
    val choix = javax.swing.JFileChooser().apply {
        fileFilter = javax.swing.filechooser.FileNameExtensionFilter(translate("fichier.typeImage"), "png", "jpg", "jpeg")
    }
    if (choix.showOpenDialog(null) != javax.swing.JFileChooser.APPROVE_OPTION) null
    else java.util.Base64.getEncoder().encodeToString(choix.selectedFile.readBytes())
}

actual suspend fun openJsonFileContent(): String? =
        runSwingDialog { fr.vetbrain.vetnutri_mp.Utils.FileUtils.openJsonFileDialog() }

actual suspend fun exportPdfDocument(
    documentType: fr.vetbrain.vetnutri_mp.Export.DocumentType,
    data: fr.vetbrain.vetnutri_mp.Export.ExportData,
    defaultFileName: String
): Boolean {
    val html: String =
        fr.vetbrain.vetnutri_mp.Export.HtmlDocumentBuilder.buildHtml(documentType, data)
    return withContext(Dispatchers.IO) {
        try {
            val baos = java.io.ByteArrayOutputStream()
            com.openhtmltopdf.pdfboxout.PdfRendererBuilder()
                .withHtmlContent(html, null)
                .toStream(baos)
                .run()
            val bytes = baos.toByteArray()

            var result = false
            if (javax.swing.SwingUtilities.isEventDispatchThread()) {
                result =
                    fr.vetbrain.vetnutri_mp.Utils.FileUtils.saveBinaryFileDialog(
                        bytes = bytes,
                        defaultFileName = defaultFileName.ifBlank { "document.pdf" }
                    )
            } else {
                javax.swing.SwingUtilities.invokeAndWait {
                    result =
                        fr.vetbrain.vetnutri_mp.Utils.FileUtils.saveBinaryFileDialog(
                            bytes = bytes,
                            defaultFileName = defaultFileName.ifBlank { "document.pdf" }
                        )
                }
            }
            result
        } catch (t: Throwable) {
            t.rethrowIfCancellation()
            fr.vetbrain.vetnutri_mp.Utils.UserErrors.report(
                fr.vetbrain.vetnutri_mp.Localization.translate("fichier.pdfImpossible", t.messageLisible()), t
            )
            false
        }
    }
}

actual fun detectLegacyV2DbFolder(): String? = LegacyV2Detector.findDbFolder()

actual suspend fun browseLegacyV2DbFolder(): String? =
    runSwingDialog {
        val chooser = javax.swing.JFileChooser().apply {
            dialogTitle = translate("fichier.choisirDossierV2")
            fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
        }
        if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
            val selected = chooser.selectedFile
            if (fr.vetbrain.vetnutri_mp.Service.LegacyV2Detector.isV2DbFolder(selected)) {
                selected.absolutePath
            } else {
                // Essayer d'y chercher un sous-dossier db/
                val dbSub = java.io.File(selected, "db")
                if (fr.vetbrain.vetnutri_mp.Service.LegacyV2Detector.isV2DbFolder(dbSub))
                    dbSub.absolutePath
                else
                    selected.absolutePath // laisser l'utilisateur valider lui-même
            }
        } else {
            null
        }
    }

actual suspend fun previewLegacyV2Migration(
    dbFolderPath: String
): LegacyMigrationViewModel.MigrationCounts = previewV2Migration(dbFolderPath)

actual suspend fun runLegacyV2Migration(
    dbFolderPath: String,
    onLog: suspend (String) -> Unit
): LegacyMigrationViewModel.MigrationResult {
    val db = desktopAppDatabase
        ?: return LegacyMigrationViewModel.MigrationResult(
            imported = LegacyMigrationViewModel.MigrationCounts(),
            skipped = LegacyMigrationViewModel.MigrationCounts(),
            errors = listOf(translate("bureau.baseAbsente"))
        )
    return runV2Migration(dbFolderPath, db, onLog)
}
