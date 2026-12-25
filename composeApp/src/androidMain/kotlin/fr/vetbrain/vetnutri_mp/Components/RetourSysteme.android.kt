package fr.vetbrain.vetnutri_mp.Components

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable

/** Touche ou geste Retour d'Android ; un dialogue ou un menu ouvert se ferme avant, dans sa propre fenêtre. */
@Composable
actual fun EcouterRetourSysteme(profondeur: Int, onRetour: () -> Unit) {
    BackHandler(enabled = profondeur > 0, onBack = onRetour)
}
