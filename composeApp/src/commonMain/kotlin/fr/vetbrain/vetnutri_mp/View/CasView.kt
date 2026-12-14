package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.RadioButtonDefaults
import androidx.compose.material.Text
import androidx.compose.material.TextButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Cas.AncreCas
import fr.vetbrain.vetnutri_mp.Cas.CasEnvoye
import fr.vetbrain.vetnutri_mp.Cas.CommentaireCas
import fr.vetbrain.vetnutri_mp.Cas.NatureCommentaire
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.TopBar
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ResumeCas
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.Utils.enTexte
import fr.vetbrain.vetnutri_mp.ViewModel.CasViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EcranCas

/** Point d'accroche du commentaire en cours de saisie. */
private data class SaisieCommentaire(val ancre: String, val ancreId: String?, val libelle: String, val parentId: String? = null)

/**
 * Cas envoyés pour avis ou correction : cas reçus (ouverts par un lien) et cas envoyés ; un cas
 * ouvert montre la consultation et ses rations, avec les commentaires accrochés à chaque élément.
 * [onDupliquer] : importe le cas dans la base du compte (fiche ordinaire, modifiable).
 */
@Composable
fun CasView(
        viewModel: CasViewModel,
        onNavigateBack: () -> Unit,
        onSettings: () -> Unit,
        onDupliquer: (CasEnvoye, String) -> Unit
) {
    val ecran by viewModel.ecran.collectAsState()
    LaunchedEffect(viewModel) { viewModel.charger() }
    Column(Modifier.fillMaxSize()) {
        TopBar(
                title = ecran.ouvert?.title ?: translate("cas.titre"),
                onBackClick = { if (ecran.ouvert != null) viewModel.fermer() else onNavigateBack() },
                onSettingsClick = onSettings
        )
        if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
        Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(AppSizes.paddingMedium),
                horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)) {
                ecran.erreur?.let { Text(it, color = VetNutriColors.Error) }
                ecran.message?.let { Text(it, color = VetNutriColors.Primary) }
                when {
                    !ecran.disponible -> Text(translate("cas.sansCompte"))
                    ecran.ouvert != null -> CasOuvert(ecran, ecran.ouvert!!, viewModel, onDupliquer)
                    else -> ListesDeCas(ecran, viewModel)
                }
            }
        }
    }
}

@Composable
private fun ListesDeCas(ecran: EcranCas, viewModel: CasViewModel) {
    var lien by remember { mutableStateOf("") }
    var aSupprimer by remember { mutableStateOf<CasEnvoye?>(null) }
    Text(translate("cas.aide"), style = MaterialTheme.typography.body2)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        OutlinedTextField(
                value = lien, onValueChange = { lien = it.take(500) }, singleLine = true,
                label = { Text(translate("cas.lien.coller")) }, modifier = Modifier.weight(1f)
        )
        Button(
                onClick = { viewModel.ouvrirLien(lien); lien = "" }, enabled = lien.isNotBlank() && !ecran.chargement,
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
        ) { Text(translate("cas.lien.ouvrir")) }
    }

    Text(translate("cas.recus"), style = MaterialTheme.typography.h6)
    if (ecran.recus.isEmpty()) Text(translate("cas.recus.aucun"), style = MaterialTheme.typography.body2, color = Color.Gray)
    ecran.recus.forEach { cas -> CarteCas(cas, onOuvrir = { viewModel.ouvrir(cas) }) {
        TextButton(onClick = { aSupprimer = cas }) { Text(translate("cas.retirerDeMaListe")) }
    } }

    Text(translate("cas.envoyes"), style = MaterialTheme.typography.h6)
    if (ecran.envoyes.isEmpty()) Text(translate("cas.envoyes.aucun"), style = MaterialTheme.typography.body2, color = Color.Gray)
    ecran.envoyes.forEach { cas -> CarteCas(cas, onOuvrir = { viewModel.ouvrir(cas) }) {
        if (cas.open) TextButton(onClick = { viewModel.retirerLien(cas) }) { Text(translate("cas.retirerLien")) }
        TextButton(onClick = { aSupprimer = cas }) { Text(translate("cas.supprimer"), color = VetNutriColors.Error) }
    } }

    aSupprimer?.let { cas ->
        ConfirmDialog(
                title = translate(if (cas.mine) "cas.supprimer" else "cas.retirerDeMaListe"),
                message = translate(if (cas.mine) "cas.supprimer.confirmer" else "cas.retirerDeMaListe.confirmer", cas.title),
                onConfirm = { viewModel.supprimer(cas); aSupprimer = null },
                onDismiss = { aSupprimer = null },
                confirmText = translate(if (cas.mine) "cas.supprimer" else "cas.retirerDeMaListe"),
                dismissText = translate("general.cancel")
        )
    }
}

@Composable
private fun CarteCas(cas: CasEnvoye, onOuvrir: () -> Unit, actions: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOuvrir), elevation = 1.dp) {
        Column(Modifier.padding(AppSizes.paddingMedium), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(cas.title, style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.Medium)
            Text(
                    listOfNotNull(
                            if (cas.mine) cas.readers?.let { translate("cas.lecteurs", it.toString()) }
                            else translate("cas.de", cas.sender?.displayName ?: translate("consultation.auteur.inconnu")),
                            dateHeureIsoLisible(cas.createdAt),
                            translate("cas.commentaires", cas.comments.toString(), cas.openComments.toString()),
                            when {
                                cas.revoked -> translate("cas.etat.retire")
                                !cas.open -> translate("cas.etat.expire")
                                else -> cas.expiresAt?.let { translate("cas.etat.jusquau", dateHeureIsoLisible(it)) }
                            }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = Color.Gray
            )
            Row { actions() }
        }
    }
}

@Composable
private fun CasOuvert(ecran: EcranCas, cas: CasEnvoye, viewModel: CasViewModel, onDupliquer: (CasEnvoye, String) -> Unit) {
    var saisie by remember { mutableStateOf<SaisieCommentaire?>(null) }
    val resume = ecran.resume
    Text(
            listOfNotNull(
                    if (cas.mine) translate("cas.envoyeParMoi") else translate("cas.de", cas.sender?.displayName ?: translate("consultation.auteur.inconnu")),
                    dateHeureIsoLisible(cas.createdAt),
                    translate("cas.anonymise").takeIf { cas.anonymized }
            ).joinToString(" · "),
            style = MaterialTheme.typography.caption, color = Color.Gray
    )
    cas.message?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.body1) }
    Text(translate("cas.fige"), style = MaterialTheme.typography.caption)
    if (!cas.mine) {
        OutlinedButton(onClick = { cas.content?.let { onDupliquer(cas, it) } }, enabled = cas.content != null && !ecran.chargement) {
            Text(translate("cas.dupliquer"))
        }
    }

    // Commentaires sur l'ensemble du cas
    BlocCommentaires(ecran, AncreCas.CAS, null, translate("cas.general"), viewModel) { saisie = it }

    if (resume == null) {
        Text(translate("cas.illisible"), color = VetNutriColors.Error)
    } else {
        Text(
                listOf(resume.animal, resume.race).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.h6
        )
        resume.consultations.forEach { consultation ->
            Card(modifier = Modifier.fillMaxWidth(), elevation = 1.dp) {
                Column(Modifier.padding(AppSizes.paddingMedium), verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    Text(
                            listOfNotNull(
                                    consultation.date?.enTexte(),
                                    consultation.objet.takeIf { it.isNotBlank() },
                                    consultation.poidsKg?.let { translate("cas.poids", it.toString()) }
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.Medium
                    )
                    consultation.observation.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.body2) }
                    BlocCommentaires(ecran, AncreCas.CONSULTATION, consultation.id, translate("cas.consultation"), viewModel) { saisie = it }
                    consultation.rations.forEach { ration ->
                        Divider()
                        Text(
                                ration.nom.ifBlank { translate("cas.ration") } + if (ration.actuelle) " · " + translate("cas.ration.actuelle") else "",
                                style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold
                        )
                        BlocCommentaires(ecran, AncreCas.RATION, ration.id, ration.nom.ifBlank { translate("cas.ration") }, viewModel) { saisie = it }
                        ration.lignes.forEach { ligne ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(ligne.aliment, style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
                                Text(translate("cas.quantite", ligne.quantite.toString()), style = MaterialTheme.typography.body2)
                            }
                            BlocCommentaires(ecran, AncreCas.LIGNE, ligne.id, ligne.aliment, viewModel, discret = true) { saisie = it }
                        }
                    }
                }
            }
        }
    }

    saisie?.let { cible ->
        DialogueCommentaire(cible, onEnvoyer = { nature, texte ->
            viewModel.commenter(cible.ancre, cible.ancreId, nature, texte, cible.parentId)
            saisie = null
        }, onFermer = { saisie = null })
    }
}

/** Commentaires accrochés à un élément, avec leurs réponses, et le bouton pour en ajouter un. */
@Composable
private fun BlocCommentaires(
        ecran: EcranCas,
        ancre: String,
        ancreId: String?,
        libelle: String,
        viewModel: CasViewModel,
        discret: Boolean = false,
        onSaisir: (SaisieCommentaire) -> Unit
) {
    val commentaires = ecran.commentaires.filter { it.anchorType == ancre && it.anchorId == ancreId }
    val racines = commentaires.filter { it.parentId == null }
    racines.forEach { commentaire ->
        Column(Modifier.fillMaxWidth().padding(start = AppSizes.paddingMedium)) {
            LigneCommentaire(commentaire, viewModel, ecran.chargement) {
                onSaisir(SaisieCommentaire(ancre, ancreId, libelle, parentId = commentaire.id))
            }
            commentaires.filter { it.parentId == commentaire.id }.forEach { reponse ->
                Column(Modifier.padding(start = AppSizes.paddingMedium)) { LigneCommentaire(reponse, viewModel, ecran.chargement, null) }
            }
        }
    }
    TextButton(onClick = { onSaisir(SaisieCommentaire(ancre, ancreId, libelle)) }, enabled = !ecran.chargement) {
        Text(translate(if (discret) "cas.commenter.court" else "cas.commenter"), style = MaterialTheme.typography.caption)
    }
}

@Composable
private fun LigneCommentaire(commentaire: CommentaireCas, viewModel: CasViewModel, occupe: Boolean, onRepondre: (() -> Unit)?) {
    val couleur = when {
        commentaire.resolved -> Color.Gray
        commentaire.kind == NatureCommentaire.ERREUR -> VetNutriColors.Error
        commentaire.kind == NatureCommentaire.VALIDE -> VetNutriColors.Primary
        else -> MaterialTheme.colors.onSurface
    }
    Text(
            listOfNotNull(
                    translate("cas.nature.${commentaire.kind}").takeIf { commentaire.parentId == null },
                    commentaire.author?.displayName ?: translate("consultation.auteur.inconnu"),
                    dateHeureIsoLisible(commentaire.createdAt),
                    translate("cas.traite").takeIf { commentaire.resolved }
            ).joinToString(" · "),
            style = MaterialTheme.typography.caption, color = couleur, fontWeight = FontWeight.Medium
    )
    SelectionContainer { Text(commentaire.body, style = MaterialTheme.typography.body2) }
    Row {
        onRepondre?.let { TextButton(onClick = it, enabled = !occupe) { Text(translate("cas.repondre"), style = MaterialTheme.typography.caption) } }
        if (commentaire.parentId == null) {
            TextButton(onClick = { viewModel.traiter(commentaire, !commentaire.resolved) }, enabled = !occupe) {
                Text(translate(if (commentaire.resolved) "cas.rouvrir" else "cas.marquerTraite"), style = MaterialTheme.typography.caption)
            }
        }
        if (commentaire.mine) {
            TextButton(onClick = { viewModel.supprimerCommentaire(commentaire) }, enabled = !occupe) {
                Text(translate("cas.commentaire.supprimer"), style = MaterialTheme.typography.caption, color = VetNutriColors.Error)
            }
        }
    }
}

@Composable
private fun DialogueCommentaire(cible: SaisieCommentaire, onEnvoyer: (String, String) -> Unit, onFermer: () -> Unit) {
    var nature by remember { mutableStateOf(NatureCommentaire.REMARQUE) }
    var texte by remember { mutableStateOf("") }
    AlertDialog(
            onDismissRequest = onFermer,
            title = { Text(translate(if (cible.parentId == null) "cas.commenter.titre" else "cas.repondre.titre", cible.libelle)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    if (cible.parentId == null) {
                        NatureCommentaire.TOUTES.forEach { valeur ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { nature = valeur }) {
                                RadioButton(
                                        selected = nature == valeur, onClick = { nature = valeur },
                                        colors = RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary)
                                )
                                Text(translate("cas.nature.$valeur"), style = MaterialTheme.typography.body2)
                            }
                        }
                    }
                    OutlinedTextField(
                            value = texte, onValueChange = { texte = it.take(4000) }, minLines = 3,
                            label = { Text(translate("cas.commentaire")) }, modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                        onClick = { onEnvoyer(nature, texte) }, enabled = texte.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(translate("cas.commentaire.envoyer")) }
            },
            dismissButton = { TextButton(onClick = onFermer) { Text(translate("general.cancel")) } }
    )
}

/**
 * « Envoyer pour avis ou correction » (fiche animal) : envoie une copie figée de la consultation
 * choisie, puis montre le lien à transmettre au confrère ou à l'enseignant.
 */
@Composable
fun DialogueEnvoyerCas(
        viewModel: CasViewModel,
        animal: AnimalEv,
        consultationInitiale: String?,
        exporterAnimal: suspend () -> String,
        onDismiss: () -> Unit
) {
    val ecran by viewModel.ecran.collectAsState()
    val pressePapiers = LocalClipboardManager.current
    val consultations = remember(animal) { animal.consultations.sortedByDescending { it.date } }
    var consultationId by remember { mutableStateOf(consultationInitiale ?: consultations.firstOrNull()?.uuid) }
    var titre by remember { mutableStateOf(animal.nom) }
    var message by remember { mutableStateOf("") }
    var anonymiser by remember { mutableStateOf(true) }
    var limite by remember { mutableStateOf(true) }
    val fermer = { viewModel.oublierLien(); viewModel.effacerMessage(); onDismiss() }
    val lien = ecran.lienCree
    AlertDialog(
            onDismissRequest = fermer,
            title = { Text(translate("cas.envoyer")) },
            text = {
                Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                ) {
                    if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
                    if (!ecran.disponible) Text(translate("cas.sansCompte"))
                    if (lien != null) {
                        Text(translate("cas.envoi.fait"), style = MaterialTheme.typography.body2)
                        SelectionContainer { Text(lien, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium) }
                        OutlinedButton(onClick = { pressePapiers.setText(AnnotatedString(lien)) }) { Text(translate("cas.lien.copier")) }
                        Text(translate("cas.envoi.unique"), style = MaterialTheme.typography.caption)
                    } else {
                        Text(translate("cas.envoi.aide"), style = MaterialTheme.typography.body2)
                        OutlinedTextField(
                                value = titre, onValueChange = { titre = it.take(200) }, singleLine = true,
                                label = { Text(translate("cas.envoi.titre")) }, modifier = Modifier.fillMaxWidth()
                        )
                        Text(translate("cas.envoi.consultation"), style = MaterialTheme.typography.caption)
                        consultations.forEach { c ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { consultationId = c.uuid }) {
                                RadioButton(
                                        selected = consultationId == c.uuid, onClick = { consultationId = c.uuid },
                                        colors = RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary)
                                )
                                Text(
                                        listOfNotNull(c.date?.enTexte(), c.objectConsult.takeIf { it.isNotBlank() }).joinToString(" · "),
                                        style = MaterialTheme.typography.body2
                                )
                            }
                        }
                        OutlinedTextField(
                                value = message, onValueChange = { message = it.take(2000) }, minLines = 2,
                                label = { Text(translate("cas.envoi.message")) }, modifier = Modifier.fillMaxWidth()
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = anonymiser, onCheckedChange = { anonymiser = it }, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
                            Text(translate("cas.envoi.anonymiser"), style = MaterialTheme.typography.body2)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = limite, onCheckedChange = { limite = it }, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
                            Text(translate("cas.envoi.limite"), style = MaterialTheme.typography.body2)
                        }
                    }
                    ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
                }
            },
            confirmButton = {
                if (lien == null) {
                    Button(
                            onClick = { viewModel.envoyer(titre, message, consultationId, anonymiser, if (limite) 30 else null, exporterAnimal) },
                            enabled = titre.isNotBlank() && consultationId != null && !ecran.chargement && ecran.disponible,
                            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                    ) { Text(translate("cas.envoi.envoyer")) }
                }
            },
            dismissButton = { TextButton(onClick = fermer) { Text(translate(if (lien == null) "general.cancel" else "examens.fermer")) } }
    )
}
