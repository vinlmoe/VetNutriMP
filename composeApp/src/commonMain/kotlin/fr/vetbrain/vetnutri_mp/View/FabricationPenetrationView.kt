package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.PuceFiltre
import fr.vetbrain.vetnutri_mp.Data.Calage
import fr.vetbrain.vetnutri_mp.Data.ComparaisonMesures
import fr.vetbrain.vetnutri_mp.Data.DIFFUSIVITE_HUMIDE
import fr.vetbrain.vetnutri_mp.Data.EtapeFabrication
import fr.vetbrain.vetnutri_mp.Data.FormeEmballage
import fr.vetbrain.vetnutri_mp.Data.MESURES_MINIMUM
import fr.vetbrain.vetnutri_mp.Data.TypeEtape
import fr.vetbrain.vetnutri_mp.Data.lireMesures
import fr.vetbrain.vetnutri_mp.Data.penetrationEmballage
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import kotlin.math.abs
import kotlin.math.ln
import kotlinx.coroutines.delay

// --- Inertie et retard d'une étape : d'après l'emballage, ou d'après des températures mesurées --------------

@Composable
internal fun OutilsPenetration(viewModel: FabricationAlimentViewModel, e: EtapeFabrication, cle: String) {
    var outil by remember(cle) { mutableStateOf<Int?>(null) }
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 0.dp) {
        OutlinedButton(onClick = { outil = 0 }) { Text(translate("fabrication.emballage.ouvrir"), fontSize = 12.sp) }
        OutlinedButton(onClick = { outil = 1 }) { Text(translate("fabrication.calage.ouvrir"), fontSize = 12.sp) }
    }
    when (outil) {
        0 -> DialogueEmballage(viewModel, e) { outil = null }
        1 -> DialogueCalage(viewModel, e) { outil = null }
    }
}

@Composable
private fun BoutonsReglage(actif: Boolean, onDismiss: () -> Unit, onAppliquer: () -> Unit) {
    TextButton(onClick = onDismiss) { Text(translate("multiration.annuler")) }
    Button(
            onClick = {
                onAppliquer()
                onDismiss()
            },
            enabled = actif,
            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
    ) { Text(translate("fabrication.reglage.appliquer")) }
}

@Composable
private fun DialogueEmballage(viewModel: FabricationAlimentViewModel, e: EtapeFabrication, onDismiss: () -> Unit) {
    val parametres by viewModel.parametres.collectAsState()
    val suivante = parametres.procede.etapes.let { l -> l.getOrNull(l.indexOfFirst { it.id == e.id } + 1) }?.takeIf { it.type == TypeEtape.REFROIDISSEMENT }
    var forme by remember { mutableStateOf(FormeEmballage.BOITE) }
    val dimensions = remember { mutableStateMapOf<Pair<FormeEmballage, Int>, Double>() }
    var diffusivite by remember { mutableStateOf(DIFFUSIVITE_HUMIDE * 1e7) }
    var aussiLaSuivante by remember { mutableStateOf(true) }
    val saisies = List(forme.dimensions) { dimensions[forme to it] ?: Double.NaN }
    val penetration = remember(forme, saisies, diffusivite) { penetrationEmballage(forme, saisies, diffusivite * 1e-7) }

    DialogueAdaptatif(
            titre = translate("fabrication.emballage.titre"),
            onDismiss = onDismiss,
            boutons = {
                BoutonsReglage(penetration != null, onDismiss) {
                    penetration?.let { viewModel.reglerPenetration(e.id, it, aussiLaSuivante && suivante != null) }
                }
            }
    ) {
        Aide(translate("fabrication.emballage.aide"))
        FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
            FormeEmballage.entries.forEach { f -> PuceFiltre(translate("fabrication.emballage.${f.name}"), forme == f, { forme = f }) }
        }
        repeat(forme.dimensions) { i ->
            val cle = forme to i
            ChampMesure(translate("fabrication.emballage.${forme.name}.$i"), dimensions[cle], cle, Modifier.fillMaxWidth()) { v -> dimensions[cle] = v ?: Double.NaN }
        }
        ChampMesure(translate("fabrication.emballage.diffusivite"), diffusivite, "diffusivite", Modifier.fillMaxWidth()) { v -> diffusivite = v ?: Double.NaN }
        Aide(translate("fabrication.emballage.diffusiviteAide"))
        if (penetration != null) {
            Text(translate("fabrication.reglage.valeurs", nombre(penetration.inertie, 1), nombre(penetration.retard, 2), nombre(penetration.inertie * ln(10.0), 1)),
                    fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (suivante != null) Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { aussiLaSuivante = !aussiLaSuivante }
            ) {
                Checkbox(checked = aussiLaSuivante, onCheckedChange = { aussiLaSuivante = it }, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
                Text(translate("fabrication.emballage.suivante", nomEtape(suivante)), fontSize = 13.sp)
            }
        }
        Bandeau(translate("fabrication.emballage.limite"), AmbreAvertissement, Icons.Default.Info)
    }
}

@Composable
private fun DialogueCalage(viewModel: FabricationAlimentViewModel, e: EtapeFabrication, onDismiss: () -> Unit) {
    val origine = remember { viewModel.parametres.value.procede }
    val dejaLa = origine.etapeMesures == e.id && origine.mesures.isNotEmpty()
    var texte by remember { mutableStateOf(if (dejaLa) origine.mesures.joinToString("\n") { "${nombre(it.temps, 3)} ; ${nombre(it.temperature, 2)}" } else "") }
    val lecture = remember(texte) { lireMesures(texte) }
    var calage by remember { mutableStateOf<Calage?>(null) }
    var calcule by remember { mutableStateOf(false) }
    LaunchedEffect(lecture) {
        calcule = false
        delay(300)
        calage = if (lecture.mesures.size >= MESURES_MINIMUM) viewModel.caler(e.id, lecture.mesures) else null
        calcule = true
    }

    DialogueAdaptatif(
            titre = translate("fabrication.calage.titre", nomEtape(e)),
            onDismiss = onDismiss,
            boutons = {
                if (dejaLa) TextButton(onClick = {
                    viewModel.retirerMesures()
                    onDismiss()
                }) { Text(translate("fabrication.calage.retirer"), color = MaterialTheme.colors.error) }
                BoutonsReglage(calcule && calage != null, onDismiss) { calage?.let { viewModel.appliquerCalage(it) } }
            }
    ) {
        Aide(translate("fabrication.calage.aide"))
        OutlinedTextField(
                value = texte,
                onValueChange = { texte = it },
                label = { Text(translate("fabrication.calage.saisie")) },
                placeholder = { Text("0 ; 30,3\n5 ; 45,5\n10 ; 76,8") },
                modifier = Modifier.fillMaxWidth().height(180.dp)
        )
        Text(translate("fabrication.calage.lues", lecture.mesures.size.toString()) +
                (if (lecture.lignesIgnorees > 0) " " + translate("fabrication.calage.ignorees", lecture.lignesIgnorees.toString()) else ""),
                fontSize = 12.sp, color = if (lecture.lignesIgnorees > 0) AmbreAvertissement else couleurDiscrete())
        val c = calage
        when {
            !calcule || lecture.mesures.isEmpty() -> Unit
            c == null -> LigneEtat(Icons.Default.Warning, translate("fabrication.calage.impossible", MESURES_MINIMUM.toString()), AmbreAvertissement)
            else -> ResultatCalage(c)
        }
    }
}

@Composable
private fun ResultatCalage(c: Calage) {
    c.etapesReglees.forEach { e ->
        Text(nomEtape(e) + " : " + translate("fabrication.reglage.valeurs", nombre(e.inertie, 1), nombre(e.retard, 2), nombre(e.inertie * ln(10.0), 1)),
                fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
    Text(resumeComparaison(c.comparaison), fontSize = 13.sp)
    c.entreeMesuree?.takeIf { abs(it - c.entreeCalculee) > 3.0 }?.let {
        LigneEtat(Icons.Default.Warning, translate("fabrication.calage.entree", nombre(it, 1), nombre(c.entreeCalculee, 1)), AmbreAvertissement)
    }
}

/** « Écart moyen de 0,6 °C ; F0 mesuré 11,3 min, calculé 12,3 min ». */
@Composable
internal fun resumeComparaison(c: ComparaisonMesures): String {
    val effet = if (c.pasteurisation) "P70" else "F0"
    return translate("fabrication.calage.ecart", nombre(c.ecart, 1)) +
            if (c.effetMesure < 0.05 && c.effetCalcule < 0.05) "" else " " + translate("fabrication.calage.effets", effet, nombre(c.effetMesure, 1), nombre(c.effetCalcule, 1))
}
