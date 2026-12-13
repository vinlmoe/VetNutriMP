package fr.vetbrain.vetnutri_mp.View.Components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier

/** Pas de caméra dans la version web : la vue se referme aussitôt. */
@Composable
actual fun QRCodeScannerView(onCodeScanned: (String) -> Unit, onClose: () -> Unit, modifier: Modifier) {
    LaunchedEffect(Unit) { onClose() }
}
