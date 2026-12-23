package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.LocalModeEnLigne
import fr.vetbrain.vetnutri_mp.ViewModel.SettingsViewModel
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.TypeExpressionBesoin
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import kotlinx.coroutines.launch

@Composable
fun SpeciesPreferencesView(
        species: Espece,
        settingsViewModel: SettingsViewModel,
        modifier: Modifier = Modifier
) {
        var currentPreferences by remember {
                mutableStateOf<fr.vetbrain.vetnutri_mp.Data.PreferencesApplication?>(null)
        }
        var isLoading by remember { mutableStateOf(true) }
        var isSaving by remember { mutableStateOf(false) }

        val scope = rememberCoroutineScope()

        // Charger les préférences au démarrage
        LaunchedEffect(Unit) {
                try {
                        currentPreferences = settingsViewModel.getLoadedPreferences()
                } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        currentPreferences = fr.vetbrain.vetnutri_mp.Data.PreferencesApplication()
                } finally {
                        isLoading = false
                }
        }

        if (isLoading) {
                Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = VetNutriColors.Primary)
                                Spacer(modifier = Modifier.height(16.dp))
                                Text("${LocalizationKeys.Preferences.TITLE.translate()}...")
                        }
                }
        } else {
                val speciesPrefs = currentPreferences?.getPreferencesEspece(species)
                val currentExpressionType =
                        speciesPrefs?.getTypeExpressionBesoinEnum() ?: TypeExpressionBesoin.DEFAULT

                LazyColumn(
                        modifier = modifier.fillMaxSize().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                        item {
                                // En-tête avec informations sur l'espèce
                                Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        backgroundColor = VetNutriColors.Primary.copy(alpha = 0.1f),
                                        elevation = 2.dp
                                ) {
                                        Column(modifier = Modifier.padding(16.dp)) {
                                                Text(
                                                        text =
                                                                "${"preferences.speciesTitle".translate()} ${species.translateEnum()}",
                                                        style = MaterialTheme.typography.h5,
                                                        fontWeight = FontWeight.Bold,
                                                        color = VetNutriColors.Primary
                                                )
                                                Spacer(modifier = Modifier.height(8.dp))
                                                Text(
                                                        text =
                                                                LocalizationKeys.Preferences.CUSTOMIZE_DESC.translate(),
                                                        style = MaterialTheme.typography.body2,
                                                        color = Color.Gray
                                                )
                                        }
                                }
                        }

                        item {
                                // Section Expression des besoins
                                Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        backgroundColor = Color.White,
                                        elevation = 2.dp
                                ) {
                                        Column(modifier = Modifier.padding(16.dp)) {
                                                Row(
                                                        verticalAlignment =
                                                                Alignment.CenterVertically
                                                ) {
                                                        Icon(
                                                                imageVector = Icons.Default.Info,
                                                                contentDescription =
                                                                        LocalizationKeys.Preferences.ENERGY_EXPRESSION_SECTION.translate(),
                                                                tint = VetNutriColors.Primary
                                                        )
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text(
                                                                text = LocalizationKeys.Preferences.ENERGY_EXPRESSION_SECTION.translate(),
                                                                style = MaterialTheme.typography.h6,
                                                                fontWeight = FontWeight.Bold
                                                        )
                                                }

                                                Spacer(modifier = Modifier.height(16.dp))

                                                Text(
                                                        text =
                                                                LocalizationKeys.Preferences.CURRENT_SELECTION.translate(currentExpressionType.translateEnum()),
                                                        style = MaterialTheme.typography.subtitle1,
                                                        color = VetNutriColors.Primary,
                                                        fontWeight = FontWeight.Medium
                                                )

                                                Spacer(modifier = Modifier.height(12.dp))

                                                // Options de type d'expression
                                                TypeExpressionBesoin.values().forEach { type ->
                                                        Row(
                                                                modifier =
                                                                        Modifier.fillMaxWidth()
                                                                                .selectable(
                                                                                        selected =
                                                                                                currentExpressionType ==
                                                                                                        type,
                                                                                        onClick = {
                                                                                                if (!isSaving &&
                                                                                                                currentExpressionType !=
                                                                                                                        type
                                                                                                ) {
                                                                                                        scope
                                                                                                                .launch {
                                                                                                                        try {
                                                                                                                                isSaving =
                                                                                                                                        true

                                                                                                                                currentPreferences
                                                                                                                                        ?.let {
                                                                                                                                                prefs
                                                                                                                                                ->
                                                                                                                                                val updatedSpeciesPrefs =
                                                                                                                                                        prefs.getPreferencesEspece(
                                                                                                                                                                        species
                                                                                                                                                                )
                                                                                                                                                                .copy(
                                                                                                                                                                        typeExpressionBesoinId =
                                                                                                                                                                                type.id
                                                                                                                                                                )
                                                                                                                                                val updatedPrefs =
                                                                                                                                                        prefs.updatePreferencesEspece(
                                                                                                                                                                updatedSpeciesPrefs
                                                                                                                                                        )

                                                                                                                                                settingsViewModel
                                                                                                                                                        .savePreferences(
                                                                                                                                                                updatedPrefs
                                                                                                                                                        )
                                                                                                                                                currentPreferences =
                                                                                                                                                        updatedPrefs
                                                                                                                                        }
                                                                                                                        } catch (
                                                                                                                                e:
                                                                                                                                        Exception) { e.rethrowIfCancellation(); AppLog.d("SpeciesPreferencesView", "Exception ignorée : ${e.message}") } finally {
                                                                                                                                isSaving =
                                                                                                                                        false
                                                                                                                        }
                                                                                                                }
                                                                                                }
                                                                                        }
                                                                                )
                                                                                .padding(
                                                                                        vertical =
                                                                                                8.dp
                                                                                ),
                                                                verticalAlignment =
                                                                        Alignment.CenterVertically
                                                        ) {
                                                                RadioButton(
                                                                        selected =
                                                                                currentExpressionType ==
                                                                                        type,
                                                                        onClick = null,
                                                                        enabled = !isSaving
                                                                )
                                                                Spacer(
                                                                        modifier =
                                                                                Modifier.width(
                                                                                        12.dp
                                                                                )
                                                                )
                                                                Column(
                                                                        modifier =
                                                                                Modifier.weight(1f)
                                                                ) {
                                                                        Text(
                                                                                text =
                                                                                        type.translateEnum(),
                                                                                style =
                                                                                        MaterialTheme
                                                                                                .typography
                                                                                                .body1,
                                                                                fontWeight =
                                                                                        if (currentExpressionType ==
                                                                                                        type
                                                                                        )
                                                                                                FontWeight
                                                                                                        .Bold
                                                                                        else
                                                                                                FontWeight
                                                                                                        .Normal,
                                                                                color =
                                                                                        if (isSaving
                                                                                        )
                                                                                                Color.Gray
                                                                                        else
                                                                                                Color.Black
                                                                        )
                                                                        Text(
                                                                                text =
                                                                                        type.unitReqEnum
                                                                                                .translateEnum(),
                                                                                style =
                                                                                        MaterialTheme
                                                                                                .typography
                                                                                                .body2,
                                                                                color = Color.Gray
                                                                        )
                                                                        Text(
                                                                                text =
                                                                                        LocalizationKeys.Preferences.UNIT_LABEL.translate(type.unitReqEnum.translateEnum()),
                                                                                style =
                                                                                        MaterialTheme
                                                                                                .typography
                                                                                                .caption,
                                                                                color =
                                                                                        VetNutriColors
                                                                                                .Primary
                                                                        )
                                                                }
                                                                if (isSaving &&
                                                                                currentExpressionType ==
                                                                                        type
                                                                ) {
                                                                        CircularProgressIndicator(
                                                                                modifier =
                                                                                        Modifier.size(
                                                                                                20.dp
                                                                                        ),
                                                                                color =
                                                                                        VetNutriColors
                                                                                                .Primary,
                                                                                strokeWidth = 2.dp
                                                                        )
                                                                }
                                                        }
                                                }
                                        }
                                }
                        }

                        // Section Nutriments à afficher par catégorie
                        items(
                                fr.vetbrain.vetnutri_mp.Utils.NutrientUtils.getRelevantCategories()
                        ) { category ->
                                NutrientCategoryCard(
                                        category = category,
                                        currentPreferences = currentPreferences,
                                        species = species,
                                        isSaving = isSaving,
                                        onNutrientSelectionChanged = { updatedPrefs ->
                                                scope.launch {
                                                        try {
                                                                isSaving = true
                                                                settingsViewModel
                                                                        .savePreferences(
                                                                                updatedPrefs
                                                                        )
                                                                currentPreferences = updatedPrefs
                                                        } catch (e: Exception) { e.rethrowIfCancellation(); AppLog.d("SpeciesPreferencesView", "Exception ignorée : ${e.message}") } finally {
                                                                isSaving = false
                                                        }
                                                }
                                        }
                                )
                        }

                        item {
                                // Informations sur la persistance
                                Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        backgroundColor = VetNutriColors.Primary.copy(alpha = 0.1f),
                                        elevation = 1.dp
                                ) {
                                        Column(modifier = Modifier.padding(16.dp)) {
                                                Row(
                                                        verticalAlignment =
                                                                Alignment.CenterVertically
                                                ) {
                                                        Icon(
                                                                imageVector =
                                                                        Icons.Default.CheckCircle,
                                                                contentDescription =
                                                                        LocalizationKeys.Preferences.PERSISTENCE_ACTIVE.translate(),
                                                                tint = VetNutriColors.Primary
                                                        )
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text(
                                                                text = LocalizationKeys.Preferences.AUTO_SAVE.translate(),
                                                                style =
                                                                        MaterialTheme.typography
                                                                                .subtitle2,
                                                                fontWeight = FontWeight.Bold,
                                                                color = VetNutriColors.Primary
                                                        )
                                                }
                                                Spacer(modifier = Modifier.height(8.dp))
                                                Text(
                                                        text =
                                                                (if (LocalModeEnLigne.current) "preferences.enLigne" else LocalizationKeys.Preferences.AUTO_SAVE_DESC).translate(),
                                                        style = MaterialTheme.typography.body2,
                                                        color = Color.Gray
                                                )
                                        }
                                }
                        }
                }
        }
}


@Composable
private fun NutrientCategoryCard(
        category: fr.vetbrain.vetnutri_mp.Enumer.MainNutrientEnum,
        currentPreferences: fr.vetbrain.vetnutri_mp.Data.PreferencesApplication?,
        species: fr.vetbrain.vetnutri_mp.Enumer.Espece,
        isSaving: Boolean,
        onNutrientSelectionChanged: (fr.vetbrain.vetnutri_mp.Data.PreferencesApplication) -> Unit
) {
        var expanded by remember { mutableStateOf(false) }
        val nutrients =
                fr.vetbrain.vetnutri_mp.Utils.NutrientUtils.getNutrientsForCategory(category)
        val speciesPrefs = currentPreferences?.getPreferencesEspece(species)

        Card(modifier = Modifier.fillMaxWidth(), backgroundColor = Color.White, elevation = 2.dp) {
                Column(modifier = Modifier.padding(16.dp)) {
                        // En-tête de la catégorie
                        Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                        ) {
                                Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription =
                                                fr.vetbrain.vetnutri_mp.Utils.NutrientUtils
                                                        .getCategoryDisplayName(category),
                                        tint = VetNutriColors.Primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                                text =
                                                        fr.vetbrain.vetnutri_mp.Utils.NutrientUtils
                                                                .getCategoryDisplayName(category),
                                                style = MaterialTheme.typography.h6,
                                                fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                                text =
                                                        fr.vetbrain.vetnutri_mp.Utils.NutrientUtils
                                                                .getCategoryDescription(category),
                                                style = MaterialTheme.typography.body2,
                                                color = Color.Gray
                                        )
                                }
                                IconButton(onClick = { expanded = !expanded }) {
                                        Icon(
                                                imageVector =
                                                        if (expanded) Icons.Default.ExpandLess
                                                        else Icons.Default.ExpandMore,
                                                contentDescription =
                                                        if (expanded) LocalizationKeys.General.REDUCE.translate() else LocalizationKeys.General.EXPAND.translate()
                                        )
                                }
                        }

                        // Contenu développable
                        if (expanded) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Divider()
                                Spacer(modifier = Modifier.height(12.dp))

                                // Affichage des nutriments
                                nutrients.forEach { nutrient ->
                                        val isSelected =
                                                speciesPrefs?.isNutrientSelected(
                                                        category.name,
                                                        nutrient.coef
                                                ) == true

                                        Row(
                                                modifier =
                                                        Modifier.fillMaxWidth()
                                                                .clickable(enabled = !isSaving) {
                                                                        currentPreferences?.let {
                                                                                prefs ->
                                                                                val currentSpeciesPrefs =
                                                                                        prefs.getPreferencesEspece(
                                                                                                species
                                                                                        )
                                                                                val updatedSpeciesPrefs =
                                                                                        if (isSelected
                                                                                        ) {
                                                                                                currentSpeciesPrefs
                                                                                                        .removeNutrient(
                                                                                                                category,
                                                                                                                nutrient.coef
                                                                                                        )
                                                                                        } else {
                                                                                                currentSpeciesPrefs
                                                                                                        .addNutrient(
                                                                                                                category,
                                                                                                                nutrient.coef
                                                                                                        )
                                                                                        }
                                                                                val updatedPrefs =
                                                                                        prefs.updatePreferencesEspece(
                                                                                                updatedSpeciesPrefs
                                                                                        )
                                                                                onNutrientSelectionChanged(
                                                                                        updatedPrefs
                                                                                )
                                                                        }
                                                                }
                                                                .padding(vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                        ) {
                                                Checkbox(
                                                        checked = isSelected,
                                                        onCheckedChange =
                                                                null, // Géré par le clickable du
                                                        // Row
                                                        enabled = !isSaving
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                                text = nutrient.displayName,
                                                                style =
                                                                        MaterialTheme.typography
                                                                                .body1,
                                                                color =
                                                                        if (isSaving) Color.Gray
                                                                        else Color.Black
                                                        )
                                                        Text(
                                                                text = LocalizationKeys.Preferences.UNIT_LABEL.translate(nutrient.unite),
                                                                style =
                                                                        MaterialTheme.typography
                                                                                .caption,
                                                                color = Color.Gray
                                                        )
                                                }
                                        }
                                }

                                // Résumé de sélection
                                val selectedCount =
                                        nutrients.count { nutrient ->
                                                speciesPrefs?.isNutrientSelected(
                                                        category.name,
                                                        nutrient.coef
                                                ) == true
                                        }

                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                        text =
                                                LocalizationKeys.Preferences.NUTRIENTS_SELECTED_FORMAT.translate(
                                                        selectedCount.toString(),
                                                        nutrients.size.toString()
                                                ),
                                        style = MaterialTheme.typography.caption,
                                        color = VetNutriColors.Primary,
                                        fontWeight = FontWeight.Medium
                                )
                        }
                }
        }
}
