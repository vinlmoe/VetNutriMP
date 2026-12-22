package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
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
import fr.vetbrain.vetnutri_mp.Compte.EtatInvitation
import fr.vetbrain.vetnutri_mp.Compte.MembreEspace
import fr.vetbrain.vetnutri_mp.Compte.RoleEspace
import fr.vetbrain.vetnutri_mp.Compte.TypeOrganisation
import fr.vetbrain.vetnutri_mp.Examens.EtudiantInscrit
import fr.vetbrain.vetnutri_mp.ExcelPlatform.openCsvFileForImport
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.ViewModel.EcranMembresEspace
import fr.vetbrain.vetnutri_mp.ViewModel.MembresEspaceViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SectionEspace
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

private fun libelleRole(role: String, typeEspace: String): String = translate(RoleEspace.cleLibelle(role, typeEspace))

/**
 * « Mon compte » : espaces partagés du compte (clinique, établissement d'enseignement) et, pour
 * chacun, sa gestion ([GestionEspace]) ; « Rejoindre une organisation » avec une clé reçue.
 */
@Composable
fun SectionMembresEspaces(synchronisation: SynchronisationService) {
    val etatSync by synchronisation.etat.collectAsState()
    val viewModel = rememberViewModel(synchronisation, etatSync.sessionOuverte, etatSync.compte?.id) {
        MembresEspaceViewModel({ synchronisation.membres() }, { synchronisation.rechargerEspaces() })
    }
    val ecran by viewModel.ecran.collectAsState()
    LaunchedEffect(viewModel) { viewModel.charger() }

    val espaces = ecran.espaces ?: return
    if (espaces.isNotEmpty()) {
        Text(translate("membres.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
        Text(translate("membres.aide"), style = MaterialTheme.typography.body2)
    }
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
    FormulaireRejoindre(ecran, viewModel)
    ecran.espace?.let { DialogueMembres(it, ecran, viewModel, etatSync.compte?.id, etatSync.espace?.id) }
}

/**
 * Section Organisation, en pleine page : les cliniques et écoles du compte ([types]), une à la fois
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
    DialogueAdaptatif(
            titre = translate("membres.dialogue.titre", espace.name),
            onDismiss = viewModel::fermer,
            boutons = { TextButton(onClick = viewModel::fermer) { Text(translate("general.close")) } }
    ) { GestionEspace(espace, ecran, viewModel, monId, espaceUtiliseId) }
}

/**
 * Gestion d'un espace partagé, en sections ([SectionEspace]) pour un responsable : vue d'ensemble,
 * membres et rôles, clés d'invitation, étudiants inscrits (école), nom et en-tête des documents,
 * journal. Un autre membre voit la liste des membres. Tous peuvent quitter l'espace (section des
 * membres). Dans la fenêtre de « Mon compte » et dans la section Organisation, en pleine page.
 */
@Composable
fun GestionEspace(
        espace: EspaceApi,
        ecran: EcranMembresEspace,
        viewModel: MembresEspaceViewModel,
        monId: String?,
        espaceUtiliseId: String?,
        modifier: Modifier = Modifier
) {
    Column(
            modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        if (ecran.chargement) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
        val sections = ecran.sections
        if (sections.size > 1) {
            FiltreStatut(sections.map { it.cle }, ecran.section.cle, "membres.section") { cle ->
                sections.firstOrNull { it.cle == cle }?.let { viewModel.choisirSection(it) }
            }
        }
        ecran.message?.let { Text(it, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2) }
        ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
        when (ecran.section) {
            SectionEspace.APERCU -> SectionApercu(espace, ecran, viewModel)
            SectionEspace.MEMBRES -> SectionMembres(espace, ecran, viewModel, monId, espaceUtiliseId)
            SectionEspace.INVITATIONS -> SectionInvitations(espace, ecran, viewModel)
            SectionEspace.ETUDIANTS -> SectionEtudiants(espace, ecran, viewModel)
            SectionEspace.IDENTITE -> SectionIdentite(espace, ecran, viewModel)
            SectionEspace.JOURNAL -> SectionJournal(espace, ecran, viewModel)
        }
    }
}

/** Nombres de l'espace, et conseil quand un seul responsable le gère. */
@Composable
private fun SectionApercu(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    val apercu = ecran.apercu ?: return
    val ecole = espace.type == TypeOrganisation.ENSEIGNEMENT
    if (apercu.responsableUnique) {
        Card(elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(AppSizes.paddingSmall)) {
                Text(translate("membres.apercu.responsableUnique"), style = MaterialTheme.typography.body2)
                TextButton(onClick = { viewModel.choisirSection(SectionEspace.MEMBRES) }) { Text(translate("membres.apercu.voirMembres")) }
            }
        }
    }
    FlowRow(
            horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall),
            verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        Tuile(apercu.membres.toString(), translate("membres.apercu.membres"))
        if (ecole) {
            Tuile(apercu.students.toString(), translate("membres.apercu.etudiants"))
            Tuile(apercu.exams.toString(), translate("membres.apercu.examens"))
        }
        Tuile(apercu.animals.toString(), translate("membres.apercu.animaux"))
        Tuile(apercu.consultations.toString(), translate("membres.apercu.consultations"))
        Tuile(apercu.consultations30.toString(), translate("membres.apercu.consultations30"))
        Tuile(apercu.activeKeys.toString(), translate("membres.apercu.cles"))
    }
    Text(
            RoleEspace.MEMBRES.mapNotNull { role ->
                apercu.membersByRole[role]?.takeIf { it > 0 }?.let { "${libelleRole(role, espace.type)} : $it" }
            }.joinToString(" · "),
            style = MaterialTheme.typography.body2
    )
    apercu.lastActivityAt?.let {
        Text(translate("membres.apercu.activite", dateHeureIsoLisible(it)), style = MaterialTheme.typography.caption)
    }
}

/** Nom de l'espace, logo et coordonnées des comptes rendus et ordonnances. */
@Composable
private fun SectionIdentite(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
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
    IdentiteEspaceEditeur(espace.id)
}

/** Recherche dans une liste assez longue pour en avoir besoin. */
@Composable
private fun ChampRechercheListe(total: Int, valeur: String, onChange: (String) -> Unit) {
    if (total < RECHERCHE_A_PARTIR_DE) return
    OutlinedTextField(
            value = valeur, onValueChange = { onChange(it.take(200)) }, singleLine = true,
            label = { Text(translate("admin.recherche")) }, modifier = Modifier.fillMaxWidth()
    )
}

private const val RECHERCHE_A_PARTIR_DE = 8

@Composable
private fun SectionMembres(
        espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel, monId: String?, espaceUtiliseId: String?
) {
    var recherche by remember(espace.id) { mutableStateOf("") }
    var aQuitter by remember(espace.id) { mutableStateOf(false) }
    var aRetirer by remember(espace.id) { mutableStateOf<MembreEspace?>(null) }
    Text(
            translate(if (ecran.gestion) "membres.dialogue.aideResponsable" else "membres.dialogue.aideMembre"),
            style = MaterialTheme.typography.caption
    )
    ChampRechercheListe(ecran.membres.size, recherche) { recherche = it }
    val membres = ecran.membres.filter { Recherche.correspond(recherche, it.displayName, libelleRole(it.role, espace.type)) }
    CompteRecherche(membres.size, ecran.membres.size)
    membres.forEach { membre ->
        LigneMembre(membre, espace, ecran, monId, onRole = { viewModel.changerRole(membre, it) }, onRetirer = { aRetirer = membre })
        Divider()
    }
    TextButton(onClick = { aQuitter = true }, enabled = !ecran.chargement && monId != null) {
        Text(translate("membres.quitter"), color = VetNutriColors.Error)
    }

    if (aQuitter) {
        Confirmation("membres.quitter", translate("membres.quitter.confirmer", espace.name), { aQuitter = false }) {
            viewModel.quitter(monId, espaceUtiliseId)
        }
    }
    aRetirer?.let { membre ->
        Confirmation("membres.retirer", translate("membres.retirer.confirmer", membre.displayName, espace.name), { aRetirer = null }) {
            viewModel.retirer(membre)
        }
    }
}

/** Confirmation d'une action destructive ; [cleTitre] nomme aussi le bouton. */
@Composable
private fun Confirmation(cleTitre: String, message: String, onFermer: () -> Unit, onConfirmer: () -> Unit) {
    ConfirmDialog(
            title = translate(cleTitre), message = message,
            onConfirm = { onConfirmer(); onFermer() }, onDismiss = onFermer,
            confirmText = translate(cleTitre), dismissText = translate("general.cancel"), isDestructive = true
    )
}

@Composable
private fun SectionInvitations(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    var aRevoquer by remember(espace.id) { mutableStateOf<CleInvitation?>(null) }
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
    if (ecran.promotionPossible) FormulairePromotion(espace, ecran, viewModel)
    if (ecran.cles.isNotEmpty()) Text(translate("membres.cle.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
    ecran.cles.forEach { cle ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                    listOfNotNull(
                            if (cle.batch) translate("membres.promotion.cles", dateHeureIsoLisible(cle.createdAt)) else libelleRole(cle.role, espace.type),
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
    aRevoquer?.let { cle ->
        Confirmation("membres.cle.revoquer", translate(if (cle.batch) "membres.promotion.revoquer" else "membres.cle.revoquer.confirmer"), { aRevoquer = null }) { viewModel.revoquerCle(cle) }
    }
}

/** Étudiants inscrits d'une école : recherche et désinscription. */
@Composable
private fun SectionEtudiants(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    var recherche by remember(espace.id) { mutableStateOf("") }
    var aRetirer by remember(espace.id) { mutableStateOf<EtudiantInscrit?>(null) }
    val inscrits = ecran.etudiants ?: return
    Text(translate("membres.etudiants.aide"), style = MaterialTheme.typography.caption)
    if (inscrits.isEmpty()) Text(translate("membres.etudiants.aucun"), style = MaterialTheme.typography.body2)
    ChampRechercheListe(inscrits.size, recherche) { recherche = it }
    val trouves = inscrits.filter { Recherche.correspond(recherche, it.displayName, it.email, it.studentNumber) }
    CompteRecherche(trouves.size, inscrits.size)
    trouves.forEach { etudiant ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(etudiant.displayName, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold)
                Text(
                        listOfNotNull(
                                etudiant.studentNumber?.takeIf { it.isNotBlank() }?.let { translate("membres.etudiant.numero", it) },
                                etudiant.email,
                                etudiant.enrolledAt?.let { translate("membres.etudiant.inscrit", dateHeureIsoLisible(it)) }
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.caption
                )
            }
            TextButton(onClick = { aRetirer = etudiant }, enabled = !ecran.chargement) {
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
}

/** Qui est entré, parti, a changé de rôle ; clés, nom et logo. */
@Composable
private fun SectionJournal(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    val entrees = ecran.journal ?: return
    Text(translate("membres.journal.aide"), style = MaterialTheme.typography.caption)
    if (entrees.isEmpty()) Text(translate("admin.journal.aucun"), style = MaterialTheme.typography.body2)
    entrees.forEach { entree ->
        Column(Modifier.fillMaxWidth()) {
            Text(
                    listOfNotNull(
                            libelle("membres.journal.action", entree.action),
                            entree.targetName,
                            entree.role?.let { libelleRole(it, espace.type) },
                            entree.nombre?.let { translate("membres.promotion.adresses", it.toString()) }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.body2
            )
            Text(
                    dateHeureIsoLisible(entree.createdAt) + " · " + when {
                        entree.bySite -> translate("membres.journal.parLeSite")
                        else -> entree.actorName?.let { translate("admin.journal.par", it) } ?: translate("membres.journal.compteSupprime")
                    },
                    style = MaterialTheme.typography.caption
            )
        }
    }
    if (ecran.journalASuivre) {
        OutlinedButton(onClick = { viewModel.journalSuivant() }, enabled = !ecran.chargement) { Text(translate("admin.journal.suite")) }
    }
}

/** « Rejoindre une organisation » : la clé reçue d'un responsable, pour un compte déjà créé. */
@Composable
private fun FormulaireRejoindre(ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    var cle by remember { mutableStateOf("") }
    Text(translate("membres.rejoindre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
    Text(translate("membres.rejoindre.aide"), style = MaterialTheme.typography.body2)
    if (ecran.espace == null) {
        ecran.message?.let { Text(it, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2) }
        ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
    }
    Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        OutlinedTextField(
                value = cle, onValueChange = { cle = it.take(200) }, singleLine = true,
                label = { Text(translate("membres.rejoindre.cle")) }, modifier = Modifier.weight(1f)
        )
        OutlinedButton(onClick = { viewModel.rejoindre(cle); cle = "" }, enabled = cle.isNotBlank() && !ecran.chargement) {
            Text(translate("membres.rejoindre.bouton"))
        }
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

/** Invitation d'une promotion : liste collée ou lue dans un CSV, vérifiée avant l'envoi, puis bilan. */
@Composable
private fun FormulairePromotion(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    val promotion = ecran.promotion
    var ouvert by remember(espace.id) { mutableStateOf(false) }
    var jours by remember(espace.id) { mutableStateOf("60") }
    var aConfirmer by remember(espace.id) { mutableStateOf(false) }
    if (!ouvert) {
        OutlinedButton(onClick = { ouvert = true }) { Text(translate("membres.promotion.titre")) }
        return
    }
    val libre = !ecran.chargement
    val nombre = promotion.liste.valides.size
    Card(elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppSizes.paddingSmall), verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            Text(translate("membres.promotion.titre"), style = MaterialTheme.typography.subtitle2, fontWeight = FontWeight.Bold)
            Text(translate("membres.promotion.aide"), style = MaterialTheme.typography.caption)
            OutlinedTextField(
                    value = promotion.texte, onValueChange = viewModel::saisirPromotion, enabled = libre,
                    label = { Text(translate("membres.promotion.liste")) }, modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 220.dp)
            )
            FlowRow(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall),
                    itemVerticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = { viewModel.lirePromotion { openCsvFileForImport() } }, enabled = libre) {
                    Text(translate("membres.promotion.fichier"))
                }
                OutlinedTextField(
                        value = jours, onValueChange = { jours = it.filter(Char::isDigit).take(3) }, singleLine = true,
                        label = { Text(translate("membres.cle.jours")) }, modifier = Modifier.width(110.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                Button(
                        onClick = { aConfirmer = true }, enabled = libre && nombre > 0,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(translate("membres.promotion.envoyer", nombre.toString())) }
            }
            promotion.liste.invalides.takeIf { it.isNotEmpty() }?.let { invalides ->
                Text(
                        translate("membres.promotion.aCorriger", invalides.take(5).joinToString(", ") + if (invalides.size > 5) "…" else ""),
                        style = MaterialTheme.typography.caption, color = VetNutriColors.Error
                )
            }
            promotion.avancement?.let { (faites, total) ->
                LinearProgressIndicator(faites / total.toFloat(), Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
                Text(translate("membres.promotion.avancement", faites.toString(), total.toString()), style = MaterialTheme.typography.caption)
            }
            if (promotion.avancement == null) {
                promotion.bilan.forEach { (etat, n) ->
                    Text(
                            translate("membres.promotion.bilan.$etat", n.toString()), style = MaterialTheme.typography.body2,
                            color = if (etat in EtatInvitation.A_REPRENDRE) VetNutriColors.Error else MaterialTheme.colors.onSurface
                    )
                }
                if (promotion.bilan.isNotEmpty() && promotion.texte.isNotBlank()) {
                    Text(translate("membres.promotion.reste"), style = MaterialTheme.typography.caption)
                }
            }
        }
    }
    if (aConfirmer) {
        Confirmation("membres.promotion.titre", translate("membres.promotion.confirmer", nombre.toString(), espace.name), { aConfirmer = false }) {
            viewModel.inviterPromotion(jours.toIntOrNull() ?: 0)
        }
    }
}

/** Nouvelle clé d'invitation : rôle donné, durée de validité, nombre d'utilisations, ou envoi à une adresse. */
@Composable
private fun FormulaireCle(espace: EspaceApi, ecran: EcranMembresEspace, viewModel: MembresEspaceViewModel) {
    var role by remember(espace.id) { mutableStateOf(RoleEspace.VETERINAIRE) }
    var jours by remember(espace.id) { mutableStateOf("30") }
    var utilisations by remember(espace.id) { mutableStateOf("1") }
    var courriel by remember(espace.id) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val parCourriel = courriel.isNotBlank()
    OutlinedTextField(
            value = courriel, onValueChange = { courriel = it.take(254) }, singleLine = true,
            label = { Text(translate("membres.cle.courriel")) }, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
    )
    Text(translate("membres.cle.courriel.aide"), style = MaterialTheme.typography.caption)
    FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall),
            itemVerticalAlignment = Alignment.CenterVertically
    ) {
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
        // Envoyée à une adresse, la clé ne sert qu'une fois
        if (!parCourriel) OutlinedTextField(
                value = utilisations, onValueChange = { utilisations = it.filter(Char::isDigit).take(5) }, singleLine = true,
                label = { Text(translate("membres.cle.nombre")) }, modifier = Modifier.width(110.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
    }
    Button(
            onClick = {
                viewModel.creerCle(role, jours.toIntOrNull() ?: 0, if (parCourriel) 1 else utilisations.toIntOrNull() ?: 0, courriel)
                courriel = ""
            },
            enabled = !ecran.chargement,
            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
    ) { Text(translate(if (parCourriel) "membres.cle.inviter" else "membres.cle.creer")) }
}
