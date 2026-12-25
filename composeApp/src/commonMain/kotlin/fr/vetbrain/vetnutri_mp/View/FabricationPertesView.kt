package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Localization.pourcent
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.PuceFiltre
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Data.CinetiqueNutriment
import fr.vetbrain.vetnutri_mp.Data.FiabiliteCinetique
import fr.vetbrain.vetnutri_mp.Data.ModePerte
import fr.vetbrain.vetnutri_mp.Data.ProfilThermique
import fr.vetbrain.vetnutri_mp.Data.ResultatFabrication
import fr.vetbrain.vetnutri_mp.Data.TeneurProduit
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombreSignificatif
import kotlin.math.round

// --- Réglage de la perte d'un nutriment, commun aux réglages et aux résultats ---------------------------

/** « D 165 min à 121,1 °C, z 26 °C · extrusion −15 % · publiée », ou la perte saisie. */
@Composable
internal fun resumePerte(c: CinetiqueNutriment): String = when {
    c.mode == ModePerte.TOTALE -> listOf(translate("fabrication.parametre.PERTE.valeur", nombre(c.perteTotale ?: Double.NaN, 1)))
    else -> listOfNotNull(
            if (c.perteSaisie) translate("fabrication.parametre.PERTE.etapes") else null,
            c.dReference?.let { translate("fabrication.dResume", nombre(it, 1), nombre(c.temperatureReference, 1), nombre(c.z, 1)) },
            if (c.perteExtrusion > 0.0) translate("fabrication.extrusionResume", nombre(c.perteExtrusion, 0)) else null,
            if (c.pertePressage > 0.0) translate("fabrication.pressageResume", nombre(c.pertePressage, 0)) else null,
            if (!c.agit) translate("fabrication.sansPerte") else null
    )
}.plus(translate("fabrication.fiabilite.${c.fiabilite.name}")).joinToString(" · ")

/** La même cinétique, sa perte totale saisie d'abord égale à celle du calcul (vide sans procédé calculable). */
private fun enPerteTotale(c: CinetiqueNutriment, profil: ProfilThermique?): CinetiqueNutriment = c.copy(
        mode = ModePerte.TOTALE,
        perteTotale = c.perteTotale ?: profil?.let { round(CinetiqueNutriment.perteCumulee(c.calculee().copy(active = true).retentions(it)) * 10.0) / 10.0 }
)

/** Perte calculée, perte totale mesurée, ou pertes mesurées étape par étape. */
@Composable
internal fun EditeurPerte(
        c: CinetiqueNutriment,
        /** null tant que le procédé est incomplet. */
        profil: ProfilThermique?,
        bibliographie: List<BiblioRef>,
        cle: String,
        onModifier: ((CinetiqueNutriment) -> CinetiqueNutriment) -> Unit
) {
    val calculees = remember(c, profil) { profil?.let { c.calculee().copy(active = true).retentions(it) } }
    val utilisees = remember(c, profil) { profil?.let { c.copy(active = true).retentions(it) } }

    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        ModePerte.entries.forEach { m ->
            PuceFiltre(translate("fabrication.modePerte.${m.name}"), c.mode == m, {
                onModifier { if (m == ModePerte.TOTALE) enPerteTotale(it, profil) else it.copy(mode = m) }
            })
        }
    }
    Aide(translate("fabrication.modePerte.${c.mode.name}.aide"))
    when (c.mode) {
        ModePerte.TOTALE -> ChampMesure(translate("fabrication.perteTotale"), c.perteTotale, "$cle-totale", Modifier.fillMaxWidth(), invalide = !c.valable) { v ->
            onModifier { it.copy(perteTotale = v) }
        }
        ModePerte.PAR_ETAPE -> if (profil == null || calculees == null) Text(translate("fabrication.erreur.etapeInvalide"), fontSize = 12.sp, color = MaterialTheme.colors.error)
        else profil.etapes.forEachIndexed { i, etape ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("${i + 1}. ${nomEtape(etape)}", fontSize = 13.sp)
                    Text(translate("fabrication.perteCalculee", nombre((1.0 - calculees[i]) * 100.0, 1)), fontSize = 11.sp, color = couleurDiscrete())
                }
                val saisie = c.pertesEtapes[etape.id]
                ChampMesure(translate("fabrication.pertePourcent"), saisie, "$cle-${etape.id}", Modifier.width(120.dp), facultatif = true,
                        invalide = saisie != null && saisie !in 0.0..100.0) { v ->
                    onModifier { x -> x.copy(pertesEtapes = if (v == null) x.pertesEtapes - etape.id else x.pertesEtapes + (etape.id to v)) }
                }
            }
        }
        ModePerte.CALCULEE -> Unit
    }
    // Des constantes illisibles empêchent aussi le calcul des étapes non saisies : elles restent corrigeables
    if (c.mode == ModePerte.CALCULEE || (c.mode == ModePerte.PAR_ETAPE && !c.constantesValables)) ChampsConstantes(c, cle, onModifier)
    if (c.valable && calculees != null && utilisees != null) Text(
            translate("fabrication.perteBilan", nombre(CinetiqueNutriment.perteCumulee(utilisees), 1)) +
                    if (c.perteSaisie && c.constantesValables) " " + translate("fabrication.perteBilanCalcul", nombre(CinetiqueNutriment.perteCumulee(calculees), 1)) else "",
            fontSize = 13.sp, fontWeight = FontWeight.Bold
    )
    if (c.mode == ModePerte.CALCULEE && c.fiabilite != FiabiliteCinetique.SAISIE) Aide(translate("fabrication.fiabilite.${c.fiabilite.name}.aide"))
    OrigineConstantes(c, bibliographie, cle, onModifier)
}

@Composable
private fun ChampsConstantes(c: CinetiqueNutriment, cle: String, onModifier: ((CinetiqueNutriment) -> CinetiqueNutriment) -> Unit) {
    val invalide = !c.constantesValables
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChampMesure(translate("fabrication.d"), c.dReference, cle, Modifier.weight(1f), facultatif = true, invalide = invalide) { v ->
            onModifier { it.copy(dReference = v) }
        }
        ChampMesure(translate("fabrication.tRef"), c.temperatureReference, cle, Modifier.weight(1f)) { v ->
            onModifier { it.copy(temperatureReference = v ?: Double.NaN) }
        }
        ChampMesure(translate("fabrication.z"), c.z, cle, Modifier.weight(1f), invalide = invalide) { v -> onModifier { it.copy(z = v ?: Double.NaN) } }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChampMesure(translate("fabrication.perteExtrusion"), c.perteExtrusion, cle, Modifier.weight(1f), invalide = invalide) { v ->
            onModifier { it.copy(perteExtrusion = v ?: Double.NaN) }
        }
        ChampMesure(translate("fabrication.pertePressage"), c.pertePressage, cle, Modifier.weight(1f), invalide = invalide) { v ->
            onModifier { it.copy(pertePressage = v ?: Double.NaN) }
        }
    }
    Aide(translate("fabrication.dAide"))
}

/** Réglage de la perte d'un nutriment depuis les résultats ; rien ne change avant « Appliquer ». */
@Composable
private fun DialogueModifierPerte(viewModel: FabricationAlimentViewModel, nutriment: String, onDismiss: () -> Unit) {
    val profil by viewModel.profil.collectAsState()
    val bibliographie by viewModel.bibliographie.collectAsState()
    val origine = remember(nutriment) { viewModel.cinetiqueDe(nutriment) }
    // Une perte encore calculée s'ouvre sur la saisie de sa valeur : c'est ce que le crayon demande
    val ouverture = remember(nutriment) { if (origine.mode == ModePerte.CALCULEE) enPerteTotale(origine, profil) else origine }
    var saisie by remember(nutriment) { mutableStateOf(ouverture) }
    DialogueAdaptatif(
            titre = translate("fabrication.modifierPerteTitre", nomNutriment(nutriment)),
            onDismiss = onDismiss,
            boutons = {
                TextButton(onClick = onDismiss) { Text(translate("multiration.annuler")) }
                Button(
                        onClick = {
                            viewModel.appliquerPerte(saisie)
                            onDismiss()
                        },
                        enabled = saisie.valable && saisie != ouverture && saisie != origine,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
                ) { Text(translate("fabrication.appliquerPerte")) }
            }
    ) {
        EditeurPerte(saisie, profil, bibliographie, nutriment) { transformation -> saisie = transformation(saisie) }
    }
}

// --- Résultats : nutriments après fabrication -----------------------------------------------------------

@Composable
internal fun OngletPertes(viewModel: FabricationAlimentViewModel, r: ResultatFabrication) {
    var toutes by remember { mutableStateOf(false) }
    var ouvert by remember { mutableStateOf<String?>(null) }
    var modifie by remember { mutableStateOf<String?>(null) }
    val detruits = r.teneurs.filter { it.retention < 1.0 - 1e-6 }.sortedBy { it.retention }
    val autres = r.teneurs.filter { it.retention >= 1.0 - 1e-6 }.sortedBy { nomNutriment(it.nutriment.label) }
    val saisies = remember(r) { r.configuration.cinetiques.filter { it.agit && it.perteSaisie }.map { it.nutriment }.toSet() }

    CarteResultat(translate("fabrication.pertesResultat.titre"), translate("fabrication.pertesResultat.aide")) {
        FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
            PuceFiltre(translate("fabrication.pertesResultat.detruits", detruits.size.toString()), !toutes, { toutes = false })
            PuceFiltre(translate("fabrication.pertesResultat.tous", r.teneurs.size.toString()), toutes, { toutes = true })
        }
        if (detruits.isEmpty() && !toutes) Text(translate("fabrication.pertesResultat.aucune"), fontSize = 12.sp, color = couleurDiscrete())
        (if (toutes) detruits + autres else detruits).forEach { t ->
            val label = t.nutriment.label
            LigneTeneur(r, t, label in saisies, ouvert == label,
                    onModifier = if (CinetiqueNutriment.perteModifiable(t.nutriment)) ({ modifie = label }) else null
            ) { ouvert = if (ouvert == label) null else label }
        }
    }
    modifie?.let { DialogueModifierPerte(viewModel, it) { modifie = null } }
}

@Composable
private fun LigneTeneur(r: ResultatFabrication, t: TeneurProduit, perteSaisie: Boolean, ouverte: Boolean, onModifier: (() -> Unit)?, onBasculer: () -> Unit) {
    val unite = t.nutriment.ue.displayName
    val detruit = t.retention < 1.0 - 1e-6
    val nom = nomNutriment(t.nutriment.label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clip(RoundedCornerShape(4.dp)).clickable(enabled = detruit, onClick = onBasculer).padding(vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(nom, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (detruit) {
                    Text(translate("fabrication.conserve", nombre(t.retention * 100.0, if (t.retention > 0.99) 1 else 0)), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Icon(if (ouverte) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
            if (detruit) BarreGrandeur(t.retention.toFloat())
            Text(
                    (if (detruit) translate("fabrication.avantApres", nombreSignificatif(t.sansPerte), nombreSignificatif(t.valeur), unite)
                    else translate("fabrication.pour100g", nombreSignificatif(t.valeur), unite)) +
                            (if (r.energie > 0.0) " · " + translate("fabrication.pour1000kcal", nombreSignificatif(t.valeur / r.energie * 1000.0), unite) else "") +
                            (if (perteSaisie) " · " + translate("fabrication.parametre.PERTE").lowercase() else ""),
                    fontSize = 11.sp, color = couleurDiscrete()
            )
            if (t.partielle) Text(translate("fabrication.partInconnue", nombreSignificatif(t.partInconnue)), fontSize = 11.sp, color = AmbreAvertissement)
            if (ouverte) {
                Column(Modifier.padding(start = 12.dp, top = 4.dp)) {
                    t.pertesParEtape.forEachIndexed { i, perte ->
                        if (perte >= 0.05) Row {
                            Text("${i + 1}. ${nomEtape(r.configuration.procede.etapes[i])}", fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text("−" + pourcent(nombre(perte, 1)), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        if (onModifier != null) IconButton(onClick = onModifier) {
            Icon(Icons.Default.Edit, contentDescription = translate("fabrication.modifierPerteTitre", nom), tint = VetNutriColors.Primary, modifier = Modifier.size(18.dp))
        } else Spacer(Modifier.width(48.dp))
    }
}
