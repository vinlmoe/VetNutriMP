package fr.vetbrain.vetnutri_mp.View.Components

import fr.vetbrain.vetnutri_mp.ViewModel.RecipeLibrary
import fr.vetbrain.vetnutri_mp.Components.AppAlertDialog
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.Utils.signalerEchecEnregistrement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import kotlinx.coroutines.launch

@Composable
fun RecipeDialog(
        library: RecipeLibrary,
        onApply: (Ration) -> Unit,
        onClose: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var recipes by remember { mutableStateOf<List<Ration>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var aSupprimer by remember { mutableStateOf<Ration?>(null) }

    suspend fun loadRecipesWithFoodDetails(): List<Ration> = library.loadRecipes()

    /** Modifie la bibliothèque puis relit la liste ; un échec est dit à l'utilisateur. */
    fun modifierLaListe(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
                recipes = loadRecipesWithFoodDetails()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerEchecEnregistrement(e)
            }
        }
    }

    LaunchedEffect(Unit) {
        isLoading = true
        try {
            recipes = loadRecipesWithFoodDetails()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            UserErrors.report(translate("recipe.error.load", e.messageLisible()), e)
        } finally {
            isLoading = false
        }
    }

    AppAlertDialog(
            onDismissRequest = onClose,
            title = { Text(translate(LocalizationKeys.Recipe.TITLE)) },
            text = {
                if (isLoading) {
                    CircularProgressIndicator()
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Bouton créer une recette avec icône
                        Row(
                                modifier =
                                        Modifier.fillMaxWidth()
                                                .clickable { showCreateDialog = true }
                                                .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = translate("recipe.createNew"),
                                    tint = VetNutriColors.Primary,
                                    modifier = Modifier.size(24.dp)
                            )
                            Text(
                                    text = translate("recipe.createNew"),
                                    color = VetNutriColors.Primary,
                                    style = MaterialTheme.typography.button
                            )
                        }

                        if (recipes.isEmpty()) {
                            Text(
                                    text = translate("auto.view.settingssections.recipeeditview.aucune_recette_trouvee"),
                                    style = MaterialTheme.typography.body2
                            )
                        }

                        LazyColumn(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            items(recipes) { r ->
                                Card(modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                                    Column(
                                            modifier = Modifier.fillMaxWidth().padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(text = r.name)
                                        r.espece?.takeIf { it.isNotBlank() }?.let { espece ->
                                            Text(
                                                    text = Espece.getFromString(espece)?.translateEnum() ?: espece,
                                                    style = MaterialTheme.typography.caption
                                            )
                                        }
                                        Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.End,
                                                verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            TextButton(onClick = { onApply(r) }) {
                                                Text(translate("recipe.action.apply"))
                                            }
                                            IconButton(onClick = { modifierLaListe { library.cloneRecipe(r.uuid) } }) {
                                                Icon(
                                                        imageVector = Icons.Default.ContentCopy,
                                                        contentDescription = translate(LocalizationKeys.Recipe.CONTENT_CLONE),
                                                        tint = VetNutriColors.Primary
                                                )
                                            }
                                            IconButton(onClick = { aSupprimer = r }) {
                                                Icon(
                                                        imageVector = Icons.Default.Delete,
                                                        contentDescription = translate(LocalizationKeys.Recipe.CONTENT_DELETE),
                                                        tint = VetNutriColors.Error
                                                )
                                            }
                                        }
                                        if (r.alimentMutableList.isNotEmpty()) {
                                            Divider()
                                            Column(
                                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                r.alimentMutableList.forEach { a ->
                                                    val nom =
                                                            a.aliment?.nom ?: translate("alimentItem.noNameLabel")
                                                    val q = a.quantite
                                                    val qStr =
                                                            (kotlin.math.round(q * 10.0) / 10.0)
                                                                    .toString()
                                                    Text(
                                                            translate(
                                                                    "recipe.foodLine",
                                                                    nom,
                                                                    qStr
                                                            ),
                                                            style = MaterialTheme.typography.caption
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onClose) { Text(translate(LocalizationKeys.AnalNut.CLOSE)) }
            }
    )

    aSupprimer?.let { recette ->
        ConfirmDialog(
                title = translate(LocalizationKeys.Recipe.CONTENT_DELETE),
                message = translate("auto.view.settingssections.recipeeditview.etes_vous_sur_de_vouloir_supprimer_la_recette_arg", recette.name),
                confirmText = translate(LocalizationKeys.General.DELETE),
                isDestructive = true,
                onConfirm = {
                    aSupprimer = null
                    modifierLaListe { library.deleteRecipe(recette.uuid) }
                },
                onDismiss = { aSupprimer = null }
        )
    }

    if (showCreateDialog) {
        AlertDialog(
                onDismissRequest = { showCreateDialog = false },
                title = { Text(translate("recipe.createNew")) },
                text = {
                    OutlinedTextField(
                            singleLine = true,
                            value = newName,
                            onValueChange = { newName = it },
                            label = { Text(translate(LocalizationKeys.Recipe.NAME_LABEL)) }
                    )
                },
                confirmButton = {
                    Button(
                            enabled = newName.isNotBlank(),
                            onClick = {
                                val nom = newName
                                newName = ""
                                showCreateDialog = false
                                modifierLaListe { library.createRecipe(nom) }
                            }
                    ) { Text(translate(LocalizationKeys.General.CREATE)) }
                },
                dismissButton = {
                    OutlinedButton(onClick = { showCreateDialog = false }) {
                        Text(translate(LocalizationKeys.General.CANCEL))
                    }
                }
        )
    }
}
