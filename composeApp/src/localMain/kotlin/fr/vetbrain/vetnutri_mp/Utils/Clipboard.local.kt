package fr.vetbrain.vetnutri_mp.Utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString

@Composable
actual fun rememberCopierTexte(): (String) -> Unit {
    val pressePapiers = LocalClipboardManager.current
    return remember(pressePapiers) { { texte: String -> pressePapiers.setText(AnnotatedString(texte)) } }
}
