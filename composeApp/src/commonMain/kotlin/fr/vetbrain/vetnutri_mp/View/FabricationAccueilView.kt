package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Components.ActionMenu
import fr.vetbrain.vetnutri_mp.Components.MenuActions
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Data.ProcedeType
import fr.vetbrain.vetnutri_mp.Data.procedeType
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.dateHeureLisible
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationResumee

/** Que fabriquer : un type d'aliment pour commencer, ou une fabrication à rouvrir. */
@Composable
internal fun AccueilFabrication(viewModel: FabricationAlimentViewModel, onNavigateBack: () -> Unit, modifier: Modifier) {
    val fabrications by viewModel.fabrications.collectAsState()
    val ouverte by viewModel.ouverte.collectAsState()
    val modifiee by viewModel.modifiee.collectAsState()
    val courante by viewModel.fabricationCourante.collectAsState()
    var aSupprimer by remember { mutableStateOf<FabricationResumee?>(null) }
    // Ce qui remplacerait une saisie non enregistrée, en attente de confirmation
    var aConfirmer by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun remplacer(action: () -> Unit) {
        if (ouverte && modifiee) aConfirmer = action else action()
    }

    Column(modifier.fillMaxSize()) {
        TopBarSimple(title = translate("fabrication.titre"), onNavigateBack = onNavigateBack)
        MessagesFabrication(viewModel)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val colonnes = if (maxWidth >= AppSizes.breakpointWideScreen) 4 else if (maxWidth >= AppSizes.breakpointCompact) 2 else 1
            val marge = if (colonnes == 1) 8.dp else 16.dp
            ColonneDefilante(Modifier.fillMaxSize().padding(horizontal = marge)) {
                BandeauPedagogique()
                if (ouverte) {
                    TitreSection(translate("fabrication.accueil.enCours"))
                    LigneEnCours(courante?.nom ?: translate("fabrication.accueil.sansNom"), modifiee, courante == null) { viewModel.reprendre() }
                }
                TitreSection(translate("fabrication.accueil.question"), aide = translate("fabrication.accueil.aide"))
                ProcedeType.entries.chunked(colonnes).forEach { rangee ->
                    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        rangee.forEach { t -> CarteType(viewModel, t, colonnes == 1, Modifier.weight(1f).fillMaxHeight()) { remplacer { viewModel.commencer(t) } } }
                    }
                }
                Spacer(Modifier.height(6.dp))
                TitreSection(translate("fabrication.enregistrees"))
                if (fabrications.isNullOrEmpty()) Text(translate(if (fabrications == null) "fabrication.accueil.lecture" else "fabrication.aucuneEnregistree"), fontSize = 13.sp, color = couleurDiscrete())
                fabrications?.forEach { f ->
                    LigneFabricationEnregistree(f, onSupprimer = { aSupprimer = f }) {
                        if (f.uuid == courante?.uuid && !modifiee) viewModel.reprendre() else remplacer { viewModel.chargerFabrication(f.uuid) }
                    }
                }
            }
        }
    }

    aConfirmer?.let { action ->
        AlertDialog(
                onDismissRequest = { aConfirmer = null },
                title = { Text(translate("fabrication.accueil.remplacerTitre")) },
                text = { Text(translate("fabrication.accueil.remplacerTexte", courante?.nom ?: translate("fabrication.accueil.sansNom"))) },
                confirmButton = {
                    TextButton(onClick = {
                        aConfirmer = null
                        action()
                    }) { Text(translate("fabrication.accueil.abandonner"), color = MaterialTheme.colors.error) }
                },
                dismissButton = { TextButton(onClick = { aConfirmer = null }) { Text(translate("multiration.annuler")) } }
        )
    }
    aSupprimer?.let { f ->
        AlertDialog(
                onDismissRequest = { aSupprimer = null },
                title = { Text(translate("fabrication.supprimerTitre")) },
                text = { Text(translate("fabrication.supprimerTexte", f.nom)) },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.supprimerFabrication(f.uuid)
                        aSupprimer = null
                    }) { Text(translate("multiration.supprimer"), color = MaterialTheme.colors.error) }
                },
                dismissButton = { TextButton(onClick = { aSupprimer = null }) { Text(translate("multiration.annuler")) } }
        )
    }
}

/** Chaleur du produit étape par étape : la signature d'un procédé, lisible sans l'ouvrir. */
@Composable
private fun BandeChaleur(temperatures: List<Double>, modifier: Modifier) =
        Row(modifier.height(12.dp).clip(RoundedCornerShape(3.dp)), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            temperatures.forEach { Box(Modifier.weight(1f).fillMaxHeight().background(teinteChaleur(it))) }
        }

@Composable
private fun CarteType(viewModel: FabricationAlimentViewModel, type: ProcedeType, compact: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val procede = remember(type) { procedeType(type) }
    val temperatures = remember(type) { viewModel.temperaturesEtapes(procede) }
    Card(modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick), elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary.copy(alpha = 0.45f))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(translate("fabrication.procede.${type.name}"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = VetNutriColors.PrimaryVariant)
            BandeChaleur(temperatures, Modifier.fillMaxWidth())
            Text(translate("fabrication.accueil.auPlus", nombre(temperatures.maxOrNull() ?: 0.0, 0)), fontSize = 14.sp)
            if (!compact) Text(procede.etapes.joinToString(", ") { nomEtape(it).lowercase() }.replaceFirstChar { it.uppercase() }, fontSize = 12.sp, lineHeight = 17.sp, color = couleurDiscrete())
        }
    }
}

@Composable
private fun LigneEnCours(nom: String, modifiee: Boolean, nouvelle: Boolean, onReprendre: () -> Unit) {
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(nom, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (modifiee) Text(translate("fabrication.atelier.nonEnregistree"), fontSize = 12.sp, color = AmbreAvertissement)
                else if (nouvelle) Text(translate("fabrication.atelier.jamaisEnregistree"), fontSize = 12.sp, color = couleurDiscrete())
            }
            Button(onClick = onReprendre, colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)) {
                Text(translate("fabrication.accueil.reprendre"))
            }
        }
    }
}

@Composable
private fun LigneFabricationEnregistree(f: FabricationResumee, onSupprimer: () -> Unit, onOuvrir: () -> Unit) {
    Card(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onOuvrir), elevation = 0.dp, border = BorderStroke(1.dp, bordure)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp)) {
            BandeChaleur(f.temperatures, Modifier.width(72.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(f.nom, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                        listOfNotNull(
                                f.espece?.translateEnum(),
                                translate(if (f.nombreMatieres == 1) "fabrication.accueil.uneMatiere" else "fabrication.accueil.matieres", f.nombreMatieres.toString()),
                                dateHeureLisible(f.updatedAt)
                        ).joinToString(", "),
                        fontSize = 12.sp, color = couleurDiscrete()
                )
            }
            MenuActions(
                    listOf(ActionMenu(translate("multiration.supprimer"), Icons.Default.Delete, onSupprimer, danger = true)),
                    description = translate("fabrication.accueil.actions", f.nom)
            )
        }
    }
}
