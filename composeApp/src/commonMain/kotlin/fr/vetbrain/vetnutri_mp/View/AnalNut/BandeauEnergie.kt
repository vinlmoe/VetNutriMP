package fr.vetbrain.vetnutri_mp.View.AnalNut

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.TextUtils
import kotlinx.coroutines.delay

/**
 * Tant que l'énergie est loin du besoin, les alertes sur les nutriments traduisent surtout la quantité :
 * le dire, et proposer de l'ajuster d'un geste ([onAjuster] null : ration non modifiable).
 */
@Composable
fun BandeauEnergie(pourcentageCouverture: Double, onAjuster: (() -> Unit)?, modifier: Modifier = Modifier) {
    Card(
            modifier = modifier.fillMaxWidth(),
            elevation = AppSizes.elevationSmall,
            backgroundColor = VetNutriColors.Secondary.copy(alpha = 0.12f).compositeOver(MaterialTheme.colors.surface)
    ) {
        Row(
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                    translate("rations.energieDAbord", TextUtils.formatDecimal(pourcentageCouverture, 0)),
                    style = MaterialTheme.typography.body2,
                    modifier = Modifier.weight(1f)
            )
            if (onAjuster != null) Button(
                    onClick = onAjuster,
                    colors = ButtonDefaults.buttonColors(
                            backgroundColor = VetNutriColors.Primary,
                            contentColor = VetNutriColors.OnPrimary
                    )
            ) { Text(translate("rations.ajusterEnergie")) }
        }
    }
}

/** Analyse sans référentiel : en cours de lecture si la consultation en cite un, sinon à choisir. */
@Composable
internal fun SansReferentiel(referenceCitee: String?) {
    var attente by remember(referenceCitee) { mutableStateOf(!referenceCitee.isNullOrBlank()) }
    // Référentiel cité mais introuvable (supprimé) : le message finit par remplacer l'attente
    LaunchedEffect(referenceCitee) {
        delay(5_000)
        attente = false
    }
    if (attente) CircularProgressIndicator(color = VetNutriColors.Primary)
    else Text(
            translate(LocalizationKeys.AnalNut.SELECT_REFERENCE_FOR_ANALYSIS),
            style = MaterialTheme.typography.body1,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
            modifier = Modifier.padding(AppSizes.paddingMedium)
    )
}
