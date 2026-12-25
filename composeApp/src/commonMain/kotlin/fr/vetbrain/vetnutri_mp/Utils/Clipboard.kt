package fr.vetbrain.vetnutri_mp.Utils

import androidx.compose.runtime.Composable

/**
 * Copie du texte dans le presse-papiers multiplateforme
 * Pour Android, doit être appelé depuis un Composable
 */
@Composable
expect fun copyToClipboardComposable(text: String)

/**
 * Lecture du texte du presse-papiers multiplateforme
 * Pour Android, doit être appelé depuis un Composable
 */
@Composable
expect fun getClipboardTextComposable(): String?

/**
 * Copie depuis un clic : dans le navigateur, avec une seconde méthode quand l'accès direct au presse-papiers est refusé
 * (`LocalClipboardManager` y échouait sans le dire).
 */
@Composable
expect fun rememberCopierTexte(): (String) -> Unit
