package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.Composable

/** iOS n'a pas de Retour du système : l'écran se quitte par son bouton Retour. */
@Composable
actual fun EcouterRetourSysteme(profondeur: Int, onRetour: () -> Unit) = Unit
