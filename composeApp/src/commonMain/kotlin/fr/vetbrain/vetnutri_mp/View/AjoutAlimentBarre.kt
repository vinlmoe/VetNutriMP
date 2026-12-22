package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.TextUtils

/** Quantité lue dans un champ (virgule ou point) ; null : vide, illisible ou nulle. */
internal fun lireQuantite(texte: String): Double? = texte.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() }

/**
 * Bas de l'écran « Ajouter un aliment » : quantité à ajouter et où en est la ration (nombre d'aliments,
 * énergie, part du besoin), avec ce qu'elle deviendrait.
 */
@Composable
internal fun BarreAjoutAliment(
        aliment: AlimentEv,
        ration: Ration,
        reference: ReferenceEv?,
        besoin: Double?,
        equationRepository: EquationRepository?,
        onAjouter: (Double) -> Unit,
        onNouvelleRation: (Double) -> Unit,
        modifier: Modifier = Modifier
) {
    var texte by remember { mutableStateOf("100") }
    val quantite = lireQuantite(texte)
    val energieRation by produceState(0.0, ration, reference) {
        value = ration.getDensiteEnergetiqueMoyenne(reference, equationRepository) * ration.getQuantiteTotale()
    }
    // kcal par gramme de l'aliment choisi
    val densite by produceState(0.0, aliment, reference) {
        val seul = Ration(alimentMutableList = mutableListOf(AlimentRation(refAlimUnif = aliment.uuid, quantite = 1.0, aliment = aliment)))
        value = seul.getDensiteEnergetiqueMoyenne(reference, equationRepository)
    }

    fun etat(kcal: Double): String {
        val part = besoin?.takeIf { it > 0.0 }?.let { translate("addAliment.partDuBesoin", TextUtils.formatDecimal(kcal / it * 100, 0)) }
        return TextUtils.formatDecimal(kcal, 0) + " kcal" + (part?.let { ", $it" } ?: "")
    }

    Surface(modifier = modifier.fillMaxWidth(), elevation = 8.dp) {
        BoxWithConstraints(Modifier.padding(horizontal = AppSizes.paddingMedium, vertical = AppSizes.paddingSmall)) {
            val etroit = maxWidth < AppSizes.breakpointCompact
            val champ: @Composable () -> Unit = {
                OutlinedTextField(
                        value = texte,
                        onValueChange = { saisi -> if (saisi.all { it.isDigit() || it == '.' || it == ',' }) texte = saisi },
                        label = { Text(translate("addAliment.quantite")) },
                        isError = quantite == null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { quantite?.let(onAjouter) }),
                        modifier = Modifier.width(130.dp)
                )
            }
            val resume: @Composable (Modifier) -> Unit = { m ->
                Column(m) {
                    Text(aliment.nom.orEmpty(), style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                            translate("addAliment.etatRation", ration.alimentMutableList.size.toString(), etat(energieRation)),
                            style = MaterialTheme.typography.caption
                    )
                    if (quantite != null && densite > 0.0) Text(
                            translate("addAliment.apresAjout", etat(energieRation + densite * quantite)),
                            style = MaterialTheme.typography.caption,
                            color = VetNutriColors.Primary
                    )
                }
            }
            val boutons: @Composable RowScope.(Modifier) -> Unit = { m ->
                OutlinedButton(onClick = { quantite?.let(onNouvelleRation) }, enabled = quantite != null, modifier = m) {
                    Text(translate("addAliment.nouvelleRation"))
                }
                Button(
                        onClick = { quantite?.let(onAjouter) },
                        enabled = quantite != null,
                        modifier = m,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
                ) { Text(translate("addAliment.ajouterALaRation")) }
            }
            if (etroit) Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)) {
                    champ()
                    resume(Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) { boutons(Modifier.weight(1f)) }
            } else Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)
            ) {
                champ()
                resume(Modifier.weight(1f))
                boutons(Modifier)
            }
        }
    }
}
