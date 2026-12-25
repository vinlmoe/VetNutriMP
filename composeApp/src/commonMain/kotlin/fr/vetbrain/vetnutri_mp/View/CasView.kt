package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RateReview
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.RadioButtonDefaults
import androidx.compose.material.Tab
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
import fr.vetbrain.vetnutri_mp.Utils.rememberCopierTexte
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Cas.AncreCas
import fr.vetbrain.vetnutri_mp.Cas.BoiteDepot
import fr.vetbrain.vetnutri_mp.Cas.CasEnvoye
import fr.vetbrain.vetnutri_mp.Cas.EtatCas
import fr.vetbrain.vetnutri_mp.Cas.FiltreReception
import fr.vetbrain.vetnutri_mp.Cas.aDuNouveau
import fr.vetbrain.vetnutri_mp.Cas.filtres
import fr.vetbrain.vetnutri_mp.Cas.nouveautes
import fr.vetbrain.vetnutri_mp.Cas.recherches
import fr.vetbrain.vetnutri_mp.Components.AdaptiveTabRow
import fr.vetbrain.vetnutri_mp.Cas.CommentaireCas
import fr.vetbrain.vetnutri_mp.Cas.NatureCommentaire
import fr.vetbrain.vetnutri_mp.Cas.OptionsEnvoiCas
import fr.vetbrain.vetnutri_mp.Cas.UrgenceCas
import fr.vetbrain.vetnutri_mp.Cas.adresseValide
import fr.vetbrain.vetnutri_mp.Cas.casRecuDOrigine
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.TopBar
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ElementCas
import fr.vetbrain.vetnutri_mp.Data.elementsDuCas
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.identifiantDansLeCas
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.Utils.enTexte
import fr.vetbrain.vetnutri_mp.ViewModel.CasViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EcranCas
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.IconButton
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Data.especesTroupeau
import fr.vetbrain.vetnutri_mp.Data.effacerNoms
import fr.vetbrain.vetnutri_mp.Cas.typeProposeParDefaut

/** Point d'accroche du commentaire en cours de saisie. */
private data class SaisieCommentaire(val ancre: String, val ancreId: String?, val libelle: String, val parentId: String? = null)

/**
 * Cas envoyés pour avis ou correction : cas reçus (ouverts par un lien, ou déposés dans une boîte
 * du compte), cas envoyés et boîtes de dépôt. Un cas s'ouvre dans la fiche animal habituelle
 * ([onOuvrir], avec son contenu), où se lisent et s'écrivent ses commentaires. [onDupliquer] :
 * importe le cas dans la base du compte (fiche ordinaire, modifiable).
 */
@Composable
fun CasView(
        viewModel: CasViewModel,
        onNavigateBack: () -> Unit,
        onSettings: () -> Unit,
        onOuvrir: (CasEnvoye) -> Unit,
        onDupliquer: (CasEnvoye) -> Unit,
        /** Duplicatas déjà dans la base : identifiant du cas → fiche ([fr.vetbrain.vetnutri_mp.Cas.duplicatasDesCas]). */
        duplicatas: Map<String, String> = emptyMap(),
        onOuvrirDuplicata: (animalId: String) -> Unit = {}
) {
    val ecran by viewModel.ecran.collectAsState()
    LaunchedEffect(viewModel) { viewModel.charger() }
    Column(Modifier.fillMaxSize()) {
        TopBar(title = translate("cas.titre"), onBackClick = onNavigateBack, onSettingsClick = onSettings)
        if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
        Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(AppSizes.paddingMedium),
                horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 900.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)) {
                ecran.erreur?.let { Text(it, color = VetNutriColors.Error) }
                ecran.message?.let { Text(it, color = VetNutriColors.Primary) }
                if (!ecran.disponible) Text(translate("cas.sansCompte")) else ListesDeCas(ecran, viewModel, onOuvrir, onDupliquer, duplicatas, onOuvrirDuplicata)
            }
        }
    }
}

@Composable
private fun ListesDeCas(
        ecran: EcranCas, viewModel: CasViewModel, onOuvrir: (CasEnvoye) -> Unit, onDupliquer: (CasEnvoye) -> Unit,
        duplicatas: Map<String, String>, onOuvrirDuplicata: (String) -> Unit
) {
    var aSupprimer by remember { mutableStateOf<CasEnvoye?>(null) }
    val nouveauxRecus = ecran.recus.nouveautes()
    val nouveauxEnvoyes = ecran.envoyes.nouveautes()
    AdaptiveTabRow(selectedTabIndex = ecran.onglet, tabCount = 4, minTabWidth = 150.dp) {
        listOf(
                translate("cas.onglet.reception") to nouveauxRecus,
                translate("cas.onglet.suivi") to nouveauxEnvoyes,
                translate("cas.onglet.boites") to 0,
                translate("cas.onglet.annuaire") to 0
        ).forEachIndexed { i, (titre, nouveaux) ->
            Tab(selected = ecran.onglet == i, onClick = { viewModel.choisirOnglet(i) }, text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(titre)
                    if (nouveaux > 0) Pastille(nouveaux.toString(), VetNutriColors.Primary)
                }
            })
        }
    }
    when (ecran.onglet) {
        0 -> BoiteDeReception(ecran, viewModel, onOuvrir, onDupliquer, duplicatas, onOuvrirDuplicata) { aSupprimer = it }
        1 -> SuiviDesEnvois(ecran, viewModel, onOuvrir) { aSupprimer = it }
        2 -> BoitesDeDepot(ecran, viewModel)
        else -> OngletAnnuaire(ecran, viewModel)
    }

    aSupprimer?.let { cas ->
        ConfirmDialog(
                title = translate(if (cas.mine) "cas.supprimer" else "cas.retirerDeMaListe"),
                message = translate(when {
                    cas.mine -> "cas.supprimer.confirmer"
                    // Adressé ou déposé : le destinataire n'a pas de lien pour le rouvrir
                    cas.addressed || cas.dropbox != null -> "cas.retirerDeMaListe.confirmer.sansLien"
                    else -> "cas.retirerDeMaListe.confirmer"
                }, cas.title),
                onConfirm = { viewModel.supprimer(cas); aSupprimer = null },
                onDismiss = { aSupprimer = null },
                confirmText = translate(if (cas.mine) "cas.supprimer" else "cas.retirerDeMaListe"),
                dismissText = translate("general.cancel")
        )
    }
}

@Composable
private fun Pastille(texte: String, couleur: Color) {
    Text(
            texte, color = Color.White, style = MaterialTheme.typography.caption, fontWeight = FontWeight.Medium, maxLines = 1,
            modifier = Modifier.background(couleur, RoundedCornerShape(10.dp)).padding(horizontal = 7.dp, vertical = 1.dp)
    )
}

@Composable
private fun ChampRechercheCas(ecran: EcranCas, viewModel: CasViewModel) {
    OutlinedTextField(
            value = ecran.recherche, onValueChange = viewModel::chercher, singleLine = true,
            label = { Text(translate("cas.rechercher")) }, modifier = Modifier.fillMaxWidth()
    )
}

/** Cas reçus : lien à ouvrir, puis les cas par état (à traiter, en cours, avis rendus), le plus récent d'abord. */
@Composable
private fun BoiteDeReception(
        ecran: EcranCas, viewModel: CasViewModel, onOuvrir: (CasEnvoye) -> Unit, onDupliquer: (CasEnvoye) -> Unit,
        duplicatas: Map<String, String>, onOuvrirDuplicata: (String) -> Unit,
        onRetirer: (CasEnvoye) -> Unit
) {
    // Lien arrivé par l'adresse de la page (retiré de l'adresse à l'ouverture) : proposé une fois
    var lien by remember { mutableStateOf(fr.vetbrain.vetnutri_mp.Cas.LienRecuParLAdresse.prendre().orEmpty()) }
    Text(translate("cas.aide"), style = MaterialTheme.typography.body2)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        OutlinedTextField(
                value = lien, onValueChange = { lien = it.take(500) }, singleLine = true,
                label = { Text(translate("cas.lien.coller")) }, modifier = Modifier.weight(1f)
        )
        Button(
                onClick = { viewModel.ouvrirLien(lien, onOuvrir); lien = "" }, enabled = lien.isNotBlank() && !ecran.chargement,
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
        ) { Text(translate("cas.lien.ouvrir")) }
    }
    var aRendre by remember { mutableStateOf<CasEnvoye?>(null) }
    if (ecran.recus.isEmpty()) {
        Text(translate("cas.recus.aucun"), style = MaterialTheme.typography.body2, color = Color.Gray)
        return
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        FiltreReception.entries.forEach { filtre ->
            val nombre = ecran.recus.filtres(filtre).size
            val choisi = ecran.filtre == filtre
            OutlinedButton(
                    onClick = { viewModel.choisirFiltre(filtre) },
                    colors = ButtonDefaults.outlinedButtonColors(
                            backgroundColor = if (choisi) VetNutriColors.Primary.copy(alpha = 0.12f) else Color.Transparent,
                            contentColor = if (choisi) VetNutriColors.Primary else MaterialTheme.colors.onSurface
                    )
            ) { Text("${translate(filtre.cle)} ($nombre)", fontWeight = if (choisi) FontWeight.Bold else FontWeight.Normal) }
        }
    }
    if (ecran.recus.size > 5) ChampRechercheCas(ecran, viewModel)
    val montres = ecran.recus.filtres(ecran.filtre, ecran.recherche)
    if (montres.isEmpty()) Text(translate("cas.filtre.vide"), style = MaterialTheme.typography.body2, color = Color.Gray)
    aRendre?.let { cas ->
        ConfirmDialog(
                title = translate("cas.etat.rendre"),
                message = translate("cas.etat.rendre.confirmer", cas.title, cas.sender?.displayName ?: translate("consultation.auteur.inconnu")),
                confirmText = translate("cas.etat.rendre.oui"),
                onConfirm = { viewModel.changerEtat(cas, EtatCas.AVIS_RENDU); aRendre = null },
                onDismiss = { aRendre = null }
        )
    }
    montres.forEach { cas ->
        // Cas clos par son auteur : il reste dans la liste, sans rien à ouvrir
        if (!cas.open) {
            CarteCas(cas, ecran, onOuvrir = null) {
                // Le duplicata reste à soi : il s'ouvre encore
                duplicatas[cas.id]?.let { d ->
                    TextButton(onClick = { onOuvrirDuplicata(d) }) { Text(translate("cas.ouvrirDuplicata")) }
                    BoutonDeplacerDuplicata(cas, d)
                }
                TextButton(onClick = { onRetirer(cas) }) { Text(translate("cas.retirerDeMaListe")) }
            }
            return@forEach
        }
        CarteCas(cas, ecran, onOuvrir = { viewModel.ouvrir(cas, onOuvrir) }) {
            TextButton(onClick = { viewModel.ouvrir(cas, onOuvrir) }, enabled = !ecran.chargement) { Text(translate("cas.ouvrirFiche")) }
            // Étape suivante du suivi, lue par l'auteur ; un retour de référé n'attend pas d'avis : il se classe ;
            // un co-auteur suit le cas sans avis à rendre
            if (cas.coauthor) {
                Unit
            } else if (cas.replyTo != null) {
                if (cas.status != EtatCas.AVIS_RENDU) {
                    TextButton(onClick = { viewModel.changerEtat(cas, EtatCas.AVIS_RENDU) }, enabled = !ecran.chargement) { Text(translate("cas.classer")) }
                } else {
                    TextButton(onClick = { viewModel.changerEtat(cas, EtatCas.EN_COURS) }, enabled = !ecran.chargement) { Text(translate("cas.etat.reprendre")) }
                }
            } else when (cas.status) {
                EtatCas.AVIS_RENDU -> TextButton(onClick = { viewModel.changerEtat(cas, EtatCas.EN_COURS) }, enabled = !ecran.chargement) {
                    Text(translate("cas.etat.reprendre"))
                }
                else -> {
                    if (cas.status != EtatCas.EN_COURS) {
                        TextButton(onClick = { viewModel.changerEtat(cas, EtatCas.EN_COURS) }, enabled = !ecran.chargement) {
                            Text(translate("cas.etat.commencer"))
                        }
                    }
                    TextButton(onClick = { aRendre = cas }, enabled = !ecran.chargement) {
                        Text(translate("cas.etat.rendre"))
                    }
                }
            }
            // Lecture seule (choix de l'auteur) : pas de duplicata ; un duplicata existant s'ouvre
            val duplicata = duplicatas[cas.id]
            if (duplicata != null) {
                TextButton(onClick = { onOuvrirDuplicata(duplicata) }) { Text(translate("cas.ouvrirDuplicata")) }
                BoutonDeplacerDuplicata(cas, duplicata)
            } else if (!cas.readOnly && !cas.coauthor) {
                TextButton(onClick = { viewModel.lireContenu(cas, onDupliquer) }, enabled = !ecran.chargement) { Text(translate("cas.dupliquer")) }
            }
            TextButton(onClick = { onRetirer(cas) }) { Text(translate("cas.retirerDeMaListe")) }
        }
    }
}

/** Cas envoyés : pour chacun, qui l'a reçu, lu, et où en est son avis. */
@Composable
private fun SuiviDesEnvois(ecran: EcranCas, viewModel: CasViewModel, onOuvrir: (CasEnvoye) -> Unit, onSupprimer: (CasEnvoye) -> Unit) {
    if (ecran.envoyes.isEmpty()) {
        Text(translate("cas.envoyes.aucun"), style = MaterialTheme.typography.body2, color = Color.Gray)
        return
    }
    var aClore by remember { mutableStateOf<CasEnvoye?>(null) }
    aClore?.let { cas ->
        ConfirmDialog(
                title = translate("cas.retirerLien"),
                message = translate("cas.retirerLien.confirmer", cas.title),
                confirmText = translate("cas.retirerLien"),
                onConfirm = { viewModel.retirerLien(cas); aClore = null },
                onDismiss = { aClore = null }
        )
    }
    if (ecran.envoyes.size > 5) ChampRechercheCas(ecran, viewModel)
    val montres = ecran.envoyes.recherches(ecran.recherche)
    if (montres.isEmpty()) Text(translate("cas.filtre.vide"), style = MaterialTheme.typography.body2, color = Color.Gray)
    montres.forEach { cas ->
        CarteCas(cas, ecran, onOuvrir = { viewModel.ouvrir(cas, onOuvrir) }) {
            TextButton(onClick = { viewModel.ouvrir(cas, onOuvrir) }, enabled = !ecran.chargement) { Text(translate("cas.ouvrirFiche")) }
            // Retour de référé reçu en réponse à ce cas
            ecran.recus.filter { it.replyTo?.id == cas.id && it.open }.forEach { retour ->
                TextButton(onClick = { viewModel.ouvrir(retour, onOuvrir) }, enabled = !ecran.chargement) {
                    Text(translate("cas.retourRecu", retour.sender?.displayName ?: translate("consultation.auteur.inconnu")), color = VetNutriColors.Primary)
                }
            }
            if (cas.open) TextButton(onClick = { aClore = cas }) { Text(translate("cas.retirerLien")) }
            TextButton(onClick = { onSupprimer(cas) }) { Text(translate("cas.supprimer"), color = VetNutriColors.Error) }
        }
    }
}

/** Une ligne par destinataire : reçu, lu, en cours, avis rendu. */
@Composable
private fun SuiviDestinataires(cas: CasEnvoye) {
    val destinataires = cas.recipients ?: return
    // Adresses saisies : envoyées, sans dire si elles avaient un compte
    cas.invitations.orEmpty().forEach { i ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            Text(i.email, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
            Text(translate("cas.suivi.courriel", dateHeureIsoLisible(i.sentAt)), style = MaterialTheme.typography.body2, color = Color.Gray)
        }
    }
    if (destinataires.isEmpty()) {
        if (cas.invitations.isNullOrEmpty())
            Text(translate("cas.suivi.personne"), style = MaterialTheme.typography.body2, color = Color.Gray)
        return
    }
    destinataires.forEach { d ->
        val (texte, couleur) = when {
            d.status == EtatCas.AVIS_RENDU -> translate("cas.suivi.rendu", dateHeureIsoLisible(d.statusAt)) to VetNutriColors.Primary
            d.status == EtatCas.EN_COURS -> translate("cas.suivi.enCours", dateHeureIsoLisible(d.statusAt)) to VetNutriColors.Primary
            d.seenAt != null -> translate("cas.suivi.lu", dateHeureIsoLisible(d.seenAt)) to Color.Gray
            else -> translate("cas.suivi.recu", dateHeureIsoLisible(d.receivedAt)) to Color.Gray
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            Text(d.displayName ?: translate("consultation.auteur.inconnu"), style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
            if (d.coauthor) Text(translate("cas.suivi.coauteur"), style = MaterialTheme.typography.caption, color = Color.Gray)
            Text(texte, style = MaterialTheme.typography.body2, color = couleur)
        }
    }
}

/** Copie [lien] et le dit : un lien de cas n'est montré qu'une fois. */
@Composable
private fun BoutonCopierLien(lien: String) {
    val copier = rememberCopierTexte()
    var copie by remember(lien) { mutableStateOf(false) }
    OutlinedButton(onClick = { copier(lien); copie = true }) {
        Text(translate(if (copie) "cas.lien.copie" else "cas.lien.copier"))
    }
}

/** Boîtes de dépôt du compte : liens permanents à donner (à ses étudiants) pour recevoir leurs cas. */
@Composable
private fun BoitesDeDepot(ecran: EcranCas, viewModel: CasViewModel) {
    var nom by remember { mutableStateOf("") }
    var aSupprimer by remember { mutableStateOf<BoiteDepot?>(null) }
    Text(translate("cas.depot.titre"), style = MaterialTheme.typography.h6)
    Text(translate("cas.depot.aide"), style = MaterialTheme.typography.body2)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        OutlinedTextField(
                value = nom, onValueChange = { nom = it.take(200) }, singleLine = true,
                label = { Text(translate("cas.depot.nom")) }, modifier = Modifier.weight(1f)
        )
        OutlinedButton(onClick = { viewModel.creerBoite(nom); nom = "" }, enabled = nom.isNotBlank() && !ecran.chargement) {
            Text(translate("cas.depot.creer"))
        }
    }
    ecran.boites.forEach { boite ->
        val lien = viewModel.lienDeLaBoite(boite)
        Card(modifier = Modifier.fillMaxWidth(), elevation = 1.dp) {
            Column(Modifier.padding(AppSizes.paddingMedium), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(boite.title, style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.Medium)
                Text(
                        listOf(translate("cas.depot.deposes", boite.cases.toString()), dateHeureIsoLisible(boite.createdAt)).joinToString(" · "),
                        style = MaterialTheme.typography.caption, color = Color.Gray
                )
                SelectionContainer { Text(lien, style = MaterialTheme.typography.body2) }
                Row {
                    BoutonCopierLien(lien)
                    TextButton(onClick = { aSupprimer = boite }) { Text(translate("cas.supprimer"), color = VetNutriColors.Error) }
                }
            }
        }
    }
    aSupprimer?.let { boite ->
        ConfirmDialog(
                title = translate("cas.depot.supprimer"),
                message = translate("cas.depot.supprimer.confirmer", boite.title),
                onConfirm = { viewModel.supprimerBoite(boite); aSupprimer = null },
                onDismiss = { aSupprimer = null },
                confirmText = translate("cas.supprimer"),
                dismissText = translate("general.cancel")
        )
    }
}

/** Ce qui décrit un cas en une ligne : auteur ou lecteurs, date, nature, commentaires, état du lien. */
private fun resumeDuCas(cas: CasEnvoye): String = listOfNotNull(
        // Le suivi par destinataire dit déjà qui a lu : le compte global ne sert qu'aux envois par lien
        if (cas.mine) cas.readers?.takeIf { cas.recipients.isNullOrEmpty() && cas.invitations.isNullOrEmpty() }?.let { translate("cas.lecteurs", it.toString()) }
        else translate("cas.de", cas.sender?.displayName ?: translate("consultation.auteur.inconnu")),
        dateHeureIsoLisible(cas.createdAt),
        cas.dropbox?.let { translate("cas.depot.dans", it) },
        cas.replyTo?.let { translate("cas.retour.sur", it.title) },
        translate(if (cas.viaEmail) "cas.adresse.courriel" else "cas.adresse").takeIf { cas.addressed && cas.replyTo == null },
        when {
            !cas.live -> translate("cas.fige.court")
            cas.updatedAt != null -> translate("cas.vivant.majLe", dateHeureIsoLisible(cas.updatedAt))
            else -> translate("cas.vivant.court")
        },
        translate("cas.commentaires", cas.comments.toString(), cas.openComments.toString()).takeIf { cas.open || cas.mine },
        when {
            cas.revoked && !cas.mine -> translate("cas.etat.closParAuteur")
            cas.revoked -> translate("cas.etat.retire")
            !cas.open -> translate("cas.etat.expire")
            else -> cas.expiresAt?.let { translate("cas.etat.jusquau", dateHeureIsoLisible(it)) }
        }
).joinToString(" · ")

@Composable
private fun CarteCas(cas: CasEnvoye, ecran: EcranCas, onOuvrir: (() -> Unit)?, actions: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(enabled = onOuvrir != null && ecran.ouverture == null) { onOuvrir?.invoke() }, elevation = 1.dp) {
        Column(Modifier.padding(AppSizes.paddingMedium), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                    cas.title, style = MaterialTheme.typography.subtitle1,
                    fontWeight = if (cas.aDuNouveau) FontWeight.Bold else FontWeight.Medium
            )
            // Pastilles sous le titre, à la ligne si besoin : le titre garde toute la largeur
            FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 4.dp) {
                if (!cas.open && !cas.mine) Pastille(translate("cas.pastille.clos"), Color.Gray)
                // Cas clos : ni urgence ni compteurs, plus rien n'attend
                if (cas.open) when (cas.urgency) {
                    UrgenceCas.URGENT -> Pastille(translate(UrgenceCas.cle(UrgenceCas.URGENT)), VetNutriColors.Error)
                    UrgenceCas.SOUS_48H -> Pastille(translate(UrgenceCas.cle(UrgenceCas.SOUS_48H)), VetNutriColors.Primary)
                }
                if (cas.replyTo != null) Pastille(translate("cas.retourDeRefere"), VetNutriColors.Primary)
                if (cas.coauthor) Pastille(translate("cas.pastille.coauteur"), VetNutriColors.Primary)
                if (cas.readOnly) Pastille(translate("cas.pastille.lectureSeule"), Color.Gray)
                if (cas.open && cas.unread) Pastille(translate("cas.nouveau"), VetNutriColors.Primary)
                if (cas.open && cas.newComments > 0) Pastille(translate("cas.nouveauxCommentaires", cas.newComments.toString()), VetNutriColors.Primary)
                if (cas.open && cas.contentChanged) Pastille(translate("cas.misAJour"), VetNutriColors.Primary)
                when (cas.status) {
                    EtatCas.EN_COURS -> if (!cas.coauthor) Pastille(translate("cas.filtre.enCours"), Color.Gray)
                    EtatCas.AVIS_RENDU -> Pastille(translate(if (cas.replyTo != null) "cas.classe" else "cas.etat.rendu"), Color.Gray)
                }
            }
            Text(resumeDuCas(cas), style = MaterialTheme.typography.caption, color = Color.Gray)
            cas.message?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.body2, maxLines = 2) }
            if (cas.mine) SuiviDestinataires(cas)
            if (ecran.ouverture == cas.id) {
                Text(translate("cas.ouverture"), style = MaterialTheme.typography.caption, color = VetNutriColors.Primary)
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
            }
            // Actions à la ligne sur un écran étroit
            FlowRow(mainAxisSpacing = 0.dp, crossAxisSpacing = 0.dp) { actions() }
        }
    }
}

/**
 * Bandeau de la fiche animal qui montre un cas : titre, auteur, nature (figé ou vivant) et accès
 * aux commentaires. [onActualiser] (auteur) : renvoie la fiche maintenant (cas vivant), ou envoie
 * la fiche du moment dans le même fil (cas figé, « Mettre à jour le cas »).
 */
@Composable
fun BandeauCas(ecran: EcranCas, cas: CasEnvoye, panneauOuvert: Boolean, onPanneau: () -> Unit, onActualiser: (() -> Unit)?) {
    Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().background(VetNutriColors.Primary.copy(alpha = 0.08f)).padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Icon(Icons.Default.RateReview, contentDescription = null, tint = VetNutriColors.Primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(cas.title, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                    listOfNotNull(
                            if (cas.mine) translate("cas.envoyeParMoi") else translate("cas.de", cas.sender?.displayName ?: translate("consultation.auteur.inconnu")),
                            when {
                                !cas.live -> translate("cas.fige.court")
                                cas.updatedAt != null -> translate("cas.vivant.majLe", dateHeureIsoLisible(cas.updatedAt))
                                else -> translate("cas.vivant.court")
                            },
                            translate("cas.anonymise").takeIf { cas.anonymized && !cas.mine }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        onActualiser?.let { TextButton(onClick = it, enabled = !ecran.chargement) { Text(translate(if (cas.live) "cas.vivant.actualiser" else "cas.miseAJour")) } }
        TextButton(onClick = onPanneau) {
            val aTraiter = ecran.commentaires.count { it.parentId == null && !it.resolved }
            Text(translate(if (panneauOuvert) "cas.panneau.masquer" else "cas.panneau.montrer", ecran.commentaires.size.toString(), aTraiter.toString()))
        }
    }
}

/**
 * Commentaires d'un cas, à côté de la fiche animal : sur l'ensemble du cas, sur la consultation
 * et la ration affichées (et chacun de ses aliments), puis ceux des autres éléments de la fiche,
 * qu'[onAfficher] montre. Les accroches sont les identifiants de la fiche de l'auteur
 * ([identifiantDansLeCas]) : les mêmes pour l'auteur et pour chaque lecteur.
 */
@Composable
fun PanneauCommentairesCas(
        ecran: EcranCas,
        cas: CasEnvoye,
        viewModel: CasViewModel,
        animal: AnimalEv,
        consultation: ConsultationEv?,
        ration: Ration?,
        onAfficher: (ConsultationEv, rationId: String?) -> Unit,
        modifier: Modifier = Modifier
) {
    var saisie by remember { mutableStateOf<SaisieCommentaire?>(null) }
    // Éléments du cas lus dans son contenu : la fiche ne charge les rations que de la consultation affichée
    val elements = remember(cas.id, cas.content) { elementsDuCas(cas.content) }
    Column(
            modifier = modifier.verticalScroll(rememberScrollState()).padding(AppSizes.paddingMedium),
            verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        Text(translate("cas.panneau.titre"), style = MaterialTheme.typography.h6)
        ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
        cas.message?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.body2) }
        Text(translate(if (cas.live) "cas.vivant.aide" else "cas.fige"), style = MaterialTheme.typography.caption, color = Color.Gray)
        // Les destinataires d'un même cas lisent les commentaires les uns des autres
        if (cas.coauthor) Text(translate("cas.coauteur.aide"), style = MaterialTheme.typography.caption, color = VetNutriColors.Primary)
        cas.otherRecipients?.takeIf { it > 0 && !cas.mine }?.let { n ->
            Text(translate("cas.panneau.autresLecteurs", n.toString()), style = MaterialTheme.typography.caption, color = VetNutriColors.Primary)
        }

        Text(translate("cas.panneau.ensemble"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
        BlocCommentaires(ecran, AncreCas.CAS, null, translate("cas.general"), viewModel) { saisie = it }

        val affiches = mutableSetOf<Pair<String, String?>>(AncreCas.CAS to null)
        consultation?.let { c ->
            val id = identifiantDansLeCas(c.uuid)
            affiches += AncreCas.CONSULTATION to id
            Divider()
            Text(translate("cas.panneau.consultation", libelleConsultation(c)), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
            BlocCommentaires(ecran, AncreCas.CONSULTATION, id, translate("cas.consultation"), viewModel) { saisie = it }
        }
        ration?.let { r ->
            val id = identifiantDansLeCas(r.uuid)
            affiches += AncreCas.RATION to id
            Divider()
            Text(translate("cas.panneau.ration", libelleRation(r)), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
            BlocCommentaires(ecran, AncreCas.RATION, id, libelleRation(r), viewModel) { saisie = it }
            r.alimentMutableList.forEach { ligne ->
                val idLigne = identifiantDansLeCas(ligne.uuid)
                affiches += AncreCas.LIGNE to idLigne
                val nom = ligne.aliment?.nom?.takeIf { it.isNotBlank() } ?: translate("cas.aliment")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(nom, style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
                    Text(translate("cas.quantite", ligne.quantite.toString()), style = MaterialTheme.typography.caption)
                }
                BlocCommentaires(ecran, AncreCas.LIGNE, idLigne, nom, viewModel, discret = true) { saisie = it }
            }
        }

        // Commentaires des éléments qui ne sont pas à l'écran : nommés, et affichables d'un clic
        val ailleurs = ecran.commentaires.filter { it.parentId == null && (it.anchorType to it.anchorId) !in affiches }
                .groupBy { it.anchorType to it.anchorId }
        if (ailleurs.isNotEmpty()) {
            Divider()
            Text(translate("cas.panneau.ailleurs"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
            ailleurs.forEach { (ancre, _) ->
                val element = ancre.second?.let { elements[ancre.first to it] }
                val libelle = element?.let { libelleElement(it) } ?: translate("cas.panneau.elementAbsent")
                // Consultation de la fiche affichée qui porte cet élément (identifiants préfixés dans une fiche de lecture)
                val cible = element?.let { e -> animal.consultations.firstOrNull { identifiantDansLeCas(it.uuid) == e.consultationId } }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(libelle, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    if (element != null && cible != null) {
                        TextButton(onClick = {
                            onAfficher(cible, element.rationId?.let { cible.uuid.removeSuffix(element.consultationId) + it })
                        }) { Text(translate("cas.panneau.afficher"), style = MaterialTheme.typography.caption) }
                    }
                }
                BlocCommentaires(ecran, ancre.first, ancre.second, libelle, viewModel, discret = true) { saisie = it }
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

private fun libelleConsultation(c: ConsultationEv): String =
        listOfNotNull(c.date?.enTexte(), c.objectConsult.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { translate("cas.consultation") }

private fun libelleRation(r: Ration): String = r.name.ifBlank { translate("cas.ration") }

private fun libelleElement(e: ElementCas): String = listOfNotNull(
        e.date?.enTexte(),
        e.objet.takeIf { it.isNotBlank() && e.rationId == null },
        e.rationId?.let { e.ration?.takeIf { nom -> nom.isNotBlank() } ?: translate("cas.ration") },
        e.aliment?.let { it.ifBlank { translate("cas.aliment") } }
).joinToString(" · ").ifBlank { translate("cas.consultation") }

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
    var aSupprimer by remember(commentaire.id) { mutableStateOf(false) }
    if (aSupprimer) ConfirmDialog(
            title = translate("cas.commentaire.supprimer.titre"),
            // Le serveur efface aussi les réponses des autres comptes
            message = translate(if (commentaire.parentId == null) "cas.commentaire.supprimer.confirmer" else "cas.commentaire.supprimer.reponse"),
            confirmText = translate("cas.commentaire.supprimer"),
            onConfirm = { aSupprimer = false; viewModel.supprimerCommentaire(commentaire) },
            onDismiss = { aSupprimer = false },
            isDestructive = true
    )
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        onRepondre?.let { TextButton(onClick = it, enabled = !occupe) { Text(translate("cas.repondre"), style = MaterialTheme.typography.caption) } }
        if (commentaire.parentId == null) {
            TextButton(onClick = { viewModel.traiter(commentaire, !commentaire.resolved) }, enabled = !occupe) {
                Text(translate(if (commentaire.resolved) "cas.rouvrir" else "cas.marquerTraite"), style = MaterialTheme.typography.caption)
            }
        }
        if (commentaire.mine) {
            IconButton(onClick = { aSupprimer = true }, enabled = !occupe, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Delete, contentDescription = translate("cas.commentaire.supprimer"), tint = VetNutriColors.Error, modifier = Modifier.size(18.dp))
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
 * « Envoyer pour avis ou correction » (fiche animal) : envoie la fiche entière de l'animal, figée
 * ou vivante, puis montre le lien à transmettre ; avec le lien de dépôt d'un enseignant, le cas
 * lui parvient directement. Zone centrale qui défile et boutons toujours visibles ; plein écran
 * sous 600 dp. Le choix dans l'annuaire se fait dans le dialogue même (pas de second dialogue).
 */
@Composable
fun DialogueEnvoyerCas(
        viewModel: CasViewModel,
        animal: AnimalEv,
        exporterAnimal: suspend () -> String,
        onDismiss: () -> Unit
) {
    val ecran by viewModel.ecran.collectAsState()
    var titreSaisi by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var anonymiserSaisi by remember { mutableStateOf<Boolean?>(null) }
    var vivant by remember { mutableStateOf(false) }
    var limite by remember { mutableStateOf(false) }
    // Jamais prérempli : un cas adressé partirait aussi dans la boîte (repris d'un clic)
    var depot by remember { mutableStateOf("") }
    var urgence by remember { mutableStateOf(UrgenceCas.ROUTINE) }
    var choixDestinataires by remember { mutableStateOf(false) }
    LaunchedEffect(viewModel) { viewModel.chargerContacts() }
    var lectureSeule by remember { mutableStateOf(false) }
    var courriel by remember { mutableStateOf("") }
    var courriels by remember { mutableStateOf(listOf<String>()) }
    val destinataires = ecran.destinatairesChoisis
    LaunchedEffect(viewModel) { if (ecran.recus.isEmpty()) viewModel.chargerEnSilence() }
    // Fiche dupliquée d'un cas reçu : retour de référé proposé à son auteur, déjà choisi
    val duplicataDe = casRecuDOrigine(animal.uuid, ecran.recus)
    var retourChoisi by remember(duplicataDe?.id) { mutableStateOf(duplicataDe?.id) }
    // Ailleurs, le choix d'un retour reste replié derrière « C'est un retour de référé »
    var montrerRetour by remember { mutableStateOf(false) }
    var menuRetour by remember { mutableStateOf(false) }
    val origine = ecran.recus.firstOrNull { it.id == retourChoisi && !it.mine }
    val reponseA = origine?.id
    // Un retour revient à l'auteur, qui connaît l'animal : pas d'anonymisation proposée d'office
    val anonymiser = anonymiserSaisi ?: (reponseA == null)
    val titre = titreSaisi ?: titreProposeDuCas(animal, anonymiser, origine?.title)
    val nombre = destinataires.size + courriels.size + (if (reponseA != null) 1 else 0)
    val adresse = destinataires.isNotEmpty() || courriels.isNotEmpty() || reponseA != null
    val fermer = { viewModel.oublierLien(); viewModel.effacerMessage(); onDismiss() }
    val lien = ecran.lienCree
    val envoyer: () -> Unit = {
        viewModel.envoyer(
                titre, message, animal.uuid, anonymiser,
                OptionsEnvoiCas(
                        joursValidite = if (limite) 30 else null, vivant = vivant, depot = depot,
                        destinataires = destinataires.map { it.userId }, urgence = urgence,
                        courriels = courriels + listOf(courriel.trim()).filter { adresseValide(it) && courriels.none { c -> c.equals(it, true) } },
                        reponseA = reponseA, lectureSeule = lectureSeule
                ),
                exporterAnimal
        )
        Unit
    }
    DialogueAdaptatif(
            titre = translate("cas.envoyer"),
            onDismiss = fermer,
            boutons = {
                TextButton(onClick = fermer) { Text(translate(if (lien == null) "general.cancel" else "examens.fermer")) }
                if (lien == null) {
                    Button(
                            onClick = envoyer,
                            enabled = titre.isNotBlank() && !ecran.chargement && ecran.disponible,
                            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                    ) {
                        Text(translate(when {
                            reponseA != null && destinataires.isEmpty() && courriels.isEmpty() -> "cas.envoi.retour.bouton"
                            adresse -> "cas.envoi.adresser.bouton"
                            depot.isBlank() -> "cas.envoi.envoyer"
                            else -> "cas.envoi.deposer"
                        }))
                    }
                }
            }
    ) {
        if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
        if (!ecran.disponible) Text(translate("cas.sansCompte"))
        if (lien != null) {
            ecran.depotFait?.let { boite ->
                Text(
                        translate("cas.depot.fait", boite.title, boite.owner?.displayName ?: translate("consultation.auteur.inconnu")),
                        style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium
                )
            }
            if (ecran.adresseA.isNotEmpty()) {
                Text(
                        translate(if (ecran.adresseParCourriel) "cas.adresse.fait" else "cas.adresse.fait.comptes", ecran.adresseA.joinToString(", ")),
                        style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium
                )
            }
            // Cas adressé ou déposé : le destinataire l'a déjà ; le lien ne sert qu'à le transmettre à un tiers
            var montrerLien by remember(lien) { mutableStateOf(ecran.depotFait == null && ecran.adresseA.isEmpty()) }
            if (montrerLien) {
                Text(translate(if (ecran.depotFait == null && ecran.adresseA.isEmpty()) "cas.envoi.fait" else "cas.envoi.fait.depot"), style = MaterialTheme.typography.body2)
                SelectionContainer { Text(lien, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium) }
                BoutonCopierLien(lien)
                Text(translate("cas.envoi.unique"), style = MaterialTheme.typography.caption)
            } else {
                TextButton(onClick = { montrerLien = true }) { Text(translate("cas.lien.montrer"), style = MaterialTheme.typography.caption) }
            }
        } else {
            Text(translate("cas.envoi.aide"), style = MaterialTheme.typography.body2)
            // Dernière boîte de dépôt utilisée : proposée d'abord (un étudiant renvoie souvent au même enseignant)
            if (depot.isBlank() && ecran.dernierDepot.isNotBlank() && !adresse) {
                OutlinedButton(onClick = { depot = ecran.dernierDepot; viewModel.verifierDepot(ecran.dernierDepot) }, modifier = Modifier.fillMaxWidth()) {
                    Text(translate("cas.envoi.depot.reprendre"))
                }
            }
            // Retour de référé : à l'auteur d'un cas reçu
            val recusPossibles = ecran.recus.filter { !it.mine && it.open }
            if (recusPossibles.isNotEmpty() && (duplicataDe != null || montrerRetour || origine != null)) {
                Box {
                    OutlinedButton(onClick = { menuRetour = true }) {
                        Text(
                                origine?.let { o -> translate("cas.envoi.retour", o.sender?.displayName ?: translate("consultation.auteur.inconnu"), o.title) }
                                        ?: translate("cas.envoi.retour.choisir"),
                                fontWeight = if (origine != null) FontWeight.Medium else FontWeight.Normal
                        )
                    }
                    DropdownMenu(expanded = menuRetour, onDismissRequest = { menuRetour = false }) {
                        DropdownMenuItem(onClick = { retourChoisi = null; montrerRetour = false; menuRetour = false }) { Text(translate("cas.envoi.retour.aucun")) }
                        recusPossibles.forEach { c ->
                            DropdownMenuItem(onClick = { retourChoisi = c.id; menuRetour = false }) {
                                Text(translate("cas.envoi.retour", c.sender?.displayName ?: translate("consultation.auteur.inconnu"), c.title))
                            }
                        }
                    }
                }
            } else if (recusPossibles.isNotEmpty()) {
                TextButton(onClick = { montrerRetour = true }) { Text(translate("cas.envoi.retour.montrer"), style = MaterialTheme.typography.caption) }
            }
            // Destinataires choisis dans l'annuaire : ils reçoivent le cas sans lien
            Text(translate("cas.envoi.adresser"), style = MaterialTheme.typography.subtitle2)
            destinataires.forEach { d ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                            listOfNotNull(d.displayName, d.structure).joinToString(" · "),
                            style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.retirerDestinataire(d.userId) }) { Text(translate("cas.envoi.adresser.retirer")) }
                }
            }
            // Correspondants récents et collègues : un clic, sans passer par l'annuaire
            val suggestions = ecran.contacts.suggestions().filter { c -> destinataires.none { it.userId == c.userId } }
            if (suggestions.isNotEmpty() && nombre < CasViewModel.DESTINATAIRES_MAX) {
                Text(translate("cas.envoi.contacts"), style = MaterialTheme.typography.caption, color = Color.Gray)
                FlowRow(mainAxisSpacing = AppSizes.paddingSmall) {
                    suggestions.take(8).forEach { c ->
                        OutlinedButton(onClick = { viewModel.ajouterContact(c) }, enabled = ecran.disponible) {
                            Text(
                                    listOfNotNull(c.displayName, c.workspace).joinToString(" · "),
                                    style = MaterialTheme.typography.body2, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            if (choixDestinataires) {
                ChoixDestinatairesIntegre(ecran, viewModel) { choixDestinataires = false }
            } else {
                OutlinedButton(onClick = { choixDestinataires = true }, enabled = ecran.disponible && nombre < CasViewModel.DESTINATAIRES_MAX) {
                    Text(translate(if (destinataires.isEmpty()) "cas.envoi.adresser.choisir" else "cas.envoi.adresser.autre"))
                }
            }
            // Par adresse électronique : compte existant → reçu dans l'application ; sinon invitation à s'inscrire
            courriels.forEach { c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { courriels = courriels - c }) { Text(translate("cas.envoi.adresser.retirer")) }
                }
            }
            val ajouterCourriel = {
                val c = courriel.trim()
                if (adresseValide(c) && courriels.none { it.equals(c, ignoreCase = true) } && nombre < CasViewModel.DESTINATAIRES_MAX) {
                    courriels = courriels + c
                    courriel = ""
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                OutlinedTextField(
                        value = courriel, onValueChange = { courriel = it.take(254) }, singleLine = true,
                        label = { Text(translate("cas.envoi.courriel")) }, modifier = Modifier.weight(1f),
                        isError = courriel.isNotBlank() && !adresseValide(courriel)
                )
                TextButton(onClick = ajouterCourriel, enabled = adresseValide(courriel) && nombre < CasViewModel.DESTINATAIRES_MAX) {
                    Text(translate("cas.envoi.courriel.ajouter"))
                }
            }
            Text(translate("cas.envoi.courriel.aide"), style = MaterialTheme.typography.caption, color = Color.Gray)
            if (nombre >= 2) {
                Text(translate("cas.envoi.plusieurs"), style = MaterialTheme.typography.caption, color = VetNutriColors.Primary)
            }
            // Urgence toujours visible ; elle ne compte que pour un cas adressé (le dit si ce n'est pas le cas)
            Text(translate("cas.envoi.urgence"), style = MaterialTheme.typography.subtitle2)
            // Sur un téléphone, les choix passent à la ligne au lieu d'être coupés
            FlowRow {
                UrgenceCas.TOUTES.forEach { valeur ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { urgence = valeur }.padding(end = AppSizes.paddingSmall)) {
                        RadioButton(
                                selected = urgence == valeur, onClick = { urgence = valeur },
                                colors = RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary)
                        )
                        Text(translate(UrgenceCas.cle(valeur)), style = MaterialTheme.typography.body2)
                    }
                }
            }
            if (!adresse && urgence != UrgenceCas.ROUTINE) {
                Text(translate("cas.envoi.urgence.sansDestinataire"), style = MaterialTheme.typography.caption, color = Color.Gray)
            }
            OutlinedTextField(
                    value = titre, onValueChange = { titreSaisi = it.take(200) }, singleLine = true,
                    label = { Text(translate("cas.envoi.titre")) }, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                    value = message, onValueChange = { message = it.take(2000) }, minLines = 2,
                    label = { Text(translate("cas.envoi.message")) }, modifier = Modifier.fillMaxWidth()
            )
            if (anonymiser) Text(translate("cas.envoi.message.aide"), style = MaterialTheme.typography.caption, color = Color.Gray)
            listOf(false to "cas.envoi.fige", true to "cas.envoi.vivant").forEach { (valeur, cle) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { vivant = valeur }) {
                    RadioButton(
                            selected = vivant == valeur, onClick = { vivant = valeur },
                            colors = RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary)
                    )
                    Text(translate(cle), style = MaterialTheme.typography.body2)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { anonymiserSaisi = !anonymiser }) {
                Checkbox(checked = anonymiser, onCheckedChange = { anonymiserSaisi = it }, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
                Text(translate("cas.envoi.anonymiser"), style = MaterialTheme.typography.body2)
            }
            Text(
                    translate(if (anonymiser) "cas.envoi.anonymiser.aide" else if (reponseA != null) "cas.envoi.anonymiser.retour" else "cas.envoi.anonymiser.non"),
                    style = MaterialTheme.typography.caption, color = if (anonymiser || reponseA != null) Color.Gray else VetNutriColors.Error
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { limite = !limite }) {
                Checkbox(checked = limite, onCheckedChange = { limite = it }, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
                Text(translate("cas.envoi.limite"), style = MaterialTheme.typography.body2)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { lectureSeule = !lectureSeule }) {
                Checkbox(checked = lectureSeule, onCheckedChange = { lectureSeule = it }, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
                Text(translate("cas.envoi.lectureSeule"), style = MaterialTheme.typography.body2)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                OutlinedTextField(
                        value = depot, onValueChange = { depot = it.take(500); if (ecran.boiteVerifiee != null) viewModel.oublierBoiteVerifiee() },
                        singleLine = true, label = { Text(translate("cas.envoi.depot")) }, modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { viewModel.verifierDepot(depot) }, enabled = depot.isNotBlank() && !ecran.chargement) {
                    Text(translate("cas.envoi.depot.verifier"))
                }
            }
            val boite = ecran.boiteVerifiee
            Text(
                    if (boite != null && depot.isNotBlank()) {
                        translate("cas.depot.reconnu", boite.title, boite.owner?.displayName ?: translate("consultation.auteur.inconnu"))
                    } else translate("cas.envoi.depot.aide"),
                    style = MaterialTheme.typography.caption,
                    color = if (boite != null && depot.isNotBlank()) VetNutriColors.Primary else Color.Gray
            )
        }
        ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
    }
}

/**
 * Titre proposé d'un cas : « Retour : <titre d'origine> » pour un retour de référé, sinon l'espèce
 * et le motif de la dernière consultation, précédés du nom de l'animal (ou de « Cas pour avis »
 * s'il est anonymisé ; le motif perd alors les noms de l'animal et du propriétaire).
 */
private fun titreProposeDuCas(animal: AnimalEv, anonymiser: Boolean, retourDe: String?): String {
    if (retourDe != null) return translate("cas.envoi.titre.retour", retourDe).take(200)
    val espece = (if (animal.estTroupeau) animal.especesTroupeau() else listOf(animal.getEspece()))
            .joinToString(", ") { it.translateEnum() }
    val motif = animal.consultations.filter { it.objectConsult.isNotBlank() }.maxByOrNull { it.date?.toEpochDays() ?: Long.MIN_VALUE }
            ?.objectConsult?.trim()?.lineSequence()?.firstOrNull()
            ?.let { if (anonymiser) effacerNoms(it, listOf(animal.nom, animal.ownerName)) else it }
            ?.let { if (it.length > 60) it.take(59).trimEnd() + "…" else it }
    return listOfNotNull(
            if (anonymiser) translate("cas.envoi.titre.anonyme") else animal.nom.ifBlank { translate("cas.envoi.titre.anonyme") },
            espece.takeIf { it.isNotBlank() },
            motif?.takeIf { it.isNotBlank() }
    ).joinToString(" · ").take(200)
}

/** Choix des destinataires dans l'annuaire, dans le dialogue d'envoi même. */
@Composable
private fun ChoixDestinatairesIntegre(ecran: EcranCas, viewModel: CasViewModel, onFini: () -> Unit) {
    LaunchedEffect(viewModel) { viewModel.chargerAnnuaire() }
    Card(modifier = Modifier.fillMaxWidth(), elevation = 0.dp, backgroundColor = VetNutriColors.Primary.copy(alpha = 0.05f)) {
        Column(Modifier.padding(AppSizes.paddingSmall), verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            if (!ecran.annuaireDisponible) {
                Text(translate("annuaire.indisponible"), style = MaterialTheme.typography.body2, color = Color.Gray)
            } else {
                Text(translate("annuaire.choix.aide", CasViewModel.DESTINATAIRES_MAX.toString()), style = MaterialTheme.typography.body2)
                // Inscription lue : le type proposé d'abord en dépend
                if (ecran.monAnnuaire != null) {
                    RechercheAnnuaire(
                            ecran, viewModel, ecran.monAnnuaire.typeProposeParDefaut(),
                            choisis = ecran.destinatairesChoisis.map { it.userId }.toSet(),
                            onChoisir = { viewModel.ajouterDestinataire(it) }
                    )
                }
            }
            TextButton(onClick = onFini) { Text(translate("annuaire.choix.fini", ecran.destinatairesChoisis.size.toString())) }
        }
    }
}

/**
 * Dialogue dont le contenu défile entre un titre et des boutons toujours visibles ; plein écran
 * sous [AppSizes.breakpointCompact].
 */
@Composable
fun DialogueAdaptatif(
        titre: String,
        onDismiss: () -> Unit,
        boutons: @Composable () -> Unit,
        contenu: @Composable () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val compact = maxWidth < AppSizes.breakpointCompact
            Surface(
                    shape = if (compact) RoundedCornerShape(0.dp) else MaterialTheme.shapes.medium,
                    elevation = 8.dp,
                    modifier = if (compact) Modifier.fillMaxSize()
                    else Modifier.widthIn(max = 640.dp).fillMaxWidth(0.9f).heightIn(max = maxHeight * 0.9f)
            ) {
                Column(Modifier.padding(AppSizes.paddingMedium)) {
                    Text(titre, style = MaterialTheme.typography.h6, modifier = Modifier.padding(bottom = AppSizes.paddingSmall))
                    Column(
                            modifier = Modifier.weight(1f, fill = compact).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                    ) { contenu() }
                    Divider(Modifier.padding(vertical = AppSizes.paddingSmall))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        boutons()
                    }
                }
            }
        }
    }
}

/**
 * Déplacement du duplicata d'un cas reçu vers un autre espace du compte (version web : fourni par
 * `AppNavHost` quand le compte a un autre espace où écrire ; null ailleurs, bouton masqué).
 */
val LocalDeplacerDuplicata = androidx.compose.runtime.staticCompositionLocalOf<((cas: CasEnvoye, animalId: String) -> Unit)?> { null }

@Composable
private fun BoutonDeplacerDuplicata(cas: CasEnvoye, animalId: String) {
    val deplacer = LocalDeplacerDuplicata.current ?: return
    TextButton(onClick = { deplacer(cas, animalId) }) { Text(translate("cas.deplacer")) }
}
