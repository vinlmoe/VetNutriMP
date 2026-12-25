package fr.vetbrain.vetnutri_mp.Service

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Data.AlimentExcelRow
import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.FoodRepository
import fr.vetbrain.vetnutri_mp.Repository.FoodImportResult
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.ExcelPlatform.*
import kotlinx.coroutines.withContext

/**
 * Service intégré pour l'import/export Excel des aliments
 * Utilise le FoodRepository pour la persistance des données
 */
class ExcelFoodService(
    private val foodRepository: FoodRepository,
    private val biblioRefRepository: BiblioRefRepository
) {
    private val csvService = AlimentExcelService()

    /**
     * Exporte tous les aliments vers un fichier CSV
     */
    suspend fun exportAllFoodsToCsv(): String = withContext(AppDispatchers.IO) {
        val aliments = foodRepository.getAllFoods()
        csvService.exportToCsv(aliments)
    }

    /**
     * Exporte une sélection d'aliments vers un fichier CSV
     */
    suspend fun exportSelectedFoodsToCsv(foodIds: Set<String>): String = withContext(AppDispatchers.IO) {
        val allFoods = foodRepository.getAllFoods()
        val selectedFoods = allFoods.filter { it.uuid in foodIds }
        csvService.exportToCsv(selectedFoods)
    }

    /**
     * Importe des aliments depuis un fichier CSV
     * @param csvContent Le contenu du fichier CSV
     * @param dataB La base de données à utiliser (prioritaire sur celle du CSV, null pour utiliser celle du CSV)
     */
    suspend fun importFoodsFromCsv(
        csvContent: String,
        dataB: String? = null,
        mergeNutrients: Boolean = false,
        importOnlyIfNewer: Boolean = false
    ): ExcelImportResult = withContext(AppDispatchers.IO) {
        
        val parseResult = csvService.importFromCsv(csvContent, dataB)
        
        if (parseResult.aliments.isEmpty()) {
            return@withContext ExcelImportResult(
                success = false,
                message = translate("csvAliments.aucunValide"),
                importedCount = 0,
                errorCount = parseResult.errors.size,
                errors = parseResult.errors
            )
        }

        try {
            // Les références portées par le CSV/Excel doivent exister avant l'écriture des
            // jonctions aliment <-> bibliographie (contrainte de clé étrangère). Une référence
            // déjà connue reste inchangée ; seule une référence absente est ajoutée.
            parseResult.aliments
                .flatMap { it.biblioRefs }
                .filter { it.uuid.isNotBlank() }
                .distinctBy { it.uuid }
                .forEach { ref ->
                    if (biblioRefRepository.getBiblioRefById(ref.uuid) == null) {
                        biblioRefRepository.insertBiblioRef(ref)
                    }
                }

            // Import avec persistance complète (aliments + nutriments)
            val importResult =
                foodRepository.importFoodsDomain(
                    parseResult.aliments,
                    mergeNutrients = mergeNutrients,
                    importOnlyIfNewer = importOnlyIfNewer
                )

            val finalResult = ExcelImportResult(
                success = true,
                message = translate("csvAliments.importReussi", "${importResult.importedCount}", "${importResult.updatedCount}"),
                importedCount = importResult.importedCount,
                updatedCount = importResult.updatedCount,
                errorCount = importResult.errorCount + parseResult.errors.size,
                errors = parseResult.errors + importResult.nonResolvedNutrients
            )
            
            
            return@withContext finalResult
            
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            
            val errorResult = ExcelImportResult(
                success = false,
                message = translate("csvAliments.erreurImport", e.messageLisible()),
                importedCount = 0,
                errorCount = parseResult.errors.size + 1,
                errors = parseResult.errors + listOf(translate("csvAliments.erreurImport", e.messageLisible()))
            )
            
            return@withContext errorResult
        }
    }

    /**
     * Prépare un import CSV pour prévisualisation (sans sauvegarder)
     * @param csvContent Le contenu du fichier CSV
     * @param dataB La base de données à utiliser (prioritaire sur celle du CSV, null pour utiliser celle du CSV)
     */
    suspend fun previewCsvImport(csvContent: String, dataB: String? = null): ExcelImportResult = withContext(AppDispatchers.IO) {
        val parseResult = csvService.importFromCsv(csvContent, dataB)
        val dejaConnus = if (parseResult.aliments.isEmpty()) emptySet() else foodRepository.getAllFoodIds().toSet()
        val connus = parseResult.aliments.count { it.uuid in dejaConnus }
        val nouveaux = parseResult.aliments.size - connus

        ExcelImportResult(
            success = parseResult.aliments.isNotEmpty(),
            message = if (parseResult.aliments.isNotEmpty())
                translate("csvAliments.lus", "${parseResult.aliments.size}", "$nouveaux", "$connus")
            else translate("csvAliments.aucunValide"),
            importedCount = nouveaux,
            updatedCount = connus,
            errorCount = parseResult.errors.size,
            errors = parseResult.errors,
            previewMode = true
        )
    }

    /**
     * Génère un fichier CSV d'exemple avec la structure complète
     */
    fun generateExampleCsv(): String {
        return AlimentExcelService.generateExampleCsv()
    }

    /**
     * Résultat d'import Excel
     */
    data class ExcelImportResult(
        val success: Boolean,
        val message: String,
        val importedCount: Int = 0,
        val updatedCount: Int = 0,
        val errorCount: Int = 0,
        val errors: List<String> = emptyList(),
        val previewMode: Boolean = false
    )
}
