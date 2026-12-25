package fr.vetbrain.vetnutri_mp.View.AnalNut

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ToggleOff
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors

/**
 * Bascule d'affichage d'une analyse : le mot et son interrupteur ne font qu'un, dans la mise en page
 * (ils passent à la ligne ensemble, le mot n'est jamais coupé) comme sous le doigt.
 *
 * @param action Ce que fera le clic, lu à la place du seul état.
 * @param tactile Téléphone : 48 dp de haut.
 */
@Composable
internal fun BasculeAffichage(
        libelle: String,
        action: String,
        active: Boolean,
        onBasculer: () -> Unit,
        tactile: Boolean,
        modifier: Modifier = Modifier,
        couleur: Color = VetNutriColors.Primary
) {
    Row(
            modifier = modifier
                    .clickable(role = Role.Button, onClick = onBasculer)
                    .heightIn(min = if (tactile) AppSizes.buttonHeight else 32.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingXSmall)
    ) {
        Text(
                text = libelle,
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                maxLines = 1,
                softWrap = false
        )
        Icon(
                imageVector = if (active) Icons.Filled.ToggleOn else Icons.Filled.ToggleOff,
                contentDescription = action,
                tint = if (active) couleur else MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                modifier = Modifier.size(24.dp)
        )
    }
}
