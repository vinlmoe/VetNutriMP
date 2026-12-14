package fr.vetbrain.vetnutri_mp.View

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
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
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
import fr.vetbrain.vetnutri_mp.View.SettingsSections.libelleRole

/**
 * Racine de la version web (pendant d'`App` des applications installées) : connexion, choix de
 * l'espace, puis l'application commune ([AppPrincipale]) sur les données de l'espace en ligne
 * (`ConteneurWeb.application`). Un bandeau rappelle l'espace ouvert (actualiser, changer
 * d'espace, se déconnecter, aussi dans Paramètres > Compte).
 */
@Composable
fun AppWeb(conteneur: ConteneurWeb) {
    VetNutriTheme {
        val session = rememberViewModel {
            SessionWebViewModel(conteneur.api, conteneur.magasin, finDeSession = conteneur::oublierPreferences)
        }
        LaunchedEffect(session) { session.demarrer() }
        val etat by session.etat.collectAsState()
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
            when (val e = etat) {
                EtatSessionWeb.Demarrage -> AttenteWeb(translate("web.chargement"))
                is EtatSessionWeb.Connexion -> ConnexionWebView(e, session::connecter)
                is EtatSessionWeb.ChoixEspace -> ChoixEspaceWebView(e, session::choisirEspace, session::deconnecter)
                is EtatSessionWeb.EspaceOuvert -> EspaceWebView(conteneur, e, session)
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

@Composable
private fun ConnexionWebView(etat: EtatSessionWeb.Connexion, onConnecter: (String, String, String) -> Unit) {
    var email by remember { mutableStateOf("") }
    var motDePasse by remember { mutableStateOf("") }
    var code by remember(etat.totpDemande) { mutableStateOf("") }
    CarteCentreeWeb {
        Text("VetNutri", style = MaterialTheme.typography.h5, color = VetNutriColors.Primary)
        Text(translate("web.connexion.titre"), style = MaterialTheme.typography.subtitle1)
        Text(translate("web.connexion.intro"), style = MaterialTheme.typography.caption)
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
    }
}

@Composable
private fun ChoixEspaceWebView(
        etat: EtatSessionWeb.ChoixEspace,
        onChoisir: (EspaceApi) -> Unit,
        onDeconnecter: () -> Unit
) {
    CarteCentreeWeb {
        Text(translate("web.espace.choisir"), style = MaterialTheme.typography.h6)
        Text(etat.profil.user.displayName ?: etat.profil.user.email, style = MaterialTheme.typography.caption)
        if (etat.profil.workspaces.isEmpty()) Text(translate("web.espace.aucun"))
        etat.profil.workspaces.forEach { espace ->
            Card(
                    modifier = Modifier.fillMaxWidth().clickable(enabled = !etat.enCours) { onChoisir(espace) },
                    elevation = 1.dp
            ) {
                Column(Modifier.padding(AppSizes.paddingMedium)) {
                    Text(espace.name, style = MaterialTheme.typography.subtitle1)
                    Text(libelleEspace(espace), style = MaterialTheme.typography.caption)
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

private fun libelleEspace(espace: EspaceApi): String {
    val type = when (espace.type) {
        "personal" -> translate("web.espace.personnel")
        "cabinet" -> translate("web.espace.cabinet")
        "school", "ecole" -> translate("web.espace.ecole")
        else -> espace.type
    }
    return espace.role?.let { "$type · ${libelleRole(it)}" } ?: type
}

@Composable
private fun EspaceWebView(conteneur: ConteneurWeb, etat: EtatSessionWeb.EspaceOuvert, session: SessionWebViewModel) {
    // Un conteneur par espace ouvert : changer d'espace repart d'une application neuve.
    key(etat.espace.id) {
        val scope = rememberCoroutineScope()
        val application = remember { conteneur.application(etat.profil, etat.espace, scope) }
        val compte: @Composable () -> Unit = {
            CompteWebSection(
                    etat = etat,
                    onActualiser = { session.actualiser() },
                    onChangerEspace = if (etat.profil.workspaces.size > 1) session::changerEspace else null,
                    onDeconnecter = session::deconnecter
            )
        }
        val options = remember {
            OptionsApplication(enLigne = true, compteEnLigne = compte, changements = conteneur.magasin.version)
        }
        Column(Modifier.fillMaxSize()) {
            BandeauEspaceWeb(
                    etat = etat,
                    onActualiser = { session.actualiser() },
                    onChangerEspace = if (etat.profil.workspaces.size > 1) session::changerEspace else null,
                    onDeconnecter = session::deconnecter
            )
            Divider()
            Box(Modifier.fillMaxWidth().weight(1f)) { AppPrincipale(application, options) }
        }
    }
}

/** Section « Compte » de Paramètres (version web) : compte, espace et rôle, changement d'espace, déconnexion. */
@Composable
private fun CompteWebSection(
        etat: EtatSessionWeb.EspaceOuvert,
        onActualiser: () -> Unit,
        onChangerEspace: (() -> Unit)?,
        onDeconnecter: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        Text(translate("web.compte.titre"), style = MaterialTheme.typography.h6)
        Text(etat.profil.user.displayName?.let { "$it · ${etat.profil.user.email}" } ?: etat.profil.user.email)
        Text("${translate("web.compte.espace")} : ${etat.espace.name} (${libelleEspace(etat.espace)})")
        Text(translate("web.compte.intro"), style = MaterialTheme.typography.caption)
        Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            OutlinedButton(onClick = onActualiser) { Text(translate("web.actualiser")) }
            onChangerEspace?.let { OutlinedButton(onClick = it) { Text(translate("web.espace.changer")) } }
            Button(onClick = onDeconnecter) { Text(translate("sync.connexion.deconnecter")) }
        }
        // Recherche sur données anonymisées : accord de l'espace ouvert
        SectionRechercheAnonymisee(fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current)
    }
}

@Composable
private fun BandeauEspaceWeb(
        etat: EtatSessionWeb.EspaceOuvert,
        onActualiser: () -> Unit,
        onChangerEspace: (() -> Unit)?,
        onDeconnecter: () -> Unit
) {
    Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = AppSizes.paddingMedium, vertical = AppSizes.paddingSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        Column(Modifier.weight(1f)) {
            Text("VetNutri · ${etat.espace.name}", style = MaterialTheme.typography.subtitle1, color = VetNutriColors.Primary)
            Text("${etat.profil.user.displayName ?: etat.profil.user.email} · ${libelleEspace(etat.espace)}", style = MaterialTheme.typography.caption)
        }
        TextButton(onClick = onActualiser) { Text(translate("web.actualiser")) }
        onChangerEspace?.let { TextButton(onClick = it) { Text(translate("web.espace.changer")) } }
        TextButton(onClick = onDeconnecter) { Text(translate("sync.connexion.deconnecter")) }
    }
}
