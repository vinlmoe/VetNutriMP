package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.TexteReference
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.BiblioRefViewModel
import kotlinx.coroutines.launch
import fr.vetbrain.vetnutri_mp.Utils.Recherche

/** Vue pour afficher et gérer la liste des références bibliographiques */
@Composable
fun BiblioRefListView(
        viewModel: BiblioRefViewModel,
        onEditBiblioRef: (String) -> Unit = {}, // UUID de la référence à éditer
        onCreateBiblioRef: () -> Unit = {},
        modifier: Modifier = Modifier
) {
    val biblioRefs by viewModel.allBiblioRefs.collectAsState()
    val searchQuery = remember { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()

    // État pour la référence à supprimer
    var refToDelete by remember { mutableStateOf<BiblioRef?>(null) }
    // Compte associé : pas de suppression d'une fiche partagée ou de groupe
    val gardeSuppression = rememberGardeSuppressionCatalogue()

    // Relue à chaque affichage de la vue
    LaunchedEffect(Unit) { viewModel.refreshBiblioRefs() }

    // Filtrage des références en fonction de la recherche
    val filteredRefs =
            remember(biblioRefs, searchQuery.value) {
                if (searchQuery.value.isBlank()) {
                    biblioRefs
                } else {
                    biblioRefs.filter { biblioRef ->
                        Recherche.correspond(
                                searchQuery.value,
                                biblioRef.firstAuthor,
                                biblioRef.year.toString(),
                                biblioRef.completeRef,
                                biblioRef.comments
                        )
                    }
                }
            }

    // « Référence ajoutée », « supprimée », ou l'échec
    val message by viewModel.operationMessage.collectAsState()
    val scaffoldState = rememberScaffoldState()
    LaunchedEffect(message) {
        message?.let {
            scaffoldState.snackbarHostState.showSnackbar(it)
            viewModel.clearOperationMessage()
        }
    }

    Scaffold(
            scaffoldState = scaffoldState,
            floatingActionButton = {
                FloatingActionButton(
                        onClick = onCreateBiblioRef,
                        backgroundColor = VetNutriColors.Primary
                ) {
                    Icon(
                            imageVector = AppIcons.Add,
                            contentDescription = translate("food_edit.biblio.add_button"),
                            tint = VetNutriColors.OnPrimary
                    )
                }
            }
    ) { paddingValues ->
        Column(
                modifier =
                        Modifier.fillMaxSize()
                                .padding(paddingValues)
                                .padding(AppSizes.paddingMedium)
        ) {
            // Barre de recherche
            OutlinedTextField(
                    singleLine = true,
                    value = searchQuery.value,
                    onValueChange = { searchQuery.value = it },
                    label = { Text(translate("biblioRef.list.searchLabel")) },
                    leadingIcon = {
                        Icon(imageVector = AppIcons.Search, contentDescription = translate("general.search"))
                    },
                    trailingIcon = {
                        if (searchQuery.value.isNotEmpty()) {
                            IconButton(onClick = { searchQuery.value = "" }) {
                                Icon(imageVector = AppIcons.Close, contentDescription = translate("animalList.clearSearch"))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors =
                            TextFieldDefaults.outlinedTextFieldColors(
                                    focusedBorderColor = VetNutriColors.Primary,
                                    unfocusedBorderColor = Color.Gray
                            )
            )

            Spacer(modifier = Modifier.height(AppSizes.paddingMedium))

            // Affichage des résultats
            if (filteredRefs.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                            text =
                                    if (searchQuery.value.isBlank())
                                            translate("biblioRef.list.empty")
                                    else translate("biblioRef.list.noSearchResults"),
                            style = MaterialTheme.typography.h6
                    )
                }
            } else {
                Text(
                        text = translate("biblioRef.list.countTitleFormat", filteredRefs.size.toString()),
                        style = MaterialTheme.typography.h6
                )

                Spacer(modifier = Modifier.height(AppSizes.paddingSmall))

                LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.cardSpacing)
                ) {
                    items(filteredRefs, key = { it.uuid }) { biblioRef ->
                        BiblioRefCard(
                                biblioRef = biblioRef,
                                onDelete = { refToDelete = biblioRef },
                                onEdit = { onEditBiblioRef(biblioRef.uuid) },
                                onDuplicate = {
                                    coroutineScope.launch {
                                        // Utiliser la méthode de duplication du ViewModel qui gère tout correctement
                                        viewModel.saveBiblioRefDuplicated(biblioRef)
                                    }
                                }
                        )
                    }
                }
            }
        }

        // Dialogue de confirmation de suppression
        refToDelete?.let { biblioRef ->
            ConfirmDialog(
                    title = translate("settings.clearConfirmation.title"),
                    message =
                            translate(
                                    "biblioRef.list.deleteConfirmMessageFormat",
                                    biblioRef.firstAuthor,
                                    biblioRef.year.toString()
                            ),
                    onConfirm = {
                        gardeSuppression("BIBLIO_REFS", biblioRef.uuid) {
                            coroutineScope.launch { viewModel.deleteBiblioRef(biblioRef) }
                        }
                        refToDelete = null
                    },
                    onDismiss = { refToDelete = null }
            )
        }
    }
}

/** Carte affichant une référence bibliographique dans la liste */
@Composable
private fun BiblioRefCard(
        biblioRef: BiblioRef,
        onDelete: () -> Unit,
        onEdit: () -> Unit,
        onDuplicate: () -> Unit,
        modifier: Modifier = Modifier
) {
    Card(
            modifier = modifier.fillMaxWidth().clickable { onEdit() },
            elevation = AppSizes.cardElevationNormal
    ) {
        Column(
                modifier = Modifier.padding(AppSizes.paddingMedium),
                verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
        ) {
            Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                            text = "${biblioRef.firstAuthor}, ${biblioRef.year}",
                            style = MaterialTheme.typography.subtitle1
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    TexteReference(biblioRef, style = MaterialTheme.typography.body2)

                    if (biblioRef.comments.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                                text = translate("biblioRef.card.commentPrefixFormat", biblioRef.comments),
                                style = MaterialTheme.typography.caption
                        )
                    }
                }

                // Boutons d'action
                Row {
                    IconButton(onClick = onEdit) {
                        Icon(
                                imageVector = AppIcons.Edit,
                                contentDescription = translate("ration.editAction"),
                                tint = VetNutriColors.Primary
                        )
                    }

                    IconButton(onClick = onDuplicate) {
                        Icon(
                                imageVector = AppIcons.ContentCopy,
                                contentDescription = translate("ration.duplicateAction"),
                                tint = VetNutriColors.Primary
                        )
                    }

                    IconButton(onClick = onDelete) {
                        Icon(
                                imageVector = AppIcons.Delete,
                                contentDescription = translate("general.delete"),
                                tint = VetNutriColors.Error
                        )
                    }
                }
            }
        }
    }
}
