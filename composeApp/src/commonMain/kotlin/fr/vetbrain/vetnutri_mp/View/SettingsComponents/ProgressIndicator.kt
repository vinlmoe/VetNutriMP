package fr.vetbrain.vetnutri_mp.View.SettingsComponents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors

/**
 * Indicateur de progression pour les actions longues
 * @param isVisible Indique si l'indicateur doit être affiché
 * @param modifier Modificateur appliqué au composant
 */
@Composable
fun FullScreenProgressIndicator(isVisible: Boolean, modifier: Modifier = Modifier) {
    if (isVisible) {
        Box(
                modifier = modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center
        ) { CircularProgressIndicator(color = VetNutriColors.Primary) }
    }
}
