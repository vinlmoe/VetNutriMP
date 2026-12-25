package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.ContentAlpha
import androidx.compose.material.Icon
import androidx.compose.material.LocalContentColor
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors

/**
 * Écran sans contenu : ce qui manque ([titre]), ce que l'écran montrera ensuite ([explication]) et le
 * geste qui le remplit ([libelleAction]). Sans [onAction] (lecture seule, aucun résultat) : le texte seul.
 */
@Composable
fun EtatVide(
        titre: String,
        modifier: Modifier = Modifier,
        explication: String? = null,
        libelleAction: String? = null,
        onAction: (() -> Unit)? = null
) {
    Box(modifier.fillMaxSize().padding(AppSizes.paddingLarge), contentAlignment = Alignment.Center) {
        Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium),
                modifier = Modifier.widthIn(max = 420.dp)
        ) {
            val action = onAction?.takeIf { libelleAction != null }
            Text(titre, style = if (action == null) MaterialTheme.typography.body1 else MaterialTheme.typography.h6, textAlign = TextAlign.Center)
            explication?.let {
                Text(it, style = MaterialTheme.typography.body2, textAlign = TextAlign.Center, color = LocalContentColor.current.copy(alpha = ContentAlpha.medium))
            }
            if (action != null) {
                Button(
                        onClick = action,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary),
                        modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(AppIcons.Add, contentDescription = null)
                    Spacer(Modifier.width(AppSizes.paddingSmall))
                    Text(libelleAction.orEmpty())
                }
            }
        }
    }
}
