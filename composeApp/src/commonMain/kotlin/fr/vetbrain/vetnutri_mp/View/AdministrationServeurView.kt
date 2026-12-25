package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Compte.AnnonceSite
import fr.vetbrain.vetnutri_mp.Compte.NatureAnnonce
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Administration.AlerteServeur
import fr.vetbrain.vetnutri_mp.Administration.DetailOrganisation
import fr.vetbrain.vetnutri_mp.Administration.FicheCompte
import fr.vetbrain.vetnutri_mp.Administration.MembreAdmin
import fr.vetbrain.vetnutri_mp.Administration.OrganisationAdmin
import fr.vetbrain.vetnutri_mp.Administration.StatutCompte
import fr.vetbrain.vetnutri_mp.Administration.tailleArrondie
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Compte.RoleEspace
import fr.vetbrain.vetnutri_mp.Compte.TypeOrganisation
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.ViewModel.AdministrationSiteViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EcranAdministration

/** Date lisible, ou « jamais ». */
@Composable
private fun dateOuJamais(iso: String?): String = iso?.let { dateHeureIsoLisible(it) } ?: translate("admin.comptes.jamais")

private fun roleLisible(role: String, typeEspace: String): String =
        translate(RoleEspace.cleLibelle(role, typeEspace)).replaceFirstChar { it.titlecase() }

/**
 * Alertes du serveur (migrations en attente, tâche planifiée arrêtée, organisation sans
 * responsable…), en tête du pilotage ([onOuvrir] mène à l'onglet utile) et de l'onglet Serveur.
 * Rien quand tout va bien.
 */
@Composable
internal fun CarteAlertes(alertes: List<AlerteServeur>, onOuvrir: ((AlerteServeur) -> Unit)? = null) {
    if (alertes.isEmpty()) return
    val couleur = if (alertes.any { it.urgente }) VetNutriColors.Error else VetNutriColors.Primary
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, couleur)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(translate("admin.serveur.alertes"), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.subtitle1, color = couleur)
            alertes.sortedByDescending { it.urgente }.forEach { alerte ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val cle = "admin.serveur.alerte.${alerte.code}"
                    val texte = translate(cle, alerte.count?.toString().orEmpty())
                    Text(
                            if (texte == cle) alerte.code else texte, style = MaterialTheme.typography.body2,
                            color = if (alerte.urgente) VetNutriColors.Error else MaterialTheme.colors.onSurface,
                            modifier = Modifier.weight(1f)
                    )
                    if (onOuvrir != null) TextButton(onClick = { onOuvrir(alerte) }) { Text(translate("admin.propositions.ouvrir")) }
                }
            }
        }
    }
}

@Composable
private fun LigneEtat(cle: String, valeur: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        Text(translate(cle), style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
        Text(valeur, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
    }
}

private fun tailleLisible(octets: Long): String {
    val (enGo, nombre) = tailleArrondie(octets, translate("admin.serveur.virgule"))
    return translate(if (enGo) "admin.serveur.taille.go" else "admin.serveur.taille.mo", nombre)
}

/** État technique du serveur et maintenance : migrations, purge, essai de courriel. */
@Composable
internal fun OngletServeur(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration) {
    if (ecran.serveurIndisponible) {
        Text(translate("admin.serveur.indisponible"), color = discretAdmin())
        return
    }
    val etat = ecran.serveur ?: return
    val libre = !ecran.chargement
    var codeDemande by remember { mutableStateOf(false) }
    var essaiFait by remember { mutableStateOf(false) }

    Text(translate("admin.pilotage.releveDu", dateHeureIsoLisible(etat.generatedAt)), style = MaterialTheme.typography.caption, color = discretAdmin())
    CarteAlertes(etat.alerts)
    if (etat.alerts.isEmpty()) Text(translate("admin.serveur.toutVaBien"), style = MaterialTheme.typography.body2)

    CarteAdmin(translate("admin.serveur.migrations"), translate("admin.serveur.migrations.aide")) {
        LigneEtat("admin.serveur.migrations.appliquees", etat.migrations.applied.toString())
        etat.migrations.last?.let { LigneEtat("admin.serveur.migrations.derniere", it) }
        if (etat.migrations.pending.isEmpty()) {
            Text(translate("admin.serveur.migrations.aJour"), style = MaterialTheme.typography.body2, color = discretAdmin())
        } else {
            Text(translate("admin.serveur.migrations.enAttente"), style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
            etat.migrations.pending.forEach { Text(it, style = MaterialTheme.typography.body2) }
            Button(
                    onClick = { codeDemande = true }, enabled = libre,
                    colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
            ) { Text(translate("admin.serveur.migrations.appliquer")) }
        }
    }

    CarteAdmin(translate("admin.serveur.purge"), translate("admin.serveur.purge.aide")) {
        val purge = etat.purge
        LigneEtat("admin.serveur.purge.cron", dateOuJamais(purge?.lastCronAt))
        if (purge != null) {
            LigneEtat("admin.serveur.purge.derniere", "${dateOuJamais(purge.at)} · ${libelle("admin.serveur.purge.origine", purge.origin)}")
            val effacees = purge.result.filterValues { it > 0 }
            Text(
                    if (effacees.isEmpty()) translate("admin.serveur.purge.rien")
                    else effacees.entries.joinToString(" · ") { (nature, n) -> "${libelle("admin.serveur.purge.nature", nature)} : $n" },
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
        }
        OutlinedButton(onClick = { viewModel.purger() }, enabled = libre) { Text(translate("admin.serveur.purge.lancer")) }
    }

    CarteAdmin(translate("admin.serveur.courriel"), translate("admin.serveur.courriel.aide")) {
        LigneEtat("admin.serveur.courriel.expediteur", etat.mail.from)
        LigneEtat("admin.serveur.courriel.envoi", libelle("admin.serveur.courriel.transport", etat.mail.transport))
        OutlinedButton(onClick = { viewModel.essayerCourriel() }, enabled = libre) { Text(translate("admin.serveur.courriel.essayer")) }
        etat.digest?.let { resume ->
            Row(
                    Modifier.fillMaxWidth().toggleable(resume.actif, enabled = libre, role = Role.Checkbox) { viewModel.reglerResume(it) },
                    verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(resume.actif, onCheckedChange = null, enabled = libre, modifier = Modifier.padding(AppSizes.paddingSmall))
                Text(translate("admin.serveur.resume"), style = MaterialTheme.typography.body2)
            }
            Text(translate("admin.serveur.resume.aide"), style = MaterialTheme.typography.caption, color = discretAdmin())
            if (resume.actif) LigneEtat("admin.serveur.resume.dernier", dateOuJamais(resume.lastSentAt))
        }
    }

    etat.restoreTest?.let { essai ->
        CarteAdmin(translate("admin.serveur.restauration"), translate("admin.serveur.restauration.aide", essai.everyDays.toString())) {
            LigneEtat("admin.serveur.restauration.dernier", dateOuJamais(essai.lastAt))
            OutlinedButton(onClick = { essaiFait = true }, enabled = libre) { Text(translate("admin.serveur.restauration.noter")) }
        }
    }

    ecran.annonces?.let { CarteAnnonces(it, viewModel, libre) }

    CarteAdmin(translate("admin.serveur.technique")) {
        LigneEtat("admin.serveur.environnement", etat.environment)
        LigneEtat("admin.serveur.php", etat.phpVersion)
        LigneEtat("admin.serveur.base", etat.databaseVersion)
        LigneEtat("admin.serveur.base.taille", tailleLisible(etat.databaseBytes))
        etat.diskFreeBytes?.let { LigneEtat("admin.serveur.disque", tailleLisible(it)) }
        LigneEtat("admin.serveur.validation.comptes", translate(if (etat.accountValidation) "admin.serveur.validation.oui" else "admin.serveur.validation.non"))
        LigneEtat("admin.serveur.validation.organisations", translate(if (etat.workspaceValidation) "admin.serveur.validation.oui" else "admin.serveur.validation.non"))
    }

    if (essaiFait) {
        ConfirmDialog(
                title = translate("admin.serveur.restauration.noter"), message = translate("admin.serveur.restauration.confirmer"),
                onConfirm = { viewModel.noterEssaiRestauration(); essaiFait = false }, onDismiss = { essaiFait = false },
                confirmText = translate("admin.serveur.restauration.noter"), dismissText = translate("general.cancel")
        )
    }
    if (codeDemande) {
        DialogueCodeRecherche(
                titre = translate("admin.serveur.migrations.appliquer"),
                texte = translate("admin.serveur.migrations.confirmer", etat.migrations.pending.size.toString()),
                confirmer = translate("admin.serveur.migrations.appliquer"),
                onFermer = { codeDemande = false }
        ) { code ->
            viewModel.appliquerMigrations(code)
            codeDemande = false
        }
    }
}

/** Annonces en bandeau : celles du serveur, et une nouvelle (texte français obligatoire). */
@Composable
private fun CarteAnnonces(annonces: List<AnnonceSite>, viewModel: AdministrationSiteViewModel, libre: Boolean) {
    var nature by remember { mutableStateOf(NatureAnnonce.INFO) }
    var aRetirer by remember { mutableStateOf<AnnonceSite?>(null) }
    aRetirer?.let { annonce ->
        ConfirmDialog(
                title = translate("admin.annonce.retirer.titre"),
                message = translate("admin.annonce.retirer.confirmer"),
                confirmText = translate("admin.annonce.retirer"),
                onConfirm = { aRetirer = null; viewModel.retirerAnnonce(annonce) },
                onDismiss = { aRetirer = null },
                isDestructive = true
        )
    }
    // Une annonce publiée vide le formulaire ; une annonce refusée y laisse la saisie
    val nouvelle = annonces.map { it.id }
    var fr by remember(nouvelle) { mutableStateOf("") }
    var en by remember(nouvelle) { mutableStateOf("") }
    var zh by remember(nouvelle) { mutableStateOf("") }
    var debut by remember(nouvelle) { mutableStateOf("") }
    var fin by remember(nouvelle) { mutableStateOf("") }
    CarteAdmin(translate("admin.annonce.titre"), translate("admin.annonce.aide")) {
        val maintenant = kotlin.time.Clock.System.now().toString()
        annonces.forEach { annonce ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(annonce.fr, style = MaterialTheme.typography.body2)
                    val etat = when {
                        annonce.endsAt.orEmpty() <= maintenant -> "admin.annonce.passee"
                        annonce.startsAt.orEmpty() > maintenant -> "admin.annonce.aVenir"
                        else -> "admin.annonce.enCours"
                    }
                    Text(
                            listOf(
                                    translate(etat), libelle("annonce.nature", annonce.kind),
                                    translate("examens.periode", dateHeureIsoLisible(annonce.startsAt), dateHeureIsoLisible(annonce.endsAt))
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.caption, color = discretAdmin()
                    )
                }
                TextButton(onClick = { aRetirer = annonce }, enabled = libre) { Text(translate("admin.annonce.retirer"), color = VetNutriColors.Error) }
            }
            Divider()
        }
        FiltreStatut(NatureAnnonce.TOUTES, nature, "annonce.nature") { nature = it }
        listOf(
                Triple("admin.annonce.fr", fr) { v: String -> fr = v },
                Triple("admin.annonce.en", en) { v: String -> en = v },
                Triple("admin.annonce.zh", zh) { v: String -> zh = v }
        ).forEach { (cle, valeur, changer) ->
            OutlinedTextField(value = valeur, onValueChange = { changer(it.take(500)) }, label = { Text(translate(cle)) }, modifier = Modifier.fillMaxWidth())
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall), itemVerticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = debut, onValueChange = { debut = it.take(16) }, singleLine = true, label = { Text(translate("admin.annonce.debut")) }, placeholder = { Text("2026-12-22 20:00") })
            OutlinedTextField(value = fin, onValueChange = { fin = it.take(16) }, singleLine = true, label = { Text(translate("admin.annonce.fin")) }, placeholder = { Text("2026-12-22 22:00") })
            Button(
                    onClick = { viewModel.publierAnnonce(nature, fr, en, zh, debut, fin) }, enabled = libre && fr.isNotBlank() && fin.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
            ) { Text(translate("admin.annonce.publier")) }
        }
    }
}

// --- Organisations existantes ---------------------------------------------------------------

/** Cabinets et écoles existants ; ceux que plus aucun compte actif ne gère en tête. */
@Composable
internal fun OrganisationsExistantes(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration, recherche: String) {
    val toutes = ecran.organisations ?: return
    Text(translate("admin.organisations.existantes.aide"), style = MaterialTheme.typography.caption, color = discretAdmin())
    if (toutes.isEmpty()) Text(translate("admin.organisations.existantes.aucune"), color = discretAdmin())
    val trouvees = toutes.filter { Recherche.correspond(recherche, it.name, libelle("organisation.type", it.type), it.id) }
    CompteRecherche(trouvees.size, toutes.size)
    trouvees.sortedByDescending { it.sansResponsable }.forEach { CarteOrganisation(it, !ecran.chargement) { viewModel.ouvrirOrganisation(it) } }
    ecran.organisation?.let { DialogueOrganisation(it, viewModel, ecran) }
}

@Composable
private fun CarteOrganisation(organisation: OrganisationAdmin, libre: Boolean, onOuvrir: () -> Unit) {
    CarteAdmin("${organisation.name} · ${libelle("organisation.type", organisation.type)}") {
        if (organisation.sansResponsable) {
            Text(translate("admin.organisations.sansResponsable"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
        }
        organisation.closingAt?.let {
            Text(translate("membres.fermeture.avis", dateHeureIsoLisible(it)), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                    listOfNotNull(
                            translate("admin.organisations.nombreMembres", organisation.members.toString()),
                            organisation.students.takeIf { it > 0 }?.let { translate("admin.organisations.nombreEtudiants", it.toString()) },
                            organisation.activeKeys.takeIf { it > 0 }?.let { translate("admin.organisations.nombreCles", it.toString()) },
                            translate("admin.organisations.creee", dateHeureIsoLisible(organisation.createdAt)),
                            translate("admin.comptes.derniereConnexion", dateOuJamais(organisation.lastLoginAt))
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = discretAdmin(), modifier = Modifier.weight(1f)
            )
            OutlinedButton(onClick = onOuvrir, enabled = libre) { Text(translate("admin.organisations.membres")) }
        }
    }
}

/** Membres d'une organisation : ajouter un compte par son adresse, changer un rôle, retirer. */
@Composable
private fun DialogueOrganisation(detail: DetailOrganisation, viewModel: AdministrationSiteViewModel, ecran: EcranAdministration) {
    val organisation = detail.workspace
    var courriel by remember(organisation.id) { mutableStateOf("") }
    var role by remember(organisation.id) {
        mutableStateOf(if (organisation.sansResponsable) RoleEspace.RESPONSABLE else RoleEspace.VETERINAIRE)
    }
    var aConfirmer by remember { mutableStateOf<Intervention?>(null) }
    DialogueAdaptatif(
            titre = organisation.name,
            onDismiss = viewModel::fermerOrganisation,
            boutons = { TextButton(onClick = viewModel::fermerOrganisation) { Text(translate("general.close")) } }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
            MessagesAdmin(ecran) { viewModel.effacerMessage() }
            Text(translate("admin.organisations.intervention.aide"), style = MaterialTheme.typography.caption, color = discretAdmin())
            if (organisation.sansResponsable) {
                Text(translate("admin.organisations.sansResponsable"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
            }
            detail.members.forEach { membre ->
                LigneMembreAdmin(membre, organisation.type, !ecran.chargement,
                        onRole = { aConfirmer = Intervention.Role(membre, it) }, onRetirer = { aConfirmer = Intervention.Retrait(membre) })
                Divider()
            }
            Text(translate("admin.organisations.membre.ajouter.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                    value = courriel, onValueChange = { courriel = it.take(254) }, singleLine = true,
                    label = { Text(translate("admin.organisations.membre.courriel")) }, modifier = Modifier.fillMaxWidth()
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                ChoixRole(role, organisation.type, translate("admin.domaines.role", roleLisible(role, organisation.type)), true) { role = it }
                Button(
                        onClick = { aConfirmer = Intervention.Ajout(courriel.trim(), role) },
                        enabled = !ecran.chargement && courriel.contains('@'),
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(translate("admin.organisations.membre.ajouter")) }
            }
        }
    }
    aConfirmer?.let { intervention ->
        val (titre, message) = when (intervention) {
            is Intervention.Ajout -> translate("admin.organisations.membre.ajouter") to
                    translate("admin.organisations.membre.ajouter.confirmer", intervention.courriel, organisation.name, roleLisible(intervention.role, organisation.type))
            is Intervention.Role -> translate("membres.role") to
                    translate("admin.organisations.membre.role.confirmer", intervention.membre.displayName, roleLisible(intervention.role, organisation.type), organisation.name)
            is Intervention.Retrait -> translate("membres.retirer") to
                    translate("membres.retirer.confirmer", intervention.membre.displayName, organisation.name)
        }
        ConfirmDialog(
                title = titre, message = message,
                onConfirm = {
                    when (intervention) {
                        is Intervention.Ajout -> { viewModel.ajouterMembre(intervention.courriel, intervention.role); courriel = "" }
                        is Intervention.Role -> viewModel.changerRoleMembre(intervention.membre, intervention.role)
                        is Intervention.Retrait -> viewModel.retirerMembre(intervention.membre)
                    }
                    aConfirmer = null
                },
                onDismiss = { aConfirmer = null },
                confirmText = translate("general.confirm"), dismissText = translate("general.cancel"),
                isDestructive = intervention is Intervention.Retrait
        )
    }
}

private sealed class Intervention {
    data class Ajout(val courriel: String, val role: String) : Intervention()
    data class Role(val membre: MembreAdmin, val role: String) : Intervention()
    data class Retrait(val membre: MembreAdmin) : Intervention()
}

@Composable
private fun ChoixRole(courant: String, typeEspace: String, libelle: String, libre: Boolean, onRole: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { menu = true }, enabled = libre) { Text(libelle) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            RoleEspace.MEMBRES.forEach { role ->
                DropdownMenuItem(onClick = { menu = false; if (role != courant) onRole(role) }) {
                    Text(roleLisible(role, typeEspace), fontWeight = if (role == courant) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
private fun LigneMembreAdmin(membre: MembreAdmin, typeEspace: String, libre: Boolean, onRole: (String) -> Unit, onRetirer: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        Column(Modifier.weight(1f)) {
            Text(membre.displayName, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold)
            Text(
                    listOfNotNull(
                            membre.email, roleLisible(membre.role, typeEspace),
                            translate("admin.comptes.derniereConnexion", dateOuJamais(membre.lastLoginAt))
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
            if (membre.status != StatutCompte.ACTIF) {
                Text(libelle("admin.comptes.etat", membre.status), style = MaterialTheme.typography.caption, color = VetNutriColors.Error)
            }
        }
        ChoixRole(membre.role, typeEspace, translate("membres.role"), libre, onRole)
        TextButton(onClick = onRetirer, enabled = libre) { Text(translate("membres.retirer"), color = VetNutriColors.Error) }
    }
}

// --- Fiche d'un compte ----------------------------------------------------------------------

/** Organisations, écoles, sessions ouvertes et historique d'un compte, pour répondre à son titulaire. */
@Composable
internal fun DialogueFicheCompte(fiche: FicheCompte, viewModel: AdministrationSiteViewModel, ecran: EcranAdministration) {
    val compte = fiche.account
    var fermeture by remember(compte.id) { mutableStateOf(false) }
    DialogueAdaptatif(
            titre = compte.displayName?.takeIf { it.isNotBlank() } ?: compte.email,
            onDismiss = viewModel::fermerFicheCompte,
            boutons = { TextButton(onClick = viewModel::fermerFicheCompte) { Text(translate("general.close")) } }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            MessagesAdmin(ecran) { viewModel.effacerMessage() }
            Text(
                    listOf(compte.email, libelle("admin.comptes.etat", compte.status)).joinToString(" · "),
                    style = MaterialTheme.typography.body2
            )
            SousTitreFiche("admin.fiche.organisations")
            if (fiche.workspaces.isEmpty() && fiche.schools.isEmpty()) Vide("admin.fiche.aucuneOrganisation")
            fiche.workspaces.forEach {
                Text("${it.name} · ${libelle("organisation.type", it.type)} · ${roleLisible(it.role.orEmpty(), it.type)}", style = MaterialTheme.typography.body2)
            }
            fiche.schools.forEach {
                Text("${it.name} · ${roleLisible(RoleEspace.ETUDIANT, TypeOrganisation.ENSEIGNEMENT)}", style = MaterialTheme.typography.body2)
            }

            SousTitreFiche("admin.fiche.sessions")
            if (fiche.sessions.isEmpty()) Vide("admin.fiche.aucuneSession")
            fiche.sessions.forEach {
                Text(
                        listOf(
                                translate(if (it.persistent) "admin.fiche.session.application" else "admin.fiche.session.navigateur"),
                                translate("admin.fiche.session.ouverte", dateHeureIsoLisible(it.createdAt)),
                                translate("admin.fiche.session.vue", dateHeureIsoLisible(it.lastSeenAt))
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.body2
                )
            }
            if (fiche.sessions.isNotEmpty()) {
                OutlinedButton(
                        onClick = { fermeture = true }, enabled = !ecran.chargement,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
                ) { Text(translate("admin.fiche.fermerSessions")) }
            }

            SousTitreFiche("admin.fiche.historique")
            if (fiche.log.isEmpty()) Vide("admin.journal.aucun")
            fiche.log.forEach { LigneJournal(it) }
        }
    }
    if (fermeture) {
        ConfirmDialog(
                title = translate("admin.fiche.fermerSessions"),
                message = translate("admin.fiche.fermerSessions.confirmer", compte.email),
                onConfirm = { viewModel.fermerSessions(compte); fermeture = false },
                onDismiss = { fermeture = false },
                confirmText = translate("admin.fiche.fermerSessions"), dismissText = translate("general.cancel"),
                isDestructive = true
        )
    }
}

@Composable
private fun SousTitreFiche(cle: String) {
    Text(translate(cle), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
}

@Composable
private fun Vide(cle: String) {
    Text(translate(cle), style = MaterialTheme.typography.body2, color = discretAdmin())
}
