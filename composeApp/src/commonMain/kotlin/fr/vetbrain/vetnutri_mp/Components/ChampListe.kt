package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Theme.AppIcons

/** Champ dont la valeur se choisit dans une liste : tout le champ l'ouvre, pas seulement sa flèche. */
@Composable
fun ChampListe(
        valeur: String,
        libelle: String,
        /** Ce que fait un appui (« Sélectionner une référence »), lu par les lecteurs d'écran. */
        action: String,
        onOuvrir: () -> Unit,
        modifier: Modifier = Modifier,
        onEffacer: (() -> Unit)? = null,
        actionEffacer: String? = null
) {
    Box(modifier) {
        OutlinedTextField(
                value = valeur,
                onValueChange = {},
                label = { Text(libelle) },
                readOnly = true,
                modifier = Modifier.fillMaxWidth().focusProperties { canFocus = false },
                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) }
        )
        Box(
                Modifier.matchParentSize()
                        .semantics { contentDescription = action }
                        .clickable(onClickLabel = action, role = Role.DropdownList, onClick = onOuvrir)
        )
        if (onEffacer != null) IconButton(
                onClick = onEffacer,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 44.dp)
        ) { Icon(AppIcons.Close, contentDescription = actionEffacer, tint = Color.Gray) }
    }
}
