package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.IconButton
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import fr.vetbrain.vetnutri_mp.Compte.AnnonceSite
import fr.vetbrain.vetnutri_mp.Compte.NatureAnnonce
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.ViewModel.AnnoncesViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel
import kotlinx.coroutines.delay

/** Annonce sur une ligne, dans la langue de l'interface (texte brut : aucun lien, aucune mise en forme). */
internal fun texteAnnonce(annonce: AnnonceSite): String {
    val texte = annonce.texte(LocalizationManager.currentLocale)
    return if (annonce.kind == NatureAnnonce.MAINTENANCE) "${translate("annonce.nature.maintenance")} : $texte" else texte
}

/** En tête de l'application : annonces du site, puis organisations du compte bientôt effacées. */
@Composable
fun BandeauAnnonces(synchronisation: SynchronisationService) {
    val etat by synchronisation.etat.collectAsState()
    val viewModel = rememberViewModel(synchronisation, etat.sessionOuverte, etat.compte?.id) {
        AnnoncesViewModel({ synchronisation.annonces() }, { synchronisation.membres() })
    }
    LaunchedEffect(viewModel) {
        while (true) {
            viewModel.charger()
            delay(AnnoncesViewModel.PERIODE_MS)
        }
    }
    val ecran by viewModel.ecran.collectAsState()
    Column(Modifier.fillMaxWidth()) {
        ecran.annoncesVisibles.forEach { annonce ->
            LigneBandeau(texteAnnonce(annonce), annonce.kind == NatureAnnonce.MAINTENANCE) { viewModel.masquer(annonce) }
        }
        ecran.fermeturesVisibles.forEach { espace ->
            LigneBandeau(translate("membres.fermeture.bandeau", espace.name, dateHeureIsoLisible(espace.closingAt)), true) { viewModel.masquer(espace) }
        }
    }
}

@Composable
private fun LigneBandeau(texte: String, importante: Boolean, onMasquer: () -> Unit) {
    val fond = if (importante) VetNutriColors.Error else VetNutriColors.Primary
    Row(
            Modifier.fillMaxWidth().background(fond).padding(start = AppSizes.paddingMedium),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        Text(texte, color = Color.White, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        IconButton(onClick = onMasquer) { Icon(Icons.Filled.Close, contentDescription = translate("annonce.masquer"), tint = Color.White) }
    }
}
