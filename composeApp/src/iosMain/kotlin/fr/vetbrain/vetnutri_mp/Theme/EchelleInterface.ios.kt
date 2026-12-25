package fr.vetbrain.vetnutri_mp.Theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

@Composable
internal actual fun densiteDuSysteme(): Density = LocalDensity.current
