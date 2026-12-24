package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import fr.vetbrain.vetnutri_mp.Compte.EspaceResume
import fr.vetbrain.vetnutri_mp.Compte.PagesLegales
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.ViewModel.MonCompteViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

/**
 * Ouvre l'écran « Administration du site » ; fourni par la navigation autour de Paramètres, null
 * ailleurs (le bouton n'est alors pas montré).
 */
val LocalOuvrirAdministrationSite = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

/**
 * Liens vers les conditions générales d'utilisation et la politique de confidentialité publiées
 * par le site [site] (adresse du serveur ; à défaut, [PagesLegales.SITE_PAR_DEFAUT]), dans la
 * langue de l'interface (anglais pour une autre langue que le français). [avecLiensDuSite] : aussi
 * le guide d'utilisation et le téléchargement des applications (version web).
 */
@Composable
fun LiensLegaux(
        site: String?,
        modifier: Modifier = Modifier,
        avecIntro: Boolean = false,
        avecLiensDuSite: Boolean = fr.vetbrain.vetnutri_mp.LocalModeEnLigne.current
) {
    val uri = LocalUriHandler.current
    val langue = LocalizationManager.currentLocale
    val ouvrir: (String) -> Unit = { adresse ->
        try {
            uri.openUri(adresse)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("LiensLegaux", "Page non ouverte ($adresse) : ${e.message}")
            fr.vetbrain.vetnutri_mp.Utils.UserErrors.report(adresse, e)
        }
    }
    Column(modifier) {
        if (avecIntro) Text(translate("legal.serviceEnLigne"), style = MaterialTheme.typography.caption)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            if (avecLiensDuSite) {
                TextButton(onClick = { ouvrir(PagesLegales.guide(site, langue)) }) { Text(translate("legal.guide")) }
                TextButton(onClick = { ouvrir(PagesLegales.telechargement(site)) }) { Text(translate("legal.telecharger")) }
            }
            TextButton(onClick = { ouvrir(PagesLegales.conditions(site, langue)) }) { Text(translate("legal.cgu")) }
            TextButton(onClick = { ouvrir(PagesLegales.confidentialite(site, langue)) }) { Text(translate("legal.confidentialite")) }
        }
    }
}

/**
 * Paramètres > « Mon compte » : conditions d'utilisation acceptées (et acceptation d'une nouvelle
 * version), export de toutes les données du compte, suppression du compte. Même section pour la
 * version web et les applications installées associées à un compte ; sans compte, la fonction
 * est expliquée. [onCompteSupprime] : fin de session de la page (web) ou dissociation de
 * l'appareil (application), appelé une fois le compte supprimé.
 */
@Composable
fun SectionMonCompte(
        synchronisation: SynchronisationService?,
        site: String?,
        onCompteSupprime: suspend () -> Unit,
        modifier: Modifier = Modifier,
        /** Message affiché une fois le compte supprimé (la section reste affichée). */
        messageApresSuppression: String? = null
) {
    // Gardé ici : le ViewModel de la section est recréé quand la session se ferme.
    var supprime by remember { mutableStateOf(false) }
    Card(modifier = modifier.fillMaxWidth(), elevation = AppSizes.cardElevationNormal) {
        Column(
                modifier = Modifier.padding(AppSizes.paddingMedium),
                verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
        ) {
            Text(translate("compte.titre"), style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.Bold)
            if (supprime && messageApresSuppression != null) {
                Text(messageApresSuppression, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2)
            }
            if (synchronisation == null) {
                Text(translate("compte.sansCompte"), style = MaterialTheme.typography.caption)
                LiensLegaux(site)
            } else {
                ContenuMonCompte(synchronisation, site) {
                    supprime = true
                    onCompteSupprime()
                }
            }
        }
    }
}

@Composable
private fun ContenuMonCompte(synchronisation: SynchronisationService, site: String?, onCompteSupprime: suspend () -> Unit) {
    val etatSync by synchronisation.etat.collectAsState()
    val viewModel = rememberViewModel(synchronisation, etatSync.sessionOuverte, etatSync.compte?.id) {
        MonCompteViewModel({ synchronisation.compte() }, { contenu, nom -> fr.vetbrain.vetnutri_mp.exportJsonToFile(contenu, nom) })
    }
    val ecran by viewModel.ecran.collectAsState()
    LaunchedEffect(viewModel) { viewModel.charger() }
    LaunchedEffect(ecran.supprime) {
        if (ecran.supprime) onCompteSupprime()
    }

    if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
    ecran.message?.let { Text(it, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2) }
    ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
    if (ecran.disponible == false) {
        Text(translate("compte.sansCompte"), style = MaterialTheme.typography.caption)
        LiensLegaux(site)
        return
    }
    if (ecran.supprime) return
    Text(translate("compte.intro"), style = MaterialTheme.typography.body2)

    // Conditions d'utilisation
    Text(translate("compte.conditions.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
    val conditions = ecran.conditions
    if (conditions != null) {
        if (conditions.upToDate) {
            Text(
                    translate("compte.conditions.acceptees", conditions.acceptedVersion.orEmpty()) +
                            (conditions.acceptedAt?.let { " " + dateHeureIsoLisible(it) } ?: ""),
                    style = MaterialTheme.typography.body2
            )
        } else if (!ecran.texteAJour) {
            Text(
                    translate("compte.conditions.texteAncien", conditions.currentVersion, ecran.versionTexte),
                    color = VetNutriColors.Error, style = MaterialTheme.typography.body2
            )
        } else {
            Text(translate("compte.conditions.aAccepter", ecran.versionTexte), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.body2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                        checked = ecran.caseConditions,
                        onCheckedChange = viewModel::cocherConditions,
                        colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary)
                )
                Text(translate("compte.conditions.case", ecran.versionTexte), style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
            }
            Button(
                    onClick = { viewModel.accepterConditions() },
                    enabled = ecran.caseConditions && !ecran.chargement,
                    colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
            ) { Text(translate("compte.conditions.accepter")) }
        }
    }
    LiensLegaux(site)

    // Données personnelles : nom, numéro d'ordre, école, type de compte
    ecran.profil?.let { profil ->
        Text(translate("profil.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
        Text(
                listOfNotNull(
                        profil.displayName?.takeIf { it.isNotBlank() },
                        profil.email.takeIf { it.isNotBlank() },
                        translate("web.inscription.profession.${profil.profession}"),
                        profil.ordinalNumber?.takeIf { it.isNotBlank() }?.let { translate("profil.numeroOrdre.valeur", it) },
                        profil.school?.takeIf { it.isNotBlank() }?.let { translate("profil.ecole.valeur", it) }
                ).joinToString(" · "),
                style = MaterialTheme.typography.body2
        )
        profil.professionRequest?.let {
            Text(
                    translate("profil.typeEnAttente", translate("web.inscription.profession.${it.profession}")),
                    style = MaterialTheme.typography.caption, color = VetNutriColors.Primary
            )
        }
        profil.emailChange?.let {
            Text(
                    translate("compte.adresse.enAttente", it.email, dateHeureIsoLisible(it.expiresAt)),
                    style = MaterialTheme.typography.caption, color = VetNutriColors.Primary
            )
            TextButton(onClick = { viewModel.annulerChangementAdresse() }, enabled = !ecran.chargement) { Text(translate("compte.adresse.annuler")) }
        }
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            OutlinedButton(onClick = viewModel::ouvrirFormulaireProfil, enabled = !ecran.chargement) { Text(translate("profil.modifier")) }
            if (profil.emailModifiable) {
                OutlinedButton(onClick = viewModel::ouvrirFormulaireAdresse, enabled = !ecran.chargement) { Text(translate("compte.adresse.changer")) }
            }
        }
        if (ecran.formulaireAdresse) DialogueAdresse(profil.email, ecran, viewModel)
        if (ecran.formulaireProfil) DialogueProfil(profil, ecran, viewModel)
    }

    // Organisations : demande de création d'une clinique ou d'un établissement d'enseignement
    Text(translate("organisation.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
    Text(translate("organisation.aide"), style = MaterialTheme.typography.body2)
    ecran.demandes.forEach { demande ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                        "${demande.name} · ${translate("organisation.type.${demande.type}")}",
                        style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium
                )
                Text(
                        listOfNotNull(
                                translate("organisation.statut.${demande.status}"),
                                dateHeureIsoLisible(demande.createdAt),
                                demande.reason?.takeIf { it.isNotBlank() }?.let { translate("organisation.motif", it) }
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.caption,
                        color = if (demande.status == fr.vetbrain.vetnutri_mp.Compte.StatutDemande.REFUSEE) VetNutriColors.Error else Color.Unspecified
                )
            }
            if (demande.enAttente) {
                TextButton(onClick = { viewModel.retirerDemandeOrganisation(demande.id) }, enabled = !ecran.chargement) {
                    Text(translate("organisation.retirer"))
                }
            }
        }
    }
    OutlinedButton(onClick = viewModel::ouvrirFormulaireOrganisation, enabled = !ecran.chargement) {
        Text(translate("organisation.demander"))
    }
    if (ecran.formulaireOrganisation) DialogueDemandeOrganisation(ecran, viewModel)

    // Espaces partagés du compte : membres, rôles et clés d'invitation
    SectionMembresEspaces(synchronisation)

    // Double authentification et administration du site
    ecran.securite?.let { securite ->
        Text(translate("compte.securite.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
        Text(
                translate(if (securite.totpActif) "compte.securite.totpActif" else "compte.securite.totpInactif"),
                style = MaterialTheme.typography.body2
        )
        if (!securite.totpActif) {
            OutlinedButton(onClick = viewModel::ouvrirActivationTotp, enabled = !ecran.chargement) {
                Text(translate("compte.securite.activer"))
            }
        }
        if (securite.administrateur) {
            val ouvrirAdministration = LocalOuvrirAdministrationSite.current
            if (!securite.sessionValidee) {
                Text(translate("compte.securite.sessionNonValidee"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
            } else if (ouvrirAdministration != null) {
                Button(
                        onClick = ouvrirAdministration,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(translate("admin.titre")) }
            }
        }
    }
    if (ecran.activationTotp) DialogueActivationTotp(ecran, viewModel)

    // Export et suppression
    Text(translate("compte.export.aide"), style = MaterialTheme.typography.caption)
    Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        OutlinedButton(onClick = { viewModel.exporter() }, enabled = !ecran.chargement) { Text(translate("compte.exporter")) }
        OutlinedButton(
                onClick = { viewModel.demanderSuppression() },
                enabled = !ecran.chargement,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
        ) { Text(translate("compte.supprimer")) }
    }

    ecran.impact?.let { impact ->
        var motDePasse by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        AlertDialog(
                onDismissRequest = viewModel::annulerSuppression,
                title = { Text(translate("compte.suppression.titre")) },
                text = {
                    Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                    ) {
                        Text(translate("compte.suppression.intro"), fontWeight = FontWeight.Bold)
                        Text(translate("compte.suppression.efface", nomsEspaces(impact.workspacesDeleted)), style = MaterialTheme.typography.body2)
                        Text(translate("compte.suppression.quitte", nomsEspaces(impact.workspacesLeft)), style = MaterialTheme.typography.body2)
                        if (impact.examSubmissionsDeleted > 0) {
                            Text(translate("compte.suppression.copies", impact.examSubmissionsDeleted.toString()), style = MaterialTheme.typography.body2)
                        }
                        if (impact.groupsDeleted.isNotEmpty()) {
                            Text(translate("compte.suppression.groupesSupprimes", impact.groupsDeleted.joinToString(", ") { it.name }), style = MaterialTheme.typography.body2)
                        }
                        impact.groupsLeft.forEach { g ->
                            Text(translate("compte.suppression.groupeQuitte", g.name, g.sharesRemoved.toString()), style = MaterialTheme.typography.body2)
                        }
                        impact.groupBlockers.forEach { g ->
                            Text(
                                    translate("compte.suppression.obstacleGroupe", g.name, g.otherMembers.toString()),
                                    color = VetNutriColors.Error, style = MaterialTheme.typography.body2
                            )
                        }
                        impact.blockers.forEach { o ->
                            Text(
                                    if (o.mustClose) translate("compte.suppression.aFermer", o.name)
                                    else translate("compte.suppression.obstacle", o.name, o.otherMembers.toString(), o.students.toString()),
                                    color = VetNutriColors.Error, style = MaterialTheme.typography.body2
                            )
                        }
                        if (impact.lastAdmin) {
                            Text(translate("compte.suppression.dernierAdmin"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
                        }
                        if (impact.canDelete) {
                            OutlinedTextField(
                                    value = motDePasse, onValueChange = { motDePasse = it }, singleLine = true,
                                    label = { Text(translate("compte.suppression.motDePasse")) },
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    modifier = Modifier.fillMaxWidth()
                            )
                            if (ecran.totpDemande) {
                                OutlinedTextField(
                                        value = code, onValueChange = { code = it }, singleLine = true,
                                        label = { Text(translate("compte.suppression.totp")) },
                                        modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
                    }
                },
                confirmButton = {
                    Button(
                            onClick = { viewModel.confirmerSuppression(motDePasse, code) },
                            enabled = impact.canDelete && motDePasse.isNotEmpty() && !ecran.chargement,
                            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Error, contentColor = Color.White)
                    ) { Text(translate("compte.suppression.confirmer")) }
                },
                dismissButton = { TextButton(onClick = viewModel::annulerSuppression) { Text(translate("general.cancel")) } }
        )
    }
}

/** Nouvelle adresse de connexion : mot de passe (et code) redemandés, lien envoyé à la nouvelle adresse. */
@Composable
private fun DialogueAdresse(actuelle: String, ecran: fr.vetbrain.vetnutri_mp.ViewModel.EcranMonCompte, viewModel: MonCompteViewModel) {
    var courriel by remember { mutableStateOf("") }
    var motDePasse by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    AlertDialog(
            onDismissRequest = viewModel::fermerFormulaireAdresse,
            title = { Text(translate("compte.adresse.changer")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    Text(translate("compte.adresse.aide", actuelle), style = MaterialTheme.typography.body2)
                    OutlinedTextField(
                            value = courriel, onValueChange = { courriel = it.take(254) }, singleLine = true,
                            label = { Text(translate("compte.adresse.nouvelle")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                            value = motDePasse, onValueChange = { motDePasse = it }, singleLine = true,
                            label = { Text(translate("compte.suppression.motDePasse")) },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth()
                    )
                    if (ecran.totpDemande) {
                        OutlinedTextField(
                                value = code, onValueChange = { code = it.take(64) }, singleLine = true,
                                label = { Text(translate("compte.suppression.totp")) }, modifier = Modifier.fillMaxWidth()
                        )
                    }
                    ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
                }
            },
            confirmButton = {
                Button(
                        onClick = { viewModel.changerAdresse(courriel, motDePasse, code) },
                        enabled = !ecran.chargement && courriel.isNotBlank() && motDePasse.isNotEmpty() && (!ecran.totpDemande || code.isNotBlank()),
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(translate("compte.adresse.envoyer")) }
            },
            dismissButton = { TextButton(onClick = viewModel::fermerFormulaireAdresse) { Text(translate("general.cancel")) } }
    )
}

/** Modification des données personnelles ; le changement de type de compte part en demande. */
@Composable
private fun DialogueProfil(
        profil: fr.vetbrain.vetnutri_mp.Compte.ProfilCompte,
        ecran: fr.vetbrain.vetnutri_mp.ViewModel.EcranMonCompte,
        viewModel: MonCompteViewModel
) {
    var nom by remember { mutableStateOf(profil.displayName.orEmpty()) }
    var numero by remember { mutableStateOf(profil.ordinalNumber.orEmpty()) }
    var ecole by remember { mutableStateOf(profil.professionRequest?.school ?: profil.school.orEmpty()) }
    var type by remember { mutableStateOf(profil.professionRequest?.profession ?: profil.profession) }
    AlertDialog(
            onDismissRequest = viewModel::fermerFormulaireProfil,
            title = { Text(translate("profil.modifier")) },
            text = {
                Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                ) {
                    OutlinedTextField(
                            value = nom, onValueChange = { nom = it.take(200) }, singleLine = true,
                            label = { Text(translate("web.inscription.nom")) }, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                            value = numero, onValueChange = { numero = it.take(50) }, singleLine = true,
                            label = { Text(translate("web.inscription.numeroOrdre")) }, modifier = Modifier.fillMaxWidth()
                    )
                    Text(translate("profil.type"), style = MaterialTheme.typography.caption)
                    fr.vetbrain.vetnutri_mp.Compte.TypeCompte.TOUS.forEach { valeur ->
                        Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().selectable(type == valeur, role = Role.RadioButton) { type = valeur }.padding(vertical = AppSizes.paddingSmall)
                        ) {
                            androidx.compose.material.RadioButton(
                                    selected = type == valeur, onClick = null,
                                    colors = androidx.compose.material.RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary)
                            )
                            Text(translate("web.inscription.profession.$valeur"), style = MaterialTheme.typography.body2)
                        }
                    }
                    if (type != profil.profession) {
                        Text(translate("profil.type.aide"), style = MaterialTheme.typography.caption, color = VetNutriColors.Primary)
                    }
                    OutlinedTextField(
                            value = ecole, onValueChange = { ecole = it.take(200) }, singleLine = true,
                            label = {
                                Text(translate(if (type == fr.vetbrain.vetnutri_mp.Compte.TypeCompte.ENSEIGNANT) "profil.ecole.obligatoire" else "profil.ecole"))
                            },
                            modifier = Modifier.fillMaxWidth()
                    )
                    if (!profil.emailModifiable) Text(translate("profil.courriel.aide"), style = MaterialTheme.typography.caption)
                    ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
                }
            },
            confirmButton = {
                Button(
                        onClick = { viewModel.enregistrerProfil(nom, numero, ecole, type) },
                        enabled = nom.isNotBlank() && !ecran.chargement,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(translate("general.save")) }
            },
            dismissButton = { TextButton(onClick = viewModel::fermerFormulaireProfil) { Text(translate("general.cancel")) } }
    )
}

/** Demande de création d'une organisation : type, nom, message pour l'administrateur. */
@Composable
private fun DialogueDemandeOrganisation(ecran: fr.vetbrain.vetnutri_mp.ViewModel.EcranMonCompte, viewModel: MonCompteViewModel) {
    var type by remember { mutableStateOf(fr.vetbrain.vetnutri_mp.Compte.TypeOrganisation.CLINIQUE) }
    var nom by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    AlertDialog(
            onDismissRequest = viewModel::fermerFormulaireOrganisation,
            title = { Text(translate("organisation.demander")) },
            text = {
                Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                ) {
                    Text(translate("organisation.formulaire.aide"), style = MaterialTheme.typography.body2)
                    fr.vetbrain.vetnutri_mp.Compte.TypeOrganisation.TOUS.forEach { valeur ->
                        Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().selectable(type == valeur, role = Role.RadioButton) { type = valeur }.padding(vertical = AppSizes.paddingSmall)
                        ) {
                            androidx.compose.material.RadioButton(
                                    selected = type == valeur, onClick = null,
                                    colors = androidx.compose.material.RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary)
                            )
                            Text(translate("organisation.type.$valeur"), style = MaterialTheme.typography.body2)
                        }
                    }
                    OutlinedTextField(
                            value = nom, onValueChange = { nom = it.take(200) }, singleLine = true,
                            label = { Text(translate("organisation.nom")) }, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                            value = message, onValueChange = { message = it.take(2000) }, minLines = 3,
                            label = { Text(translate("organisation.message")) }, modifier = Modifier.fillMaxWidth()
                    )
                    ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
                }
            },
            confirmButton = {
                Button(
                        onClick = { viewModel.demanderOrganisation(type, nom, message) },
                        enabled = nom.isNotBlank() && !ecran.chargement,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(translate("organisation.envoyer")) }
            },
            dismissButton = { TextButton(onClick = viewModel::fermerFormulaireOrganisation) { Text(translate("general.cancel")) } }
    )
}

/**
 * Activation de la double authentification : mot de passe, puis secret à saisir dans une
 * application d'authentification et code de vérification, puis codes de secours (une seule fois).
 */
@Composable
private fun DialogueActivationTotp(ecran: fr.vetbrain.vetnutri_mp.ViewModel.EcranMonCompte, viewModel: MonCompteViewModel) {
    var motDePasse by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val preparation = ecran.preparationTotp
    val termine = ecran.codesSecours.isNotEmpty()
    AlertDialog(
            // Pas de fermeture par un clic à côté : les codes de secours ne sont montrés qu'une fois.
            onDismissRequest = {},
            title = { Text(translate("compte.securite.activer")) },
            text = {
                Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                ) {
                    when {
                        termine -> {
                            Text(translate("compte.securite.codesSecours"), fontWeight = FontWeight.Bold)
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(ecran.codesSecours.joinToString("\n"), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                            }
                        }
                        preparation != null -> {
                            if (preparation.uri.isNotBlank()) {
                                Text(translate("compte.securite.qr"), style = MaterialTheme.typography.body2)
                                fr.vetbrain.vetnutri_mp.Components.CodeQrView(
                                        texte = preparation.uri,
                                        description = translate("compte.securite.qr.description"),
                                        modifier = Modifier.align(Alignment.CenterHorizontally)
                                                .size(androidx.compose.ui.unit.Dp(220f))
                                )
                            }
                            Text(translate("compte.securite.secret"), style = MaterialTheme.typography.body2)
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(
                                        preparation.secret.chunked(4).joinToString(" "),
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = FontWeight.Bold
                                )
                            }
                            OutlinedTextField(
                                    value = code, onValueChange = { code = it.take(12) }, singleLine = true,
                                    label = { Text(translate("compte.securite.code")) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.fillMaxWidth()
                            )
                        }
                        else -> {
                            Text(translate("compte.securite.aide"), style = MaterialTheme.typography.body2)
                            OutlinedTextField(
                                    value = motDePasse, onValueChange = { motDePasse = it }, singleLine = true,
                                    label = { Text(translate("compte.suppression.motDePasse")) },
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
                }
            },
            confirmButton = {
                val couleurs = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                when {
                    termine -> Button(onClick = viewModel::fermerActivationTotp, colors = couleurs) {
                        Text(translate("compte.securite.codesNotes"))
                    }
                    preparation != null -> Button(
                            onClick = { viewModel.confirmerTotp(code) },
                            enabled = code.isNotBlank() && !ecran.chargement, colors = couleurs
                    ) { Text(translate("compte.securite.confirmer")) }
                    else -> Button(
                            onClick = { viewModel.preparerTotp(motDePasse) },
                            enabled = motDePasse.isNotEmpty() && !ecran.chargement, colors = couleurs
                    ) { Text(translate("compte.securite.continuer")) }
                }
            },
            dismissButton = {
                if (!termine) TextButton(onClick = viewModel::fermerActivationTotp) { Text(translate("general.cancel")) }
            }
    )
}

private fun nomsEspaces(espaces: List<EspaceResume>): String =
        espaces.joinToString(", ") { it.name.ifBlank { it.type } }.ifEmpty { translate("compte.aucun") }
