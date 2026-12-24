package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Utils.LignesJournal

/** Journal d'un import : dernières lignes pendant l'import, éléments refusés ([erreursSeulement]) dans son résultat. */
@Composable
fun JournalImport(lignes: List<String>, erreursSeulement: Boolean = false) {
    val montrees = if (erreursSeulement) lignes.filter(LignesJournal::estErreur) else lignes.takeLast(10)
    if (montrees.isEmpty()) return
    Column(Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
        montrees.forEach { ligne ->
            Text(
                LignesJournal.texte(ligne),
                style = MaterialTheme.typography.body2,
                color = if (LignesJournal.estErreur(ligne)) MaterialTheme.colors.error else MaterialTheme.colors.onSurface
            )
        }
    }
}
