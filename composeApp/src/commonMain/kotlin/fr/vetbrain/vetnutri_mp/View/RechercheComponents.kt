package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.PorteeFiche
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.ViewModel.AccordRechercheViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ExclusionRechercheViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

/**
 * Paramètres > « Recherche sur données anonymisées » : accord de l'espace (décision du
 * responsable, lecture pour les autres rôles), texte d'information et mention à remettre aux
 * clients. Sans compte ni espace associé : seulement l'explication.
 */
@Composable
fun SectionRechercheAnonymisee(synchronisation: SynchronisationService?, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth(), elevation = AppSizes.cardElevationNormal) {
        Column(
                modifier = Modifier.padding(AppSizes.paddingMedium),
                verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
        ) {
            Text(translate("recherche.titre"), style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.Bold)
            Text(translate("recherche.info"), style = MaterialTheme.typography.body2)
            if (synchronisation == null) {
                Text(translate("recherche.sansCompte"), style = MaterialTheme.typography.caption)
            } else {
                AccordRecherche(synchronisation)
            }
            Text(translate("recherche.mention.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
            Text(translate("recherche.mention.consigne"), style = MaterialTheme.typography.caption)
            SelectionContainer {
                Text(translate("recherche.mention.texte"), style = MaterialTheme.typography.body2)
            }
        }
    }
}

@Composable
private fun AccordRecherche(synchronisation: SynchronisationService) {
    val etatSync by synchronisation.etat.collectAsState()
    val viewModel = rememberViewModel(synchronisation, etatSync.espace?.id, etatSync.sessionOuverte) {
        AccordRechercheViewModel({ synchronisation.recherche() })
    }
    val ecran by viewModel.ecran.collectAsState()
    LaunchedEffect(viewModel) { viewModel.charger() }

    if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
    ecran.message?.let { Text(it, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2) }
    ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
    if (ecran.disponible == false) {
        Text(translate("recherche.sansCompte"), style = MaterialTheme.typography.caption)
        return
    }
    val accord = ecran.accord ?: return
    if (!accord.eligible) {
        Text(translate("recherche.ecole"), style = MaterialTheme.typography.body2)
        return
    }
    val etat = when {
        accord.granted -> translate("recherche.accord.etatDonne", dateHeureIsoLisible(accord.decidedAt), accord.policyVersion.orEmpty())
        accord.outdated -> translate("recherche.accord.etatAncien", accord.policyVersion.orEmpty())
        else -> translate("recherche.accord.etatAucun")
    }
    Text(etat, fontWeight = FontWeight.Bold, color = if (accord.granted) VetNutriColors.Primary else Color.Unspecified)

    if (!accord.canDecide) {
        Text(translate("recherche.accord.responsableSeul"), style = MaterialTheme.typography.caption)
    } else if (accord.granted) {
        OutlinedButton(onClick = viewModel::demanderRetrait, enabled = !ecran.chargement) { Text(translate("recherche.accord.retirer")) }
    } else if (!ecran.texteAJour) {
        // Règle du serveur plus récente que le texte affiché : l'accord porterait sur un texte non lu.
        Text(
                translate("recherche.accord.texteAncien", accord.currentPolicyVersion, ecran.versionTexte),
                color = VetNutriColors.Error,
                style = MaterialTheme.typography.body2
        )
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                    checked = ecran.caseCochee,
                    onCheckedChange = viewModel::cocher,
                    colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary)
            )
            Text(translate("recherche.accord.case", ecran.versionTexte), style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
        }
        Button(
                onClick = { viewModel.donnerAccord() },
                enabled = ecran.caseCochee && ecran.texteAJour && !ecran.chargement,
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
        ) { Text(translate("recherche.accord.donner")) }
    }
    if (accord.history.isNotEmpty()) {
        Text(translate("recherche.historique"), style = MaterialTheme.typography.subtitle2)
        accord.history.take(5).forEach { d ->
            Text(
                    translate(if (d.granted) "recherche.historique.donne" else "recherche.historique.retire", dateHeureIsoLisible(d.decidedAt), d.policyVersion),
                    style = MaterialTheme.typography.caption
            )
        }
    }

    if (ecran.retraitDemande) {
        ConfirmDialog(
                title = translate("recherche.accord.retirer"),
                message = translate("recherche.accord.retraitMessage"),
                onConfirm = { viewModel.confirmerRetrait() },
                onDismiss = viewModel::annulerRetrait,
                confirmText = translate("recherche.accord.retirer"),
                dismissText = translate("general.cancel"),
                isDestructive = true
        )
    }
}

/**
 * Case « Exclure de la recherche » de la fiche d'un animal (opposition du client), enregistrée
 * sur le serveur pour l'espace ouvert ou associé. Masquée sans service de synchronisation
 * (aperçus) et pour une copie consultée en lecture seule ; expliquée sans compte et pour la
 * fiche d'un espace quitté (son opposition appartient à cet espace) ; désactivée pour le rôle
 * lecture.
 */
@Composable
fun CaseExclusionRecherche(animal: AnimalEv, lectureSeule: Boolean) {
    val synchronisation = LocalSynchronisation.current ?: return
    if (lectureSeule) return
    if (animal.estTroupeau) {
        Text(translate("recherche.exclusion.troupeau"), style = MaterialTheme.typography.caption)
        return
    }
    val etatSync by synchronisation.etat.collectAsState()
    val viewModel = rememberViewModel(synchronisation, animal.uuid, etatSync.espace?.id, etatSync.sessionOuverte) {
        ExclusionRechercheViewModel(
                { synchronisation.recherche() },
                animal.uuid,
                ficheDUnAncienEspace = { synchronisation.statutFiche("ANIMALS", animal.uuid)?.portee == PorteeFiche.ANCIEN_ESPACE }
        )
    }
    val ecran by viewModel.ecran.collectAsState()
    val modifiable = ecran.modifiable && !etatSync.roleLecture
    LaunchedEffect(viewModel) { viewModel.charger() }

    when (ecran.disponible) {
        null -> Unit
        false -> Text(translate("recherche.exclusion.sansCompte"), style = MaterialTheme.typography.caption)
        true -> if (ecran.ancienEspace) {
            Text(translate("recherche.exclusion.ancienEspace"), style = MaterialTheme.typography.caption)
        } else Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                        checked = ecran.exclu,
                        onCheckedChange = { viewModel.definir(it) },
                        enabled = modifiable && !ecran.chargement,
                        colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary)
                )
                Text(translate("recherche.exclusion.case"), style = MaterialTheme.typography.body2)
            }
            Text(translate("recherche.exclusion.aide"), style = MaterialTheme.typography.caption)
            if (!modifiable) Text(translate("recherche.exclusion.roleLecture"), style = MaterialTheme.typography.caption)
            ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.caption) }
        }
    }
}
