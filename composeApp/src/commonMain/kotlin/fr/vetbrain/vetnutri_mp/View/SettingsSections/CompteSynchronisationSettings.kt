package fr.vetbrain.vetnutri_mp.View.SettingsSections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.EtatSynchronisation
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.Utils.dateHeureLisible
import fr.vetbrain.vetnutri_mp.ViewModel.EcranSync
import fr.vetbrain.vetnutri_mp.ViewModel.EnvoiDemande
import fr.vetbrain.vetnutri_mp.ViewModel.SyncViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

/**
 * Paramètres > Compte et synchronisation : serveur, connexion, espace synchronisé, état, conflits,
 * envois refusés et propositions pour la base partagée. Une colonne sous
 * [AppSizes.breakpointWideScreen], deux au-dessus (réglages à gauche, listes à droite).
 */
@Composable
fun CompteSynchronisationSettings(service: SynchronisationService, modifier: Modifier = Modifier) {
    val viewModel = rememberViewModel(service) { SyncViewModel(service) }
    val etat by viewModel.etat.collectAsState()
    val ecran by viewModel.ecran.collectAsState()

    LaunchedEffect(etat.sessionOuverte) {
        if (etat.sessionOuverte) {
            viewModel.rechargerEspaces()
            viewModel.chargerPropositions()
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val large = maxWidth >= AppSizes.breakpointWideScreen
        if (large) {
            Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)) {
                Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                ) { Reglages(etat, ecran, viewModel) }
                Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                ) { Listes(etat, ecran, viewModel) }
            }
        } else {
            Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
            ) {
                Reglages(etat, ecran, viewModel)
                Listes(etat, ecran, viewModel)
            }
        }
    }

    ecran.changementDemande?.let { espace ->
        ConfirmDialog(
                title = translate("sync.changement.titre"),
                message = if (viewModel.basesParEspace) translate("sync.changement.messageBase", etat.espace?.name.orEmpty(), espace.name)
                else translate("sync.changement.message", etat.espace?.name.orEmpty(), espace.name),
                onConfirm = viewModel::confirmerChangement,
                onDismiss = viewModel::annulerChangement,
                confirmText = translate("sync.changement.confirmer"),
                dismissText = translate("general.cancel"),
                isDestructive = !viewModel.basesParEspace
        )
    }
    ecran.envoiDemande?.let { demande ->
        DialoguePremierEnvoi(demande, onEnvoyer = viewModel::confirmerEnvoi, onRester = viewModel::annulerEnvoi)
    }
}

@Composable
private fun CarteSync(titre: String, contenu: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), elevation = AppSizes.cardElevationNormal) {
        Column(
                modifier = Modifier.padding(AppSizes.paddingMedium),
                verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
        ) {
            Text(titre, style = MaterialTheme.typography.h6, color = VetNutriColors.Primary)
            contenu()
        }
    }
}

@Composable
private fun Ligne(libelle: String, valeur: String, couleur: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth()) {
        Text(libelle, style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
        Text(valeur, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium, color = couleur)
    }
}

@Composable
private fun Reglages(etat: EtatSynchronisation, ecran: EcranSync, viewModel: SyncViewModel) {
    ecran.message?.let { Text(it, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2) }
    ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
    if (ecran.actionEnCours) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)

    Text(translate("sync.intro"), style = MaterialTheme.typography.caption)

    // Serveur
    CarteSync(translate("sync.serveur.titre")) {
        var adresse by remember(etat.adresseServeur) {
            mutableStateOf(etat.adresseServeur ?: fr.vetbrain.vetnutri_mp.Compte.PagesLegales.SITE_PAR_DEFAUT)
        }
        OutlinedTextField(
                value = adresse,
                onValueChange = { adresse = it },
                label = { Text(translate("sync.serveur.adresse")) },
                placeholder = { Text("https://") },
                singleLine = true,
                enabled = !etat.associe,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
        )
        if (etat.associe) {
            Text(translate("sync.serveur.verrouille"), style = MaterialTheme.typography.caption)
        } else {
            Button(
                    onClick = { viewModel.enregistrerServeur(adresse) },
                    enabled = adresse.isNotBlank() && !ecran.actionEnCours,
                    colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
            ) { Text(translate("sync.serveur.enregistrer")) }
        }
    }

    // Connexion
    CarteSync(translate("sync.connexion.titre")) {
        if (etat.reconnexionRequise) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = VetNutriColors.Error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(translate("sync.connexion.reconnexion"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
            }
        }
        if (etat.sessionOuverte) {
            Text(
                    translate("sync.connexion.connecteA", etat.compte?.nom ?: etat.compte?.email.orEmpty(), etat.adresseServeur.orEmpty()),
                    style = MaterialTheme.typography.body2
            )
            OutlinedButton(onClick = viewModel::deconnecter, enabled = !ecran.actionEnCours) {
                Text(translate("sync.connexion.deconnecter"))
            }
        } else {
            var email by remember(etat.compte?.email) { mutableStateOf(etat.compte?.email.orEmpty()) }
            var motDePasse by remember { mutableStateOf("") }
            var code by remember { mutableStateOf("") }
            // Connexion dans le navigateur du système (compte VetNutri, Google, Apple)
            fr.vetbrain.vetnutri_mp.View.ConnexionExterneApplication(viewModel, etat.adresseServeur, enabled = !ecran.actionEnCours)
            OutlinedTextField(
                    value = email, onValueChange = { email = it }, singleLine = true,
                    label = { Text(translate("sync.connexion.email")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                    value = motDePasse, onValueChange = { motDePasse = it }, singleLine = true,
                    label = { Text(translate("sync.connexion.motDePasse")) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
            )
            if (ecran.codeRequis) {
                OutlinedTextField(
                        value = code, onValueChange = { code = SyncViewModel.normaliserCodeDoubleAuthentification(it) }, singleLine = true,
                        label = { Text(translate("sync.connexion.code")) },
                        keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Ascii,
                                capitalization = KeyboardCapitalization.Characters
                        ),
                        modifier = Modifier.fillMaxWidth()
                )
            }
            Button(
                    onClick = { viewModel.connecter(email, motDePasse, code) },
                    enabled = !ecran.actionEnCours,
                    colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
            ) { Text(translate("sync.connexion.seConnecter")) }
        }
    }

    // Espace
    CarteSync(translate("sync.espace.titre")) {
        val espaces = etat.espacesDisponibles
        when {
            !etat.sessionOuverte && etat.espace == null ->
                Text(translate("sync.espace.connexionRequise"), style = MaterialTheme.typography.body2)
            !etat.sessionOuverte -> Text(translate("sync.espace.associeA", etat.espace?.let(::nomEspace).orEmpty()), style = MaterialTheme.typography.body2)
            espaces.isEmpty() -> Text(
                    translate(fr.vetbrain.vetnutri_mp.Sync.cleCompteEnAttente(etat.statutCompte) ?: "sync.espace.aucun"),
                    style = MaterialTheme.typography.body2
            )
        }
        if (etat.sessionOuverte) {
            espaces.forEach { espace ->
                val choisi = etat.espace?.id == espace.id
                Row(
                        Modifier.fillMaxWidth().selectable(selected = choisi, enabled = !etat.enCours && !ecran.actionEnCours) {
                            viewModel.demanderEspace(espace.id)
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = choisi, onClick = null)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(nomEspace(espace), style = MaterialTheme.typography.body1)
                        val details = detailsEspace(espace)
                        if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.caption)
                    }
                }
            }
            TextButton(onClick = viewModel::rechargerEspaces, enabled = !ecran.actionEnCours) {
                Text(translate("sync.espace.recharger"))
            }
        }
        if (etat.associe && !etat.envoiInitialFait) {
            Text(translate("sync.espace.envoiAFaire"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
            Button(
                    onClick = viewModel::reprendreEnvoi,
                    enabled = etat.sessionOuverte && !etat.enCours && !ecran.actionEnCours,
                    colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
            ) { Text(translate("sync.espace.envoyer")) }
        }
    }

    // État
    CarteSync(translate("sync.etat.titre")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                    if (etat.actif && etat.sessionOuverte) Icons.Default.CloudDone else Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = if (etat.actif && etat.sessionOuverte) VetNutriColors.Primary else Color.Gray
            )
            Spacer(Modifier.width(8.dp))
            Text(
                    when {
                        !etat.associe -> translate("sync.etat.local")
                        !etat.envoiInitialFait -> translate("sync.etat.envoiAFaire")
                        !etat.sessionOuverte -> translate("sync.etat.horsLigne")
                        else -> translate("sync.etat.actif", etat.espace?.let(::nomEspace).orEmpty())
                    },
                    style = MaterialTheme.typography.body1
            )
        }
        if (etat.enCours) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = VetNutriColors.Primary)
                Spacer(Modifier.width(8.dp))
                Text(translate("sync.etape." + (etat.etape?.name ?: "DEBUT")), style = MaterialTheme.typography.body2)
            }
        }
        Ligne(translate("sync.etat.derniere"), etat.derniereSynchronisation?.let(::dateHeureLisible) ?: translate("sync.etat.jamais"))
        Ligne(translate("sync.etat.enAttente"), etat.modificationsEnAttente.toString())
        Ligne(translate("sync.etat.refusees"), etat.modificationsRefusees.toString(),
                if (etat.modificationsRefusees > 0) VetNutriColors.Error else Color.Unspecified)
        Ligne(translate("sync.etat.conflits"), etat.conflitsNonVus.toString())
        if (etat.lignesRecuesEnAttente > 0) {
            Ligne(translate("sync.etat.recuesEnAttente"), etat.lignesRecuesEnAttente.toString(), VetNutriColors.Error)
        }
        if (etat.roleLecture) {
            Text(translate("sync.etat.roleLecture"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
        }
        etat.versionCatalogue?.let { Ligne(translate("sync.etat.versionCatalogue"), it.toString()) }
        etat.dernierBilan?.let { b ->
            Text(
                    translate("sync.etat.bilan", b.envoyees.toString(), b.recues.toString(), b.conflits.toString(), b.refusees.toString()),
                    style = MaterialTheme.typography.caption
            )
            if (b.conversions > 0) Text(translate("sync.etat.conversions", b.conversions.toString()), style = MaterialTheme.typography.caption)
        }
        etat.derniereErreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (etat.enCours) {
                OutlinedButton(onClick = viewModel::annulerPassage) { Text(translate("general.cancel")) }
            } else {
                Button(
                        onClick = { viewModel.synchroniser() },
                        enabled = etat.actif && etat.sessionOuverte,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(translate("sync.etat.synchroniser")) }
            }
        }
        if (etat.donneesAnciensEspaces > 0) {
            var confirmerRetrait by remember { mutableStateOf(false) }
            Divider()
            Text(translate("sync.anciens.titre"), style = MaterialTheme.typography.subtitle2)
            Text(translate("sync.anciens.texte", etat.donneesAnciensEspaces.toString()), style = MaterialTheme.typography.caption)
            OutlinedButton(onClick = { confirmerRetrait = true }, enabled = !etat.enCours && !ecran.actionEnCours) {
                Text(translate("sync.anciens.retirer"))
            }
            if (confirmerRetrait) {
                ConfirmDialog(
                        title = translate("sync.anciens.titre"),
                        message = translate("sync.anciens.confirmer"),
                        onConfirm = { confirmerRetrait = false; viewModel.supprimerDonneesAnciensEspaces() },
                        onDismiss = { confirmerRetrait = false },
                        confirmText = translate("sync.anciens.retirer"),
                        dismissText = translate("general.cancel"),
                        isDestructive = true
                )
            }
        }
        if (etat.associe) {
            var confirmer by remember { mutableStateOf(false) }
            Divider()
            TextButton(onClick = { confirmer = true }, enabled = !etat.enCours) {
                Text(translate("sync.dissocier"), color = VetNutriColors.Error)
            }
            if (confirmer) {
                ConfirmDialog(
                        title = translate("sync.dissocier"),
                        message = translate("sync.dissocier.message", etat.espace?.name.orEmpty()),
                        onConfirm = { confirmer = false; viewModel.dissocier() },
                        onDismiss = { confirmer = false },
                        confirmText = translate("sync.dissocier.confirmer"),
                        dismissText = translate("general.cancel"),
                        isDestructive = true
                )
            }
        }
    }
}

@Composable
private fun Listes(etat: EtatSynchronisation, ecran: EcranSync, viewModel: SyncViewModel) {
    // Mon compte : conditions d'utilisation, export des données, suppression du compte (l'appareil
    // est ensuite dissocié ; ses données restent sur l'appareil).
    val synchronisation = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current
    fr.vetbrain.vetnutri_mp.View.SectionMonCompte(
            synchronisation = synchronisation,
            site = etat.adresseServeur,
            onCompteSupprime = { synchronisation?.dissocier() },
            messageApresSuppression = translate("compte.suppression.application")
    )
    // Recherche sur données anonymisées : accord de l'espace associé
    fr.vetbrain.vetnutri_mp.View.SectionRechercheAnonymisee(fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current)
    CarteSync(translate("sync.conflits.titre")) {
        if (ecran.conflits.isEmpty()) Text(translate("sync.conflits.aucun"), style = MaterialTheme.typography.body2)
        ecran.conflits.take(MAX_LIGNES).forEach { c ->
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text(
                        "${libelleTable(c.conflit.table)} — ${c.libelle}",
                        style = MaterialTheme.typography.body2,
                        fontWeight = if (c.conflit.vu) FontWeight.Normal else FontWeight.Bold
                )
                Text(
                        translate("sync.conflit." + c.conflit.type) + " · " + dateHeureLisible(c.conflit.createdAt) +
                                " · " + translate("sync.conflits.gardee." + c.conflit.gardee),
                        style = MaterialTheme.typography.caption
                )
                val ecartee = when {
                    c.conflit.suppressionEcartee -> translate("sync.conflits.suppressionEcartee")
                    c.conflit.ligneEcartee != null -> translate("sync.conflits.versionEcartee", apercu(c.conflit.ligneEcartee))
                    else -> null
                }
                ecartee?.let { Text(it, style = MaterialTheme.typography.caption, color = Color.Gray) }
            }
            Divider()
        }
        if (ecran.conflits.size > MAX_LIGNES) {
            Text(translate("sync.liste.plus", (ecran.conflits.size - MAX_LIGNES).toString()), style = MaterialTheme.typography.caption)
        }
        if (etat.conflitsNonVus > 0) {
            TextButton(onClick = viewModel::marquerConflitsVus) { Text(translate("sync.conflits.marquerVus")) }
        }
    }

    CarteSync(translate("sync.refus.titre")) {
        if (ecran.refus.isEmpty()) Text(translate("sync.refus.aucun"), style = MaterialTheme.typography.body2)
        ecran.refus.take(MAX_LIGNES).forEach { r ->
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text("${libelleTable(r.modification.table)} — ${r.libelle}", style = MaterialTheme.typography.body2)
                Text(
                        (r.modification.blockedMessage ?: "") + " (" + r.modification.blockedCode + ")",
                        style = MaterialTheme.typography.caption,
                        color = VetNutriColors.Error
                )
            }
            Divider()
        }
        if (ecran.refus.size > MAX_LIGNES) {
            Text(translate("sync.liste.plus", (ecran.refus.size - MAX_LIGNES).toString()), style = MaterialTheme.typography.caption)
        }
        if (ecran.refus.isNotEmpty()) {
            TextButton(onClick = viewModel::reessayerRefus, enabled = etat.sessionOuverte && !etat.enCours) {
                Text(translate("sync.refus.reessayer"))
            }
        }
    }

    CarteSync(translate("sync.propositions.titre")) {
        val propositions = ecran.propositions
        when {
            !etat.sessionOuverte -> Text(translate("sync.propositions.connexion"), style = MaterialTheme.typography.body2)
            ecran.erreurPropositions != null -> Text(ecran.erreurPropositions, color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
            propositions.isNullOrEmpty() -> Text(translate("sync.propositions.aucune"), style = MaterialTheme.typography.body2)
        }
        propositions.orEmpty().forEach { p ->
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text(p.label ?: libelleTable(p.targetTable), style = MaterialTheme.typography.body2)
                Text(
                        translate("sync.proposition.kind." + p.kind) + " · " +
                                (if (p.published) translate("sync.proposition.publiee", p.catalogVersion?.toString().orEmpty())
                                else translate("sync.proposition.status." + p.status)) +
                                " · " + dateHeureIsoLisible(p.updatedAt ?: p.createdAt),
                        style = MaterialTheme.typography.caption
                )
                p.response?.takeIf { it.isNotBlank() }?.let {
                    Text(translate("sync.proposition.reponse", it), style = MaterialTheme.typography.caption, color = Color.Gray)
                }
            }
            Divider()
        }
        if (etat.sessionOuverte) {
            TextButton(onClick = viewModel::chargerPropositions, enabled = !ecran.actionEnCours) {
                Text(translate("sync.propositions.actualiser"))
            }
        }
    }
}

/** Premier envoi : « Envoyer les données de cet appareil vers <espace> ? », ou rester local. */
@Composable
private fun DialoguePremierEnvoi(demande: EnvoiDemande, onEnvoyer: () -> Unit, onRester: () -> Unit) {
    AlertDialog(
            onDismissRequest = onRester,
            title = { Text(translate("sync.envoi.titre", demande.espace.name), style = MaterialTheme.typography.h6) },
            text = {
                Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (demande.changementEspace) {
                        Text(translate("sync.envoi.changement"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
                    }
                    Text(translate("sync.envoi.contenu"), style = MaterialTheme.typography.body2)
                    demande.apercu.lignesParTable.forEach { (table, n) ->
                        Ligne("• " + libelleTable(table), n.toString())
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(translate("sync.envoi.conversion"), style = MaterialTheme.typography.caption)
                    Text(translate("sync.envoi.lectureSeule"), style = MaterialTheme.typography.caption)
                    Text(translate("sync.envoi.rester"), style = MaterialTheme.typography.caption)
                }
            },
            confirmButton = {
                Button(
                        onClick = onEnvoyer,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White),
                        modifier = Modifier.padding(horizontal = 8.dp)
                ) { Text(translate("sync.envoi.envoyer")) }
            },
            dismissButton = {
                OutlinedButton(onClick = onRester, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(translate("sync.envoi.resterLocal"))
                }
            },
            backgroundColor = MaterialTheme.colors.surface
    )
}

private const val MAX_LIGNES = 50

/** Nom lisible d'une table synchronisée (« Aliments », « Animaux »…). */
fun libelleTable(table: String): String = translate("sync.table.$table").let { if (it == "sync.table.$table") table else it }

private fun libelleTypeEspace(espace: EspaceApi): String = translate("sync.espace.type." + espace.type).let {
    if (it.startsWith("sync.espace.type.")) espace.type else it
}

/** Nom d'un espace ; celui que le serveur donne d'office à un espace personnel (en français) suit la langue. */
internal fun nomEspace(espace: EspaceApi): String =
        if (espace.type == "personal" && espace.name == "Espace personnel") libelleTypeEspace(espace) else espace.name

/** Type (si le nom ne le dit pas déjà) et rôle du compte dans l'espace. */
internal fun detailsEspace(espace: EspaceApi): String = listOfNotNull(
        libelleTypeEspace(espace).takeIf { it != nomEspace(espace) },
        espace.role?.let { translate(fr.vetbrain.vetnutri_mp.Compte.RoleEspace.cleLibelle(it, espace.type)) }
).joinToString(" · ")

internal fun libelleRole(role: String): String = translate("sync.role.$role").let { if (it.startsWith("sync.role.")) role else it }

/** Début lisible d'une version écartée (JSON de la ligne). */
private fun apercu(json: String): String = json.replace(Regex("[{}\"]"), "").replace(",", ", ").let {
    if (it.length > 160) it.take(160) + "…" else it
}
