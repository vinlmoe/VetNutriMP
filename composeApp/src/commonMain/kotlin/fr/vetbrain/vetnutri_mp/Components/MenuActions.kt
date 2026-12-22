package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.ContentAlpha
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.LocalContentColor
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors

/** Une action rangée dans un menu « ⋮ » ; [danger] : suppression, en rouge. */
data class ActionMenu(
        val libelle: String,
        val icone: ImageVector,
        val action: () -> Unit,
        val active: Boolean = true,
        val danger: Boolean = false
)

/** Bouton « ⋮ » (cible de 48 dp) et son menu : actions secondaires, écrites en toutes lettres. */
@Composable
fun MenuActions(actions: List<ActionMenu>, modifier: Modifier = Modifier, description: String = translate("menu.autresActions")) {
    if (actions.isEmpty()) return
    var ouvert by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { ouvert = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = description, tint = VetNutriColors.Primary)
        }
        DropdownMenu(expanded = ouvert, onDismissRequest = { ouvert = false }) {
            actions.forEach { a ->
                DropdownMenuItem(
                        enabled = a.active,
                        onClick = {
                            ouvert = false
                            a.action()
                        }
                ) {
                    val couleur = (if (a.danger) VetNutriColors.Error else VetNutriColors.Primary)
                            .copy(alpha = if (a.active) 1f else ContentAlpha.disabled)
                    Icon(a.icone, contentDescription = null, tint = couleur, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(a.libelle, color = if (a.danger) couleur else LocalContentColor.current.copy(alpha = if (a.active) 1f else ContentAlpha.disabled))
                }
            }
        }
    }
}
