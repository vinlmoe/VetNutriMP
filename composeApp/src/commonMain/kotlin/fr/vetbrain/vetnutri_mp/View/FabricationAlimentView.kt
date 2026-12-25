package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Components.RetourSysteme
import fr.vetbrain.vetnutri_mp.Components.ActionMenu
import fr.vetbrain.vetnutri_mp.Components.MenuActions
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.ParametresExploration
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.EtapeAtelier
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre

/**
 * Fabrication d'un aliment complet : un accueil (type d'aliment à fabriquer, fabrications
 * enregistrées), puis un atelier en quatre étapes, animaux, matières premières, procédé et résultat.
 *
 * [exploration] : saisie de l'exploration multiration, dont les animaux et les aliments peuvent être
 * repris ; [onVersExploration] y ajoute l'aliment enregistré.
 */
@Composable
internal fun FabricationAlimentView(
        viewModel: FabricationAlimentViewModel,
        exploration: ParametresExploration?,
        onVersExploration: (AlimentEv) -> Unit,
        onNavigateBack: () -> Unit,
        modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) { viewModel.ouvrir() }
    val etape by viewModel.etape.collectAsState()
    when (val e = etape) {
        null -> AccueilFabrication(viewModel, onNavigateBack, modifier)
        else -> AtelierFabrication(viewModel, e, exploration, onVersExploration, modifier)
    }
}

@Composable
private fun AtelierFabrication(
        viewModel: FabricationAlimentViewModel,
        etape: EtapeAtelier,
        exploration: ParametresExploration?,
        onVersExploration: (AlimentEv) -> Unit,
        modifier: Modifier
) {
    val p by viewModel.parametres.collectAsState()
    val problemes = viewModel.problemesParEtape(p)
    RetourSysteme { viewModel.retourAccueil() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val largeur = maxWidth
        val compact = largeur < AppSizes.breakpointCompact
        Column(Modifier.fillMaxSize()) {
            EnTeteAtelier(viewModel, p, compact)
            ParcoursAtelier(viewModel, p, etape, problemes, compact)
            MessagesFabrication(viewModel)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(etape) {
                    when (etape) {
                        EtapeAtelier.ANIMAUX -> EtapeAnimaux(viewModel, p, largeur)
                        EtapeAtelier.MATIERES -> EtapeMatieres(viewModel, p, exploration, largeur)
                        EtapeAtelier.PROCEDE -> EtapeProcede(viewModel, p, largeur)
                        EtapeAtelier.RESULTAT -> ResultatsFabrication(viewModel, p, problemes, onVersExploration, largeur)
                    }
                }
            }
            if (etape != EtapeAtelier.RESULTAT) BarreAtelier(viewModel, etape, problemes[etape].orEmpty(), compact)
        }
    }
}

/** Erreur et confirmation, sous l'en-tête : visibles à chaque étape. */
@Composable
internal fun MessagesFabrication(viewModel: FabricationAlimentViewModel) {
    val erreur by viewModel.erreur.collectAsState()
    val message by viewModel.message.collectAsState()
    if (erreur == null && message == null) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        erreur?.let { Bandeau(it, MaterialTheme.colors.error, Icons.Default.Warning) { viewModel.effacerErreur() } }
        message?.let { Bandeau(it, VertConforme, Icons.Default.CheckCircle) { viewModel.effacerMessage() } }
    }
}

// --- En-tête : nom, enregistrement --------------------------------------------------------------------

/** Nom proposé à l'enregistrement : le type d'aliment et l'espèce. */
private fun nomPropose(viewModel: FabricationAlimentViewModel, p: ParametresFabrication): String =
        listOfNotNull(viewModel.procedeIntact(p.procede)?.let { translate("fabrication.procede.${it.name}") }, p.animaux.espece.translateEnum()).joinToString(", ")

@Composable
private fun EnTeteAtelier(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, compact: Boolean) {
    val courante by viewModel.fabricationCourante.collectAsState()
    val modifiee by viewModel.modifiee.collectAsState()
    // null : fermé ; vrai : enregistrer sous un autre nom
    var nommer by remember { mutableStateOf<Boolean?>(null) }
    val enregistrer = { courante?.let { viewModel.enregistrerFabrication(it.nom) } ?: run { nommer = false } }
    val aEnregistrer = modifiee || courante == null

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 2.dp)) {
        IconButton(onClick = { viewModel.retourAccueil() }) {
            Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = translate("topBar.back"))
        }
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(courante?.nom ?: translate("fabrication.accueil.sansNom"), fontSize = if (compact) 18.sp else 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                    translate(if (modifiee) "fabrication.atelier.nonEnregistree" else if (courante == null) "fabrication.atelier.jamaisEnregistree" else "fabrication.atelier.enregistree"),
                    fontSize = 12.sp, color = if (modifiee) AmbreAvertissement else couleurDiscrete()
            )
        }
        if (compact) IconButton(onClick = { enregistrer() }, enabled = aEnregistrer) {
            Icon(Icons.Default.Save, contentDescription = translate("multiration.enregistrer"),
                    tint = if (aEnregistrer) VetNutriColors.Primary else couleurDiscrete())
        }
        else OutlinedButton(onClick = { enregistrer() }, enabled = aEnregistrer) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(translate("multiration.enregistrer"))
        }
        MenuActions(listOf(
                ActionMenu(translate("fabrication.atelier.enregistrerSous"), Icons.Default.ContentCopy, { nommer = true }, active = courante != null),
                ActionMenu(translate("fabrication.atelier.autre"), Icons.Default.FolderOpen, { viewModel.retourAccueil() })
        ))
    }
    nommer?.let { nouvelle ->
        DialogueNom(if (nouvelle) "" else nomPropose(viewModel, p), onDismiss = { nommer = null }) {
            viewModel.enregistrerFabrication(it, commeNouvelle = nouvelle)
            nommer = null
        }
    }
}

@Composable
private fun DialogueNom(propose: String, onDismiss: () -> Unit, onNom: (String) -> Unit) {
    var nom by remember { mutableStateOf(propose) }
    AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(translate("fabrication.enregistrerTitre")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(translate("fabrication.enregistrerAide"), fontSize = 13.sp)
                    OutlinedTextField(nom, { nom = it }, label = { Text(translate("multiration.nom")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = { onNom(nom) }, enabled = nom.isNotBlank()) { Text(translate("multiration.enregistrer")) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(translate("multiration.annuler")) } }
    )
}

// --- Parcours ------------------------------------------------------------------------------------------

/** Les quatre étapes, toujours accessibles, avec ce qu'elles contiennent déjà ou ce qui leur manque. */
@Composable
private fun ParcoursAtelier(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, etape: EtapeAtelier, problemes: Map<EtapeAtelier, List<String>>, compact: Boolean) {
    val resultat by viewModel.resultat.collectAsState()
    val parametresDuResultat by viewModel.parametresDuResultat.collectAsState()
    val temperatures = remember(p.procede) { viewModel.temperaturesEtapes(p.procede) }
    val aJour = resultat?.takeIf { parametresDuResultat == p }

    fun resume(e: EtapeAtelier): String = when (e) {
        EtapeAtelier.ANIMAUX -> translate(if (p.animaux.referenceIds.size == 1) "fabrication.resume.unReferentiel" else "fabrication.resume.referentiels",
                p.animaux.espece.translateEnum(), p.animaux.referenceIds.size.toString())
        EtapeAtelier.MATIERES -> translate(if (p.matieres.size == 1) "fabrication.resume.uneMatiere" else "fabrication.resume.matieres", p.matieres.size.toString())
        EtapeAtelier.PROCEDE -> translate("fabrication.resume.procede", p.procede.etapes.size.toString(), temperatures.maxOrNull()?.let { nombre(it, 0) } ?: "?")
        EtapeAtelier.RESULTAT -> aJour?.let { r -> translate("fabrication.resume.seuils", r.seuils.count { it.respecte }.toString(), r.seuils.size.toString()) }
                ?: translate("fabrication.resume.aCalculer")
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 0.dp else 16.dp).padding(bottom = 10.dp)) {
        EtapeAtelier.entries.forEach { e ->
            val courante = e == etape
            val manque = problemes[e].orEmpty().isNotEmpty()
            val prete = !manque && (e != EtapeAtelier.RESULTAT || aJour != null)
            Column(Modifier.weight(1f).selectable(selected = courante, role = Role.Tab) { viewModel.allerA(e) }) {
                val titre = translate("fabrication.atelier.${e.name}")
                if (compact) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    PastilleEtape(e.ordinal + 1, courante, prete, manque)
                    Text(if (e == EtapeAtelier.MATIERES) translate("fabrication.atelier.MATIERES.court") else titre, fontSize = 12.sp,
                            fontWeight = if (courante) FontWeight.Bold else FontWeight.Normal, maxLines = 1, softWrap = false)
                }
                else Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
                    PastilleEtape(e.ordinal + 1, courante, prete, manque)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(titre, fontSize = 15.sp, fontWeight = if (courante) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (manque) translate("fabrication.resume.aCompleter") else resume(e), fontSize = 12.sp,
                                color = if (manque) AmbreAvertissement else couleurDiscrete(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(Modifier.fillMaxWidth().height(3.dp).background(if (courante) VetNutriColors.Primary else bordure))
            }
        }
    }
}

/** Numéro de l'étape, coche quand elle est prête ; le contour ambré dit qu'il manque quelque chose. */
@Composable
private fun PastilleEtape(numero: Int, courante: Boolean, prete: Boolean, manque: Boolean) {
    val couleur = when {
        courante -> VetNutriColors.Primary
        prete -> VetNutriColors.PrimaryVariant
        manque -> AmbreAvertissement
        else -> couleurDiscrete()
    }
    Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(26.dp).clip(CircleShape).background(if (courante) couleur else Color.Transparent).border(1.5.dp, couleur, CircleShape)
    ) {
        if (prete && !courante) Icon(Icons.Default.Check, contentDescription = null, tint = couleur, modifier = Modifier.size(16.dp))
        else Text(numero.toString(), color = if (courante) VetNutriColors.OnPrimary else couleur, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** Avancer, revenir, et ce qui manque à l'étape affichée. Rien n'est bloqué : on peut remplir dans l'ordre voulu. */
@Composable
private fun BarreAtelier(viewModel: FabricationAlimentViewModel, etape: EtapeAtelier, manques: List<String>, compact: Boolean) {
    val suivante = EtapeAtelier.entries[etape.ordinal + 1]
    Surface(elevation = 6.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 8.dp else 16.dp, vertical = 8.dp)) {
            if (compact) manques.firstOrNull()?.let { LigneEtat(Icons.Default.Warning, it, AmbreAvertissement) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (etape.ordinal > 0) TextButton(onClick = { viewModel.allerA(EtapeAtelier.entries[etape.ordinal - 1]) }, modifier = Modifier.height(48.dp)) {
                    Text(translate("fabrication.atelier.precedent"))
                }
                Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    if (!compact) Column { manques.forEach { LigneEtat(Icons.Default.Warning, it, AmbreAvertissement) } }
                }
                Button(
                        onClick = { viewModel.allerA(suivante) },
                        modifier = Modifier.height(48.dp),
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
                ) {
                    if (suivante == EtapeAtelier.RESULTAT) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(translate("fabrication.calculer"))
                    } else Text(translate("fabrication.atelier.suivant.${suivante.name}"))
                }
            }
        }
    }
}

// --- Mise en page commune ---------------------------------------------------------------------------------

/** Deux colonnes qui défilent chacune de leur côté sur un grand écran, l'une sous l'autre sinon. */
@Composable
internal fun DeuxPanneaux(cote: Boolean, partGauche: Float, gauche: @Composable ColumnScope.() -> Unit, droite: @Composable ColumnScope.() -> Unit) {
    if (cote) Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        ColonneDefilante(Modifier.weight(partGauche).fillMaxHeight(), gauche)
        ColonneDefilante(Modifier.weight(1f - partGauche).fillMaxHeight(), droite)
    }
    else ColonneDefilante(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        gauche()
        droite()
    }
}

@Composable
internal fun ColonneDefilante(modifier: Modifier, contenu: @Composable ColumnScope.() -> Unit) =
        Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = contenu)

@Composable
internal fun Panneau(contenu: @Composable ColumnScope.() -> Unit) =
        Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, bordure)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = contenu)
        }
