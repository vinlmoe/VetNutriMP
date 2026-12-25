package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import fr.vetbrain.vetnutri_mp.Data.Labelable
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.isIosPlatform
import org.jetbrains.compose.ui.tooling.preview.Preview

/** Composant de liste déroulante personnalisée pour sélectionner parmi des éléments Labelable */
@Preview
@Composable
fun ComboBox(
        items: List<Labelable>,
        init: Labelable?,
        modifier: Modifier = Modifier,
        label: String = "",
        onItemSelected: (String) -> Unit,
        itemLabelProvider: (Labelable) -> String = { it.translateEnum() }
) {
        var expanded by remember { mutableStateOf(false) }
        var selectedText by remember {
                mutableStateOf(init?.let { itemLabelProvider(it) }.orEmpty())
        }

        Box(modifier = modifier) {
                ChampListe(
                        valeur = selectedText,
                        libelle = label.translate(),
                        action = label.translate(),
                        onOuvrir = { expanded = true },
                        modifier = Modifier.fillMaxWidth()
                )

                DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = {
                                if (!isIosPlatform) {
                                        expanded = false
                                }
                        }
                ) {
                        items.forEach { item ->
                                DropdownMenuItem(
                                        content = { Text(itemLabelProvider(item)) },
                                        onClick = {
                                                selectedText = itemLabelProvider(item)
                                                expanded = false
                                                onItemSelected(item.label ?: "null")
                                        }
                                )
                        }
                }
        }
}
