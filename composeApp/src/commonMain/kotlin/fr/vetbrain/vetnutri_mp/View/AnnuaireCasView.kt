package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.RadioButtonDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import kotlinx.coroutines.delay
import fr.vetbrain.vetnutri_mp.Cas.CourrielsCas
import fr.vetbrain.vetnutri_mp.Cas.DomainesAnnuaire
import fr.vetbrain.vetnutri_mp.Cas.FicheAnnuaire
import fr.vetbrain.vetnutri_mp.Cas.MonAnnuaire
import fr.vetbrain.vetnutri_mp.Cas.TypeAnnuaire
import fr.vetbrain.vetnutri_mp.Cas.typeProposeParDefaut
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.CasViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EcranCas

/**
 * Onglet « Annuaire » de l'écran des cas : recherche des référents et des enseignants inscrits
 * (volontairement), inscription du compte, courriels de suivi des cas.
 */
@Composable
fun OngletAnnuaire(ecran: EcranCas, viewModel: CasViewModel) {
    LaunchedEffect(viewModel) { viewModel.chargerAnnuaire() }
    if (!ecran.annuaireDisponible) {
        Text(translate("annuaire.indisponible"), style = MaterialTheme.typography.body2, color = Color.Gray)
        return
    }
    Text(translate("annuaire.titre"), style = MaterialTheme.typography.h6)
    Text(translate("annuaire.aide"), style = MaterialTheme.typography.body2)
    RechercheAnnuaire(ecran, viewModel, ecran.monAnnuaire.typeProposeParDefaut(), choisis = emptySet(), onChoisir = null)

    ecran.monAnnuaire?.let { mon ->
        Text(translate("annuaire.inscription.titre"), style = MaterialTheme.typography.h6, modifier = Modifier.padding(top = AppSizes.paddingMedium))
        if (mon.allowed) FormulaireAnnuaire(mon, ecran.chargement, viewModel)
        else Text(translate("annuaire.inscription.reservee"), style = MaterialTheme.typography.body2, color = Color.Gray)
    }

    EspaceDesCasRecus(ecran, viewModel)

    ecran.courriels?.let { choix ->
        Text(translate("annuaire.courriels.titre"), style = MaterialTheme.typography.h6, modifier = Modifier.padding(top = AppSizes.paddingMedium))
        Text(translate("annuaire.courriels.aide"), style = MaterialTheme.typography.body2)
        listOf(CourrielsCas.CHAQUE, CourrielsCas.AUCUN).forEach { valeur ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = !ecran.chargement) {
                if (valeur != choix) viewModel.choisirCourriels(valeur)
            }) {
                RadioButton(
                        selected = choix == valeur, onClick = { if (valeur != choix) viewModel.choisirCourriels(valeur) }, enabled = !ecran.chargement,
                        colors = RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary)
                )
                Text(translate("annuaire.courriels.$valeur"), style = MaterialTheme.typography.body2)
            }
        }
    }
}

/**
 * Recherche dans l'annuaire : texte, type (vétérinaires, enseignants) et domaine. [onChoisir]
 * (choix d'un destinataire) ajoute un bouton « Adresser » aux comptes qui acceptent des cas.
 */
@Composable
fun RechercheAnnuaire(
        ecran: EcranCas,
        viewModel: CasViewModel,
        typeInitial: String?,
        choisis: Set<String>,
        onChoisir: ((FicheAnnuaire) -> Unit)?
) {
    var requete by remember { mutableStateOf("") }
    var type by remember(typeInitial) { mutableStateOf(typeInitial) }
    var domaine by remember { mutableStateOf<String?>(null) }
    var menuDomaine by remember { mutableStateOf(false) }
    // Recherche pendant la saisie (après une courte pause) et à la touche Entrée
    var cherchee by remember { mutableStateOf("") }
    LaunchedEffect(requete) {
        if (requete.trim() == cherchee) return@LaunchedEffect
        delay(400)
        cherchee = requete.trim()
        viewModel.chercherAnnuaire(requete, type, domaine)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        OutlinedTextField(
                value = requete, onValueChange = { requete = it.take(200) }, singleLine = true,
                label = { Text(translate("annuaire.rechercher")) }, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { cherchee = requete.trim(); viewModel.chercherAnnuaire(requete, type, domaine) })
        )
        Button(
                onClick = { viewModel.chercherAnnuaire(requete, type, domaine) }, enabled = !ecran.chargement,
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
        ) { Text(translate("annuaire.chercher")) }
    }
    FlowRow(mainAxisSpacing = AppSizes.paddingSmall, crossAxisSpacing = AppSizes.paddingSmall) {
        (listOf<String?>(null) + TypeAnnuaire.TOUS).forEach { valeur ->
            Bouton(choisi = type == valeur, texte = translate(if (valeur == null) "annuaire.type.tous" else "annuaire.type.$valeur")) {
                type = valeur; viewModel.chercherAnnuaire(requete, valeur, domaine)
            }
        }
        Box {
            Bouton(choisi = domaine != null, texte = domaine?.let { translate(DomainesAnnuaire.cle(it)) } ?: translate("annuaire.domaine.tous")) { menuDomaine = true }
            DropdownMenu(expanded = menuDomaine, onDismissRequest = { menuDomaine = false }) {
                (listOf<String?>(null) + DomainesAnnuaire.TOUS).forEach { valeur ->
                    DropdownMenuItem(onClick = {
                        menuDomaine = false; domaine = valeur; viewModel.chercherAnnuaire(requete, type, valeur)
                    }) { Text(translate(if (valeur == null) "annuaire.domaine.tous" else DomainesAnnuaire.cle(valeur))) }
                }
            }
        }
    }
    if (ecran.annuaire.isEmpty()) {
        Text(translate("annuaire.aucun"), style = MaterialTheme.typography.body2, color = Color.Gray)
    }
    ecran.annuaire.forEach { fiche ->
        CarteAnnuaire(fiche) {
            if (onChoisir != null) {
                when {
                    fiche.mine -> Text(translate("annuaire.vous"), style = MaterialTheme.typography.caption, color = Color.Gray)
                    !fiche.acceptsCases -> Text(translate("annuaire.pasDeCas"), style = MaterialTheme.typography.caption, color = Color.Gray)
                    fiche.userId in choisis -> Text(translate("annuaire.choisi"), style = MaterialTheme.typography.caption, color = VetNutriColors.Primary)
                    else -> TextButton(onClick = { onChoisir(fiche) }) { Text(translate("annuaire.adresser")) }
                }
            }
        }
    }
}

@Composable
private fun Bouton(choisi: Boolean, texte: String, onClick: () -> Unit) {
    OutlinedButton(
            onClick = onClick,
            colors = ButtonDefaults.outlinedButtonColors(
                    backgroundColor = if (choisi) VetNutriColors.Primary.copy(alpha = 0.12f) else Color.Transparent,
                    contentColor = if (choisi) VetNutriColors.Primary else MaterialTheme.colors.onSurface
            )
    ) { Text(texte, fontWeight = if (choisi) FontWeight.Bold else FontWeight.Normal) }
}

/** Une inscription de l'annuaire : nom, type, structure, localité, domaines, présentation. */
@Composable
fun CarteAnnuaire(fiche: FicheAnnuaire, actions: @Composable () -> Unit = {}) {
    Card(modifier = Modifier.fillMaxWidth(), elevation = 1.dp) {
        Column(Modifier.padding(AppSizes.paddingMedium), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(fiche.displayName, style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                actions()
            }
            Text(
                    listOfNotNull(translate("annuaire.type.${fiche.kind}.un"), fiche.structure, fiche.city).joinToString(" · "),
                    style = MaterialTheme.typography.caption, color = Color.Gray
            )
            if (fiche.specialties.isNotEmpty()) {
                Text(fiche.specialties.joinToString(", ") { translate(DomainesAnnuaire.cle(it)) }, style = MaterialTheme.typography.body2, color = VetNutriColors.Primary)
            }
            fiche.presentation?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.body2) }
            if (!fiche.acceptsCases && !fiche.mine) Text(translate("annuaire.pasDeCas"), style = MaterialTheme.typography.caption, color = Color.Gray)
        }
    }
}

/** Inscription du compte : domaines, structure, localité, présentation ; retrait de l'annuaire. */
@Composable
private fun FormulaireAnnuaire(mon: MonAnnuaire, occupe: Boolean, viewModel: CasViewModel) {
    val fiche = mon.entry
    var domaines by remember(fiche) { mutableStateOf(fiche?.specialties.orEmpty().toSet()) }
    var structure by remember(fiche) { mutableStateOf(fiche?.structure ?: mon.school.orEmpty()) }
    var localite by remember(fiche) { mutableStateOf(fiche?.city.orEmpty()) }
    var presentation by remember(fiche) { mutableStateOf(fiche?.presentation.orEmpty()) }
    var accepte by remember(fiche) { mutableStateOf(fiche?.acceptsCases ?: true) }
    var retrait by remember { mutableStateOf(false) }
    Text(
            translate(if (fiche == null) "annuaire.inscription.absent" else "annuaire.inscription.present", translate("annuaire.type.${mon.kind ?: TypeAnnuaire.VETERINAIRE}.un")),
            style = MaterialTheme.typography.body2
    )
    Text(translate("annuaire.domaines", DomainesAnnuaire.MAX.toString()), style = MaterialTheme.typography.subtitle2)
    FlowRow(mainAxisSpacing = AppSizes.paddingSmall) {
        DomainesAnnuaire.TOUS.forEach { code ->
            val coche = code in domaines
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(enabled = coche || domaines.size < DomainesAnnuaire.MAX) {
                domaines = if (coche) domaines - code else domaines + code
            }) {
                Checkbox(
                        checked = coche, enabled = coche || domaines.size < DomainesAnnuaire.MAX,
                        onCheckedChange = { domaines = if (it) domaines + code else domaines - code },
                        colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary)
                )
                Text(translate(DomainesAnnuaire.cle(code)), style = MaterialTheme.typography.body2)
            }
        }
    }
    OutlinedTextField(
            value = structure, onValueChange = { structure = it.take(200) }, singleLine = true,
            label = { Text(translate("annuaire.structure")) }, modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
            value = localite, onValueChange = { localite = it.take(100) }, singleLine = true,
            label = { Text(translate("annuaire.localite")) }, modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
            value = presentation, onValueChange = { presentation = it.take(1000) }, minLines = 2,
            label = { Text(translate("annuaire.presentation")) }, modifier = Modifier.fillMaxWidth()
    )
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { accepte = !accepte }) {
        Checkbox(checked = accepte, onCheckedChange = { accepte = it }, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
        Text(translate("annuaire.accepteCas"), style = MaterialTheme.typography.body2)
    }
    Text(translate("annuaire.visibilite"), style = MaterialTheme.typography.caption, color = Color.Gray)
    Row(horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        Button(
                onClick = { viewModel.enregistrerAnnuaire(DomainesAnnuaire.TOUS.filter { it in domaines }, structure, localite, presentation, accepte) },
                enabled = !occupe,
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = Color.White)
        ) { Text(translate(if (fiche == null) "annuaire.inscrire" else "annuaire.enregistrer")) }
        if (fiche != null) {
            TextButton(onClick = { retrait = true }, enabled = !occupe) { Text(translate("annuaire.retirer"), color = VetNutriColors.Error) }
        }
    }
    if (retrait) {
        ConfirmDialog(
                title = translate("annuaire.retirer"),
                message = translate("annuaire.retirer.confirmer"),
                onConfirm = { viewModel.retirerAnnuaire(); retrait = false },
                onDismiss = { retrait = false },
                confirmText = translate("annuaire.retirer"),
                dismissText = translate("general.cancel")
        )
    }
}

/**
 * Espace où s'ouvrent et se dupliquent les cas reçus, choisi par le destinataire (sa clinique : ses
 * collègues les voient). Les espaces en lecture seule n'y figurent pas. Masqué sur un serveur sans ce réglage.
 */
@Composable
private fun EspaceDesCasRecus(ecran: EcranCas, viewModel: CasViewModel) {
    LaunchedEffect(viewModel) { viewModel.chargerReglage() }
    val etat = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current?.etat?.collectAsState()?.value
    val espaces = etat?.espacesDisponibles.orEmpty().filter { it.role != "lecture" }
    if (!ecran.reglageDisponible || espaces.size < 2) return
    Text(translate("cas.espace.titre"), style = MaterialTheme.typography.h6, modifier = Modifier.padding(top = AppSizes.paddingMedium))
    Text(translate("cas.espace.aide"), style = MaterialTheme.typography.body2)
    (listOf<fr.vetbrain.vetnutri_mp.Sync.EspaceApi?>(null) + espaces).forEach { espace ->
        val choisi = ecran.espaceDesCas == espace?.id
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable(enabled = !ecran.chargement) {
            if (!choisi) viewModel.choisirEspaceDesCas(espace?.id)
        }) {
            RadioButton(
                    selected = choisi, onClick = { if (!choisi) viewModel.choisirEspaceDesCas(espace?.id) }, enabled = !ecran.chargement,
                    colors = RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary)
            )
            Text(espace?.name ?: translate("cas.espace.ouvert"), style = MaterialTheme.typography.body2)
        }
    }
}
