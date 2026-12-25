package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.Composable

/** Un ordinateur n'a pas de Retour du système ; Échap ne ferme que les dialogues et les menus. */
@Composable
actual fun EcouterRetourSysteme(profondeur: Int, onRetour: () -> Unit) = Unit
