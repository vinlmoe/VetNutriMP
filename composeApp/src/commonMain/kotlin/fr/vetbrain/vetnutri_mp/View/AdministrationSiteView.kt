package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import fr.vetbrain.vetnutri_mp.Compte.TypeOrganisation
import fr.vetbrain.vetnutri_mp.Compte.RoleEspace
import androidx.compose.foundation.layout.Box
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.DropdownMenu
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Tab
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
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
import fr.vetbrain.vetnutri_mp.Administration.AlerteServeur
import fr.vetbrain.vetnutri_mp.Administration.ChangementEnAttente
import fr.vetbrain.vetnutri_mp.Administration.ComparaisonProposition
import fr.vetbrain.vetnutri_mp.Administration.CompteAdmin
import fr.vetbrain.vetnutri_mp.Administration.EntreeJournal
import fr.vetbrain.vetnutri_mp.Administration.FilePilotage
import fr.vetbrain.vetnutri_mp.Administration.InvitationAdmin
import fr.vetbrain.vetnutri_mp.Administration.LigneComparee
import fr.vetbrain.vetnutri_mp.Administration.PropositionAdmin
import fr.vetbrain.vetnutri_mp.Administration.StatutCompte
import fr.vetbrain.vetnutri_mp.Administration.StatutProposition
import fr.vetbrain.vetnutri_mp.Compte.DemandeOrganisation
import fr.vetbrain.vetnutri_mp.Compte.StatutDemande
import fr.vetbrain.vetnutri_mp.Components.AdaptiveTabRow
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.View.SettingsSections.libelleRole
import fr.vetbrain.vetnutri_mp.View.SettingsSections.libelleTable
import fr.vetbrain.vetnutri_mp.ViewModel.AdministrationSiteViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EcranAdministration
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Composable
internal fun discretAdmin(): Color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f)

/** Libellé traduit `prefixe.valeur`, ou la valeur brute si le serveur en envoie une inconnue. */
internal fun libelle(prefixe: String, valeur: String): String =
        translate("$prefixe.$valeur").let { if (it == "$prefixe.$valeur") valeur else it }

/** Valeur d'une colonne de fiche, lisible (texte sans guillemets, « — » pour une valeur absente). */
internal fun valeurLisible(valeur: JsonElement?): String = when (valeur) {
    null, is JsonNull -> "—"
    is JsonPrimitive -> valeur.content
    else -> valeur.toString()
}

/** Clé d'une ligne comparée : « colonne = valeur » pour chaque colonne de la clé. */
internal fun cleLisible(cle: JsonElement?): String = when (cle) {
    is JsonObject -> cle.entries.joinToString(", ") { (colonne, valeur) -> "$colonne = ${valeurLisible(valeur)}" }
    else -> valeurLisible(cle)
}

/**
 * « Administration du site » : onglets Pilotage (files d'attente et statistiques, voir
 * [OngletPilotage]), Comptes (inscriptions à valider, rôles, désactivation, double
 * authentification), Organisations, Base partagée (propositions, changements en attente, publication),
 * Recherche (extraction de données anonymisées, voir [OngletRecherche]), Journal, Clés d'invitation et Serveur (état et maintenance, voir
 * [OngletServeur]). Réservé aux administrateurs dont la session est validée par la
 * double authentification ; sinon l'écran explique ce qui manque.
 */
@Composable
fun AdministrationSiteView(viewModel: AdministrationSiteViewModel, onNavigateBack: () -> Unit) {
    val ecran by viewModel.ecran.collectAsState()
    var onglet by remember { mutableStateOf(ONGLET_PILOTAGE) }
    LaunchedEffect(viewModel) { viewModel.charger() }
    LaunchedEffect(onglet) {
        // Retour au pilotage : les décisions prises dans les autres onglets ont changé les files.
        if (onglet == ONGLET_PILOTAGE && ecran.statistiques != null) viewModel.chargerStatistiques()
        if (onglet == ONGLET_CATALOGUE && ecran.fichesPartagees == null) viewModel.chercherFiches(ecran.tableFiches, ecran.texteFiches)
        if (onglet == ONGLET_RECHERCHE) viewModel.chargerRecherche()
        if (onglet == ONGLET_JOURNAL && ecran.journal.isEmpty()) viewModel.chargerJournal()
        if (onglet == ONGLET_CLES && ecran.invitations.isEmpty()) viewModel.chargerInvitations()
        if (onglet == ONGLET_ORGANISATIONS && ecran.organisations == null) viewModel.chargerOrganisations()
        // Ouvert depuis le pilotage, l'état du serveur est déjà lu, mais pas les annonces.
        if (onglet == ONGLET_SERVEUR && ecran.annonces == null) viewModel.chargerServeur()
    }
    // Onglet Organisations : les demandes de création, ou les organisations existantes
    var demandesAffichees by remember { mutableStateOf(false) }
    // Recherche de l'onglet affiché (texte gardé d'un onglet à l'autre).
    var recherche by remember { mutableStateOf("") }

    // Proposition ouverte : sa revue occupe tout l'écran, le retour ramène à la liste.
    ecran.comparaison?.let {
        RevuePropositionView(it, ecran, viewModel)
        return
    }
    ecran.ficheOuverte?.let {
        FichePartageeView(it, ecran, viewModel)
        return
    }

    Column(Modifier.fillMaxSize()) {
        TopBarSimple(title = translate("admin.titre"), onNavigateBack = onNavigateBack) {
            if (ecran.chargement) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = VetNutriColors.Primary)
            IconButton(onClick = {
                viewModel.charger()
                if (onglet == ONGLET_RECHERCHE) viewModel.chargerRecherche()
                if (onglet == ONGLET_JOURNAL) viewModel.chargerJournal()
                if (onglet == ONGLET_CLES) viewModel.chargerInvitations()
                if (onglet == ONGLET_ORGANISATIONS) viewModel.chargerOrganisations()
            }) {
                Icon(Icons.Default.Refresh, contentDescription = translate("examens.actualiser"), tint = VetNutriColors.Primary)
            }
        }
        if (ecran.disponible == false || ecran.accesRefuse) {
            Text(
                    translate(if (ecran.accesRefuse) "admin.accesRefuse" else "admin.indisponible"),
                    modifier = Modifier.padding(AppSizes.paddingMedium), color = discretAdmin()
            )
            return@Column
        }
        AdaptiveTabRow(selectedTabIndex = onglet, tabCount = 8) {
            listOf(
                    "admin.onglet.pilotage", "admin.onglet.comptes", "admin.onglet.organisations", "admin.onglet.catalogue",
                    "admin.onglet.recherche", "admin.onglet.journal", "admin.onglet.cles", "admin.onglet.serveur"
            ).forEachIndexed { i, cle ->
                Tab(selected = onglet == i, onClick = { onglet = i }, text = { Text(translate(cle)) })
            }
        }
        Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(AppSizes.paddingMedium),
                verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MessagesAdmin(ecran) { viewModel.effacerMessage() }
            if (onglet != ONGLET_PILOTAGE && onglet != ONGLET_SERVEUR) ChampRechercheAdmin(recherche) { recherche = it }
            when (onglet) {
                ONGLET_PILOTAGE -> {
                    CarteAlertes(ecran.serveur?.alerts.orEmpty()) { alerte ->
                        if (alerte.code == AlerteServeur.ORGANISATIONS_SANS_RESPONSABLE) {
                            demandesAffichees = false
                            onglet = ONGLET_ORGANISATIONS
                        } else onglet = ONGLET_SERVEUR
                    }
                    OngletPilotage(viewModel, ecran) { file ->
                        // La file s'ouvre dans son onglet, sur l'état qui attend.
                        when (file) {
                            FilePilotage.INSCRIPTIONS -> {
                                if (ecran.statutComptes != StatutCompte.EN_ATTENTE) viewModel.choisirStatutComptes(StatutCompte.EN_ATTENTE)
                                onglet = ONGLET_COMPTES
                            }
                            FilePilotage.TYPES_DE_COMPTE -> onglet = ONGLET_COMPTES
                            FilePilotage.ORGANISATIONS -> {
                                if (ecran.statutDemandes != StatutDemande.EN_ATTENTE) viewModel.choisirStatutDemandes(StatutDemande.EN_ATTENTE)
                                demandesAffichees = true
                                onglet = ONGLET_ORGANISATIONS
                            }
                            FilePilotage.PROPOSITIONS, FilePilotage.COMPLEMENTS -> {
                                val statut = if (file == FilePilotage.PROPOSITIONS) StatutProposition.EN_ATTENTE else StatutProposition.COMPLEMENT_DEMANDE
                                if (ecran.statutPropositions != statut) viewModel.choisirStatutPropositions(statut)
                                onglet = ONGLET_CATALOGUE
                            }
                            FilePilotage.PUBLICATION -> onglet = ONGLET_CATALOGUE
                        }
                    }
                }
                ONGLET_COMPTES -> OngletComptes(viewModel, ecran, recherche)
                ONGLET_ORGANISATIONS -> {
                    // Serveur antérieur, sans la liste des organisations : les demandes seulement
                    if (ecran.organisations != null) {
                        // Liste affichée quand c'est celle des demandes en attente (à jour après une décision), sinon le relevé
                        val enAttente = if (ecran.statutDemandes == StatutDemande.EN_ATTENTE) ecran.demandes.size
                        else ecran.statistiques?.pending?.workspaceRequests?.count ?: 0
                        SectionsOrganisations(demandesAffichees, enAttente) { demandesAffichees = it }
                    }
                    if (demandesAffichees || ecran.organisations == null) OngletOrganisations(viewModel, ecran, recherche)
                    else OrganisationsExistantes(viewModel, ecran, recherche)
                }
                ONGLET_CATALOGUE -> OngletCatalogue(viewModel, ecran, recherche)
                ONGLET_RECHERCHE -> OngletRecherche(viewModel, ecran, recherche)
                ONGLET_JOURNAL -> OngletJournal(viewModel, ecran, recherche)
                ONGLET_SERVEUR -> OngletServeur(viewModel, ecran)
                else -> OngletCles(viewModel, ecran, recherche)
            }
        }
    }
    ecran.ficheCompte?.let { DialogueFicheCompte(it, viewModel, ecran) }
}

/** Organisations existantes ou demandes de création ([enAttente] : demandes à décider). */
@Composable
private fun SectionsOrganisations(demandes: Boolean, enAttente: Int, onChoisir: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        listOf(false, true).forEach { section ->
            val texte = if (section) translate("admin.organisations.section.demandes", enAttente.toString()) else translate("admin.organisations.section.existantes")
            if (section == demandes) {
                Button(onClick = {}, colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)) { Text(texte) }
            } else OutlinedButton(onClick = { onChoisir(section) }) { Text(texte) }
        }
    }
}

private const val ONGLET_PILOTAGE = 0
private const val ONGLET_COMPTES = 1
private const val ONGLET_ORGANISATIONS = 2
private const val ONGLET_CATALOGUE = 3
private const val ONGLET_RECHERCHE = 4
private const val ONGLET_JOURNAL = 5
private const val ONGLET_CLES = 6
private const val ONGLET_SERVEUR = 7

/** Recherche dans la liste de l'onglet : chaque mot doit figurer dans un champ (voir [Recherche]). */
@Composable
private fun ChampRechercheAdmin(valeur: String, onChange: (String) -> Unit) {
    OutlinedTextField(
            value = valeur, onValueChange = { onChange(it.take(200)) }, singleLine = true,
            label = { Text(translate("admin.recherche")) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (valeur.isNotEmpty()) {
                    IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Clear, contentDescription = translate("admin.recherche.effacer")) }
                }
            },
            modifier = Modifier.fillMaxWidth()
    )
}

/** Résultat de la recherche : « n sur total », seulement quand la recherche retire des lignes. */
@Composable
internal fun CompteRecherche(trouves: Int, total: Int) {
    if (trouves < total) {
        Text(translate("admin.recherche.resultat", trouves.toString(), total.toString()), style = MaterialTheme.typography.caption, color = discretAdmin())
    }
}

@Composable
internal fun MessagesAdmin(ecran: EcranAdministration, onFermer: () -> Unit) {
    val texte = ecran.erreur ?: ecran.message ?: return
    val couleur = if (ecran.erreur != null) VetNutriColors.Error else VetNutriColors.Primary
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, couleur)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(texte, color = couleur, style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
            TextButton(onClick = onFermer) { Text(translate("examens.fermer")) }
        }
    }
}

@Composable
internal fun CarteAdmin(titre: String, aide: String? = null, contenu: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary.copy(alpha = 0.25f))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(titre, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.subtitle1, color = VetNutriColors.PrimaryVariant)
            if (aide != null) Text(aide, style = MaterialTheme.typography.caption, color = discretAdmin())
            contenu()
        }
    }
}

/** Filtre par statut : une rangée de boutons défilante, le statut courant en plein. */
@Composable
internal fun FiltreStatut(statuts: List<String>, courant: String, prefixe: String, onChoisir: (String) -> Unit) {
    Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        statuts.forEach { statut ->
            if (statut == courant) {
                Button(
                        onClick = {},
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(libelle(prefixe, statut)) }
            } else {
                OutlinedButton(onClick = { onChoisir(statut) }) { Text(libelle(prefixe, statut)) }
            }
        }
    }
}

// --- Comptes --------------------------------------------------------------------------------

/** Action sur un compte qui demande une confirmation. */
private enum class ActionCompte { NOMMER, RETIRER, DESACTIVER, REINITIALISER_TOTP, VALIDER_SANS_COURRIEL }

/**
 * Domaines d'adresse validés automatiquement (école, organisme) : une inscription confirmée d'un
 * de ces domaines est active sans attendre. Repliée par défaut ; masquée si le serveur ne l'a pas.
 */
@Composable
private fun CarteDomainesValides(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration) {
    LaunchedEffect(viewModel) { if (ecran.domainesValides == null) viewModel.chargerDomainesValides() }
    val domaines = ecran.domainesValides ?: return
    var ouvert by remember { mutableStateOf(false) }
    var domaine by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var aRetirer by remember { mutableStateOf<String?>(null) }
    var espaceId by remember { mutableStateOf<String?>(null) }
    var role by remember { mutableStateOf<String?>(RoleEspace.VETERINAIRE) }
    var menuEspace by remember { mutableStateOf(false) }
    var menuRole by remember { mutableStateOf(false) }
    val espace = ecran.organisationsDomaines.firstOrNull { it.id == espaceId }
    val ecole = espace?.type == TypeOrganisation.ENSEIGNEMENT
    val libelleRole = { r: String?, type: String ->
        // Libellé en tête de phrase (« Vétérinaire », « Lecture seule »)
        if (r == null) translate("admin.domaines.role.aucun") else translate(RoleEspace.cleLibelle(r, type)).replaceFirstChar { it.titlecase() }
    }
    CarteAdmin(translate("admin.domaines.titre", domaines.size.toString()), translate("admin.domaines.aide")) {
        TextButton(onClick = { ouvert = !ouvert }) {
            Text(translate(if (ouvert) "admin.domaines.masquer" else "admin.domaines.gerer"))
        }
        if (!ouvert) return@CarteAdmin
        if (domaines.isEmpty()) Text(translate("admin.domaines.aucun"), style = MaterialTheme.typography.body2, color = discretAdmin())
        domaines.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(d.domain, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
                    val details = listOfNotNull(
                            d.workspace?.let { w ->
                                translate(
                                        if (w.type == TypeOrganisation.ENSEIGNEMENT) "admin.domaines.vers.ecole" else "admin.domaines.vers",
                                        w.name, libelleRole(d.memberRole, w.type)
                                )
                            },
                            d.note, d.createdAt?.let { translate("admin.domaines.depuis", dateHeureIsoLisible(it)) }
                    )
                    if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.caption, color = discretAdmin())
                }
                TextButton(onClick = { aRetirer = d.domain }, enabled = !ecran.chargement) {
                    Text(translate("admin.domaines.retirer"), color = VetNutriColors.Error)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            OutlinedTextField(
                    value = domaine, onValueChange = { domaine = it.take(253) }, singleLine = true,
                    label = { Text(translate("admin.domaines.domaine")) }, modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                    value = note, onValueChange = { note = it.take(200) }, singleLine = true,
                    label = { Text(translate("admin.domaines.note")) }, modifier = Modifier.weight(1f)
            )
        }
        // Organisation où entrent les comptes validés, et leur rôle
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            Box {
                OutlinedButton(onClick = { menuEspace = true }) {
                    Text(espace?.let { translate("admin.domaines.organisation.valeur", it.name, translate("organisation.type.${it.type}")) }
                            ?: translate("admin.domaines.organisation.aucune"))
                }
                DropdownMenu(expanded = menuEspace, onDismissRequest = { menuEspace = false }) {
                    DropdownMenuItem(onClick = { espaceId = null; menuEspace = false }) { Text(translate("admin.domaines.organisation.aucune")) }
                    ecran.organisationsDomaines.forEach { o ->
                        DropdownMenuItem(onClick = {
                            espaceId = o.id
                            if (o.type != TypeOrganisation.ENSEIGNEMENT && role == null) role = RoleEspace.VETERINAIRE
                            menuEspace = false
                        }) { Text(translate("admin.domaines.organisation.valeur", o.name, translate("organisation.type.${o.type}"))) }
                    }
                }
            }
            if (espace != null) {
                Box {
                    OutlinedButton(onClick = { menuRole = true }) { Text(translate("admin.domaines.role", libelleRole(role, espace.type))) }
                    DropdownMenu(expanded = menuRole, onDismissRequest = { menuRole = false }) {
                        // Dans une école, « aucun » : seuls les étudiants y entrent
                        val roles: List<String?> = listOf(RoleEspace.VETERINAIRE, RoleEspace.ASSISTANT, RoleEspace.LECTURE)
                        (if (ecole) roles + null else roles).forEach { r ->
                            DropdownMenuItem(onClick = { role = r; menuRole = false }) { Text(libelleRole(r, espace.type)) }
                        }
                    }
                }
            }
        }
        if (espace != null) {
            Text(
                    translate(if (ecole) "admin.domaines.organisation.aide.ecole" else "admin.domaines.organisation.aide"),
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
        }
        Button(
                onClick = { viewModel.ajouterDomaineValide(domaine, note, espaceId, role.takeIf { espaceId != null })
                    // Formulaire remis à zéro : le domaine suivant ne reprend pas l'organisation du précédent
                    domaine = ""; note = ""; espaceId = null; role = RoleEspace.VETERINAIRE
                },
                enabled = domaine.isNotBlank() && !ecran.chargement,
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
        ) { Text(translate("admin.domaines.ajouter")) }
    }
    aRetirer?.let { d ->
        ConfirmDialog(
                title = translate("admin.domaines.retirer"),
                message = translate("admin.domaines.retirer.confirmer", d),
                confirmText = translate("admin.domaines.retirer"),
                onConfirm = { viewModel.retirerDomaineValide(d); aRetirer = null },
                onDismiss = { aRetirer = null }
        )
    }
}

@Composable
private fun OngletComptes(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration, recherche: String) {
    var aRefuser by remember { mutableStateOf<CompteAdmin?>(null) }
    var aConfirmer by remember { mutableStateOf<Pair<CompteAdmin, ActionCompte>?>(null) }

    // Changements de type de compte demandés par leur titulaire
    ecran.demandesType.filter {
        Recherche.correspond(recherche, it.displayName, it.email, it.profession, it.professionRequest?.profession, it.professionRequest?.school, it.school)
    }.forEach { compte ->
        val demande = compte.professionRequest ?: return@forEach
        CarteAdmin(translate("admin.type.titre", compte.displayName?.takeIf { it.isNotBlank() } ?: compte.email)) {
            Text(
                    translate(
                            "admin.type.changement",
                            libelle("web.inscription.profession", compte.profession.orEmpty()),
                            libelle("web.inscription.profession", demande.profession)
                    ),
                    style = MaterialTheme.typography.body2
            )
            Text(
                    listOfNotNull(
                            compte.email,
                            (demande.school ?: compte.school)?.takeIf { it.isNotBlank() }?.let { translate("profil.ecole.valeur", it) },
                            demande.requestedAt?.let { translate("admin.organisations.deposee", dateHeureIsoLisible(it)) }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                Button(
                        onClick = { viewModel.deciderTypeCompte(compte, true) }, enabled = !ecran.chargement,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                ) { Text(translate("admin.type.accepter")) }
                OutlinedButton(
                        onClick = { viewModel.deciderTypeCompte(compte, false) }, enabled = !ecran.chargement,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
                ) { Text(translate("admin.comptes.refuser")) }
            }
        }
    }
    CarteDomainesValides(viewModel, ecran)
    FiltreStatut(StatutCompte.FILTRES, ecran.statutComptes, "admin.comptes.statut") { viewModel.choisirStatutComptes(it) }
    if (ecran.comptes.isEmpty() && !ecran.chargement) {
        Text(translate("admin.comptes.aucun"), color = discretAdmin())
    }
    val comptes = ecran.comptes.filter {
        Recherche.correspond(recherche, it.displayName, it.email, it.profession, it.ordinalNumber, it.school, it.id)
    }
    CompteRecherche(comptes.size, ecran.comptes.size)
    comptes.forEach { compte ->
        CarteAdmin(compte.displayName?.takeIf { it.isNotBlank() } ?: compte.email) {
            Text(
                    listOfNotNull(
                            compte.email,
                            compte.profession?.takeIf { it.isNotBlank() }?.let { libelle("web.inscription.profession", it) },
                            compte.ordinalNumber?.takeIf { it.isNotBlank() },
                            compte.school?.takeIf { it.isNotBlank() }?.let { translate("profil.ecole.valeur", it) }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.body2
            )
            // Tous les comptes mêlés : le statut de chacun
            if (ecran.statutComptes == StatutCompte.SANS_FILTRE) {
                Text(libelle("admin.comptes.etat", compte.status), style = MaterialTheme.typography.caption, fontWeight = FontWeight.Bold)
            }
            Text(
                    listOfNotNull(
                            translate("admin.comptes.administrateur").takeIf { compte.administrateur },
                            translate("admin.comptes.totp").takeIf { compte.totpEnabled },
                            translate("admin.comptes.invite").takeIf { compte.invitedOnly },
                            translate("admin.comptes.inscrit", dateHeureIsoLisible(compte.createdAt)),
                            translate(
                                    "admin.comptes.derniereConnexion",
                                    compte.lastLoginAt?.let { dateHeureIsoLisible(it) } ?: translate("admin.comptes.jamais")
                            )
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
            // Origine du compte : invité par un cas, ou entré par un domaine validé
            if (compte.caseInvite) Text(translate("admin.comptes.inviteParUnCas"), style = MaterialTheme.typography.caption, color = VetNutriColors.Primary)
            compte.autoDomain?.let { Text(translate("admin.comptes.parDomaine", it), style = MaterialTheme.typography.caption, color = discretAdmin()) }
            // Pré-tri de l'inscription : montré tant que le compte attend une décision.
            compte.screening?.takeIf { compte.status == StatutCompte.EN_ATTENTE || compte.status == StatutCompte.ADRESSE_A_CONFIRMER }?.let { preTri ->
                Text(
                        translate("admin.pretri.niveau.${preTri.level}") + preTri.flags.takeIf { it.isNotEmpty() }
                                ?.joinToString(" · ", prefix = " — ") { libelle("admin.pretri.signal", it) }.orEmpty(),
                        style = MaterialTheme.typography.caption,
                        color = when {
                            preTri.suspect -> VetNutriColors.Error
                            preTri.aVerifier -> MaterialTheme.colors.onSurface
                            else -> discretAdmin()
                        }
                )
            }
            Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
            ) {
                val libre = !ecran.chargement
                // Même version du serveur que l'état : la fiche existe
                if (ecran.serveur != null) {
                    OutlinedButton(onClick = { viewModel.ouvrirCompte(compte.id) }, enabled = libre) { Text(translate("admin.fiche.ouvrir")) }
                }
                when (compte.status) {
                    StatutCompte.EN_ATTENTE -> {
                        Button(
                                onClick = { viewModel.valider(compte) }, enabled = libre,
                                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                        ) { Text(translate("admin.comptes.valider")) }
                        OutlinedButton(
                                onClick = { aRefuser = compte }, enabled = libre,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
                        ) { Text(translate("admin.comptes.refuser")) }
                    }
                    // Courriel de confirmation jamais reçu : validation à la demande, après confirmation.
                    StatutCompte.ADRESSE_A_CONFIRMER ->
                        OutlinedButton(onClick = { aConfirmer = compte to ActionCompte.VALIDER_SANS_COURRIEL }, enabled = libre) {
                            Text(translate("admin.comptes.validerSansCourriel"))
                        }
                    StatutCompte.DESACTIVE ->
                        OutlinedButton(onClick = { viewModel.valider(compte) }, enabled = libre) { Text(translate("admin.comptes.reactiver")) }
                    StatutCompte.ACTIF -> {
                        if (compte.invitedOnly) {
                            OutlinedButton(onClick = { viewModel.valider(compte) }, enabled = libre) {
                                Text(translate("admin.comptes.leverRestriction"))
                            }
                        }
                        if (compte.administrateur) {
                            OutlinedButton(onClick = { aConfirmer = compte to ActionCompte.RETIRER }, enabled = libre) {
                                Text(translate("admin.comptes.retirer"))
                            }
                        } else {
                            OutlinedButton(onClick = { aConfirmer = compte to ActionCompte.NOMMER }, enabled = libre) {
                                Text(translate("admin.comptes.nommer"))
                            }
                            if (compte.totpEnabled) {
                                OutlinedButton(onClick = { aConfirmer = compte to ActionCompte.REINITIALISER_TOTP }, enabled = libre) {
                                    Text(translate("admin.comptes.reinitialiserTotp"))
                                }
                            }
                        }
                        OutlinedButton(
                                onClick = { aConfirmer = compte to ActionCompte.DESACTIVER }, enabled = libre,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
                        ) { Text(translate("admin.comptes.desactiver")) }
                    }
                }
            }
        }
    }

    if (ecran.comptesASuivre) {
        OutlinedButton(onClick = { viewModel.comptesSuivants() }, enabled = !ecran.chargement) { Text(translate("admin.comptes.suite")) }
    }

    aRefuser?.let { compte ->
        var motif by remember(compte.id) { mutableStateOf("") }
        AlertDialog(
                onDismissRequest = { aRefuser = null },
                title = { Text(translate("admin.comptes.refus.titre", compte.email)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                        Text(translate("admin.comptes.refus.aide"), style = MaterialTheme.typography.body2)
                        OutlinedTextField(
                                value = motif, onValueChange = { motif = it.take(2000) },
                                label = { Text(translate("admin.comptes.refus.motif")) },
                                modifier = Modifier.fillMaxWidth(), minLines = 3
                        )
                    }
                },
                confirmButton = {
                    Button(
                            onClick = {
                                viewModel.refuser(compte, motif)
                                aRefuser = null
                            },
                            enabled = motif.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Error, contentColor = Color.White)
                    ) { Text(translate("admin.comptes.refuser")) }
                },
                dismissButton = { TextButton(onClick = { aRefuser = null }) { Text(translate("general.cancel")) } }
        )
    }

    aConfirmer?.let { (compte, action) ->
        val cle = when (action) {
            ActionCompte.NOMMER -> "nommer"
            ActionCompte.RETIRER -> "retirer"
            ActionCompte.DESACTIVER -> "desactiver"
            ActionCompte.REINITIALISER_TOTP -> "reinitialiserTotp"
            ActionCompte.VALIDER_SANS_COURRIEL -> "validerSansCourriel"
        }
        ConfirmDialog(
                title = translate("admin.comptes.$cle"),
                message = translate("admin.comptes.confirmer.$cle", compte.email),
                onConfirm = {
                    when (action) {
                        ActionCompte.NOMMER -> viewModel.changerRole(compte, true)
                        ActionCompte.RETIRER -> viewModel.changerRole(compte, false)
                        ActionCompte.DESACTIVER -> viewModel.desactiver(compte)
                        ActionCompte.REINITIALISER_TOTP -> viewModel.reinitialiserTotp(compte)
                        ActionCompte.VALIDER_SANS_COURRIEL -> viewModel.valider(compte, sansCourriel = true)
                    }
                    aConfirmer = null
                },
                onDismiss = { aConfirmer = null },
                confirmText = translate("admin.comptes.$cle"),
                dismissText = translate("general.cancel"),
                isDestructive = action != ActionCompte.NOMMER
        )
    }
}

// --- Organisations --------------------------------------------------------------------------

/** Demandes de création d'une clinique ou d'un établissement d'enseignement : accepter ou refuser. */
@Composable
private fun OngletOrganisations(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration, recherche: String) {
    var aRefuser by remember { mutableStateOf<DemandeOrganisation?>(null) }
    var aAccepter by remember { mutableStateOf<DemandeOrganisation?>(null) }

    Text(translate("admin.organisations.aide"), style = MaterialTheme.typography.caption, color = discretAdmin())
    FiltreStatut(StatutDemande.FILTRES, ecran.statutDemandes, "organisation.statut") { viewModel.choisirStatutDemandes(it) }
    if (ecran.demandes.isEmpty() && !ecran.chargement) {
        Text(translate("admin.organisations.aucune"), color = discretAdmin())
    }
    val demandes = ecran.demandes.filter {
        Recherche.correspond(
                recherche, it.name, it.message, libelle("organisation.type", it.type),
                it.requester?.displayName, it.requester?.email, it.requester?.profession, it.id
        )
    }
    CompteRecherche(demandes.size, ecran.demandes.size)
    demandes.forEach { demande ->
        CarteAdmin("${demande.name} · ${libelle("organisation.type", demande.type)}") {
            val demandeur = demande.requester
            Text(
                    listOfNotNull(
                            demandeur?.displayName?.takeIf { it.isNotBlank() },
                            demandeur?.email?.takeIf { it.isNotBlank() },
                            demandeur?.profession?.takeIf { it.isNotBlank() }
                    ).joinToString(" · ").ifEmpty { demande.userId },
                    style = MaterialTheme.typography.body2
            )
            demande.message?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.body2) }
            Text(
                    listOfNotNull(
                            translate("admin.organisations.deposee", dateHeureIsoLisible(demande.createdAt)),
                            demande.decidedAt?.let { translate("admin.organisations.decidee", dateHeureIsoLisible(it)) },
                            demande.reason?.takeIf { it.isNotBlank() }?.let { translate("organisation.motif", it) }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
            if (demande.enAttente) {
                Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    Button(
                            onClick = { aAccepter = demande }, enabled = !ecran.chargement,
                            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                    ) { Text(translate("admin.organisations.accepter")) }
                    OutlinedButton(
                            onClick = { aRefuser = demande }, enabled = !ecran.chargement,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = VetNutriColors.Error)
                    ) { Text(translate("admin.comptes.refuser")) }
                }
            }
        }
    }

    aAccepter?.let { demande ->
        ConfirmDialog(
                title = translate("admin.organisations.accepter"),
                message = translate(
                        "admin.organisations.confirmer", demande.name, libelle("organisation.type", demande.type),
                        demande.requester?.email ?: demande.userId
                ),
                onConfirm = {
                    viewModel.accepterOrganisation(demande)
                    aAccepter = null
                },
                onDismiss = { aAccepter = null },
                confirmText = translate("admin.organisations.accepter"),
                dismissText = translate("general.cancel")
        )
    }

    aRefuser?.let { demande ->
        var motif by remember(demande.id) { mutableStateOf("") }
        AlertDialog(
                onDismissRequest = { aRefuser = null },
                title = { Text(translate("admin.organisations.refus.titre", demande.name)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                        Text(translate("admin.comptes.refus.aide"), style = MaterialTheme.typography.body2)
                        OutlinedTextField(
                                value = motif, onValueChange = { motif = it.take(2000) },
                                label = { Text(translate("admin.comptes.refus.motif")) },
                                modifier = Modifier.fillMaxWidth(), minLines = 3
                        )
                    }
                },
                confirmButton = {
                    Button(
                            onClick = {
                                viewModel.refuserOrganisation(demande, motif)
                                aRefuser = null
                            },
                            enabled = motif.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Error, contentColor = Color.White)
                    ) { Text(translate("admin.comptes.refuser")) }
                },
                dismissButton = { TextButton(onClick = { aRefuser = null }) { Text(translate("general.cancel")) } }
        )
    }
}

// --- Base partagée --------------------------------------------------------------------------

@Composable
private fun OngletCatalogue(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration, recherche: String) {
    var aPublier by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }

    CarteAdmin(translate("admin.publication.titre"), translate("admin.publication.aide")) {
        if (ecran.changements.isEmpty()) {
            Text(translate("admin.publication.aucun"), color = discretAdmin(), style = MaterialTheme.typography.body2)
        }
        ecran.changements.filter {
            Recherche.correspond(recherche, it.label, it.targetId, it.newId)
        }.forEach { changement ->
            LigneChangement(changement, !ecran.chargement) { viewModel.annulerChangement(changement) }
        }
        if (ecran.changements.isNotEmpty()) {
            OutlinedTextField(
                    value = notes, onValueChange = { notes = it.take(2000) },
                    label = { Text(translate("admin.publication.notes")) },
                    modifier = Modifier.fillMaxWidth(), minLines = 2
            )
            Button(
                    onClick = { aPublier = true },
                    enabled = notes.isNotBlank() && !ecran.chargement,
                    colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
            ) { Text(translate("admin.publication.publier")) }
        }
    }

    CarteAdmin(translate("admin.propositions.titre"), translate("admin.propositions.aide")) {
        FiltreStatut(StatutProposition.FILTRES, ecran.statutPropositions, "admin.propositions.statut") {
            viewModel.choisirStatutPropositions(it)
        }
        if (ecran.propositions.isEmpty() && !ecran.chargement) {
            Text(translate("admin.propositions.aucune"), color = discretAdmin(), style = MaterialTheme.typography.body2)
        }
        val propositions = ecran.propositions.filter {
            Recherche.correspond(recherche, it.label, it.justification, it.source, it.targetTable, libelleTable(it.targetTable), it.targetId)
        }
        CompteRecherche(propositions.size, ecran.propositions.size)
        propositions.forEach { proposition ->
            Divider()
            LigneProposition(proposition, !ecran.chargement) { viewModel.ouvrirProposition(proposition) }
        }
        if (ecran.totalPropositions > ecran.propositions.size) {
            Text(
                    translate("admin.propositions.autres", (ecran.totalPropositions - ecran.propositions.size).toString()),
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
        }
    }

    ecran.fichesPartagees?.let { CarteFichesPartagees(it, ecran, viewModel) }

    if (aPublier) {
        ConfirmDialog(
                title = translate("admin.publication.publier"),
                message = translate("admin.publication.confirmer", ecran.changements.size.toString()),
                onConfirm = {
                    viewModel.publier(notes)
                    notes = ""
                    aPublier = false
                },
                onDismiss = { aPublier = false },
                confirmText = translate("admin.publication.publier"),
                dismissText = translate("general.cancel")
        )
    }
}

@Composable
private fun LigneChangement(changement: ChangementEnAttente, libre: Boolean, onAnnuler: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                    changement.label ?: changement.targetId ?: changement.newId ?: "",
                    style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium
            )
            Text(
                    listOfNotNull(
                            libelle("admin.publication.action", changement.action),
                            libelleTable(changement.table),
                            changement.reason?.takeIf { it.isNotBlank() },
                            dateHeureIsoLisible(changement.createdAt)
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
        }
        TextButton(onClick = onAnnuler, enabled = libre) { Text(translate("admin.publication.annuler")) }
    }
}

@Composable
private fun LigneProposition(proposition: PropositionAdmin, libre: Boolean, onOuvrir: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(proposition.label ?: proposition.targetId ?: proposition.id, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
            Text(
                    listOfNotNull(
                            libelle("admin.propositions.type", proposition.kind),
                            libelleTable(proposition.targetTable),
                            libelle("admin.propositions.statut", proposition.status),
                            proposition.author?.displayName?.takeIf { it.isNotBlank() }?.let { translate("admin.propositions.auteur", it) },
                            dateHeureIsoLisible(proposition.createdAt)
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
        }
        OutlinedButton(onClick = onOuvrir, enabled = libre) { Text(translate("admin.propositions.ouvrir")) }
    }
}

/** Lignes montrées par table dans une comparaison (une fiche d'aliment en a des centaines). */
internal const val LIGNES_COMPAREES_MAX = 60

@Composable
internal fun ChampLu(cle: String, valeur: String?) {
    if (valeur.isNullOrBlank()) return
    Text(translate(cle), style = MaterialTheme.typography.caption, color = discretAdmin())
    Text(valeur, style = MaterialTheme.typography.body2)
}

@Composable
internal fun LigneComparaison(ligne: LigneComparee) {
    val couleur = when (ligne.status) {
        "added" -> VetNutriColors.Primary
        "removed" -> VetNutriColors.Error
        else -> MaterialTheme.colors.onSurface
    }
    val cle = cleLisible(ligne.key)
    if (ligne.status == "changed") {
        ligne.columns.forEach { colonne ->
            val ecart = colonne.deltaPercent?.let { " (${if (it > 0) "+" else ""}$it %)" } ?: ""
            Text(
                    listOf(cle, colonne.column).filter { it.isNotBlank() && it != "—" }.joinToString(" · ") +
                            " : ${valeurLisible(colonne.before)} → ${valeurLisible(colonne.after)}$ecart",
                    style = MaterialTheme.typography.caption, color = couleur
            )
        }
    } else {
        val contenu = ligne.row?.entries
                ?.filter { (_, v) -> v !is JsonNull }
                ?.joinToString(", ") { (c, v) -> "$c = ${valeurLisible(v)}" }
                .orEmpty()
        Text(
                "${libelle("admin.propositions.ligne", ligne.status)} : " + contenu.ifEmpty { cle }.take(400),
                style = MaterialTheme.typography.caption, color = couleur
        )
    }
}

// --- Journal et clés d'invitation -----------------------------------------------------------

@Composable
private fun OngletJournal(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration, recherche: String) {
    CarteAdmin(translate("admin.onglet.journal"), translate("admin.journal.aide")) {
        if (ecran.journal.isEmpty() && !ecran.chargement) {
            Text(translate("admin.journal.aucun"), color = discretAdmin(), style = MaterialTheme.typography.body2)
        }
        val entrees = ecran.journal.filter {
            Recherche.correspond(
                    recherche, it.action, libelle("admin.journal.action", it.action), it.adminId, it.targetType, it.targetId,
                    it.adminName, it.targetName, it.workspaceName,
                    it.details?.toString(), dateHeureIsoLisible(it.createdAt)
            )
        }
        CompteRecherche(entrees.size, ecran.journal.size)
        entrees.forEach { LigneJournal(it) }
        if (ecran.journalASuivre) {
            OutlinedButton(onClick = { viewModel.journalSuivant() }, enabled = !ecran.chargement) { Text(translate("admin.journal.suite")) }
        }
    }
}

@Composable
internal fun LigneJournal(entree: EntreeJournal) {
    Column(Modifier.fillMaxWidth()) {
        Text(
                "${dateHeureIsoLisible(entree.createdAt)} · ${libelle("admin.journal.action", entree.action)}",
                style = MaterialTheme.typography.body2
        )
        // L'espace est déjà nommé : son identifiant n'est pas répété
        val details = (entree.details as? JsonObject)?.entries?.filterNot { it.key == "workspaceId" && entree.workspaceName != null }?.joinToString(", ") { (c, v) -> "$c = ${valeurLisible(v)}" }
        Text(
                listOfNotNull(
                        entree.adminName?.let { translate("admin.journal.par", it) } ?: entree.adminId ?: translate("admin.journal.systeme"),
                        entree.targetName ?: entree.targetId?.let { "${entree.targetType.orEmpty()} $it".trim() },
                        entree.workspaceName,
                        details?.takeIf { it.isNotEmpty() }
                ).joinToString(" · "),
                style = MaterialTheme.typography.caption, color = discretAdmin()
        )
    }
}

@Composable
private fun OngletCles(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration, recherche: String) {
    var aRevoquer by remember { mutableStateOf<InvitationAdmin?>(null) }
    CarteAdmin(translate("admin.onglet.cles"), translate("admin.cles.aide")) {
        if (ecran.invitations.isEmpty() && !ecran.chargement) {
            Text(translate("admin.cles.aucune"), color = discretAdmin(), style = MaterialTheme.typography.body2)
        }
        val cles = ecran.invitations.filter {
            Recherche.correspond(recherche, it.workspace?.name, it.workspace?.type, it.workspaceId, it.role, libelleRole(it.role), it.id)
        }
        CompteRecherche(cles.size, ecran.invitations.size)
        cles.forEach { cle ->
            // Serveur antérieur : la révocation reste au responsable de l'espace
            LigneCle(cle, revocable = cle.valid && ecran.serveur != null, libre = !ecran.chargement) { aRevoquer = cle }
        }
    }
    aRevoquer?.let { cle ->
        ConfirmDialog(
                title = translate("membres.cle.revoquer"),
                message = translate("membres.cle.revoquer.confirmer"),
                onConfirm = { viewModel.revoquerInvitation(cle); aRevoquer = null },
                onDismiss = { aRevoquer = null },
                confirmText = translate("membres.cle.revoquer"),
                dismissText = translate("general.cancel"),
                isDestructive = true
        )
    }
}

@Composable
private fun LigneCle(cle: InvitationAdmin, revocable: Boolean, libre: Boolean, onRevoquer: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                    "${cle.workspace?.name?.takeIf { it.isNotBlank() } ?: cle.workspaceId} · ${libelleRole(cle.role)}",
                    style = MaterialTheme.typography.body2
            )
            Text(
                    listOfNotNull(
                            translate(if (cle.valid) "admin.cles.valide" else "admin.cles.invalide"),
                            translate("admin.cles.utilisations", cle.uses.toString(), cle.maxUses.toString()),
                            translate("admin.cles.expire", dateHeureIsoLisible(cle.expiresAt)),
                            cle.revokedAt?.let { translate("admin.cles.revoquee", dateHeureIsoLisible(it)) }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.caption,
                    color = if (cle.valid) discretAdmin() else VetNutriColors.Error
            )
        }
        if (revocable) {
            TextButton(onClick = onRevoquer, enabled = libre) { Text(translate("membres.cle.revoquer"), color = VetNutriColors.Error) }
        }
    }
}
