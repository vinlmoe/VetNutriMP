package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Data.AlimentExcelRow
import fr.vetbrain.vetnutri_mp.Service.AlimentExcelService
import fr.vetbrain.vetnutri_mp.Components.AppAlertDialog
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.FoodSearchFilters
import fr.vetbrain.vetnutri_mp.Service.ExcelFoodService
import fr.vetbrain.vetnutri_mp.ExcelPlatform.*
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.DataBMapping
import fr.vetbrain.vetnutri_mp.Components.DropdownField
import kotlinx.coroutines.launch

/**
 * Section Import/Export Excel pour les aliments
 */
@Composable
fun ExcelImportExportSection(
        modifier: Modifier = Modifier,
        excelFoodService: ExcelFoodService? = null,
        // Aliments proposés à la sélection d'export ; null : export de tous les aliments
        loadFoods: (suspend () -> List<AlimentEv>)? = null,
        // Choix du fichier à importer (remplacé dans les tests)
        choisirFichierCsv: suspend () -> String? = { openCsvFileForImport() }
) {
        // États pour la gestion des dialogues
        var showPreviewDialog by remember { mutableStateOf(false) }
        var csvContent by remember { mutableStateOf<String?>(null) }
        var previewAliments by remember { mutableStateOf<List<AlimentEv>>(emptyList()) }
        var previewErrors by remember { mutableStateOf<List<String>>(emptyList()) }

        // États pour l'import/export
        var isExporting by remember { mutableStateOf(false) }
        var isImporting by remember { mutableStateOf(false) }
        var exportResult by remember { mutableStateOf<String?>(null) }
        var importResult by remember { mutableStateOf<ExcelFoodService.ExcelImportResult?>(null) }
        var showImportDialog by remember { mutableStateOf(false) }
        var showImportOptionsDialog by remember { mutableStateOf(false) }
        var mergeNutrients by remember { mutableStateOf(false) }
        var importOnlyIfNewer by remember { mutableStateOf(false) }

        // États pour la sélection d'aliments à exporter
        var showExportSelectionDialog by remember { mutableStateOf(false) }
        var availableFoods by remember { mutableStateOf<List<AlimentEv>>(emptyList()) }
        var selectedFoods by remember { mutableStateOf<List<AlimentEv>>(emptyList()) }
        var selectionFilters by remember { mutableStateOf(FoodSearchFilters()) }
        var isLoadingFoods by remember { mutableStateOf(false) }
        var selectionLoadError by remember { mutableStateOf<String?>(null) }
        
        // État pour la base de données sélectionnée (prioritaire sur celle du CSV)
        var selectedDataB by remember { mutableStateOf<String?>(null) }
        
        // Options de bases de données
        val dataBOptions = remember {
            buildList {
                add("") // Option vide pour translate("csvAliments.baseDuFichier")
                addAll(DataBMapping.getAllMappings().keys.sorted())
            }
        }

        val coroutineScope = rememberCoroutineScope()
        
        // Vérifier si les opérations CSV sont supportées
        val csvSupported = isCsvFileOperationsSupported()

        val exportFoods: (Set<String>) -> Unit = { foodIds ->
                coroutineScope.launch {
                        isExporting = true
                        try {
                                if (excelFoodService != null) {
                                        val csv =
                                                if (foodIds.isEmpty())
                                                        excelFoodService.exportAllFoodsToCsv()
                                                else
                                                        excelFoodService.exportSelectedFoodsToCsv(
                                                                foodIds
                                                        )
                                        val success =
                                                saveCsvFileForExport(
                                                        csv,
                                                        "aliments_export.csv"
                                                )
                                        exportResult =
                                                if (success)
                                                        translate("csvAliments.exportReussi")
                                                else
                                                        translate("csvAliments.exportNonEnregistre")
                                } else {
                                        val csv =
                                                excelFoodService?.generateExampleCsv()
                                                        ?: "Exemple CSV"
                                        exportResult =
                                                translate("csvAliments.exempleGenere")
                                }
                        } catch (e: Exception) {
                                e.rethrowIfCancellation()
                                exportResult = translate("csvAliments.erreurExport", e.messageLisible())
                        } finally {
                                isExporting = false
                        }
                }
        }

        Column(
                modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
                // Informations générales
                Card(
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = VetNutriColors.Primary.copy(alpha = 0.1f),
                        elevation = 2.dp
                ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                        translate("auto.view.excelimportexportcomponents.import_export_excel_aliments"),
                                        style = MaterialTheme.typography.h6,
                                        color = VetNutriColors.Primary
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                        translate("auto.view.excelimportexportcomponents.cette_section_vous_permet_d_importer_et_exporter"),
                                        style = MaterialTheme.typography.body2
                                )
                                
                                if (!csvSupported) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                                translate("auto.view.excelimportexportcomponents.les_operations_de_fichiers_csv_ne_sont_pas_suppo"),
                                                style = MaterialTheme.typography.body2,
                                                color = Color(0xFFFF6B35)
                                        )
                                }
                        }
                }

                // Section Export
                Card(
                        modifier = Modifier.fillMaxWidth(),
                        elevation = 4.dp
                ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                        translate("auto.view.excelimportexportcomponents.export_des_aliments"),
                                        style = MaterialTheme.typography.h6,
                                        modifier = Modifier.padding(bottom = 8.dp)
                                )

                                Text(
                                        translate("auto.view.excelimportexportcomponents.exporter_tous_les_aliments_de_la_base_de_donnees"),
                                        style = MaterialTheme.typography.body2,
                                        modifier = Modifier.padding(bottom = 16.dp)
                                )

                                if (selectedFoods.isNotEmpty()) {
                                        Text(
                                                translate("csvAliments.selectionActuelle", "${selectedFoods.size}"),
                                                style = MaterialTheme.typography.caption,
                                                color = Color.Gray,
                                                modifier = Modifier.padding(bottom = 8.dp)
                                        )
                                }

                                Button(
                                        onClick = {
                                                if (loadFoods == null) {
                                                        exportFoods(emptySet())
                                                } else {
                                                        showExportSelectionDialog = true
                                                        if (availableFoods.isEmpty() &&
                                                                        !isLoadingFoods
                                                        ) {
                                                                coroutineScope.launch {
                                                                        isLoadingFoods = true
                                                                        selectionLoadError = null
                                                                        try {
                                                                                availableFoods =
                                                                                        loadFoods()
                                                                        } catch (e: Exception) {
                                                                                e.rethrowIfCancellation()
                                                                                selectionLoadError =
                                                                                        translate("csvAliments.erreurChargement", e.messageLisible())
                                                                        } finally {
                                                                                isLoadingFoods = false
                                                                        }
                                                                }
                                                        }
                                                }
                                        },
                                        enabled = !isExporting && !isImporting && csvSupported,
                                        modifier = Modifier.fillMaxWidth()
                                ) {
                                        if (isExporting) {
                                                CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        color = Color.White,
                                                        strokeWidth = 2.dp
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                        } else {
                                                Icon(Icons.Default.Download, contentDescription = null)
                                                Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text(translate("auto.view.excelimportexportcomponents.selectionner_et_exporter"))
                                }
                        }
                }

                // Résultat d'export
                exportResult?.let { result ->
                        Card(
                                modifier = Modifier.fillMaxWidth(),
                                backgroundColor = if (result.startsWith("✅"))
                                        Color(0xFFE8F5E8) else Color(0xFFFFEBEE),
                                elevation = 2.dp
                        ) {
                                Row(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                ) {
                                        Text(
                                                result,
                                                style = MaterialTheme.typography.body2,
                                                color = if (result.startsWith("✅")) Color(0xFF2E7D32) else Color(0xFFC62828),
                                                modifier = Modifier.weight(1f)
                                        )
                                        IconButton(onClick = { exportResult = null }) {
                                                Icon(Icons.Default.Close, contentDescription = translate("settings.close"))
                                        }
                                }
                        }
                }

                if (showExportSelectionDialog) {
                        Dialog(
                                onDismissRequest = { showExportSelectionDialog = false },
                                properties = DialogProperties(usePlatformDefaultWidth = false)
                        ) {
                                Box(
                                        modifier =
                                                Modifier.fillMaxSize()
                                                        .background(
                                                                MaterialTheme.colors
                                                                        .background
                                                        )
                                ) {
                                        when {
                                                isLoadingFoods -> {
                                                        Column(
                                                                modifier =
                                                                        Modifier.fillMaxSize(),
                                                                verticalArrangement =
                                                                        Arrangement.Center,
                                                                horizontalAlignment =
                                                                        Alignment.CenterHorizontally
                                                        ) {
                                                                CircularProgressIndicator()
                                                                Spacer(
                                                                        modifier =
                                                                                Modifier.height(
                                                                                        12.dp
                                                                                )
                                                                )
                                                                Text(
                                                                        translate("animalDetail.loadingFoods")
                                                                )
                                                        }
                                                }
                                                selectionLoadError != null -> {
                                                        Column(
                                                                modifier =
                                                                        Modifier.fillMaxSize()
                                                                                .padding(
                                                                                        24.dp
                                                                                ),
                                                                verticalArrangement =
                                                                        Arrangement.Center,
                                                                horizontalAlignment =
                                                                        Alignment.CenterHorizontally
                                                        ) {
                                                                Text(
                                                                        selectionLoadError
                                                                                ?: translate("general.unknownError"),
                                                                        color =
                                                                                MaterialTheme
                                                                                        .colors
                                                                                        .error,
                                                                        style =
                                                                                MaterialTheme
                                                                                        .typography
                                                                                        .body1
                                                                )
                                                                Spacer(
                                                                        modifier =
                                                                                Modifier.height(
                                                                                        16.dp
                                                                                )
                                                                )
                                                                Button(
                                                                        onClick = {
                                                                                showExportSelectionDialog =
                                                                                        false
                                                                        }
                                                                ) { Text(translate("settings.close")) }
                                                        }
                                                }
                                                availableFoods.isEmpty() -> {
                                                        Column(
                                                                modifier =
                                                                        Modifier.fillMaxSize()
                                                                                .padding(
                                                                                        24.dp
                                                                                ),
                                                                verticalArrangement =
                                                                        Arrangement.Center,
                                                                horizontalAlignment =
                                                                        Alignment.CenterHorizontally
                                                        ) {
                                                                Text(
                                                                        translate("auto.view.excelimportexportcomponents.aucun_aliment_disponible")
                                                                )
                                                                Spacer(
                                                                        modifier =
                                                                                Modifier.height(
                                                                                        16.dp
                                                                                )
                                                                )
                                                                Button(
                                                                        onClick = {
                                                                                showExportSelectionDialog =
                                                                                        false
                                                                        }
                                                                ) { Text(translate("settings.close")) }
                                                        }
                                                }
                                                else -> {
                                                        AnalyseSelectionAlimentsView(
                                                                aliments = availableFoods,
                                                                onClose = {
                                                                        showExportSelectionDialog =
                                                                                false
                                                                },
                                                                onPrimaryAction = {
                                                                        aliments ->
                                                                        selectedFoods = aliments
                                                                        showExportSelectionDialog =
                                                                                false
                                                                        exportFoods(
                                                                                aliments
                                                                                        .map {
                                                                                                it.uuid
                                                                                        }
                                                                                        .toSet()
                                                                        )
                                                                },
                                                                primaryActionLabel =
                                                                        translate("csvAliments.exporterSelection"),
                                                                alimentsInitialementSelectionnes =
                                                                        selectedFoods,
                                                                onSelectionChanged = {
                                                                        selectedFoods = it
                                                                },
                                                                filtersInitial =
                                                                        selectionFilters,
                                                                onFiltersChange = {
                                                                        selectionFilters = it
                                                                },
                                                                modifier =
                                                                        Modifier.fillMaxSize()
                                                                                .padding(
                                                                                        16.dp
                                                                                )
                                                        )
                                                }
                                        }

                                        IconButton(
                                                onClick = {
                                                        showExportSelectionDialog = false
                                                },
                                                modifier =
                                                        Modifier.align(Alignment.TopEnd)
                                                                .padding(16.dp)
                                        ) {
                                                Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = translate("settings.close")
                                                )
                                        }
                                }
                        }
                }

                // Section Import
                Card(
                        modifier = Modifier.fillMaxWidth(),
                        elevation = 4.dp
                ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                        translate("auto.view.excelimportexportcomponents.import_des_aliments"),
                                        style = MaterialTheme.typography.h6,
                                        modifier = Modifier.padding(bottom = 8.dp)
                                )

                                Text(
                                        translate("auto.view.excelimportexportcomponents.importer_des_aliments_depuis_un_fichier_csv_une"),
                                        style = MaterialTheme.typography.body2,
                                        modifier = Modifier.padding(bottom = 8.dp)
                                )
                                
                                // Sélecteur de base de données
                                Spacer(modifier = Modifier.height(8.dp))
                                DropdownField(
                                        label = translate("auto.view.excelimportexportcomponents.base_de_donnees_prioritaire_sur_celle_du_csv"),
                                        selectedValue = selectedDataB ?: "",
                                        options = dataBOptions,
                                        onValueChange = { selectedDataB = if (it.isEmpty()) null else it },
                                        valueToString = { code ->
                                                if (code.isEmpty()) {
                                                        translate("csvAliments.baseDuFichier")
                                                } else {
                                                        "${DataBMapping.getDisplayName(code)} ($code)"
                                                }
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                )
                                
                                Spacer(modifier = Modifier.height(8.dp))

                                Button(
                                        onClick = { showImportOptionsDialog = true },
                                        enabled = !isExporting && !isImporting,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(
                                                backgroundColor = VetNutriColors.Secondary
                                        )
                                ) {
                                        if (isImporting) {
                                                CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        color = Color.White,
                                                        strokeWidth = 2.dp
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                        } else {
                                                Icon(Icons.Default.Upload, contentDescription = null)
                                                Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text(translate("auto.view.excelimportexportcomponents.importer_depuis_csv"))
                                }
                        }
                }

                // Résultat d'import
                importResult?.takeUnless { it.previewMode }?.let { result ->
                        Card(
                                modifier = Modifier.fillMaxWidth(),
                                backgroundColor = if (result.success)
                                        Color(0xFFE8F5E8) else Color(0xFFFFEBEE),
                                elevation = 2.dp
                        ) {
                                Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                        ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                                        result.message,
                                                style = MaterialTheme.typography.body2,
                                                        color = if (result.success) Color(0xFF2E7D32) else Color(0xFFC62828)
                                                )
                                                if (result.importedCount > 0 || result.updatedCount > 0) {
                                                        Text(
                                                                translate("csvAliments.bilan", "${result.importedCount}", "${result.updatedCount}"),
                                                                style = MaterialTheme.typography.caption,
                                                                color = Color.Gray
                                                        )
                                                }
                                                if (result.errorCount > 0) {
                                                        Text(
                                                                translate("commun.nbErreurs", "${result.errorCount}"),
                                                                style = MaterialTheme.typography.caption,
                                                                color = Color(0xFFFF6B35)
                                                        )
                                                }
                                        }
                                        IconButton(onClick = { importResult = null }) {
                                                Icon(Icons.Default.Close, contentDescription = translate("settings.close"))
                                        }
                                }
                        }
                }

                // Informations sur le format
                Card(
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = MaterialTheme.colors.surface,
                        elevation = 2.dp
                ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                        translate("auto.view.excelimportexportcomponents.format_csv_requis"),
                                        style = MaterialTheme.typography.subtitle1,
                                        modifier = Modifier.padding(bottom = 8.dp)
                                )

                                Text(translate("auto.view.excelimportexportcomponents.separateur_point_virgule"), style = MaterialTheme.typography.body2)
                                Text(translate("auto.view.excelimportexportcomponents.encodage_utf_8"), style = MaterialTheme.typography.body2)
                                Text(translate("auto.view.excelimportexportcomponents.premiere_ligne_en_tetes_des_colonnes"), style = MaterialTheme.typography.body2)
                                Text(translate("auto.view.excelimportexportcomponents.listes_separees_par_des_virgules"), style = MaterialTheme.typography.body2)
                                Text(translate("auto.view.excelimportexportcomponents.valeurs_vides_cellules_vides_ou_absence_de_valeu"), style = MaterialTheme.typography.body2)
                                Text(translate("auto.view.excelimportexportcomponents.date_derniere_mise_a_jour_idealement_yyyy_mm_dd"), style = MaterialTheme.typography.body2)

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                        translate("auto.view.excelimportexportcomponents.structure_des_colonnes"),
                                        style = MaterialTheme.typography.subtitle2,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                )

                                AlimentExcelService.COLONNES_GENERALES.forEach { column ->
                                        Text("• $column", style = MaterialTheme.typography.caption)
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                        translate("csvAliments.colonnesNutriments", "${AlimentExcelRow.ALL_NUTRIENTS.size}"),
                                        style = MaterialTheme.typography.subtitle2
                                )
                        }
                }
        }

        // Dialogue d'import amélioré
        if (showImportDialog && importResult != null) {
                ExcelImportDialog(
                        result = importResult!!,
                        onConfirm = {
                                // Contenu capturé au clic : l'état peut changer pendant l'import
                                val contenu = csvContent
                                if (contenu != null && excelFoodService != null) {
                                        // Fermé dès le clic : un second clic n'importe pas une seconde fois
                                        showImportDialog = false
                                        isImporting = true
                                        importResult = null
                                        coroutineScope.launch {
                                                try {
                                                        val finalResult =
                                                                excelFoodService.importFoodsFromCsv(
                                                                        contenu,
                                                                        selectedDataB,
                                                                        mergeNutrients = mergeNutrients,
                                                                        importOnlyIfNewer = importOnlyIfNewer
                                                                )
                                                        importResult = finalResult
                                                } catch (e: Exception) {
                                                        e.rethrowIfCancellation()
                                                        importResult = ExcelFoodService.ExcelImportResult(
                                                                success = false,
                                                                message = translate("csvAliments.erreurImport", e.messageLisible())
                                                        )
                                                } finally {
                                                        isImporting = false
                                                }
                                        }
                                } else {
                                        showImportDialog = false
                                        UserErrors.report(
                                                if (contenu == null) translate("csvAliments.contenuPerdu")
                                                else translate("csvAliments.serviceAbsent")
                                        )
                                }
                        },
                        onCancel = {
                                showImportDialog = false
                                importResult = null
                        }
                )
        }

        if (showImportOptionsDialog) {
                AlertDialog(
                        onDismissRequest = { showImportOptionsDialog = false },
                        title = { Text(translate("auto.view.excelimportexportcomponents.options_d_import_csv")) },
                        text = {
                                Column {
                                        Row(
                                                verticalAlignment = Alignment.CenterVertically
                                        ) {
                                                Checkbox(
                                                        checked = mergeNutrients,
                                                        onCheckedChange = { mergeNutrients = it }
                                                )
                                                Text(
                                                        translate("auto.view.excelimportexportcomponents.fusionner_les_nutriments_ne_pas_supprimer_ceux_a")
                                                )
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(
                                                verticalAlignment = Alignment.CenterVertically
                                        ) {
                                                Checkbox(
                                                        checked = importOnlyIfNewer,
                                                        onCheckedChange = { importOnlyIfNewer = it }
                                                )
                                                Text(
                                                        translate("auto.view.excelimportexportcomponents.n_importer_que_si_la_date_de_derniere_mise_a_jou")
                                                )
                                        }
                                }
                        },
                        confirmButton = {
                                Button(
                                        onClick = {
                                                showImportOptionsDialog = false
                                                coroutineScope.launch {
                                                val csv = choisirFichierCsv()
                                                if (csv != null) {
                                                                isImporting = true
                                                                try {
                                                                        // Lecture seule : l'écriture attend « Confirmer l'import »
                                                                        csvContent = csv
                                                                        importResult =
                                                                                excelFoodService?.previewCsvImport(
                                                                                        csv,
                                                                                        selectedDataB
                                                                                )
                                                                                        ?: ExcelFoodService.ExcelImportResult(
                                                                                                success = false,
                                                                                                message = translate("general.error")
                                                                                        )
                                                                        showImportDialog = true
                                                                } catch (e: Exception) {
                                                                        e.rethrowIfCancellation()
                                                                        importResult = ExcelFoodService.ExcelImportResult(
                                                                                success = false,
                                                                                message = translate("csvAliments.erreurLecture", e.messageLisible())
                                                                        )
                                                                } finally {
                                                                        isImporting = false
                                                                }
                                                } else {
                                                        // Aucun fichier sélectionné
                                                        importResult = ExcelFoodService.ExcelImportResult(
                                                                success = false,
                                                                message = translate("csvAliments.aucunFichier")
                                                        )
                                                }
                                                }
                                        }
                                ) { Text(translate("startup.continue")) }
                        },
                        dismissButton = {
                                Button(onClick = { showImportOptionsDialog = false }) {
                                        Text(translate("general.cancel"))
                                }
                        }
                )
        }
}

/**
 * Dialogue d'import Excel amélioré
 */
@Composable
fun ExcelImportDialog(
        result: ExcelFoodService.ExcelImportResult,
        onConfirm: () -> Unit,
        onCancel: () -> Unit
) {
        AppAlertDialog(
                onDismissRequest = onCancel,
                title = {
                        Text(
                                if (result.previewMode) translate("csvAliments.apercu") else translate("csvAliments.resultat"),
                                style = MaterialTheme.typography.h6,
                                color = if (result.success) VetNutriColors.Primary else Color(0xFFFF6B35)
                        )
                },
                text = {
                        Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                                Text(
                                        result.message,
                                        style = MaterialTheme.typography.body1
                                )
                                
                                if (!result.previewMode && (result.importedCount > 0 || result.updatedCount > 0)) {
                                        Row(
                                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                                        ) {
                                                if (result.importedCount > 0) {
                                                        Text(
                                                                translate("commun.nbImportes", "${result.importedCount}"),
                                                                style = MaterialTheme.typography.body2,
                                                                color = VetNutriColors.Primary
                                                        )
                                                }
                                                if (result.updatedCount > 0) {
                                                        Text(
                                                                translate("commun.nbMisAJour", "${result.updatedCount}"),
                                                                style = MaterialTheme.typography.body2,
                                                                color = VetNutriColors.Secondary
                                                        )
                                                }
                                        }
                                }
                                
                                if (result.errorCount > 0) {
                                        Text(
                                                translate("commun.nbErreurs", "${result.errorCount}"),
                                                style = MaterialTheme.typography.body2,
                                                color = Color(0xFFFF6B35)
                                        )
                                }
                                
                                if (result.errors.isNotEmpty()) {
                                        Text(
                                                translate("auto.view.excelimportexportcomponents.details_des_erreurs"),
                                                style = MaterialTheme.typography.subtitle2,
                                                modifier = Modifier.padding(top = 8.dp)
                                        )
                                        LazyColumn(
                                                modifier = Modifier.height(120.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                                items(result.errors) { error ->
                                                        Text(
                                                                "• $error",
                                                                style = MaterialTheme.typography.caption,
                                                                color = Color(0xFFFF6B35)
                                                        )
                                                }
                                        }
                                }
                        }
                },
                confirmButton = {
                        if (result.previewMode && result.success) {
                                Button(
                                        onClick = onConfirm,
                                        colors = ButtonDefaults.buttonColors(
                                                backgroundColor = VetNutriColors.Primary
                                        )
                                ) {
                                        Text(translate("auto.view.excelimportexportcomponents.confirmer_l_import"), color = Color.White)
                                }
                        } else {
                                Button(
                                        onClick = onCancel,
                                        colors = ButtonDefaults.buttonColors(
                                                backgroundColor = VetNutriColors.Primary
                                        )
                                ) {
                                        Text(translate("settings.close"), color = Color.White)
                                }
                        }
                },
                dismissButton = {
                        if (result.previewMode && result.success) {
                                OutlinedButton(onClick = onCancel) {
                                        Text(translate("general.cancel"))
                                }
                        }
                }
        )
}
