package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Components.LocalOutilDocuments
import fr.vetbrain.vetnutri_mp.Components.OutilDocuments
import fr.vetbrain.vetnutri_mp.Components.ConnexionNavigateur
import fr.vetbrain.vetnutri_mp.Components.EtatFormulaireConnexion
import fr.vetbrain.vetnutri_mp.Compte.PagesLegales
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.AppPrincipale
import fr.vetbrain.vetnutri_mp.Components.UserErrorDialog
import fr.vetbrain.vetnutri_mp.EnLigne.ConteneurWeb
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.OptionsApplication
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Theme.VetNutriTheme
import fr.vetbrain.vetnutri_mp.ViewModel.EtatSessionWeb
import fr.vetbrain.vetnutri_mp.ViewModel.SessionWebViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel
import fr.vetbrain.vetnutri_mp.View.SettingsSections.detailsEspace
import fr.vetbrain.vetnutri_mp.View.SettingsSections.nomEspace
import org.jetbrains.compose.resources.painterResource
import vetnutrimp.composeapp.generated.resources.Res
import vetnutrimp.composeapp.generated.resources.logo_vetnutri

/**
 * Racine de la version web (pendant d'`App` des applications installées) : connexion, choix de
 * l'espace, puis l'application commune ([AppPrincipale]) sur les données de l'espace en ligne
 * (`ConteneurWeb.application`). Espace, actualisation et déconnexion : bouton de compte de la
 * liste des animaux et Paramètres > Compte (aucun bandeau).
 */
@Composable
fun AppWeb(conteneur: ConteneurWeb, outilDocuments: ((ConteneurWeb) -> OutilDocuments)? = null) {
    VetNutriTheme {
        val session = rememberViewModel {
            SessionWebViewModel(conteneur.api, conteneur.magasin, finDeSession = conteneur::oublierPreferences)
        }
        // Annonces du site dès la connexion (route publique) ; espace ouvert : bandeau d'AppPrincipale
        val annoncesViewModel = rememberViewModel {
            fr.vetbrain.vetnutri_mp.ViewModel.AnnoncesViewModel({ fr.vetbrain.vetnutri_mp.Compte.ClientAnnonces(conteneur.api) })
        }
        LaunchedEffect(annoncesViewModel) { annoncesViewModel.charger() }
        val annonces = annoncesViewModel.ecran.collectAsState().value.annonces.joinToString(" ") { texteAnnonce(it) }.takeIf { it.isNotEmpty() }
        LaunchedEffect(session) {
            // Retour d'une connexion par Google ou Apple : ticket (ou erreur) lu une seule fois.
            session.demarrer(conteneur.ticketConnexionExterne, conteneur.erreurConnexionExterne)
            conteneur.ticketConnexionExterne = null
            conteneur.erreurConnexionExterne = null
        }
        val fournisseurs by session.fournisseurs.collectAsState()
        val etat by session.etat.collectAsState()
        // Lien d'invitation (cas adressé à une adresse sans compte) : inscription ouverte d'emblée
        val connexion = etat is EtatSessionWeb.Connexion
        LaunchedEffect(connexion) {
            if (connexion && conteneur.inscriptionDemandee) {
                conteneur.inscriptionDemandee = false
                session.ouvrirInscription(depuisInvitation = true)
            }
        }
        // Connexion acceptée : le navigateur peut proposer de retenir l'identifiant.
        val connecte = etat is EtatSessionWeb.ChoixEspace || etat is EtatSessionWeb.EspaceOuvert
        LaunchedEffect(connecte) { if (connecte) ConnexionNavigateur.formulaire?.connexionReussie() }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
            when (val e = etat) {
                EtatSessionWeb.Demarrage -> AttenteWeb(translate("web.chargement"))
                is EtatSessionWeb.Connexion -> {
                    LaunchedEffect(Unit) { session.chargerFournisseurs() }
                    ConnexionWebView(e.copy(info = listOfNotNull(annonces, e.info).joinToString(" ").takeIf { it.isNotEmpty() }), conteneur.api.origine, fournisseurs, session::connecter, { session.ouvrirInscription() })
                }
                is EtatSessionWeb.ConnexionExterne -> ConnexionExterneWebView(e, conteneur.api.origine, session)
                is EtatSessionWeb.Inscription -> InscriptionWebView(e, conteneur.api.origine, session::inscrire, session::retourConnexion)
                is EtatSessionWeb.ChoixEspace -> ChoixEspaceWebView(e, session::choisirEspace, session::deconnecter)
                is EtatSessionWeb.EspaceOuvert -> EspaceWebView(conteneur, e, session, outilDocuments)
            }
        }
        // Espace ouvert : l'application commune monte déjà le dialogue (un seul à la fois).
        if (etat !is EtatSessionWeb.EspaceOuvert) UserErrorDialog()
    }
}

@Composable
private fun AttenteWeb(texte: String) {
    Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(color = VetNutriColors.Primary)
        Spacer(Modifier.height(AppSizes.paddingMedium))
        Text(texte)
    }
}

@Composable
private fun CarteCentreeWeb(contenu: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(AppSizes.paddingMedium), contentAlignment = Alignment.Center) {
        Card(modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(), elevation = 4.dp) {
            Column(
                    modifier = Modifier.padding(AppSizes.paddingLarge).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
            ) { contenu() }
        }
    }
}

/** Logo de l'application, centré en tête des cartes de connexion et d'inscription. */
@Composable
private fun LogoWeb() {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(
                painter = painterResource(Res.drawable.logo_vetnutri),
                contentDescription = "VetNutri",
                modifier = Modifier.size(96.dp)
        )
    }
}

@Composable
private fun ConnexionWebView(
        etat: EtatSessionWeb.Connexion,
        site: String,
        fournisseurs: List<String>,
        onConnecter: (String, String, String) -> Unit,
        onInscription: () -> Unit
) {
    // « Continuer avec Google / Apple » : la page part chez le fournisseur et revient avec un ticket.
    fun adresse(f: String) = if (f in fournisseurs) fr.vetbrain.vetnutri_mp.Compte.FournisseursIdentite.adresseDebut(site, f) else ""
    var email by remember { mutableStateOf("") }
    var motDePasse by remember { mutableStateOf("") }
    var code by remember(etat.totpDemande) { mutableStateOf("") }
    // Dans un navigateur : formulaire en vrais champs de la page, que le gestionnaire de mots de
    // passe sait retenir et remplir (les champs dessinés dans le canevas lui sont invisibles).
    val formulaire = ConnexionNavigateur.formulaire
    if (formulaire != null) {
        val langue = LocalizationManager.currentLocale
        val vue = EtatFormulaireConnexion(
                titre = translate("web.connexion.titre"),
                intro = translate("web.connexion.intro"),
                info = etat.info,
                libelleEmail = translate("sync.connexion.email"),
                libelleMotDePasse = translate("web.connexion.motDePasse"),
                introTotp = translate("web.connexion.totpIntro"),
                libelleTotp = translate("web.connexion.totp"),
                totpDemande = etat.totpDemande,
                erreur = etat.erreur,
                enCours = etat.enCours,
                libelleConnexion = translate(if (etat.enCours) "web.connexion.enCours" else "web.connexion.seConnecter"),
                libelleInscription = translate("web.inscription.lien"),
                libelleConditions = translate("legal.cgu"),
                adresseConditions = PagesLegales.conditions(site, langue),
                libelleConfidentialite = translate("legal.confidentialite"),
                adresseConfidentialite = PagesLegales.confidentialite(site, langue),
                libelleGuide = translate("legal.guide"),
                adresseGuide = PagesLegales.guide(site, langue),
                libelleTelecharger = translate("legal.telecharger"),
                adresseTelecharger = PagesLegales.telechargement(site),
                libelleOu = translate("externe.ou"),
                libelleGoogle = translate("externe.continuerAvec", "Google"),
                adresseGoogle = adresse(fr.vetbrain.vetnutri_mp.Compte.FournisseursIdentite.GOOGLE),
                libelleApple = translate("externe.continuerAvec", "Apple"),
                adresseApple = adresse(fr.vetbrain.vetnutri_mp.Compte.FournisseursIdentite.APPLE)
        )
        androidx.compose.runtime.SideEffect { formulaire.afficher(vue, onConnecter, onInscription) }
        androidx.compose.runtime.DisposableEffect(formulaire) { onDispose { formulaire.masquer() } }
        return
    }
    CarteCentreeWeb {
        LogoWeb()
        Text("VetNutri", style = MaterialTheme.typography.h5, color = VetNutriColors.Primary)
        Text(translate("web.connexion.titre"), style = MaterialTheme.typography.subtitle1)
        Text(translate("web.connexion.intro"), style = MaterialTheme.typography.caption)
        etat.info?.let { Text(it, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2) }
        OutlinedTextField(
                value = email, onValueChange = { email = it }, singleLine = true,
                label = { Text(translate("sync.connexion.email")) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                enabled = !etat.totpDemande, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
                value = motDePasse, onValueChange = { motDePasse = it }, singleLine = true,
                label = { Text(translate("web.connexion.motDePasse")) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                enabled = !etat.totpDemande, modifier = Modifier.fillMaxWidth()
        )
        if (etat.totpDemande) {
            Text(translate("web.connexion.totpIntro"), style = MaterialTheme.typography.body2)
            OutlinedTextField(
                    value = code, onValueChange = { code = it }, singleLine = true,
                    label = { Text(translate("web.connexion.totp")) },
                    modifier = Modifier.fillMaxWidth()
            )
        }
        etat.erreur?.let { Text(it, color = MaterialTheme.colors.error) }
        Button(
                onClick = { onConnecter(email, motDePasse, code) },
                enabled = !etat.enCours,
                modifier = Modifier.fillMaxWidth()
        ) { Text(if (etat.enCours) translate("web.connexion.enCours") else translate("web.connexion.seConnecter")) }
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        BoutonsConnexionExterne(fournisseurs, enabled = !etat.enCours) { uri.openUri(adresse(it)) }
        TextButton(onClick = onInscription, enabled = !etat.enCours) { Text(translate("web.inscription.lien")) }
        LiensLegaux(site)
    }
}

/** Retour d'une connexion par Google ou Apple : attente, code de double authentification ou inscription. */
@Composable
private fun ConnexionExterneWebView(etat: EtatSessionWeb.ConnexionExterne, site: String, session: SessionWebViewModel) {
    var code by remember(etat.totpDemande) { mutableStateOf("") }
    CarteCentreeWeb {
        LogoWeb()
        Text("VetNutri", style = MaterialTheme.typography.h5, color = VetNutriColors.Primary)
        val inscription = etat.inscription
        Text(translate(if (inscription != null) "externe.inscription.titre" else "web.connexion.titre"), style = MaterialTheme.typography.subtitle1)
        when {
            inscription != null -> FormulaireInscriptionExterne(
                    inscription.fournisseur, inscription.email, inscription.nomPropose, site, etat.enCours
            ) { session.terminerConnexionExterne(inscription = it) }
            etat.totpDemande -> {
                Text(translate("web.connexion.totpIntro"), style = MaterialTheme.typography.body2)
                OutlinedTextField(
                        value = code, onValueChange = { code = it }, singleLine = true,
                        label = { Text(translate("web.connexion.totp")) }, modifier = Modifier.fillMaxWidth()
                )
                Button(onClick = { session.terminerConnexionExterne(codeTotp = code) }, enabled = !etat.enCours, modifier = Modifier.fillMaxWidth()) {
                    Text(translate(if (etat.enCours) "web.connexion.enCours" else "web.connexion.seConnecter"))
                }
            }
            else -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = VetNutriColors.Primary) }
        }
        etat.erreur?.let { Text(it, color = MaterialTheme.colors.error) }
        TextButton(onClick = session::annulerConnexionExterne, enabled = !etat.enCours) { Text(translate("externe.annuler")) }
    }
}

private val PROFESSIONS = listOf("veterinaire", "etudiant", "enseignant", "autre")

/** Création d'un compte : case des conditions d'utilisation obligatoire, jamais cochée d'avance. */
@Composable
private fun InscriptionWebView(
        etat: EtatSessionWeb.Inscription,
        site: String,
        onInscrire: (String, String, String, String, String, String, Boolean, String) -> Unit,
        onRetour: () -> Unit
) {
    var email by remember { mutableStateOf("") }
    var motDePasse by remember { mutableStateOf("") }
    var nom by remember { mutableStateOf("") }
    var profession by remember { mutableStateOf(PROFESSIONS.first()) }
    var numeroOrdre by remember { mutableStateOf("") }
    var cle by remember { mutableStateOf("") }
    var ecole by remember { mutableStateOf("") }
    var accepte by remember { mutableStateOf(false) }
    CarteCentreeWeb {
        LogoWeb()
        Text("VetNutri", style = MaterialTheme.typography.h5, color = VetNutriColors.Primary)
        Text(translate("web.inscription.titre"), style = MaterialTheme.typography.subtitle1)
        Text(translate("web.inscription.intro"), style = MaterialTheme.typography.caption)
        OutlinedTextField(
                value = email, onValueChange = { email = it }, singleLine = true,
                label = { Text(translate("sync.connexion.email")) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
                value = motDePasse, onValueChange = { motDePasse = it }, singleLine = true,
                label = { Text(translate("web.connexion.motDePasse")) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
                value = nom, onValueChange = { nom = it }, singleLine = true,
                label = { Text(translate("web.inscription.nom")) },
                modifier = Modifier.fillMaxWidth()
        )
        Text(translate("web.inscription.profession"), style = MaterialTheme.typography.caption)
        Column {
            PROFESSIONS.forEach { p ->
                Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { profession = p }
                ) {
                    RadioButton(selected = profession == p, onClick = { profession = p })
                    Text(translate("web.inscription.profession.$p"), style = MaterialTheme.typography.body2)
                }
            }
        }
        // Un enseignant déclare son établissement dès l'inscription
        if (profession == fr.vetbrain.vetnutri_mp.Compte.TypeCompte.ENSEIGNANT) {
            OutlinedTextField(
                    value = ecole, onValueChange = { ecole = it.take(200) }, singleLine = true,
                    label = { Text(translate("profil.ecole.obligatoire")) },
                    modifier = Modifier.fillMaxWidth()
            )
        }
        OutlinedTextField(
                value = numeroOrdre, onValueChange = { numeroOrdre = it }, singleLine = true,
                label = { Text(translate("web.inscription.numeroOrdre")) },
                modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
                value = cle, onValueChange = { cle = it }, singleLine = true,
                label = { Text(translate("web.inscription.cle")) },
                modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                    checked = accepte, onCheckedChange = { accepte = it },
                    colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary)
            )
            Text(
                    translate("web.inscription.case", fr.vetbrain.vetnutri_mp.Compte.VERSION_CONDITIONS),
                    style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f)
            )
        }
        LiensLegaux(site)
        etat.erreur?.let { Text(it, color = MaterialTheme.colors.error) }
        Button(
                onClick = { onInscrire(email, motDePasse, nom, profession, numeroOrdre, cle, accepte, ecole) },
                enabled = !etat.enCours && accepte,
                modifier = Modifier.fillMaxWidth()
        ) { Text(if (etat.enCours) translate("web.inscription.enCours") else translate("web.inscription.envoyer")) }
        TextButton(onClick = onRetour, enabled = !etat.enCours) { Text(translate("web.inscription.retour")) }
    }
}

@Composable
private fun ChoixEspaceWebView(
        etat: EtatSessionWeb.ChoixEspace,
        onChoisir: (EspaceApi) -> Unit,
        onDeconnecter: () -> Unit
) {
    CarteCentreeWeb {
        // Compte qui attend encore (adresse à confirmer, validation) : le dire, plutôt que « aucun espace ».
        val attente = etat.profil.workspaces.isEmpty() &&
                fr.vetbrain.vetnutri_mp.Sync.cleCompteEnAttente(etat.profil.status ?: etat.profil.user.status) != null
        val cleAttente = fr.vetbrain.vetnutri_mp.Sync.cleCompteEnAttente(etat.profil.status ?: etat.profil.user.status)
        Text(translate(if (cleAttente == "compte.attente.validation" && attente) "web.espaces.attente.titre" else "web.espace.choisir"), style = MaterialTheme.typography.h6)
        Text(etat.profil.user.displayName ?: etat.profil.user.email, style = MaterialTheme.typography.caption)
        if (etat.profil.workspaces.isEmpty()) {
            Text(translate(cleAttente ?: "web.espace.aucun"))
        }
        etat.profil.workspaces.forEach { espace ->
            Card(
                    modifier = Modifier.fillMaxWidth().clickable(enabled = !etat.enCours) { onChoisir(espace) },
                    elevation = 1.dp
            ) {
                Column(Modifier.padding(AppSizes.paddingMedium)) {
                    Text(nomEspace(espace), style = MaterialTheme.typography.subtitle1)
                    Text(detailsEspace(espace), style = MaterialTheme.typography.caption)
                    espace.closingAt?.let {
                        Text(translate("membres.fermeture.avis", fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible(it)), style = MaterialTheme.typography.caption, color = MaterialTheme.colors.error)
                    }
                }
            }
        }
        if (etat.enCours) AttenteLigneWeb(translate("web.espace.lecture"))
        etat.erreur?.let { Text(it, color = MaterialTheme.colors.error) }
        TextButton(onClick = onDeconnecter) { Text(translate("sync.connexion.deconnecter")) }
    }
}

@Composable
private fun AttenteLigneWeb(texte: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = VetNutriColors.Primary)
        Text(texte)
    }
}

@Composable
private fun EspaceWebView(
        conteneur: ConteneurWeb, etat: EtatSessionWeb.EspaceOuvert, session: SessionWebViewModel, outilDocuments: ((ConteneurWeb) -> OutilDocuments)?
) {
    // Un conteneur par espace ouvert : changer d'espace repart d'une application neuve.
    key(etat.espace.id) {
        val scope = rememberCoroutineScope()
        val application = remember { conteneur.application(etat.profil, etat.espace, scope) }
        val compte: @Composable () -> Unit = {
            CompteWebSection(
                    etat = etat,
                    site = conteneur.api.origine,
                    onActualiser = { session.actualiser() },
                    onChangerEspace = if (etat.profil.workspaces.size > 1) session::changerEspace else null,
                    onDeconnecter = session::deconnecter,
                    onCompteSupprime = session::compteSupprime
            )
        }
        // Espace, actualisation et déconnexion : bouton de compte de la page principale
        // (discret), et section « Compte » de Paramètres.
        val arriveeCas by session.arriveeCas.collectAsState()
        val actions = fr.vetbrain.vetnutri_mp.Components.ActionsCompteEnLigne(
                compte = etat.profil.user.displayName ?: etat.profil.user.email,
                espace = "${nomEspace(etat.espace)} · ${detailsEspace(etat.espace)}",
                onActualiser = { session.actualiser() },
                onChangerEspace = if (etat.profil.workspaces.size > 1) session::changerEspace else null,
                onDeconnecter = session::deconnecter,
                onOuvrirCasDansEspace = { espaceId, casId, deplacement -> session.ouvrirCasDansEspace(espaceId, casId, deplacement) },
                arriveeCas = arriveeCas,
                onArriveePrise = { session.arriveePrise() },
                retirerFicheDeDepart = { session.retirerFicheDeDepart(it) }
        )
        val options = remember(actions.compte, actions.espace, etat.profil.workspaces.size, arriveeCas) {
            OptionsApplication(enLigne = true, compteEnLigne = compte, changements = conteneur.magasin.version, actionsCompte = actions,
                    site = conteneur.api.origine)
        }
        val outil = remember { outilDocuments?.invoke(conteneur) }
        CompositionLocalProvider(LocalOutilDocuments provides outil) {
            Box(Modifier.fillMaxSize()) { AppPrincipale(application, options) }
        }
        // Conditions d'utilisation pas encore acceptées dans leur version publiée.
        val rappel by session.rappelConditions.collectAsState()
        if (rappel) RappelConditionsWeb(conteneur.api.origine, session::accepterConditions, session::reporterConditions)
    }
}

@Composable
private fun RappelConditionsWeb(site: String, onAccepter: () -> Unit, onPlusTard: () -> Unit) {
    var accepte by remember { mutableStateOf(false) }
    AlertDialog(
            onDismissRequest = onPlusTard,
            title = { Text(translate("web.conditions.titre")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    Text(translate("web.conditions.texte", fr.vetbrain.vetnutri_mp.Compte.VERSION_CONDITIONS))
                    LiensLegaux(site)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                                checked = accepte, onCheckedChange = { accepte = it },
                                colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary)
                        )
                        Text(
                                translate("compte.conditions.case", fr.vetbrain.vetnutri_mp.Compte.VERSION_CONDITIONS),
                                style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f)
                        )
                    }
                }
            },
            confirmButton = { Button(onClick = onAccepter, enabled = accepte) { Text(translate("compte.conditions.accepter")) } },
            dismissButton = { TextButton(onClick = onPlusTard) { Text(translate("web.conditions.plusTard")) } }
    )
}

/** Section « Compte » de Paramètres (version web) : compte, espace et rôle, changement d'espace, déconnexion. */
@Composable
private fun CompteWebSection(
        etat: EtatSessionWeb.EspaceOuvert,
        site: String,
        onActualiser: () -> Unit,
        onChangerEspace: (() -> Unit)?,
        onDeconnecter: () -> Unit,
        onCompteSupprime: () -> Unit
) {
    Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        Text(translate("web.compte.titre"), style = MaterialTheme.typography.h6)
        Text(etat.profil.user.displayName?.let { "$it · ${etat.profil.user.email}" } ?: etat.profil.user.email)
        Text("${translate("web.compte.espace")} : ${nomEspace(etat.espace)} (${detailsEspace(etat.espace)})")
        Text(translate("web.compte.intro"), style = MaterialTheme.typography.caption)
        Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            OutlinedButton(onClick = onActualiser) { Text(translate("web.actualiser")) }
            onChangerEspace?.let { OutlinedButton(onClick = it) { Text(translate("web.espace.changer")) } }
            Button(onClick = onDeconnecter) { Text(translate("sync.connexion.deconnecter")) }
        }
        // Mon compte : conditions, export des données, suppression du compte
        SectionMonCompte(
                synchronisation = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current,
                site = site,
                onCompteSupprime = { onCompteSupprime() }
        )
        // Recherche sur données anonymisées : accord de l'espace ouvert
        SectionRechercheAnonymisee(fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current)
    }
}

