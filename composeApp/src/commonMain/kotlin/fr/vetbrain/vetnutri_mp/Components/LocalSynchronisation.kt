package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.staticCompositionLocalOf
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService

/**
 * Synchronisation de l'application (`AppContainer.synchronisation`), fournie par `App.kt` aux
 * écrans qui en ont besoin (Paramètres, fiches du catalogue, rations) sans la faire passer par
 * chaque niveau de navigation. Null hors de l'application (aperçus, tests d'écran).
 */
val LocalSynchronisation = staticCompositionLocalOf<SynchronisationService?> { null }
