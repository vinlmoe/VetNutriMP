package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Compte.CleInvitation
import fr.vetbrain.vetnutri_mp.Compte.MembreEspace
import fr.vetbrain.vetnutri_mp.Compte.RoleEspace
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.ViewModel.EcranMembresEspace
import fr.vetbrain.vetnutri_mp.ViewModel.MembresEspaceViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

private fun libelleRole(role: String, typeEspace: String): String = translate(RoleEspace.cleLibelle(role, typeEspace))

/**
 * « Mon compte » : espaces partagés du compte (clinique, établissement d'enseignement) et, pour
 * chacun, ses membres. Tout membre voit la liste ; le responsable change les rôles, retire un
 * membre et gère les clés d'invitation. Rien n'est affiché sans espace partagé.
 */
@Composable
fun SectionMembresEspaces(synchronisation: SynchronisationService) {
    val etatSync by synchronisation.etat.collectAsState()
    val viewModel = rememberViewModel(synchronisation, etatSync.sessionOuverte, etatSync.compte?.id) {
        MembresEspaceViewModel({ synchronisation.membres() }, { synchronisation.rechargerEspaces() })
    }
    val ecran by viewModel.ecran.collectAsState()
    LaunchedEffect(viewModel) { viewModel.charger() }

    val espaces = ecran.espaces?.takeIf { it.isNotEmpty() } ?: return
    Text(translate("membres.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
    Text(translate("membres.aide"), style = MaterialTheme.typography.body2)
    espaces.forEach { espace ->
        Card(elevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                    Modifier.fillMaxWidth().padding(AppSizes.paddingSmall),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(espace.name, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold)
                    Text(
                            listOfNotNull(
                                    translate("organisation.type.${espace.type}"),
                                    espace.role?.let { translate("membres.monRole", libelleRole(it, espace.type)) }
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.caption
                    )
                }
                OutlinedButton(onClick = { viewModel.ouvrir(espace) }, enabled = !ecran.chargement) {
                    Text(translate(if (espace.role == RoleEspace.RESPONSABLE) "membres.gerer" else "membres.voir"))
                }
            }
        }
    }
    ecran.espace?.let { DialogueMembres(it, ecran, viewModel, etatSync.compte?.id, etatSync.espace?.id) }
}

/**
 * Section Organisation, en pleine page : les cliniques du compte ([types]), une à la fois
 * (choix en tête quand il y en a plusieurs), avec leur gestion ([GestionEspace]).
 */
@Composable
fun OrganisationsEnPage(synchronisation: SynchronisationService, types: Set<String>, modifier: Modifier = Modifier) {
    val etatSync by synchronisation.etat.collectAsState()
    val viewModel = rememberViewModel(synchronisation, etatSync.sessionOuverte, etatSync.compte?.id, "page") {
        MembresEspaceViewModel({ synchronisation.membres() }, { synchronisation.rechargerEspaces() })
    }
    val ecran by viewModel.ecran.collectAsState()
    LaunchedEffect(viewModel) { viewModel.charger() }
    val espaces = ecran.espaces?.filter { it.type in types }
    // La première organisation s'ouvre d'elle-même ; après un départ, la suivante
    LaunchedEffect(espaces?.map { it.id }, ecran.espace?.id) {
        if (ecran.espace == null) espaces?.firstOrNull()?.let { viewModel.ouvrir(it) }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        when {
            espaces == null -> if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
            espaces.isEmpty() -> {
                ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
                Text(translate("organisation.section.aucune"), style = MaterialTheme.typography.body2)
            }
            else -> {
                if (espaces.size > 1) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                        espaces.forEach { espace ->
                            val choisi = ecran.espace?.id == espace.id
                            OutlinedButton(
                                    onClick = { if (!choisi) viewModel.ouvrir(espace) },
                                    colors = ButtonDefaults.outlinedButtonColors(
                                            backgroundColor = if (choisi) VetNutriColors.Primary.copy(alpha = 0.12f) else Color.Transparent,
                                            contentColor = if (choisi) VetNutriColors.Primary else MaterialTheme.colors.onSurface
                                    )
                            ) { Text(espace.name, fontWeight = if (choisi) FontWeight.Bold else FontWeight.Normal) }
                        }
                    }
                }
                ecran.espace?.let { espace ->
                    Text(espace.name, style = MaterialTheme.typography.h6)
                    Text(
                            listOfNotNull(
                                    translate("organisation.type.${espace.type}"),
                                    espace.role?.let { translate("membres.monRole", libelleRole(it, espace.type)) }
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.caption
                    )
                    GestionEspace(espace, ecran, viewModel, etatSync.compte?.id, etatSync.espace?.id)
                }
            }
        }
    }
}

@Composable
private fun DialogueMembres(
        espace: EspaceApi,
        ecran: EcranMembresEspace,
        viewModel: MembresEspaceViewModel,
        monId: String?,
        espaceUtiliseId: String?
) {
    AlertDialog(
            onDismissRequest = viewModel::fermer,
            title = { Text(translate("membres.dialogue.titre", espace.name)) },
            text = {
                GestionEspace(espace, ecran, viewModel, monId, espaceUtiliseId,
                        Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = { TextButton(onClick = viewModel::fermer) { Text(translate("general.close")) } }
    )
}

/**
 * Gestion d'un espace partagé : nom, membres et rôles, clés d'invitation (responsable), départ.
 * Dans la fenêtre de « Mon compte » et dans la section Organisation, en pleine page.
 */
@Composable
fun GestionEspace(
        espace: EspaceApi,
        ecran: EcranMembresEspace,
        viewModel: MembresEspaceViewModel,
        monId: String?,
        espaceUtiliseId: String?,
        modifier: Modifier = Modifier,
        avecQuitter: Boolean = true
) {
    var aQuitter by remember { mutableStateOf(false) }
    var aRetirer by remember { mutableStateOf<MembreEspace?>(null) }
    var aRevoquer by remember { mutableStateOf<CleInvitation?>(null) }

    Column(
            modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
        ecran.message?.let { Text(it, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2) }
        ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
        Text(
                translate(if (ecran.gestion) "membres.dialogue.aideResponsable" else "membres.dialogue.aideMembre"),
                style = MaterialTheme.typography.caption
        )

        if (ecran.gestion) {
            var nom by remember(espace.id, espace.name) { mutableStateOf(espace.name) }
            Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
            ) {
                OutlinedTextField(
                        value = nom, onValueChange = { nom = it.take(200) }, singleLine = true,
                        label = { Text(translate("membres.renommer.nom")) }, modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                        onClick = { viewModel.renommer(nom) },
                        enabled = !ecran.chargement && nom.isNotBlank() && nom.trim() != espace.name
                ) { Text(translate("membres.renommer")) }
            }
            // Logo et coordonnées, en tête des comptes rendus et ordonnances de l'espace
            IdentiteEspaceEditeur(espace.id)
        }

        ecran.membres.forEach { membre ->
            LigneMembre(membre, espace, ecran, monId, onRole = { viewModel.changerRole(membre, it) }, onRetirer = { aRetirer = membre })
            Divider()
        }

        if (ecran.gestion) {
            Text(translate("membres.cle.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
            Text(translate("membres.cle.aide"), style = MaterialTheme.typography.caption)
            ecran.cleCreee?.key?.let { brute ->
                Card(backgroundColor = VetNutriColors.Primary.copy(alpha = 0.08f), elevation = 0.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(AppSizes.paddingSmall)) {
                        Text(translate("membres.cle.creee"), style = MaterialTheme.typography.caption)
                        SelectionContainer { Text(brute, fontWeight = FontWeight.Bold) }
                        TextButton(onClick = viewModel::oublierCleCreee) { Text(translate("membres.cle.notee")) }
                    }
                }
            }
            FormulaireCle(espace, ecran, viewModel)
            ecran.cles.forEach { cle ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                            listOfNotNull(
                                    libelleRole(cle.role, espace.type),
                                    translate("membres.cle.utilisations", cle.uses.toString(), cle.maxUses.toString()),
                                    when {
                                        cle.revoquee -> translate("membres.cle.etat.revoquee")
                                        cle.epuisee -> translate("membres.cle.etat.epuisee")
                                        else -> translate("membres.cle.expire", dateHeureIsoLisible(cle.expiresAt))
                                    }
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.caption, modifier = Modifier.weight(1f)
                    )
                    if (!cle.revoquee && !cle.epuisee) {
                        TextButton(onClick = { aRevoquer = cle }, enabled = !ecran.chargement) {
                            Text(translate("membres.cle.revoquer"), color = VetNutriColors.Error)
                        }
                    }
                }
            }
        }
        if (avecQuitter) {
            TextButton(onClick = { aQuitter = true }, enabled = !ecran.chargement && monId != null) {
                Text(translate("membres.quitter"), color = VetNutriColors.Error)
            }
        }
    }

    if (aQuitter) {
        ConfirmDialog(
                title = translate("membres.quitter"),
                message = translate("membres.quitter.confirmer", espace.name),
                onConfirm = { viewModel.quitter(monId, espaceUtiliseId); aQuitter = false },
                onDismiss = { aQuitter = false },
                confirmText = translate("membres.quitter"),
                dismissText = translate("general.cancel"),
                isDestructive = true
        )
    }

    aRetirer?.let { membre ->
        ConfirmDialog(
                title = translate("membres.retirer"),
                message = translate("membres.retirer.confirmer", membre.displayName, espace.name),
                onConfirm = { viewModel.retirer(membre); aRetirer = null },
                onDismiss = { aRetirer = null },
                confirmText = translate("membres.retirer"),
                dismissText = translate("general.cancel"),
                isDestructive = true
        )
    }
    aRevoquer?.let { cle ->
        ConfirmDialog(
                title = translate("membres.cle.revoquer"),
                message = translate("membres.cle.revoquer.confirmer"),
                onConfirm = { viewModel.revoquerCle(cle); aRevoquer = null },
                onDismiss = { aRevoquer = null },
                confirmText = translate("membres.cle.revoquer"),
                dismissText = translate("general.cancel"),
                isDestructive = true
        )
    }
}

@Composable
private fun LigneMembre(
        membre: MembreEspace,
        espace: EspaceApi,
        ecran: EcranMembresEspace,
        monId: String?,
        onRole: (String) -> Unit,
        onRetirer: () -> Unit
) {
    val moi = membre.userId == monId
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        Column(Modifier.weight(1f)) {
            Text(
                    membre.displayName + if (moi) " " + translate("membres.vous") else "",
                    style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold
            )
            Text(
                    listOfNotNull(
                            libelleRole(membre.role, espace.type),
                            membre.profession.takeIf { it.isNotBlank() }
                                    ?.let { translate("membres.typeCompte", translate("web.inscription.profession.$it")) }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption
            )
        }
        // Son propre rôle ne se change pas ici : un espace ne reste jamais sans responsable.
        if (ecran.gestion && !moi) {
            var menu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { menu = true }, enabled = !ecran.chargement) { Text(translate("membres.role")) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    RoleEspace.MEMBRES.forEach { role ->
                        DropdownMenuItem(onClick = { menu = false; onRole(role) }) {
                            Text(
                                    libelleRole(role, espace.type),
                                    fontWeight = if (role == membre.role) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
            TextButton(onClick = onRetirer, enabled = !ecran.chargement) { Text(translate("membres.retirer"), color = VetNutriColors.Error) }
        }
    }
}

/** Nouvelle clé d'invitation : rôle donné, durée de validité, nombre d'utilisations. */
@Composable
private fun FormulaireCle(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    var role by remember(espace.id) { mutableStateOf(RoleEspace.VETERINAIRE) }
    var jours by remember(espace.id) { mutableStateOf("30") }
    var utilisations by remember(espace.id) { mutableStateOf("1") }
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        Box {
            OutlinedButton(onClick = { menu = true }) { Text(libelleRole(role, espace.type)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                RoleEspace.pourCle(espace.type).forEach { valeur ->
                    DropdownMenuItem(onClick = { menu = false; role = valeur }) { Text(libelleRole(valeur, espace.type)) }
                }
            }
        }
        OutlinedTextField(
                value = jours, onValueChange = { jours = it.filter(Char::isDigit).take(3) }, singleLine = true,
                label = { Text(translate("membres.cle.jours")) }, modifier = Modifier.width(110.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
        OutlinedTextField(
                value = utilisations, onValueChange = { utilisations = it.filter(Char::isDigit).take(5) }, singleLine = true,
                label = { Text(translate("membres.cle.nombre")) }, modifier = Modifier.width(110.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
    }
    Button(
            onClick = { viewModel.creerCle(role, jours.toIntOrNull() ?: 0, utilisations.toIntOrNull() ?: 0) },
            enabled = !ecran.chargement,
            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
    ) { Text(translate("membres.cle.creer")) }
}
