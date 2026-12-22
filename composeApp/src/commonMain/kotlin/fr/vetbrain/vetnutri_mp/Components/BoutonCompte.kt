package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import fr.vetbrain.vetnutri_mp.Compte.PagesLegales
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.SyncViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

/**
 * Compte de la version web, pour [BoutonCompte] : la session y est tenue par la page
 * (`SessionWebViewModel`), pas par [SynchronisationService].
 */
data class ActionsCompteEnLigne(
        val compte: String,
        /** Espace ouvert, avec son type et le rôle du compte. */
        val espace: String,
        val onActualiser: () -> Unit,
        /** null : le compte n'a qu'un espace. */
        val onChangerEspace: (() -> Unit)?,
        val onDeconnecter: () -> Unit,
        /**
         * Ouvre un autre espace puis le cas [casId] (espace des cas reçus choisi par le compte), ou y
         * déplace son duplicata ([deplacement]).
         */
        val onOuvrirCasDansEspace: ((espaceId: String, casId: String, deplacement: fr.vetbrain.vetnutri_mp.Cas.DeplacementFiche?) -> Unit)? = null,
        /** Cas à ouvrir (ou duplicata à importer) dès l'arrivée dans l'espace ; [onArriveePrise] l'oublie. */
        val arriveeCas: fr.vetbrain.vetnutri_mp.Cas.ArriveeCas? = null,
        val onArriveePrise: () -> Unit = {},
        /** Retire la fiche de départ d'un déplacement ; null si c'est fait, sinon la raison. */
        val retirerFicheDeDepart: (suspend (fr.vetbrain.vetnutri_mp.Cas.DeplacementFiche) -> String?)? = null
)

/**
 * Accès discret au compte dans la barre du haut de la page principale : une icône (pleine et en
 * couleur quand une session est ouverte) qui ouvre une petite fenêtre — connexion au serveur
 * (vetnutri.fr par défaut) ou, connecté, espace, synchronisation et déconnexion. Les réglages
 * complets restent dans Paramètres ([onOuvrirParametres]).
 */
@Composable
fun BoutonCompte(
        synchronisation: SynchronisationService?,
        enLigne: ActionsCompteEnLigne?,
        onOuvrirParametres: () -> Unit
) {
    if (synchronisation == null && enLigne == null) return
    var ouvert by remember { mutableStateOf(false) }
    val etat = synchronisation?.etat?.collectAsState()?.value
    val connecte = enLigne != null || etat?.sessionOuverte == true
    val infobulle = when {
        enLigne != null -> translate("compte.rapide.connecte", enLigne.compte)
        connecte -> translate("compte.rapide.connecte", etat?.compte?.nom ?: etat?.compte?.email.orEmpty())
        else -> translate("sync.connexion.seConnecter")
    }
    IconButtonWithTooltip(
            imageVector = if (connecte) Icons.Filled.AccountCircle else Icons.Outlined.AccountCircle,
            contentDescription = infobulle,
            tooltip = infobulle,
            onClick = { ouvert = true },
            tint = if (connecte) VetNutriColors.Primary else MaterialTheme.colors.onSurface.copy(alpha = 0.55f)
    )
    if (!ouvert) return
    val fermer = { ouvert = false }
    when {
        enLigne != null -> DialogueCompteEnLigne(enLigne, fermer, onOuvrirParametres)
        synchronisation != null -> DialogueCompteApplication(synchronisation, fermer, onOuvrirParametres)
    }
}

@Composable
private fun DialogueCompteEnLigne(actions: ActionsCompteEnLigne, onFermer: () -> Unit, onOuvrirParametres: () -> Unit) {
    AlertDialog(
            onDismissRequest = onFermer,
            title = { Text(actions.compte) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    Text(actions.espace, style = MaterialTheme.typography.body2)
                    TextButton(onClick = { onFermer(); actions.onActualiser() }) { Text(translate("web.actualiser")) }
                    actions.onChangerEspace?.let { changer ->
                        TextButton(onClick = { onFermer(); changer() }) { Text(translate("web.espace.changer")) }
                    }
                    TextButton(onClick = { onFermer(); onOuvrirParametres() }) { Text(translate("compte.rapide.parametres")) }
                }
            },
            confirmButton = {
                TextButton(onClick = { onFermer(); actions.onDeconnecter() }) { Text(translate("sync.connexion.deconnecter")) }
            },
            dismissButton = { TextButton(onClick = onFermer) { Text(translate("examens.fermer")) } }
    )
}

@Composable
private fun DialogueCompteApplication(service: SynchronisationService, onFermer: () -> Unit, onOuvrirParametres: () -> Unit) {
    val viewModel = rememberViewModel(service) { SyncViewModel(service) }
    val etat by viewModel.etat.collectAsState()
    val ecran by viewModel.ecran.collectAsState()
    val uri = LocalUriHandler.current
    var email by remember(etat.compte?.email) { mutableStateOf(etat.compte?.email.orEmpty()) }
    var motDePasse by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val serveur = etat.adresseServeur ?: PagesLegales.SITE_PAR_DEFAUT
    AlertDialog(
            onDismissRequest = onFermer,
            title = { Text(translate(if (etat.sessionOuverte) "compte.rapide.titre" else "sync.connexion.titre")) },
            text = {
                Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                ) {
                    if (ecran.actionEnCours || etat.enCours) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VetNutriColors.Primary)
                    if (etat.sessionOuverte) {
                        Text(etat.compte?.nom ?: etat.compte?.email.orEmpty(), fontWeight = FontWeight.Bold)
                        Text(serveur.removePrefix("https://"), style = MaterialTheme.typography.caption)
                        Text(
                                etat.espace?.let { translate("compte.rapide.espace", it.name) } ?: translate("compte.rapide.sansEspace"),
                                style = MaterialTheme.typography.body2
                        )
                        if (etat.actif) {
                            TextButton(onClick = { viewModel.synchroniser() }, enabled = !etat.enCours) {
                                Text(translate("compte.rapide.synchroniser"))
                            }
                        }
                    } else {
                        Text(translate("compte.rapide.aide", serveur.removePrefix("https://")), style = MaterialTheme.typography.caption)
                        if (etat.reconnexionRequise) {
                            Text(translate("sync.connexion.reconnexion"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
                        }
                        fr.vetbrain.vetnutri_mp.View.ConnexionExterneApplication(viewModel, serveur, enabled = !ecran.actionEnCours)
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
                                    value = code, onValueChange = { code = SyncViewModel.normaliserCodeDoubleAuthentification(it) },
                                    singleLine = true, label = { Text(translate("sync.connexion.code")) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.Characters),
                                    modifier = Modifier.fillMaxWidth()
                            )
                        }
                        TextButton(onClick = { uri.openUri(serveur) }) { Text(translate("compte.rapide.creer")) }
                    }
                    ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }
                    ecran.message?.let { Text(it, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2) }
                    TextButton(onClick = { onFermer(); onOuvrirParametres() }) { Text(translate("compte.rapide.parametres")) }
                }
            },
            confirmButton = {
                if (etat.sessionOuverte) {
                    TextButton(onClick = { viewModel.deconnecter() }, enabled = !ecran.actionEnCours) {
                        Text(translate("sync.connexion.deconnecter"))
                    }
                } else {
                    Button(
                            onClick = { viewModel.connecter(email, motDePasse, code) },
                            enabled = email.isNotBlank() && motDePasse.isNotEmpty() && !ecran.actionEnCours,
                            colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
                    ) { Text(translate("sync.connexion.seConnecter")) }
                }
            },
            dismissButton = { TextButton(onClick = onFermer) { Text(translate("examens.fermer")) } }
    )
}
