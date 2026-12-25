package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Localization.pourcent
import fr.vetbrain.vetnutri_mp.Data.ActiviteEau
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.ResultatFabrication
import fr.vetbrain.vetnutri_mp.Data.VitesseConservation
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombreSignificatif

/** Durée et température de stockage au bout desquelles les minimums doivent encore être couverts. */
@Composable
internal fun ReglageConservation(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, revision: Int) {
    TitreSection(translate("fabrication.conservation.titre"))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChampMesure(translate("fabrication.conservation.mois"), p.conservation.mois, revision, Modifier.weight(1f),
                invalide = !p.conservation.mois.isFinite() || p.conservation.mois !in 0.0..120.0) { v ->
            viewModel.modifier { it.copy(conservation = it.conservation.copy(mois = v ?: Double.NaN)) }
        }
        ChampMesure(translate("fabrication.conservation.temperature"), p.conservation.temperature, revision, Modifier.weight(1f),
                invalide = !p.conservation.temperature.isFinite() || p.conservation.temperature !in -40.0..60.0) { v ->
            viewModel.modifier { it.copy(conservation = it.conservation.copy(temperature = v ?: Double.NaN)) }
        }
    }
    Aide(translate("fabrication.conservation.aide"))
}

/** Ce qui reste des vitamines à la fin du stockage, et l'activité de l'eau d'un produit sec. */
@Composable
internal fun CarteConservation(r: ResultatFabrication) {
    val c = r.configuration.conservation
    r.activiteEau?.let { a ->
        val sur = a.moyenne <= ActiviteEau.SEUIL_SUR
        CarteResultat(translate("fabrication.activiteEau.titre"), translate("fabrication.activiteEau.aide")) {
            LigneEtat(if (sur) Icons.Default.CheckCircle else Icons.Default.Warning,
                    translate("fabrication.activiteEau.valeur", nombre(a.moyenne, 2), nombre(a.minimum, 2), nombre(a.maximum, 2), nombre(r.humidite, 1)),
                    if (sur) VertConforme else AmbreAvertissement)
        }
    }
    if (!c.agit) return
    CarteResultat(translate("fabrication.conservation.resultat", nombre(c.mois, 1), nombre(c.temperature, 0)), translate("fabrication.conservation.resultatAide")) {
        r.teneurs.filter { VitesseConservation.pour(it.nutriment.label) != null && it.sansPerte > 0.0 }.sortedBy { it.retentionConservation }.forEach { t ->
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Row {
                    Text(nomNutriment(t.nutriment.label), fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(pourcent(nombre(t.retentionConservation * 100.0, 0)), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                BarreGrandeur(t.retentionConservation.toFloat())
                val unite = t.nutriment.ue.displayName
                Text(translate("fabrication.conservation.teneurs", nombreSignificatif(t.valeur) + " " + unite, nombreSignificatif(t.enFinDeConservation) + " " + unite),
                        fontSize = 11.sp, color = couleurDiscrete())
            }
        }
    }
}
