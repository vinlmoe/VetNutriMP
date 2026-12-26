package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Contenu de Paramètres > Documents (modules pour Word, PowerPoint et LaTeX), fourni par `main.kt` sur ordinateur.
 * Null ailleurs : ces logiciels ne se relient qu'à l'application de bureau, et l'onglet n'est pas montré.
 */
val LocalOngletDocuments = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }
