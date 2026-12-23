package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Administration.ComparaisonProposition
import fr.vetbrain.vetnutri_mp.Administration.StatutProposition
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Data.CelluleRevue
import fr.vetbrain.vetnutri_mp.Data.DecisionCellule
import fr.vetbrain.vetnutri_mp.Data.NatureCellule
import fr.vetbrain.vetnutri_mp.Data.RevueProposition
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.View.SettingsSections.libelleTable
import fr.vetbrain.vetnutri_mp.ViewModel.AdministrationSiteViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EcranAdministration
import kotlinx.serialization.json.JsonElement

/**
 * Revue d'une proposition pour la base partagée, en pleine page : justification, puis toute la
 * fiche proposée case par case, la valeur actuelle (avant) en regard de la valeur proposée
 * (après). Chaque écart se retient ou s'écarte (case à cocher) et sa valeur se retouche
 * (crayon) ; la décision en bas porte sur ce qui reste retenu. Sans le contenu de la
 * proposition ([EcranAdministration.revue] null), seule la comparaison du serveur est montrée
 * et la proposition se décide d'un bloc.
 */
@Composable
internal fun RevuePropositionView(comparaison: ComparaisonProposition, ecran: EcranAdministration, viewModel: AdministrationSiteViewModel) {
    val proposition = comparaison.proposal
    val revue = ecran.revue
    val ouverte = StatutProposition.ouverte(proposition.status)
    val libre = !ecran.chargement
    var reponse by remember(proposition.id, proposition.rowVersion) { mutableStateOf("") }
    var seulementEcarts by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopBarSimple(title = proposition.label ?: translate("admin.propositions.titre"), onNavigateBack = viewModel::fermerProposition) {
            if (ecran.chargement) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = VetNutriColors.Primary)
        }
        LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = AppSizes.paddingMedium),
                verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    MessagesAdmin(ecran) { viewModel.effacerMessage() }
                    CarteAdmin(translate("admin.revue.demande")) {
                        Text(
                                listOfNotNull(
                                        libelle("admin.propositions.type", proposition.kind),
                                        libelleTable(proposition.targetTable),
                                        libelle("admin.propositions.statut", proposition.status),
                                        proposition.author?.displayName?.takeIf { it.isNotBlank() }?.let { translate("admin.propositions.auteur", it) },
                                        dateHeureIsoLisible(proposition.createdAt)
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.caption, color = discretAdmin()
                        )
                        ChampLu("admin.propositions.justification", proposition.justification)
                        ChampLu("admin.propositions.source", proposition.source)
                        ChampLu("admin.propositions.reponse", proposition.response)
                    }
                }
            }
            if (revue == null) {
                item { ComparaisonSeule(comparaison) }
            } else {
                item { EnTeteRevue(revue, ecran.decisions, ouverte && libre, seulementEcarts, { seulementEcarts = it }, viewModel) }
                revue.parTable.forEach { (table, cellules) ->
                    val montrees = if (seulementEcarts) cellules.filter { it.changee } else cellules
                    if (montrees.isEmpty()) return@forEach
                    item(key = "table-$table") { EnTeteTable(table, cellules) }
                    items(montrees, key = { it.index }) { cellule ->
                        LigneCellule(
                                revue.table, cellule, ecran.decisions[cellule.index] ?: DecisionCellule(), ouverte && libre,
                                onRetenir = { viewModel.retenir(cellule, it) },
                                onRetoucher = { viewModel.retoucher(cellule, it) }
                        )
                    }
                }
            }
        }
        if (ouverte) {
            Surface(elevation = 6.dp) {
                Column(Modifier.fillMaxWidth().padding(AppSizes.paddingSmall), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedTextField(
                            value = reponse, onValueChange = { reponse = it.take(2000) },
                            label = { Text(translate("admin.propositions.reponse.champ")) },
                            modifier = Modifier.fillMaxWidth(), maxLines = 3
                    )
                    Text(translate("admin.propositions.reponse.aide"), style = MaterialTheme.typography.caption, color = discretAdmin())
                    val rienRetenu = revue?.rienRetenu(ecran.decisions) == true
                    if (rienRetenu) {
                        Text(translate("admin.revue.rienRetenu"), style = MaterialTheme.typography.caption, color = VetNutriColors.Error)
                    }
                    FlowRow(mainAxisSpacing = AppSizes.paddingSmall, crossAxisSpacing = 4.dp) {
                        OutlinedButton(onClick = { viewModel.demanderComplement(reponse) }, enabled = libre && reponse.isNotBlank()) {
                            Text(translate("admin.propositions.complement"))
                        }
                        OutlinedButton(
                                onClick = { viewModel.refuserProposition(reponse) }, enabled = libre && reponse.isNotBlank(),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
                        ) { Text(translate("admin.propositions.refuser")) }
                        Button(
                                onClick = { viewModel.accepter(reponse) }, enabled = libre && !rienRetenu,
                                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                        ) {
                            Text(translate(
                                    if (revue?.retouchee(ecran.decisions) == true) "admin.revue.accepterRetouche" else "admin.propositions.accepter"
                            ))
                        }
                    }
                }
            }
        }
    }
}

/** Comparaison du serveur seule (contenu de la proposition non lu) : écarts en liste. */
@Composable
private fun ComparaisonSeule(comparaison: ComparaisonProposition) {
    Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        val r = comparaison.summary
        Text(
                if (comparaison.base == null) translate("admin.propositions.nouvelle", r.added.toString())
                else translate("admin.propositions.resume", r.added.toString(), r.changed.toString(), r.removed.toString(), r.unchanged.toString()),
                fontWeight = FontWeight.Bold, style = MaterialTheme.typography.body2
        )
        comparaison.tables.forEach { table ->
            Text(libelleTable(table.table), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.body2)
            table.rows.take(LIGNES_COMPAREES_MAX).forEach { LigneComparaison(it) }
            if (table.rows.size > LIGNES_COMPAREES_MAX) {
                Text(
                        translate("admin.propositions.lignesMasquees", (table.rows.size - LIGNES_COMPAREES_MAX).toString()),
                        style = MaterialTheme.typography.caption, color = discretAdmin()
                )
            }
        }
    }
}

/** Résumé de la revue (écarts retenus, écartés, retouchés) et réglages de l'affichage. */
@Composable
private fun EnTeteRevue(
        revue: RevueProposition,
        decisions: Map<Int, DecisionCellule>,
        modifiable: Boolean,
        seulementEcarts: Boolean,
        onSeulementEcarts: (Boolean) -> Unit,
        viewModel: AdministrationSiteViewModel
) {
    val total = revue.changees.size
    val ecartees = revue.ecartees(decisions)
    Column(Modifier.padding(top = AppSizes.paddingSmall), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
                if (total == 0) translate("admin.revue.aucunEcart")
                else translate(
                        "admin.revue.resume", total.toString(), (total - ecartees).toString(), ecartees.toString(),
                        revue.retouchees(decisions).toString()
                ),
                fontWeight = FontWeight.Bold, style = MaterialTheme.typography.body2
        )
        Text(translate("admin.revue.aide"), style = MaterialTheme.typography.caption, color = discretAdmin())
        FlowRow(mainAxisSpacing = AppSizes.paddingSmall, crossAxisSpacing = 2.dp) {
            if (modifiable && revue.changees.any { it.refusable }) {
                TextButton(onClick = { viewModel.retenirTout(true) }) {
                    Text(translate("admin.revue.toutRetenir"), color = VetNutriColors.Primary)
                }
                TextButton(onClick = { viewModel.retenirTout(false) }) {
                    Text(translate("admin.revue.toutEcarter"), color = VetNutriColors.Primary)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                        checked = seulementEcarts, onCheckedChange = onSeulementEcarts,
                        colors = SwitchDefaults.colors(checkedThumbColor = VetNutriColors.Primary)
                )
                Text(translate("admin.revue.seulementEcarts"), style = MaterialTheme.typography.body2)
            }
        }
    }
}

@Composable
internal fun EnTeteTable(table: String, cellules: List<CelluleRevue>, cleAvant: String = "admin.revue.avant", cleApres: String = "admin.revue.apres") {
    Column(Modifier.padding(top = AppSizes.paddingSmall)) {
        val ecarts = cellules.count { it.changee }
        Text(
                libelleTable(table) + if (ecarts > 0) " — " + translate("admin.revue.ecarts", ecarts.toString()) else "",
                fontWeight = FontWeight.Bold, style = MaterialTheme.typography.subtitle2, color = VetNutriColors.PrimaryVariant
        )
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Box(Modifier.width(LARGEUR_CASE))
            Text(translate("admin.revue.champ"), Modifier.weight(1.2f), style = MaterialTheme.typography.caption, color = discretAdmin())
            Text(translate(cleAvant), Modifier.weight(1f), style = MaterialTheme.typography.caption, color = discretAdmin())
            Text(translate(cleApres), Modifier.weight(1f), style = MaterialTheme.typography.caption, color = discretAdmin())
            Box(Modifier.width(LARGEUR_CASE))
        }
        Divider()
    }
}

private val LARGEUR_CASE = 44.dp

/** Nom lisible d'une case : colonne de la fiche, ou ligne enfant (et sa colonne si elle en a plusieurs). */
internal fun nomCellule(racine: String, cellule: CelluleRevue): String =
        if (cellule.table == racine) libelleColonneFiche(cellule.colonne.orEmpty())
        else listOfNotNull(
                libelleLigneFiche(cellule.table, cellule.ligne),
                cellule.colonne?.takeIf { it != "value" }?.let { libelleColonneFiche(it) }
        ).filter { it.isNotBlank() }.joinToString(" · ")

/** Valeur d'une case : colonne lisible, ou présence de la ligne (« ✓ ») quand elle n'a pas de valeur. */
private fun valeurCellule(cellule: CelluleRevue, valeur: JsonElement?, presente: Boolean): String = when {
    !presente -> "—"
    cellule.colonne == null -> "✓"
    else -> valeurLisible(valeur)
}

/**
 * Une case de la fiche : nom, valeur actuelle, valeur proposée. Un écart porte une case à
 * cocher (retenu ou écarté) et un crayon pour retoucher la valeur proposée. [lireSaisie] :
 * valeur d'une saisie, null si elle ne convient pas.
 */
@Composable
internal fun LigneCellule(
        racine: String,
        cellule: CelluleRevue,
        decision: DecisionCellule,
        modifiable: Boolean,
        onRetenir: (Boolean) -> Unit,
        onRetoucher: (JsonElement?) -> Unit,
        lireSaisie: (String) -> JsonElement? = { RevueProposition.valeurSaisie(it, cellule.apres ?: cellule.avant) }
) {
    val retenue = !cellule.refusable || decision.retenue
    var saisie by remember(cellule.index) { mutableStateOf<String?>(null) }
    var saisieInvalide by remember(cellule.index) { mutableStateOf(false) }
    val nom = nomCellule(racine, cellule)
    // Fiche corrigée directement : la case devient un écart dès qu'elle est corrigée
    val ecart = cellule.changee || (cellule.editable && decision.retouche != null)
    val fond = when {
        !ecart -> Color.Transparent
        !retenue -> MaterialTheme.colors.onSurface.copy(alpha = 0.04f)
        cellule.nature == NatureCellule.RETIREE -> VetNutriColors.Error.copy(alpha = 0.07f)
        else -> VetNutriColors.Primary.copy(alpha = 0.07f)
    }

    Row(Modifier.fillMaxWidth().background(fond).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(LARGEUR_CASE), contentAlignment = Alignment.Center) {
            if (cellule.changee && cellule.refusable) {
                Checkbox(
                        checked = decision.retenue, onCheckedChange = onRetenir, enabled = modifiable,
                        colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary)
                )
            }
        }
        Text(
                nom, Modifier.weight(1.2f).padding(end = 6.dp), style = MaterialTheme.typography.body2,
                fontWeight = if (ecart) FontWeight.Medium else FontWeight.Normal
        )
        Text(
                valeurCellule(cellule, cellule.avant, cellule.nature != NatureCellule.AJOUTEE),
                Modifier.weight(1f).padding(end = 6.dp), style = MaterialTheme.typography.body2, color = discretAdmin()
        )
        Box(Modifier.weight(1f)) {
            val edition = saisie
            if (edition != null) {
                OutlinedTextField(
                        value = edition,
                        onValueChange = { saisie = it; saisieInvalide = false },
                        isError = saisieInvalide,
                        textStyle = MaterialTheme.typography.body2,
                        modifier = Modifier.fillMaxWidth()
                )
            } else if (!ecart && cellule.editable) {
                // Rien de corrigé : la valeur actuelle est à côté
            } else if (!ecart) {
                Text(valeurCellule(cellule, cellule.apres, true), style = MaterialTheme.typography.body2, color = discretAdmin())
            } else {
                val retouche = decision.retouche?.takeIf { cellule.retouchable && retenue }
                Column {
                    Text(
                            valeurCellule(cellule, retouche ?: cellule.apres, cellule.nature != NatureCellule.RETIREE),
                            style = MaterialTheme.typography.body2,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                !retenue -> discretAdmin()
                                cellule.nature == NatureCellule.RETIREE -> VetNutriColors.Error
                                else -> VetNutriColors.Primary
                            },
                            textDecoration = if (retenue) null else TextDecoration.LineThrough
                    )
                    val note = when {
                        !retenue -> translate("admin.revue.ecarte")
                        cellule.editable -> null
                        retouche != null -> translate("admin.revue.retouche", valeurLisible(cellule.apres))
                        cellule.nature == NatureCellule.AJOUTEE && cellule.refusable -> translate("admin.propositions.ligne.added")
                        cellule.nature == NatureCellule.RETIREE -> translate("admin.propositions.ligne.removed")
                        else -> null
                    }
                    if (note != null) Text(note, style = MaterialTheme.typography.caption, color = discretAdmin())
                }
            }
        }
        Box(Modifier.width(LARGEUR_CASE), contentAlignment = Alignment.Center) {
            val edition = saisie
            if (edition != null) {
                Column {
                    IconButton(onClick = {
                        val valeur = lireSaisie(edition)
                        if (valeur == null) saisieInvalide = true
                        else {
                            onRetoucher(valeur)
                            saisie = null
                        }
                    }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Check, contentDescription = translate("admin.revue.validerRetouche"), tint = VetNutriColors.Primary)
                    }
                    IconButton(onClick = { saisie = null; saisieInvalide = false }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = translate("general.cancel"), tint = discretAdmin())
                    }
                }
            } else if (cellule.retouchable && retenue && modifiable) {
                IconButton(onClick = {
                    saisie = valeurLisible(decision.retouche ?: cellule.apres).let { if (it == "—") "" else it }
                }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = translate(if (cellule.editable) "admin.fiches.corriger" else "admin.revue.retoucher"), tint = VetNutriColors.Primary)
                }
            }
        }
    }
}
