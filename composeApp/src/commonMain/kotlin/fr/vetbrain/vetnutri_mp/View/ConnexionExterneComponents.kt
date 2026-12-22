package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Compte.FournisseursIdentite
import fr.vetbrain.vetnutri_mp.Compte.InscriptionExterne
import fr.vetbrain.vetnutri_mp.Compte.TypeCompte
import fr.vetbrain.vetnutri_mp.Compte.VERSION_CONDITIONS
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors

/** « Continuer avec Google », « Continuer avec Apple » : un bouton par fournisseur proposé par le serveur. */
@Composable
fun BoutonsConnexionExterne(fournisseurs: List<String>, enabled: Boolean, avantLeFormulaire: Boolean = false, onChoisir: (String) -> Unit) {
    if (fournisseurs.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall), modifier = Modifier.fillMaxWidth()) {
        if (!avantLeFormulaire) Text(translate("externe.ou"), style = MaterialTheme.typography.caption, modifier = Modifier.align(Alignment.CenterHorizontally))
        fournisseurs.forEach { f ->
            OutlinedButton(onClick = { onChoisir(f) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(if (f == FournisseursIdentite.NAVIGATEUR) translate("externe.navigateur") else translate("externe.continuerAvec", FournisseursIdentite.nom(f)))
            }
            if (f == FournisseursIdentite.NAVIGATEUR) Text(translate("externe.navigateur.aide"), style = MaterialTheme.typography.caption)
        }
        if (avantLeFormulaire) Text(translate("externe.ou"), style = MaterialTheme.typography.caption, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

/** Code de contrôle montré par l'application pendant la connexion dans le navigateur. */
@Composable
fun CodeControleConnexionExterne(fournisseur: String, code: String) {
    Text(if (fournisseur == FournisseursIdentite.NAVIGATEUR) translate("externe.app.attenteNavigateur") else translate("externe.app.attente", FournisseursIdentite.nom(fournisseur)), style = MaterialTheme.typography.body2)
    Text(code, fontFamily = FontFamily.Monospace, fontSize = 26.sp, color = VetNutriColors.Primary)
    Text(translate("externe.app.verifierCode"), style = MaterialTheme.typography.caption)
}

/**
 * Fin de l'inscription d'un compte créé avec Google ou Apple : l'adresse vient du fournisseur
 * (déjà vérifiée) ; restent le nom, le type de compte, l'établissement d'un enseignant, le numéro
 * d'ordre et l'acceptation des conditions (case jamais cochée d'avance).
 */
@Composable
fun FormulaireInscriptionExterne(
        fournisseur: String,
        email: String,
        nomPropose: String?,
        site: String?,
        enCours: Boolean,
        onEnvoyer: (InscriptionExterne) -> Unit
) {
    var nom by remember(email) { mutableStateOf(nomPropose.orEmpty()) }
    var profession by remember(email) { mutableStateOf(TypeCompte.TOUS.first()) }
    var numeroOrdre by remember(email) { mutableStateOf("") }
    var ecole by remember(email) { mutableStateOf("") }
    var accepte by remember(email) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        Text(translate("externe.inscription.intro", FournisseursIdentite.nom(fournisseur), email), style = MaterialTheme.typography.body2)
        OutlinedTextField(
                value = nom, onValueChange = { nom = it.take(200) }, singleLine = true,
                label = { Text(translate("web.inscription.nom")) }, modifier = Modifier.fillMaxWidth()
        )
        Text(translate("web.inscription.profession"), style = MaterialTheme.typography.caption)
        TypeCompte.TOUS.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { profession = p }) {
                RadioButton(selected = profession == p, onClick = { profession = p })
                Text(translate("web.inscription.profession.$p"), style = MaterialTheme.typography.body2)
            }
        }
        if (profession == TypeCompte.ENSEIGNANT) {
            OutlinedTextField(
                    value = ecole, onValueChange = { ecole = it.take(200) }, singleLine = true,
                    label = { Text(translate("profil.ecole.obligatoire")) }, modifier = Modifier.fillMaxWidth()
            )
        }
        OutlinedTextField(
                value = numeroOrdre, onValueChange = { numeroOrdre = it.take(50) }, singleLine = true,
                label = { Text(translate("web.inscription.numeroOrdre")) }, modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = accepte, onCheckedChange = { accepte = it }, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
            Text(translate("web.inscription.case", VERSION_CONDITIONS), style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
        }
        LiensLegaux(site)
        androidx.compose.material.Button(
                onClick = { onEnvoyer(InscriptionExterne(nom, profession, numeroOrdre, ecole, accepte)) },
                enabled = !enCours, modifier = Modifier.fillMaxWidth()
        ) { Text(translate(if (enCours) "web.inscription.enCours" else "web.inscription.envoyer")) }
    }
}

/**
 * Connexion par le navigateur (compte VetNutri, Google ou Apple) dans une application installée,
 * au-dessus du formulaire : boutons, puis, pendant la
 * connexion dans le navigateur du système, code de contrôle et attente ; enfin code de double
 * authentification ou formulaire d'inscription si le serveur les demande.
 */
@Composable
fun ConnexionExterneApplication(viewModel: fr.vetbrain.vetnutri_mp.ViewModel.SyncViewModel, site: String?, enabled: Boolean) {
    val fournisseurs by viewModel.fournisseurs.collectAsState()
    val externe by viewModel.connexionExterne.collectAsState()
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    androidx.compose.runtime.LaunchedEffect(viewModel) { viewModel.chargerFournisseurs() }
    val enCours = externe
    if (enCours == null) {
        BoutonsConnexionExterne(fournisseurs, enabled, avantLeFormulaire = true) { f -> viewModel.commencerConnexionExterne(f) { uri.openUri(it) } }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall), modifier = Modifier.fillMaxWidth()) {
        val inscription = enCours.inscription
        when {
            inscription != null -> FormulaireInscriptionExterne(
                    inscription.fournisseur.ifEmpty { enCours.demande.fournisseur }, inscription.email, inscription.nomPropose,
                    site, enCours.enCours, viewModel::inscrireExterne
            )
            enCours.codeRequis -> {
                var code by remember { mutableStateOf("") }
                Text(translate("web.connexion.totpIntro"), style = MaterialTheme.typography.body2)
                OutlinedTextField(
                        value = code,
                        onValueChange = { code = fr.vetbrain.vetnutri_mp.ViewModel.SyncViewModel.normaliserCodeDoubleAuthentification(it) },
                        singleLine = true, label = { Text(translate("sync.connexion.code")) }, modifier = Modifier.fillMaxWidth()
                )
                androidx.compose.material.Button(
                        onClick = { viewModel.envoyerCodeExterne(code) }, enabled = !enCours.enCours, modifier = Modifier.fillMaxWidth()
                ) { Text(translate("sync.connexion.seConnecter")) }
            }
            else -> {
                CodeControleConnexionExterne(enCours.demande.fournisseur, enCours.demande.code)
                androidx.compose.material.LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
                androidx.compose.material.TextButton(onClick = { uri.openUri(enCours.demande.adresse) }) {
                    Text(translate("externe.app.rouvrir"))
                }
            }
        }
        enCours.erreur?.let { Text(it, color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2) }
        androidx.compose.material.TextButton(onClick = viewModel::annulerConnexionExterne) { Text(translate("externe.annuler")) }
    }
}
