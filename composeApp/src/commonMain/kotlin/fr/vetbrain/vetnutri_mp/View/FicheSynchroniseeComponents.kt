package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Public
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation
import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.LignesFiche
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.PorteeFiche
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.FicheSyncViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.GardeSuppressionCatalogueViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.RevisionPreparee
import fr.vetbrain.vetnutri_mp.ViewModel.VersionsRationViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

/**
 * ViewModel du statut de synchronisation d'une fiche du catalogue ([table] : `FOOD`,
 * `REFERENCE_EV`, `EQUATIONS`, `BIBLIO_REFS`). Null hors synchronisation ou pour une fiche
 * nouvelle (pas encore d'identifiant).
 */
@Composable
fun rememberFicheSync(table: String, id: String?): FicheSyncViewModel? {
    val service = LocalSynchronisation.current ?: return null
    if (id.isNullOrBlank()) return null
    return rememberViewModel(service, table, id) { FicheSyncViewModel(service, table, id) }
}

/**
 * Garde des suppressions depuis les listes du catalogue : une fiche de la base partagée ou d'un
 * groupe (compte associé) n'est pas supprimée, l'utilisateur voit pourquoi (UserErrorDialog). La
 * décision est prise par [GardeSuppressionCatalogueViewModel].
 */
@Composable
fun rememberGardeSuppressionCatalogue(): (table: String, id: String, supprimer: () -> Unit) -> Unit {
    val service = LocalSynchronisation.current ?: return remember { { _, _, supprimer -> supprimer() } }
    val garde = rememberViewModel(service) { GardeSuppressionCatalogueViewModel(service) }
    return remember(garde) { { table, id, supprimer -> garde.supprimerSiAutorise(table, id, supprimer) } }
}

/** La fiche est en lecture seule (base partagée ou fiche de groupe, compte associé). */
@Composable
fun ficheEnLectureSeule(fiche: FicheSyncViewModel?): Boolean {
    fiche ?: return false
    val statut by fiche.statut.collectAsState()
    return statut?.lectureSeule == true
}

/**
 * Bandeau d'une fiche du catalogue quand l'appareil est associé à un espace : portée (base
 * partagée, groupe, espace), version, remplacement, et actions « Dupliquer dans ma base »,
 * « Demander une révision » ou « Proposer pour la base partagée ».
 *
 * [revisionSaisie] : pour un écran dont les champs restent modifiables sur une fiche partagée
 * (aliment), les lignes de la fiche ouverte et de la fiche saisie ; la demande de révision
 * porte alors les corrections saisies, résumées avant l'envoi. Null rendu : saisie invalide
 * (l'écran l'a signalé), la demande ne s'ouvre pas.
 */
@Composable
fun BandeauFicheSynchronisee(
        fiche: FicheSyncViewModel?,
        modifier: Modifier = Modifier,
        revisionSaisie: (() -> Pair<LignesFiche, LignesFiche>?)? = null
) {
    fiche ?: return
    val statut by fiche.statut.collectAsState()
    val enCours by fiche.enCours.collectAsState()
    val message by fiche.message.collectAsState()
    val session by fiche.sessionOuverte.collectAsState()
    val revision by fiche.revision.collectAsState()
    val s = statut ?: return
    if (s.portee == PorteeFiche.LOCALE && !s.depreciee && message == null) return
    var proposer by remember { mutableStateOf(false) }
    val revisionAvecSaisie = revisionSaisie != null && s.portee == PorteeFiche.PARTAGEE && !s.depreciee

    Card(
            modifier = modifier.fillMaxWidth().padding(horizontal = AppSizes.paddingMedium, vertical = 4.dp),
            backgroundColor = if (s.lectureSeule) VetNutriColors.Primary.copy(alpha = 0.08f) else MaterialTheme.colors.surface,
            elevation = 1.dp
    ) {
        Column(Modifier.padding(AppSizes.paddingSmall), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                        when (s.portee) {
                            PorteeFiche.PARTAGEE -> Icons.Default.Public
                            PorteeFiche.GROUPE -> Icons.Default.Lock
                            else -> Icons.Default.NewReleases
                        },
                        contentDescription = null,
                        tint = VetNutriColors.Primary,
                        modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                        translate("sync.fiche.portee." + s.portee.name) +
                                (s.version?.let { " · " + translate("sync.fiche.version", it.toString()) } ?: ""),
                        style = MaterialTheme.typography.body2,
                        fontWeight = FontWeight.Medium
                )
            }
            if (s.lectureSeule) Text(translate("sync.fiche.lectureSeule"), style = MaterialTheme.typography.caption)
            if (revisionAvecSaisie) Text(translate("sync.fiche.revisionSaisie"), style = MaterialTheme.typography.caption)
            if (s.portee == PorteeFiche.ANCIEN_ESPACE) Text(translate("sync.fiche.ancienEspace"), style = MaterialTheme.typography.caption)
            if (s.depreciee) {
                Text(
                        translate(if (s.remplacePar != null) "sync.fiche.remplacee" else "sync.fiche.retiree"),
                        style = MaterialTheme.typography.caption,
                        color = VetNutriColors.Error
                )
            }
            message?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(it, style = MaterialTheme.typography.caption, color = VetNutriColors.Primary, modifier = Modifier.weight(1f))
                    TextButton(onClick = fiche::effacerMessage) { Text(translate("general.ok")) }
                }
            }
            val actions = s.portee != PorteeFiche.LOCALE && s.portee != PorteeFiche.ANCIEN_ESPACE
            if (actions) {
                FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 4.dp) {
                    if (s.lectureSeule) {
                        OutlinedButton(onClick = fiche::dupliquer, enabled = session && !enCours) {
                            Text(translate("sync.fiche.dupliquer"))
                        }
                    }
                    if (s.portee == PorteeFiche.PARTAGEE && !s.depreciee) {
                        OutlinedButton(onClick = {
                            if (revisionSaisie == null) {
                                fiche.oublierRevision()
                                proposer = true
                            } else {
                                revisionSaisie()?.let { (ouverte, saisie) ->
                                    fiche.oublierRevision()
                                    fiche.preparerRevision(ouverte, saisie)
                                    proposer = true
                                }
                            }
                        }, enabled = session && !enCours) {
                            Text(translate("sync.fiche.demanderRevision"))
                        }
                    }
                    if (s.portee == PorteeFiche.PERSONNELLE && !s.depreciee) {
                        OutlinedButton(onClick = { proposer = true }, enabled = session && !enCours) {
                            Text(translate("sync.fiche.proposer"))
                        }
                    }
                }
                if (!session) Text(translate("sync.fiche.connexionRequise"), style = MaterialTheme.typography.caption, color = Color.Gray)
            }
        }
    }

    if (proposer) {
        DialogueProposition(
                revision = s.portee == PorteeFiche.PARTAGEE,
                table = fiche.table,
                saisieAttendue = revisionAvecSaisie,
                revisionPreparee = revision,
                onEnvoyer = { justification, source ->
                    proposer = false
                    fiche.proposer(justification, source)
                },
                onAnnuler = { proposer = false }
        )
    }
}

/**
 * Formulaire d'une proposition : justification obligatoire, source facultative. Demande de
 * révision d'un écran modifiable ([saisieAttendue]) : résumé des corrections saisies
 * ([revisionPreparee], null tant qu'il se calcule), qui partiront avec la demande.
 */
@Composable
private fun DialogueProposition(
        revision: Boolean,
        table: String,
        saisieAttendue: Boolean,
        revisionPreparee: RevisionPreparee?,
        onEnvoyer: (String, String?) -> Unit,
        onAnnuler: () -> Unit
) {
    var justification by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }
    AlertDialog(
            onDismissRequest = onAnnuler,
            title = {
                Text(
                        translate(if (revision) "sync.proposition.titreRevision" else "sync.proposition.titreCreation"),
                        style = MaterialTheme.typography.h6
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                            translate(if (revision) "sync.proposition.aideRevision" else "sync.proposition.aideCreation"),
                            style = MaterialTheme.typography.body2
                    )
                    if (saisieAttendue) {
                        val changements = revisionPreparee?.changements
                        Text(
                                when {
                                    changements == null -> translate("sync.proposition.resume.calcul")
                                    changements.isEmpty() -> translate("sync.proposition.resume.aucune")
                                    revisionPreparee?.lignes == null -> translate("sync.proposition.resume.illisible")
                                    else -> translate("sync.proposition.resume.titre", changements.size.toString())
                                },
                                style = MaterialTheme.typography.body2,
                                fontWeight = FontWeight.Medium
                        )
                        val lignes = revisionPreparee?.lignes
                        if (!changements.isNullOrEmpty() && lignes != null) {
                            ResumeChangements(
                                    table,
                                    avecLignes(table, changements, lignes),
                                    Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())
                            )
                        }
                    }
                    OutlinedTextField(
                            value = justification,
                            onValueChange = { justification = it.take(5000) },
                            label = { Text(translate("sync.proposition.justification")) },
                            isError = justification.isBlank(),
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                            value = source,
                            onValueChange = { source = it.take(2000) },
                            label = { Text(translate("sync.proposition.source")) },
                            modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                        onClick = { onEnvoyer(justification, source.ifBlank { null }) },
                        enabled = justification.isNotBlank() && (!saisieAttendue || revisionPreparee != null),
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White),
                        modifier = Modifier.padding(horizontal = 8.dp)
                ) { Text(translate("sync.proposition.envoyer")) }
            },
            dismissButton = {
                OutlinedButton(onClick = onAnnuler, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(translate("general.cancel"))
                }
            },
            backgroundColor = MaterialTheme.colors.surface
    )
}

/**
 * « Nouvelle version disponible » : aliments de la ration remplacés par une version plus récente
 * présente sur l'appareil, avec « Mettre à jour » par ligne ou pour toute la ration.
 * [onMettreAJour] reçoit identifiant cité → nouvelle version.
 */
@Composable
fun NouvellesVersionsRation(
        aliments: List<AlimentRation>,
        modifiable: Boolean,
        onMettreAJour: (Map<String, String>) -> Unit,
        modifier: Modifier = Modifier
) {
    val service = LocalSynchronisation.current ?: return
    val versions = rememberViewModel(service) { VersionsRationViewModel(service) }
    val ids = aliments.mapNotNull { it.refAlimUnif }
    LaunchedEffect(ids) { versions.suivre(ids) }
    val remplacements by versions.remplacements.collectAsState()
    val concernes = aliments.filter { a -> a.refAlimUnif?.let { it in remplacements } == true }
    if (concernes.isEmpty()) return

    Card(
            modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
            backgroundColor = VetNutriColors.Primary.copy(alpha = 0.08f),
            elevation = 1.dp
    ) {
        Column(Modifier.padding(AppSizes.paddingSmall), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.NewReleases, contentDescription = null, tint = VetNutriColors.Primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                        translate("sync.ration.nouvellesVersions", concernes.size.toString()),
                        style = MaterialTheme.typography.body2,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                )
                if (modifiable && concernes.size > 1) {
                    TextButton(onClick = { onMettreAJour(remplacements.filterKeys { k -> concernes.any { it.refAlimUnif == k } }) }) {
                        Text(translate("sync.ration.toutMettreAJour"))
                    }
                }
            }
            concernes.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                            (a.aliment?.nom ?: a.refAlimUnif.orEmpty()) + " — " + translate("sync.ration.versionDisponible"),
                            style = MaterialTheme.typography.caption,
                            modifier = Modifier.weight(1f)
                    )
                    if (modifiable) {
                        TextButton(onClick = {
                            val ancien = a.refAlimUnif ?: return@TextButton
                            onMettreAJour(mapOf(ancien to (remplacements[ancien] ?: return@TextButton)))
                        }) { Text(translate("sync.ration.mettreAJour")) }
                    }
                }
            }
        }
    }
}
