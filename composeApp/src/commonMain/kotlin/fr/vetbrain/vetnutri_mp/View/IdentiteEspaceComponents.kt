package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Compte.CoordonneesEspace
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.IdentiteEspaceViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

/**
 * Coordonnées et logo d'un espace, en tête de ses comptes rendus et ordonnances (responsable) :
 * section de la gestion d'un espace (« Mon compte », Organisation).
 */
@Composable
fun IdentiteEspaceEditeur(espaceId: String) {
    val synchronisation = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current ?: return
    val espaceOuvert = synchronisation.etat.collectAsState().value.espace?.id == espaceId
    val viewModel = rememberViewModel(espaceId, synchronisation) {
        IdentiteEspaceViewModel(espaceId, { synchronisation.identiteEspaces() }, espaceOuvert)
    }
    val ecran by viewModel.ecran.collectAsState()
    LaunchedEffect(viewModel) { viewModel.charger() }
    val identite = ecran.identite ?: return
    var saisie by remember(identite.coordonnees) { mutableStateOf(identite.coordonnees) }

    Column(Modifier.fillMaxWidth().padding(top = AppSizes.paddingMedium), verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        Text(translate("espace.identite.titre"), style = MaterialTheme.typography.subtitle1)
        Text(translate("espace.identite.aide"), style = MaterialTheme.typography.caption)
        ecran.message?.let { Text(it, color = VetNutriColors.Primary, style = MaterialTheme.typography.body2) }
        ecran.erreur?.let { Text(it, color = VetNutriColors.Error, style = MaterialTheme.typography.body2) }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            val image = remember(identite.logo?.data) { identite.logo?.data?.let { fr.vetbrain.vetnutri_mp.Utils.imageDepuisBase64(it) } }
            if (image != null) {
                Image(image, contentDescription = translate("espace.identite.logo"), modifier = Modifier.heightIn(max = 60.dp).widthIn(max = 180.dp))
            } else {
                Text(translate("espace.identite.sansLogo"), style = MaterialTheme.typography.body2, color = Color.Gray)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            OutlinedButton(onClick = { viewModel.choisirLogo { fr.vetbrain.vetnutri_mp.openImageFileBase64() } }, enabled = !ecran.chargement) {
                Text(translate(if (identite.logo == null) "espace.identite.choisirLogo" else "espace.identite.changerLogo"))
            }
            if (identite.logo != null) {
                var aRetirer by remember { mutableStateOf(false) }
                TextButton(onClick = { aRetirer = true }, enabled = !ecran.chargement) { Text(translate("espace.identite.retirerLogo")) }
                if (aRetirer) ConfirmDialog(
                        title = translate("espace.identite.retirerLogo"),
                        message = translate("espace.identite.retirerLogo.confirmer"),
                        confirmText = translate("espace.identite.retirerLogo"),
                        onConfirm = { aRetirer = false; viewModel.retirerLogo() },
                        onDismiss = { aRetirer = false },
                        isDestructive = true
                )
            }
        }
        Text(translate("espace.identite.logoAide"), style = MaterialTheme.typography.caption, color = Color.Gray)

        val champ: @Composable (String, String, (String) -> CoordonneesEspace) -> Unit = { cle, valeur, maj ->
            OutlinedTextField(
                    value = valeur, onValueChange = { saisie = maj(it.take(200)) }, singleLine = true,
                    label = { Text(translate(cle)) }, modifier = Modifier.fillMaxWidth()
            )
        }
        champ("espace.identite.adresse", saisie.adresse) { saisie.copy(adresse = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            Column(Modifier.weight(1f)) { champ("espace.identite.codePostal", saisie.codePostal) { saisie.copy(codePostal = it) } }
            Column(Modifier.weight(2f)) { champ("espace.identite.ville", saisie.ville) { saisie.copy(ville = it) } }
        }
        champ("espace.identite.telephone", saisie.telephone) { saisie.copy(telephone = it) }
        champ("espace.identite.email", saisie.email) { saisie.copy(email = it) }
        OutlinedButton(onClick = { viewModel.enregistrer(saisie) }, enabled = !ecran.chargement && saisie != identite.coordonnees) {
            Text(translate("espace.identite.enregistrer"))
        }
    }
}
