package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
 * Liens vers les conditions générales d'utilisation et la politique de confidentialité publiées
 * par le site [site] (adresse du serveur ; à défaut, [PagesLegales.SITE_PAR_DEFAUT]), dans la
 * langue de l'interface (anglais pour une autre langue que le français).
 */
@Composable
fun LiensLegaux(site: String?, modifier: Modifier = Modifier, avecIntro: Boolean = false) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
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
                                    translate("compte.suppression.obstacle", o.name, o.otherMembers.toString(), o.students.toString()),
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

private fun nomsEspaces(espaces: List<EspaceResume>): String =
        espaces.joinToString(", ") { it.name.ifBlank { it.type } }.ifEmpty { translate("compte.aucun") }
