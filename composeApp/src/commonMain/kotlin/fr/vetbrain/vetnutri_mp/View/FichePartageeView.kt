package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Administration.FichesPartagees
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Data.CelluleRevue
import fr.vetbrain.vetnutri_mp.Data.DecisionCellule
import fr.vetbrain.vetnutri_mp.EnLigne.CodecsEnLigne
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.View.SettingsSections.libelleTable
import fr.vetbrain.vetnutri_mp.ViewModel.AdministrationSiteViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EcranAdministration
import fr.vetbrain.vetnutri_mp.ViewModel.FicheOuverte
import kotlinx.serialization.json.JsonElement

/** Recherche d'une fiche de la base partagée, pour la corriger ou la retirer sans passer par une proposition. */
@Composable
internal fun CarteFichesPartagees(resultat: FichesPartagees, ecran: EcranAdministration, viewModel: AdministrationSiteViewModel) {
    var texte by remember { mutableStateOf(ecran.texteFiches) }
    val libre = !ecran.chargement
    CarteAdmin(translate("admin.fiches.titre"), translate("admin.fiches.aide")) {
        FiltreStatut(EcranAdministration.TABLES_FICHES, ecran.tableFiches, "sync.table") { viewModel.chercherFiches(it, texte) }
        OutlinedTextField(
                value = texte, onValueChange = { texte = it.take(200) }, singleLine = true,
                label = { Text(translate("admin.fiches.chercher")) },
                trailingIcon = {
                    IconButton(onClick = { viewModel.chercherFiches(ecran.tableFiches, texte) }, enabled = libre) {
                        Icon(Icons.Default.Search, contentDescription = translate("admin.fiches.lancer"), tint = VetNutriColors.Primary)
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.chercherFiches(ecran.tableFiches, texte) }),
                modifier = Modifier.fillMaxWidth()
        )
        if (resultat.fiches.isEmpty() && libre) {
            Text(translate("admin.fiches.aucune"), color = discretAdmin(), style = MaterialTheme.typography.body2)
        }
        resultat.fiches.forEach { fiche ->
            Divider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(fiche.label, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
                    Text(
                            listOfNotNull(
                                    fiche.detail, translate("admin.fiches.version", fiche.version.toString()),
                                    translate("admin.fiches.enAttente").takeIf { fiche.pending }
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.caption, color = if (fiche.pending) VetNutriColors.Primary else discretAdmin()
                    )
                }
                TextButton(onClick = { viewModel.ouvrirFiche(fiche) }, enabled = libre) { Text(translate("admin.propositions.ouvrir")) }
            }
        }
        if (resultat.more) Text(translate("admin.fiches.plus"), style = MaterialTheme.typography.caption, color = discretAdmin())
    }
}

/** Valeur saisie au type de la colonne ; null si elle ne convient pas. */
private fun valeurDeColonne(cellule: CelluleRevue, saisie: String): JsonElement? {
    val colonne = cellule.colonne ?: return null
    return CodecsEnLigne.de(cellule.table).saisie(colonne, saisie)
}

/**
 * Fiche de la base partagée en pleine page : chaque valeur se corrige au crayon ; les
 * corrections forment une nouvelle version, publiée avec les autres changements en attente.
 */
@Composable
internal fun FichePartageeView(fiche: FicheOuverte, ecran: EcranAdministration, viewModel: AdministrationSiteViewModel) {
    val libre = !ecran.chargement
    val modifiable = libre && !fiche.enAttente
    var recherche by remember(fiche.resume.rowId) { mutableStateOf("") }
    var abandonner by remember(fiche.resume.rowId) { mutableStateOf(false) }
    var retirer by remember(fiche.resume.rowId) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopBarSimple(title = fiche.resume.label, onNavigateBack = { if (fiche.modifiee) abandonner = true else viewModel.fermerFiche() }) {
            if (ecran.chargement) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = VetNutriColors.Primary)
        }
        LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = AppSizes.paddingMedium),
                verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    MessagesAdmin(ecran) { viewModel.effacerMessage() }
                    Text(
                            libelleTable(fiche.resume.table) + " · " + translate("admin.fiches.version", fiche.resume.version.toString()),
                            style = MaterialTheme.typography.caption, color = discretAdmin()
                    )
                    Text(
                            translate(if (fiche.enAttente) "admin.fiches.verrouillee" else "admin.fiches.edition.aide"),
                            style = MaterialTheme.typography.body2,
                            color = if (fiche.enAttente) VetNutriColors.Error else MaterialTheme.colors.onSurface
                    )
                    OutlinedTextField(
                            value = recherche, onValueChange = { recherche = it.take(200) }, singleLine = true,
                            label = { Text(translate("admin.fiches.champ")) }, modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            fiche.revue.parTable.forEach { (table, cellules) ->
                val montrees = cellules.filter { Recherche.correspond(recherche, nomCellule(fiche.resume.table, it), valeurLisible(it.apres), libelleTable(table)) }
                if (montrees.isEmpty()) return@forEach
                item(key = "table-$table") { EnTeteTable(table, cellules, "admin.fiches.actuelle", "admin.fiches.nouvelle") }
                items(montrees, key = { it.index }) { cellule ->
                    LigneCellule(
                            fiche.resume.table, cellule, fiche.decisions[cellule.index] ?: DecisionCellule(), modifiable,
                            onRetenir = {}, onRetoucher = { viewModel.corrigerFiche(cellule, it) }, lireSaisie = { valeurDeColonne(cellule, it) }
                    )
                }
            }
        }
        if (!fiche.enAttente) {
            Surface(elevation = 6.dp) {
                FlowRow(Modifier.fillMaxWidth().padding(AppSizes.paddingSmall), mainAxisSpacing = AppSizes.paddingSmall, crossAxisSpacing = 4.dp) {
                    OutlinedButton(
                            onClick = { retirer = true }, enabled = libre,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
                    ) { Text(translate("admin.fiches.retirer")) }
                    Button(
                            onClick = { viewModel.enregistrerFiche() }, enabled = libre && fiche.modifiee,
                            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                    ) { Text(translate("admin.fiches.enregistrer", fiche.revue.retouchees(fiche.decisions).toString())) }
                }
            }
        }
    }

    if (abandonner) {
        ConfirmDialog(
                title = translate("admin.fiches.abandonner"), message = translate("admin.fiches.abandonner.confirmer"),
                onConfirm = { abandonner = false; viewModel.fermerFiche() }, onDismiss = { abandonner = false },
                confirmText = translate("admin.fiches.abandonner"), dismissText = translate("general.cancel"), isDestructive = true
        )
    }
    if (retirer) DialogueRetrait(fiche, { retirer = false }) { viewModel.retirerFiche(it) }
}

@Composable
private fun DialogueRetrait(fiche: FicheOuverte, onFermer: () -> Unit, onRetirer: (String) -> Unit) {
    var motif by remember { mutableStateOf("") }
    AlertDialog(
            onDismissRequest = onFermer,
            title = { Text(translate("admin.fiches.retirer")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    Text(translate("admin.fiches.retirer.confirmer", fiche.resume.label), style = MaterialTheme.typography.body2)
                    OutlinedTextField(
                            value = motif, onValueChange = { motif = it.take(2000) },
                            label = { Text(translate("admin.fiches.retirer.motif")) }, modifier = Modifier.fillMaxWidth(), maxLines = 3
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { onRetirer(motif); onFermer() }) { Text(translate("admin.fiches.retirer"), color = VetNutriColors.Error) }
            },
            dismissButton = { TextButton(onClick = onFermer) { Text(translate("general.cancel")) } }
    )
}
