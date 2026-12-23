package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Compte.MembreEspace
import fr.vetbrain.vetnutri_mp.Compte.RoleEspace
import fr.vetbrain.vetnutri_mp.Examens.EtudiantInscrit
import fr.vetbrain.vetnutri_mp.Examens.GroupeEtudiants
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.ViewModel.ActionProtegee
import fr.vetbrain.vetnutri_mp.ViewModel.EcranMembresEspace
import fr.vetbrain.vetnutri_mp.ViewModel.MembresEspaceViewModel

// --- Sécurité, export et fermeture ----------------------------------------------------------

/** Double authentification des membres, export et fermeture de l'espace (responsable). */
@Composable
internal fun SectionSecurite(
        espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel, monId: String?, espaceUtiliseId: String?
) {
    val apercu = ecran.apercu ?: return
    val libre = !ecran.chargement
    var exiger by remember(espace.id) { mutableStateOf(false) }

    CarteEspace("membres.securite.totp") {
        val exigee = espace.totpRequiredFrom
        Text(
                if (exigee == null) translate("membres.securite.totp.aide", apercu.totpGraceDays.toString())
                else translate("membres.securite.totp.exigee", dateHeureIsoLisible(exigee)),
                style = MaterialTheme.typography.body2
        )
        Text(
                translate("membres.securite.totp.sans", apercu.withoutTotp.toString()),
                style = MaterialTheme.typography.body2, color = if (apercu.withoutTotp > 0) VetNutriColors.Error else MaterialTheme.colors.onSurface
        )
        ecran.membres.filter { it.totpEnabled == false }.takeIf { it.isNotEmpty() }?.let { membres ->
            Text(membres.joinToString(", ") { it.displayName }, style = MaterialTheme.typography.caption)
        }
        if (exigee == null) {
            OutlinedButton(onClick = { exiger = true }, enabled = libre) { Text(translate("membres.securite.totp.exiger")) }
        } else {
            TextButton(onClick = { viewModel.demanderIdentite(ActionProtegee.LEVER_TOTP) }, enabled = libre) { Text(translate("membres.securite.totp.lever")) }
        }
    }

    CarteEspace("membres.securite.exporter") {
        Text(translate("membres.securite.exporter.aide"), style = MaterialTheme.typography.body2)
        OutlinedButton(onClick = { viewModel.demanderIdentite(ActionProtegee.EXPORTER) }, enabled = libre) {
            Text(translate("membres.securite.exporter"))
        }
    }

    CarteEspace("membres.securite.transmettre") {
        TransmissionEspace(espace, ecran, monId) { membre, role -> viewModel.demanderTransmission(membre, role, espaceUtiliseId) }
    }

    CarteEspace("membres.securite.fermer") {
        Text(translate("membres.securite.fermer.aide", apercu.closureDelayDays.toString()), style = MaterialTheme.typography.body2)
        if (espace.closingAt == null) {
            OutlinedButton(
                    onClick = { viewModel.demanderIdentite(ActionProtegee.FERMER) }, enabled = libre,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
            ) { Text(translate("membres.securite.fermer")) }
        }
    }

    if (exiger) {
        Confirmation("membres.securite.totp.exiger", translate("membres.securite.totp.confirmer", espace.name, apercu.totpGraceDays.toString()), { exiger = false }) {
            viewModel.exigerDoubleAuthentification()
        }
    }
    ecran.actionProtegee?.let { DialogueIdentite(it, espace, ecran, viewModel) }
}

/** Choix du prochain responsable et du rôle que garde le compte. */
@Composable
private fun TransmissionEspace(espace: EspaceApi, ecran: EcranMembresEspace, monId: String?, onTransmettre: (MembreEspace, String) -> Unit) {
    val candidats = ecran.membres.filter { it.userId != monId }
    var choisi by remember(espace.id) { mutableStateOf<String?>(null) }
    var role by remember(espace.id) { mutableStateOf(RoleEspace.VETERINAIRE) }
    val libre = !ecran.chargement
    val membre = candidats.firstOrNull { it.userId == choisi }
    fun libelleApres(r: String) =
            if (r == RoleEspace.DEPART) translate("membres.quitter") else translate(RoleEspace.cleLibelle(r, espace.type)).replaceFirstChar { it.titlecase() }

    Text(translate("membres.securite.transmettre.aide"), style = MaterialTheme.typography.body2)
    if (candidats.isEmpty()) {
        Text(translate("membres.securite.transmettre.aucun"), style = MaterialTheme.typography.caption)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall), itemVerticalAlignment = Alignment.CenterVertically) {
        MenuChoix(translate("membres.securite.transmettre.a", membre?.displayName ?: "…"), candidats.map { it.userId to it.displayName }, libre) { choisi = it }
        MenuChoix(translate("membres.securite.transmettre.monRole", libelleApres(role)), RoleEspace.APRES_TRANSMISSION.map { it to libelleApres(it) }, libre) { role = it }
        OutlinedButton(onClick = { membre?.let { onTransmettre(it, role) } }, enabled = libre && membre != null) {
            Text(translate("membres.securite.transmettre"))
        }
    }
}

@Composable
private fun MenuChoix(texte: String, choix: List<Pair<String, String>>, libre: Boolean, onChoisir: (String) -> Unit) {
    var ouvert by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { ouvert = true }, enabled = libre) {
            Text(texte)
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = ouvert, onDismissRequest = { ouvert = false }) {
            choix.forEach { (valeur, libelle) -> DropdownMenuItem(onClick = { ouvert = false; onChoisir(valeur) }) { Text(libelle) } }
        }
    }
}

/** Rappel, pour tous les membres, que l'espace sera effacé ; un responsable peut l'annuler. */
@Composable
internal fun AvisFermeture(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    val date = espace.closingAt ?: return
    Card(elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Error), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppSizes.paddingSmall)) {
            Text(translate("membres.fermeture.avis", dateHeureIsoLisible(date)), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
            if (ecran.gestion) {
                TextButton(onClick = { viewModel.annulerFermeture() }, enabled = !ecran.chargement) { Text(translate("membres.fermeture.annuler")) }
            }
        }
    }
}

@Composable
private fun CarteEspace(cleTitre: String, contenu: @Composable () -> Unit) {
    Card(elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppSizes.paddingSmall), verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            Text(translate(cleTitre), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
            contenu()
        }
    }
}

/** Mot de passe (et code si le serveur le demande) ; ils ne quittent le dialogue que pour l'envoi. */
@Composable
private fun DialogueIdentite(action: ActionProtegee, espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    var motDePasse by remember(action) { mutableStateOf("") }
    var code by remember(action) { mutableStateOf("") }
    val titre = translate("membres.securite.${action.cle}")
    AlertDialog(
            onDismissRequest = viewModel::abandonnerAction,
            title = { Text(titre) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    Text(
                            translate(
                                    "membres.securite.${action.cle}.confirmer", espace.name,
                                    ecran.transmission?.membre?.displayName ?: (ecran.apercu?.closureDelayDays ?: 0).toString()
                            ),
                            style = MaterialTheme.typography.body2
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
                        onClick = { viewModel.confirmerIdentite(motDePasse, code) },
                        enabled = !ecran.chargement && motDePasse.isNotEmpty() && (!ecran.totpDemande || code.isNotBlank()),
                        colors = ButtonDefaults.buttonColors(
                                backgroundColor = if (action == ActionProtegee.FERMER) VetNutriColors.Error else VetNutriColors.Primary, contentColor = Color.White
                        )
                ) { Text(titre) }
            },
            dismissButton = { TextButton(onClick = viewModel::abandonnerAction) { Text(translate("general.cancel")) } }
    )
}

// --- Étudiants et groupes -------------------------------------------------------------------

/** Étudiants inscrits d'une école : recherche, groupes, désinscription d'un étudiant ou d'une sélection. */
@Composable
internal fun SectionEtudiants(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    val inscrits = ecran.etudiants ?: return
    var recherche by remember(espace.id) { mutableStateOf("") }
    var groupeId by remember(espace.id) { mutableStateOf<String?>(null) }
    var selection by remember(espace.id, inscrits) { mutableStateOf(emptySet<String>()) }
    var aRetirer by remember(espace.id) { mutableStateOf<EtudiantInscrit?>(null) }
    var desinscrire by remember(espace.id) { mutableStateOf(false) }
    val libre = !ecran.chargement
    val avecGroupes = ecran.groupesPossibles
    val groupe = ecran.groupes.firstOrNull { it.id == groupeId }

    Text(translate("membres.etudiants.aide"), style = MaterialTheme.typography.caption)
    if (avecGroupes) GroupesEtudiants(espace, ecran, viewModel, groupe) { groupeId = it }
    if (inscrits.isEmpty()) Text(translate("membres.etudiants.aucun"), style = MaterialTheme.typography.body2)
    ChampRechercheListe(inscrits.size, recherche) { recherche = it }
    val trouves = inscrits.filter {
        (groupe == null || groupe.id in it.groupIds) && Recherche.correspond(recherche, it.displayName, it.email, it.studentNumber)
    }
    CompteRecherche(trouves.size, inscrits.size)

    // Seulement ce qui est affiché : une sélection cachée par un filtre surprendrait
    val choisis = trouves.map { it.userId }.filter { it in selection }
    if (avecGroupes && trouves.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall), itemVerticalAlignment = Alignment.CenterVertically) {
            val tous = choisis.size == trouves.size
            TextButton(onClick = { selection = if (tous) emptySet() else trouves.map { it.userId }.toSet() }) {
                Text(translate(if (tous) "membres.etudiants.aucunChoisi" else "membres.etudiants.toutChoisir", trouves.size.toString()))
            }
            if (choisis.isNotEmpty()) {
                val autres = ecran.groupes.filter { it.id != groupe?.id }
                if (autres.isNotEmpty()) MenuGroupes(translate("membres.groupe.ajouter", choisis.size.toString()), autres, libre) { cible -> cible?.let { viewModel.ajouterAuGroupe(it, choisis) } }
                if (groupe != null) {
                    OutlinedButton(onClick = { viewModel.retirerDuGroupe(groupe, choisis) }, enabled = libre) { Text(translate("membres.groupe.retirer")) }
                }
                OutlinedButton(
                        onClick = { desinscrire = true }, enabled = libre,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
                ) { Text(translate("membres.etudiants.retirer", choisis.size.toString())) }
            }
        }
    }
    trouves.forEach { etudiant ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (avecGroupes) {
                Checkbox(
                        checked = etudiant.userId in selection, enabled = libre,
                        onCheckedChange = { selection = if (it) selection + etudiant.userId else selection - etudiant.userId }
                )
            }
            Column(Modifier.weight(1f)) {
                Text(etudiant.displayName, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold)
                Text(
                        listOfNotNull(
                                etudiant.studentNumber?.takeIf { it.isNotBlank() }?.let { translate("membres.etudiant.numero", it) },
                                ecran.groupes.filter { it.id in etudiant.groupIds }.joinToString(", ") { it.name }.takeIf { it.isNotEmpty() },
                                etudiant.email,
                                etudiant.enrolledAt?.let { translate("membres.etudiant.inscrit", dateHeureIsoLisible(it)) }
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.caption
                )
            }
            TextButton(onClick = { aRetirer = etudiant }, enabled = libre) {
                Text(translate("membres.etudiant.retirer"), color = VetNutriColors.Error)
            }
        }
        Divider()
    }
    aRetirer?.let { etudiant ->
        Confirmation("membres.etudiant.retirer", translate("membres.etudiant.retirer.confirmer", etudiant.displayName, espace.name), { aRetirer = null }) {
            viewModel.retirerEtudiant(etudiant)
        }
    }
    if (desinscrire) {
        Confirmation("membres.etudiant.retirer", translate("membres.etudiants.retirer.confirmer", choisis.size.toString(), espace.name), { desinscrire = false }) {
            viewModel.retirerEtudiants(choisis)
        }
    }
}

/** Choix du groupe affiché ; créer, renommer, supprimer. */
@Composable
private fun GroupesEtudiants(
        espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel, groupe: GroupeEtudiants?, onChoisir: (String?) -> Unit
) {
    var nom by remember(espace.id, groupe?.id, groupe?.name) { mutableStateOf(groupe?.name.orEmpty()) }
    var aSupprimer by remember(espace.id) { mutableStateOf<GroupeEtudiants?>(null) }
    val libre = !ecran.chargement
    CarteEspace("membres.groupes") {
        Text(translate("membres.groupes.aide"), style = MaterialTheme.typography.caption)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall), itemVerticalAlignment = Alignment.CenterVertically) {
            if (ecran.groupes.isNotEmpty()) {
                MenuGroupes(groupe?.let(::libelleGroupe) ?: translate("membres.groupes.tous"), ecran.groupes, true, translate("membres.groupes.tous")) { onChoisir(it?.id) }
            }
            OutlinedTextField(
                    value = nom, onValueChange = { nom = it.take(100) }, singleLine = true,
                    label = { Text(translate(if (groupe == null) "membres.groupe.nouveau" else "membres.groupe.nom")) }
            )
            if (groupe == null) {
                OutlinedButton(onClick = { viewModel.creerGroupe(nom); nom = "" }, enabled = libre && nom.isNotBlank()) { Text(translate("membres.groupe.creer")) }
            } else {
                OutlinedButton(onClick = { viewModel.renommerGroupe(groupe, nom) }, enabled = libre && nom.isNotBlank() && nom.trim() != groupe.name) {
                    Text(translate("membres.renommer"))
                }
                TextButton(onClick = { aSupprimer = groupe }, enabled = libre) { Text(translate("membres.groupe.supprimer"), color = VetNutriColors.Error) }
            }
        }
    }
    aSupprimer?.let { cible ->
        Confirmation("membres.groupe.supprimer", translate("membres.groupe.supprimer.confirmer", cible.name), { aSupprimer = null }) { viewModel.supprimerGroupe(cible) }
    }
}

private fun libelleGroupe(groupe: GroupeEtudiants) = "${groupe.name} (${groupe.students})"

/** Bouton et liste des groupes ; [aucun] : choix sans groupe (rend null). */
@Composable
internal fun MenuGroupes(libelle: String, groupes: List<GroupeEtudiants>, libre: Boolean, aucun: String? = null, onChoisir: (GroupeEtudiants?) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { menu = true }, enabled = libre) {
            Text(libelle)
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            aucun?.let { DropdownMenuItem(onClick = { menu = false; onChoisir(null) }) { Text(it) } }
            groupes.forEach { groupe -> DropdownMenuItem(onClick = { menu = false; onChoisir(groupe) }) { Text(libelleGroupe(groupe)) } }
        }
    }
}
