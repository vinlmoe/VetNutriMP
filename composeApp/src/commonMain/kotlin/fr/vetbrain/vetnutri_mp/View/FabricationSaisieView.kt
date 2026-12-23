package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Components.DropdownField
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.PuceFiltre
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Data.CinetiqueNutriment
import fr.vetbrain.vetnutri_mp.Data.ErreurEtape
import fr.vetbrain.vetnutri_mp.Data.EtapeFabrication
import fr.vetbrain.vetnutri_mp.Data.MatiereSaisie
import fr.vetbrain.vetnutri_mp.Data.ModeEnergie
import fr.vetbrain.vetnutri_mp.Data.ModeFormule
import fr.vetbrain.vetnutri_mp.Data.ParametresExploration
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.ProcedeType
import fr.vetbrain.vetnutri_mp.Data.ProfilThermique
import fr.vetbrain.vetnutri_mp.Data.TypeEtape
import fr.vetbrain.vetnutri_mp.Data.erreursEtape
import fr.vetbrain.vetnutri_mp.Data.humiditeMatiere
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Data.rangEtape
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientResolver
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import fr.vetbrain.vetnutri_mp.ViewModel.MultiRationViewModel

// --- Animaux ---------------------------------------------------------------------------------------

@Composable
internal fun EtapeAnimaux(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, largeur: Dp) {
    val references by viewModel.references.collectAsState()
    DeuxPanneaux(
            largeur >= AppSizes.breakpointWideScreen, 0.5f,
            gauche = {
                Panneau {
                    Aide(translate("fabrication.animauxAide"))
                    EditeurAnimaux(p.animaux, references, onEspece = { viewModel.choisirEspece(it) }) { viewModel.modifierAnimaux(it) }
                }
            },
            droite = {
                Panneau {
                    EditeurBesoins(p.animaux, references) { viewModel.modifierAnimaux(it) }
                    Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable { viewModel.modifierAnimaux { it.copy(ignorerOptimax = !it.ignorerOptimax) } }
                    ) {
                        Text(translate("multiration.ignorerOptimax"), fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Switch(checked = p.animaux.ignorerOptimax, onCheckedChange = { v -> viewModel.modifierAnimaux { it.copy(ignorerOptimax = v) } },
                                colors = SwitchDefaults.colors(checkedThumbColor = VetNutriColors.Primary))
                    }
                }
            }
    )
}

// --- Matières premières ------------------------------------------------------------------------------

/** À partir de cette largeur, les matières premières se saisissent dans un tableau. */
private val largeurTableau = 660.dp

@Composable
internal fun EtapeMatieres(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, exploration: ParametresExploration?, largeur: Dp) {
    val revision by viewModel.revision.collectAsState()
    if (largeur >= 1100.dp) DeuxPanneaux(
            true, 0.7f,
            gauche = { Panneau { ListeMatieres(viewModel, p, exploration, revision) } },
            droite = {
                Panneau { ChoixFormule(viewModel, p) }
                Panneau { ReglagesLot(viewModel, p, revision) }
            }
    )
    else ColonneDefilante(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        Panneau { ChoixFormule(viewModel, p) }
        Panneau { ListeMatieres(viewModel, p, exploration, revision) }
        Panneau { ReglagesLot(viewModel, p, revision) }
    }
}

/** Ce que le calcul cherche : chaque choix dit ce qu'il fait. */
@Composable
private fun ChoixFormule(viewModel: FabricationAlimentViewModel, p: ParametresFabrication) {
    TitreSection(translate("fabrication.mode.titre"))
    ModeFormule.entries.forEach { m ->
        val choisi = p.mode == m
        Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .selectable(selected = choisi, role = Role.RadioButton) { viewModel.modifier { it.copy(mode = m) } }
                        .padding(vertical = 4.dp)
        ) {
            RadioButton(selected = choisi, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary), modifier = Modifier.padding(top = 2.dp, end = 8.dp))
            Column {
                Text(translate("fabrication.modeFormule.${m.name}"), fontSize = 14.sp, fontWeight = if (choisi) FontWeight.Bold else FontWeight.Normal)
                if (choisi) Aide(translate("fabrication.modeFormule.${m.name}.aide"))
            }
        }
    }
}

@Composable
private fun ReglagesLot(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, revision: Int) {
    TitreSection(translate("fabrication.lotTitre"))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChampMesure(translate("fabrication.tailleLot"), p.tailleLot, revision, Modifier.weight(1f), invalide = p.tailleLot <= 0.0) { v ->
            viewModel.modifier { it.copy(tailleLot = v ?: Double.NaN) }
        }
        ChampMesure(translate("fabrication.marge"), p.margeSecurite, revision, Modifier.weight(1f), invalide = p.margeSecurite < 0.0) { v ->
            viewModel.modifier { it.copy(margeSecurite = v ?: Double.NaN) }
        }
    }
    Aide(translate("fabrication.margeAide"))
    TitreSection(translate("fabrication.energieTitre"))
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        ModeEnergie.entries.forEach { m ->
            PuceFiltre(translate("fabrication.energie.${m.name}"), p.energie == m, { viewModel.modifier { it.copy(energie = m) } })
        }
    }
    Aide(translate("fabrication.energie.${p.energie.name}.aide"))
}

@Composable
private fun ListeMatieres(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, exploration: ParametresExploration?, revision: Int) {
    var ajout by remember { mutableStateOf(false) }

    TitreSection(translate("fabrication.matieres"), aide = translate("fabrication.matieresAide"))
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        Button(
                onClick = { ajout = true },
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(translate("fabrication.ajouterMatieres"), fontSize = 13.sp)
        }
        // Seulement quand l'exploration a quelque chose à donner
        if (exploration != null && exploration.listes.values.any { it.isNotEmpty() })
            OutlinedButton(onClick = { viewModel.reprendreExploration(exploration) }) { Text(translate("fabrication.reprendreExploration"), fontSize = 13.sp) }
    }
    if (p.matieres.isEmpty()) Text(translate("fabrication.aucuneMatiere"), fontSize = 13.sp, color = couleurDiscrete(), modifier = Modifier.padding(vertical = 12.dp))
    else BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tableau = maxWidth >= largeurTableau
        Column(verticalArrangement = Arrangement.spacedBy(if (tableau) 0.dp else 8.dp)) {
            if (tableau) EnTeteMatieres(p.mode)
            p.matieres.forEach { m -> if (tableau) LigneMatiere(viewModel, p, m, revision) else CarteMatiere(viewModel, p, m, revision) }
        }
    }
    if (p.matieres.isNotEmpty()) TotalParts(p)

    if (ajout) {
        val aliments by viewModel.aliments.collectAsState(initial = emptyList())
        DialogueChoixAliments(
                titre = translate("fabrication.ajouterMatieres"),
                aliments = aliments,
                espece = null,
                choisis = p.matieres.map { it.aliment },
                onAjouter = { viewModel.ajouterMatiere(it) },
                onRetirer = { viewModel.retirerMatiere(it.uuid) },
                onDismiss = { ajout = false }
        )
    }
}

/** Somme des parts saisies : dit tout de suite si la recette dépasse 100 % ou reste incomplète. */
@Composable
private fun TotalParts(p: ParametresFabrication) {
    val minimum = p.matieres.sumOf { it.min?.takeIf(Double::isFinite) ?: 0.0 }
    val souhaite = p.matieres.sumOf { it.cible?.takeIf(Double::isFinite) ?: 0.0 }
    if (p.mode != ModeFormule.MOINDRE_COUT && souhaite > 0.0)
        Text(translate(if (p.mode == ModeFormule.RECETTE_FIXE) "fabrication.totalRecette" else "fabrication.totalSouhaite", nombre(souhaite, 2)), fontSize = 13.sp)
    if (p.mode != ModeFormule.RECETTE_FIXE && minimum > 100.0)
        LigneEtat(Icons.Default.Warning, translate("fabrication.erreur.minimumsTropHauts"), MaterialTheme.colors.error)
}

private val largeurNombre = 82.dp
private val largeurEtape = 178.dp

@Composable
private fun EnTeteMatieres(mode: ModeFormule) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        @Composable fun titre(cle: String, modifier: Modifier, alignement: TextAlign = TextAlign.End) =
                Text(translate("fabrication.$cle"), fontSize = 12.sp, color = couleurDiscrete(), textAlign = alignement, modifier = modifier)
        titre("matiere", Modifier.weight(1f), TextAlign.Start)
        if (mode != ModeFormule.RECETTE_FIXE) {
            titre("min", Modifier.width(largeurNombre))
            titre("max", Modifier.width(largeurNombre))
        }
        if (mode != ModeFormule.MOINDRE_COUT) titre("cible", Modifier.width(largeurNombre))
        titre("prix", Modifier.width(largeurNombre))
        titre("etapeEntree", Modifier.width(largeurEtape), TextAlign.Start)
        Spacer(Modifier.width(40.dp))
    }
    Divider()
}

/** Humidité et protéines de la fiche : une humidité absente fausse le bilan d'eau. */
@Composable
private fun CompositionMatiere(m: MatiereSaisie) {
    val humidite = humiditeMatiere(m.aliment)
    Text(
            listOfNotNull(
                    if (humidite == null) translate("fabrication.humiditeInconnue") else translate("fabrication.humiditeValeur", nombre(humidite, 1)),
                    m.aliment.valMap[NutrientMain.PROTEINE]?.value?.let { translate("fabrication.proteinesValeur", nombre(it, 1)) }
            ).joinToString(", "),
            fontSize = 11.sp,
            color = if (humidite == null) AmbreAvertissement else couleurDiscrete()
    )
}

@Composable
private fun ChoixEtapeEntree(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, m: MatiereSaisie, libelle: String, modifier: Modifier) {
    if (p.procede.etapes.isEmpty()) return
    DropdownField(
            label = libelle,
            selectedValue = p.procede.etapes[p.rangEtape(m)],
            options = p.procede.etapes,
            onValueChange = { e -> viewModel.modifierMatiere(m.aliment.uuid) { it.copy(etapeId = e.id) } },
            valueToString = { e -> "${p.procede.etapes.indexOf(e) + 1}. ${nomEtape(e)}" },
            modifier = modifier
    )
}

@Composable
private fun LigneMatiere(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, m: MatiereSaisie, revision: Int) {
    val id = m.aliment.uuid
    val nom = m.aliment.nom ?: id
    @Composable fun cellule(cle: String, valeur: Double?, invalide: Boolean, changer: (MatiereSaisie, Double?) -> MatiereSaisie) =
            CelluleMesure("${translate("fabrication.$cle")}, $nom", valeur, "$id-$revision", Modifier.width(largeurNombre), invalide) { v ->
                viewModel.modifierMatiere(id) { changer(it, v) }
            }
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(nom, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            CompositionMatiere(m)
        }
        if (p.mode != ModeFormule.RECETTE_FIXE) {
            cellule("min", m.min, !m.valable) { x, v -> x.copy(min = v) }
            cellule("max", m.max, !m.valable) { x, v -> x.copy(max = v) }
        }
        if (p.mode != ModeFormule.MOINDRE_COUT) cellule("cible", m.cible, false) { x, v -> x.copy(cible = v) }
        cellule("prix", m.prix, p.mode == ModeFormule.MOINDRE_COUT && m.prix == null) { x, v -> x.copy(prix = v) }
        ChoixEtapeEntree(viewModel, p, m, "", Modifier.width(largeurEtape))
        IconButton(onClick = { viewModel.retirerMatiere(id) }, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Default.Close, contentDescription = translate("multiration.retirer"), modifier = Modifier.size(18.dp))
        }
    }
    Divider()
}

@Composable
private fun CarteMatiere(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, m: MatiereSaisie, revision: Int) {
    val id = m.aliment.uuid
    val cle = "$id-$revision"
    fun modifier(transformation: (MatiereSaisie) -> MatiereSaisie) = viewModel.modifierMatiere(id, transformation)

    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, if (m.valable) bordure else MaterialTheme.colors.error.copy(alpha = 0.5f))) {
        Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.aliment.nom ?: id, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    CompositionMatiere(m)
                }
                IconButton(onClick = { viewModel.retirerMatiere(id) }) {
                    Icon(Icons.Default.Close, contentDescription = translate("multiration.retirer"), modifier = Modifier.size(18.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (p.mode != ModeFormule.RECETTE_FIXE) {
                    ChampMesure(translate("fabrication.min"), m.min, cle, Modifier.weight(1f), facultatif = true, invalide = !m.valable) { v -> modifier { it.copy(min = v) } }
                    ChampMesure(translate("fabrication.max"), m.max, cle, Modifier.weight(1f), facultatif = true, invalide = !m.valable) { v -> modifier { it.copy(max = v) } }
                }
                if (p.mode != ModeFormule.MOINDRE_COUT)
                    ChampMesure(translate("fabrication.cible"), m.cible, cle, Modifier.weight(1f), facultatif = true) { v -> modifier { it.copy(cible = v) } }
                ChampMesure(translate("fabrication.prix"), m.prix, cle, Modifier.weight(1f), facultatif = true,
                        invalide = p.mode == ModeFormule.MOINDRE_COUT && m.prix == null) { v -> modifier { it.copy(prix = v) } }
            }
            ChoixEtapeEntree(viewModel, p, m, translate("fabrication.etapeEntree"), Modifier.fillMaxWidth())
        }
    }
}

/** Case de saisie d'un tableau : la colonne porte le libellé, lu par les lecteurs d'écran. */
@Composable
private fun CelluleMesure(libelle: String, valeur: Double?, cle: Any?, modifier: Modifier, invalide: Boolean, onValeur: (Double?) -> Unit) {
    var texte by remember(cle) { mutableStateOf(valeur?.let { nombre(it, 4) } ?: "") }
    val source = remember { MutableInteractionSource() }
    val active by source.collectIsFocusedAsState()
    val erreur = invalide || lireMesure(texte, facultatif = true)?.isNaN() == true
    BasicTextField(
            value = texte,
            onValueChange = {
                texte = it
                onValeur(lireMesure(it, facultatif = true))
            },
            singleLine = true,
            interactionSource = source,
            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, textAlign = TextAlign.End, color = MaterialTheme.colors.onSurface),
            cursorBrush = SolidColor(VetNutriColors.Primary),
            modifier = modifier.height(40.dp).semantics { contentDescription = libelle },
            decorationBox = { champ ->
                Box(
                        contentAlignment = Alignment.CenterEnd,
                        modifier = Modifier.border(
                                if (active) 2.dp else 1.dp,
                                when {
                                    erreur -> MaterialTheme.colors.error
                                    active -> VetNutriColors.Primary
                                    else -> Color(0x42000000)
                                },
                                RoundedCornerShape(4.dp)
                        ).padding(horizontal = 8.dp)
                ) { champ() }
            }
    )
}

private fun lireMesure(t: String, facultatif: Boolean): Double? =
        if (t.isBlank()) (if (facultatif) null else Double.NaN) else MultiRationViewModel.nombre(t)

/**
 * Champ décimal, vide accepté si [facultatif]. Le texte tapé reste tel quel ; [cle] le fait relire
 * (autre élément, ou valeurs remplacées par une action).
 */
@Composable
internal fun ChampMesure(
        libelle: String,
        valeur: Double?,
        cle: Any?,
        modifier: Modifier = Modifier,
        facultatif: Boolean = false,
        invalide: Boolean = false,
        onValeur: (Double?) -> Unit
) {
    var texte by remember(cle) { mutableStateOf(valeur?.let { nombre(it, 4) } ?: "") }
    OutlinedTextField(
            value = texte,
            onValueChange = {
                texte = it
                onValeur(lireMesure(it, facultatif))
            },
            label = { Text(libelle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            isError = invalide || lireMesure(texte, facultatif)?.isNaN() == true,
            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
            modifier = modifier
    )
}

// --- Procédé -----------------------------------------------------------------------------------------

/** Ce que montre l'éditeur sous la ligne de fabrication, en plus des étapes (par identifiant). */
private const val DEPART = "depart"
private const val CONSERVATION = "conservation"

@Composable
internal fun EtapeProcede(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, largeur: Dp) {
    val revision by viewModel.revision.collectAsState()
    val profil by viewModel.profil.collectAsState()
    if (largeur >= AppSizes.breakpointWideScreen) {
        val temperatures = remember(p.procede) { viewModel.temperaturesEtapes(p.procede) }
        // Au départ, l'étape la plus chaude : c'est elle qui décide des pertes et des bactéries
        val plusChaude = p.procede.etapes.getOrNull(temperatures.indices.maxByOrNull { temperatures[it] } ?: 0)?.id ?: DEPART
        var choix by remember { mutableStateOf(plusChaude) }
        val choisie = choix.takeIf { c -> c == DEPART || c == CONSERVATION || p.procede.etapes.any { it.id == c } } ?: plusChaude
        // Retenue : l'étape ouverte ne change pas sous les doigts quand sa température baisse
        LaunchedEffect(choisie) { choix = choisie }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.padding(horizontal = 16.dp)) {
                Panneau {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { ChoixProcedeType(viewModel, p) }
                        BoutonAjouterEtape(viewModel) { choix = it }
                    }
                    LigneFabrication(viewModel, p, temperatures, choisie) { choix = it }
                    Aide(translate("fabrication.ligne.aide"))
                }
            }
            Spacer(Modifier.height(10.dp))
            DeuxPanneaux(
                    true, 0.4f,
                    gauche = {
                        Panneau {
                            when (choisie) {
                                DEPART -> {
                                    TitreSection(translate("fabrication.ligne.depart"))
                                    TemperatureInitiale(viewModel, p, revision)
                                }
                                CONSERVATION -> ReglageConservation(viewModel, p, revision)
                                else -> p.procede.etapes.indexOfFirst { it.id == choisie }.takeIf { it >= 0 }?.let { rang ->
                                    TitreSection("${rang + 1}. ${nomEtape(p.procede.etapes[rang])}")
                                    EditeurEtape(viewModel, p.procede.etapes[rang], rang, p.procede.etapes.lastIndex, revision)
                                }
                            }
                        }
                        PertesChaleur(viewModel, p)
                    },
                    droite = { CourbesFabrication(viewModel, p, profil) }
            )
        }
    } else {
        var courbes by remember { mutableStateOf(false) }
        ColonneDefilante(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
            FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
                PuceFiltre(translate("fabrication.procede.reglages"), !courbes, { courbes = false })
                PuceFiltre(translate("fabrication.procede.courbes"), courbes, { courbes = true })
            }
            if (courbes) CourbesFabrication(viewModel, p, profil)
            else {
                Panneau {
                    ChoixProcedeType(viewModel, p)
                    TitreSection(translate("fabrication.etapes"), aide = translate("fabrication.etapesAide"))
                    TemperatureInitiale(viewModel, p, revision)
                    EtapesEnListe(viewModel, p, revision)
                    AjouterEtape(viewModel)
                }
                Panneau { ReglageConservation(viewModel, p, revision) }
                PertesChaleur(viewModel, p)
            }
        }
    }
}

@Composable
private fun TemperatureInitiale(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, revision: Int) =
        ChampMesure(translate("fabrication.temperatureInitiale"), p.procede.temperatureInitiale, revision, Modifier.fillMaxWidth()) {
            viewModel.modifierTemperatureInitiale(it ?: Double.NaN)
        }

@Composable
private fun ChoixProcedeType(viewModel: FabricationAlimentViewModel, p: ParametresFabrication) {
    var aRemplacer by remember { mutableStateOf<ProcedeType?>(null) }
    val intact = viewModel.procedeIntact(p.procede)
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        ProcedeType.entries.forEach { t ->
            PuceFiltre(translate("fabrication.procede.${t.name}"), intact == t, {
                if (intact != null || p.procede.etapes.isEmpty()) viewModel.choisirProcede(t) else aRemplacer = t
            })
        }
    }
    aRemplacer?.let { t ->
        AlertDialog(
                onDismissRequest = { aRemplacer = null },
                title = { Text(translate("fabrication.remplacerProcede")) },
                text = { Text(translate("fabrication.remplacerProcedeTexte", translate("fabrication.procede.${t.name}"))) },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.choisirProcede(t)
                        aRemplacer = null
                    }) { Text(translate("fabrication.remplacer")) }
                },
                dismissButton = { TextButton(onClick = { aRemplacer = null }) { Text(translate("multiration.annuler")) } }
        )
    }
}

/**
 * La ligne de fabrication, de l'arrivée des matières au stockage. Le bandeau d'une étape porte la
 * température atteinte par le produit, et sa couleur ; toucher une étape ouvre ses réglages.
 */
@Composable
private fun LigneFabrication(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, temperatures: List<Double>, choisie: String, onChoix: (String) -> Unit) {
    val entrees = p.matieres.groupingBy { p.rangEtape(it) }.eachCount()
    val blocs = buildList<@Composable (Modifier) -> Unit> {
        add { m ->
            BlocLigne(m, null, translate("fabrication.ligne.depart"), "", p.procede.temperatureInitiale, null, choisie == DEPART, !p.procede.temperatureInitiale.isFinite()) { onChoix(DEPART) }
        }
        p.procede.etapes.forEachIndexed { i, e ->
            add { m ->
                BlocLigne(m, i + 1, nomEtape(e), "${nombre(e.consigne, 1)} °C, ${nombre(e.dureeTotale, 1)} min", temperatures.getOrNull(i) ?: Double.NaN,
                        entrees[i]?.let { translate(if (it == 1) "fabrication.ligne.uneMatiere" else "fabrication.ligne.matieres", it.toString()) },
                        choisie == e.id, erreursEtape(e).isNotEmpty()) { onChoix(e.id) }
            }
        }
        add { m ->
            BlocLigne(m, null, translate("fabrication.conservation.titre"),
                    if (p.conservation.agit) translate("fabrication.ligne.stockage", nombre(p.conservation.mois, 1)) else translate("fabrication.ligne.sansStockage"),
                    if (p.conservation.agit) p.conservation.temperature else Double.NaN, null, choisie == CONSERVATION, !p.conservation.valable) { onChoix(CONSERVATION) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Toute la ligne d'un seul tenant tant que les noms restent lisibles, sinon sur plusieurs rangées
        val parRangee = ((maxWidth + espaceBlocs) / (largeurMinBloc + espaceBlocs)).toInt().coerceIn(1, blocs.size)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocs.chunked(parRangee).forEach { rangee ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    rangee.forEachIndexed { i, bloc ->
                        if (i > 0) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = couleurDiscrete(), modifier = Modifier.size(espaceBlocs))
                        bloc(Modifier.weight(1f))
                    }
                    repeat(parRangee - rangee.size) {
                        Spacer(Modifier.width(espaceBlocs))
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private val largeurMinBloc = 122.dp
private val espaceBlocs = 14.dp

@Composable
private fun BlocLigne(modifier: Modifier, numero: Int?, titre: String, detail: String, temperature: Double, entrees: String?, choisi: Boolean, erreur: Boolean, onClick: () -> Unit) {
    val forme = RoundedCornerShape(6.dp)
    val teinte = if (temperature.isFinite()) teinteChaleur(temperature) else bordure
    val encre = if (teinte.luminance() < 0.2f) Color.White else MaterialTheme.colors.onSurface
    Column(
            modifier.height(94.dp).clip(forme)
                    .background(if (choisi) VetNutriColors.Primary.copy(alpha = 0.1f) else MaterialTheme.colors.surface)
                    .border(if (choisi) 2.dp else 1.dp, if (erreur) MaterialTheme.colors.error else if (choisi) VetNutriColors.Primary else bordure, forme)
                    .selectable(selected = choisi, role = Role.Tab, onClick = onClick)
    ) {
        Row(Modifier.fillMaxWidth().height(24.dp).background(teinte).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(numero?.toString() ?: "", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = encre, modifier = Modifier.weight(1f))
            if (temperature.isFinite()) Text("${nombre(temperature, 0)} °C", fontSize = 13.sp, color = encre)
        }
        Column(Modifier.padding(horizontal = 6.dp, vertical = 5.dp)) {
            Text(titre, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = couleurDiscrete())
            if (entrees != null) Text(entrees, fontSize = 11.sp, color = VetNutriColors.PrimaryVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** À côté des procédés types : la liste des étapes possibles, l'étape ajoutée s'ouvre aussitôt. */
@Composable
private fun BoutonAjouterEtape(viewModel: FabricationAlimentViewModel, onAjoutee: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { menu = true }) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(translate("fabrication.ajouterEtape"), fontSize = 14.sp)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            TypeEtape.entries.forEach { t ->
                DropdownMenuItem(onClick = {
                    menu = false
                    viewModel.ajouterEtape(t)
                    viewModel.parametres.value.procede.etapes.lastOrNull()?.let { onAjoutee(it.id) }
                }) { Text(translate("fabrication.etape.${t.name}"), fontSize = 14.sp) }
            }
        }
    }
}

@Composable
private fun AjouterEtape(viewModel: FabricationAlimentViewModel) = DropdownField<TypeEtape>(
        label = translate("fabrication.ajouterEtape"),
        selectedValue = null,
        options = TypeEtape.entries,
        onValueChange = { viewModel.ajouterEtape(it) },
        valueToString = { translate("fabrication.etape.${it.name}") },
        modifier = Modifier.fillMaxWidth()
)

/** Petit écran : les étapes l'une sous l'autre, chacune s'ouvre sur place. */
@Composable
private fun EtapesEnListe(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, revision: Int) {
    var ouverte by remember { mutableStateOf<String?>(null) }
    val temperatures = remember(p.procede) { viewModel.temperaturesEtapes(p.procede) }
    p.procede.etapes.forEachIndexed { i, e ->
        CarteEtape(viewModel, e, i, p.procede.etapes.lastIndex, temperatures.getOrNull(i), revision, ouverte == e.id) { ouverte = if (ouverte == e.id) null else e.id }
    }
}

@Composable
private fun CarteEtape(
        viewModel: FabricationAlimentViewModel,
        e: EtapeFabrication,
        rang: Int,
        dernier: Int,
        temperature: Double?,
        revision: Int,
        ouverte: Boolean,
        onBasculer: () -> Unit
) {
    val erreurs = erreursEtape(e)
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, if (erreurs.isEmpty()) bordure else MaterialTheme.colors.error.copy(alpha = 0.5f))) {
        Column {
            Box(Modifier.fillMaxWidth().height(6.dp).background(temperature?.let(::teinteChaleur) ?: GrisNonEvaluable))
            Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onBasculer).padding(start = 10.dp, top = 6.dp, bottom = 6.dp)
            ) {
                NumeroEtape(rang + 1)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(nomEtape(e), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                            listOfNotNull(
                                    "${nombre(e.consigne, 1)} °C",
                                    "${nombre(e.dureeTotale, 1)} min",
                                    e.humiditeSortie?.let { translate("fabrication.humiditeValeur", nombre(it, 1)) }
                            ).joinToString(", "),
                            fontSize = 11.sp, color = couleurDiscrete()
                    )
                }
                Icon(if (ouverte) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
            }
            if (!ouverte) return@Column
            Divider()
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { EditeurEtape(viewModel, e, rang, dernier, revision) }
        }
    }
}

/** Réglages d'une étape : type, température, durées, inertie, humidité, emballage et relevés. */
@Composable
private fun EditeurEtape(viewModel: FabricationAlimentViewModel, e: EtapeFabrication, rang: Int, dernier: Int, revision: Int) {
    val erreurs = erreursEtape(e)
    val cle = "${e.id}-$revision"
    fun modifier(transformation: (EtapeFabrication) -> EtapeFabrication) = viewModel.modifierEtape(e.id, transformation)

    DropdownField(
            label = translate("fabrication.etapeType"),
            selectedValue = e.type,
            options = TypeEtape.entries,
            onValueChange = { t -> modifier { it.copy(type = t) } },
            valueToString = { translate("fabrication.etape.${it.name}") },
            modifier = Modifier.fillMaxWidth()
    )
    var nom by remember(cle) { mutableStateOf(e.nom) }
    OutlinedTextField(
            value = nom,
            onValueChange = {
                nom = it
                modifier { etape -> etape.copy(nom = it) }
            },
            label = { Text(translate("fabrication.etapeNom"), fontSize = 11.sp) },
            singleLine = true,
            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
            modifier = Modifier.fillMaxWidth()
    )
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChampMesure(translate("fabrication.consigne"), e.consigne, cle, Modifier.weight(1f), invalide = ErreurEtape.CONSIGNE in erreurs) { v ->
            modifier { it.copy(consigne = v ?: Double.NaN) }
        }
        ChampMesure(translate("fabrication.montee"), e.montee, cle, Modifier.weight(1f), invalide = ErreurEtape.DUREE in erreurs) { v ->
            modifier { it.copy(montee = v ?: Double.NaN) }
        }
        ChampMesure(translate("fabrication.palier"), e.duree, cle, Modifier.weight(1f), invalide = ErreurEtape.DUREE in erreurs) { v ->
            modifier { it.copy(duree = v ?: Double.NaN) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ChampMesure(translate("fabrication.inertie"), e.inertie, cle, Modifier.weight(1f), invalide = ErreurEtape.INERTIE in erreurs) { v ->
            modifier { it.copy(inertie = v ?: Double.NaN) }
        }
        ChampMesure(translate("fabrication.retard"), e.retard, cle, Modifier.weight(1f), invalide = ErreurEtape.RETARD in erreurs) { v ->
            modifier { it.copy(retard = v ?: Double.NaN) }
        }
        if (e.type.ajouteEau || e.type.retireEau || e.humiditeSortie != null)
            ChampMesure(translate("fabrication.humiditeSortie"), e.humiditeSortie, cle, Modifier.weight(1f), facultatif = true,
                    invalide = ErreurEtape.HUMIDITE in erreurs) { v -> modifier { it.copy(humiditeSortie = v) } }
    }
    if (e.gele) ChampMesure(translate("fabrication.tempsCongelation"), e.tempsCongelation, cle, Modifier.fillMaxWidth(), facultatif = true,
            invalide = ErreurEtape.CONGELATION in erreurs) { v -> modifier { it.copy(tempsCongelation = v) } }
    Aide(translate(if (e.gele) "fabrication.congelationAide" else "fabrication.inertieAide"))
    OutilsPenetration(viewModel, e, cle)
    erreurs.forEach { Text(translate("fabrication.erreurEtape.${it.name}"), fontSize = 11.sp, color = MaterialTheme.colors.error) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { viewModel.deplacerEtape(e.id, -1) }, enabled = rang > 0) {
            Icon(Icons.Default.ArrowUpward, contentDescription = translate("fabrication.monterEtape"))
        }
        IconButton(onClick = { viewModel.deplacerEtape(e.id, 1) }, enabled = rang < dernier) {
            Icon(Icons.Default.ArrowDownward, contentDescription = translate("fabrication.descendreEtape"))
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { viewModel.retirerEtape(e.id) }) {
            Text(translate("fabrication.retirerEtape"), fontSize = 12.sp, color = MaterialTheme.colors.error)
        }
    }
}

/** Rang de l'étape, le même dans la saisie, le diagramme et les courbes. */
@Composable
internal fun NumeroEtape(numero: Int) {
    Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(24.dp).clip(CircleShape).background(VetNutriColors.Primary)
    ) { Text(numero.toString(), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
}

// --- Pertes à la chaleur --------------------------------------------------------------------------------

internal fun nomNutriment(label: String): String = FabricationAlimentViewModel.nomNutrimentDe(label)

/** Constantes des pertes : repliées, elles ne se touchent qu'avec un dosage ou une autre publication. */
@Composable
private fun PertesChaleur(viewModel: FabricationAlimentViewModel, p: ParametresFabrication) {
    var ouvert by remember { mutableStateOf(false) }
    Panneau {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { ouvert = !ouvert }) {
            Column(Modifier.weight(1f)) {
                Text(translate("fabrication.pertes"), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = VetNutriColors.PrimaryVariant)
                Aide(translate("fabrication.pertesResume", p.cinetiques.count { it.active }.toString()))
            }
            Icon(if (ouvert) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
        }
        if (ouvert) Cinetiques(viewModel, p)
    }
}

@Composable
private fun Cinetiques(viewModel: FabricationAlimentViewModel, p: ParametresFabrication) {
    val revision by viewModel.revision.collectAsState()
    val bibliographie by viewModel.bibliographie.collectAsState()
    val profil by viewModel.profil.collectAsState()
    var ouverte by remember { mutableStateOf<String?>(null) }

    Aide(translate("fabrication.pertesAide"))
    Bandeau(translate("fabrication.pertesLimites"), AmbreAvertissement, Icons.Default.Warning)
    p.cinetiques.forEach { c ->
        CarteCinetique(viewModel, c, profil, revision, bibliographie, ouverte == c.nutriment) { ouverte = if (ouverte == c.nutriment) null else c.nutriment }
    }
    val presents = p.cinetiques.map { it.nutriment }.toSet()
    DropdownField(
            label = translate("fabrication.ajouterNutriment"),
            selectedValue = null,
            options = remember(presents) {
                NutrientResolver.getAllNutrientLabels().mapNotNull { NutrientResolver.AllNutrientResolver(it) }
                        .filter { it.label !in presents && CinetiqueNutriment.perteModifiable(it) }
                        .distinctBy { it.label }.sortedBy { nomTraduitNutriment(it) }
            },
            onValueChange = {
                viewModel.ajouterCinetique(it)
                ouverte = it.label
            },
            valueToString = { nomTraduitNutriment(it) },
            modifier = Modifier.fillMaxWidth()
    )
    TextButton(onClick = { viewModel.retablirCinetiques() }, enabled = p.cinetiques != CinetiqueNutriment.PAR_DEFAUT) {
        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(translate("fabrication.retablirCinetiques"), fontSize = 12.sp)
    }
}

@Composable
private fun CarteCinetique(viewModel: FabricationAlimentViewModel, c: CinetiqueNutriment, profil: ProfilThermique?, revision: Int, bibliographie: List<BiblioRef>, ouverte: Boolean, onBasculer: () -> Unit) {
    val cle = "${c.nutriment}-$revision"
    fun modifier(transformation: (CinetiqueNutriment) -> CinetiqueNutriment) = viewModel.modifierCinetique(c.nutriment, transformation)

    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, if (c.valable) bordure else MaterialTheme.colors.error.copy(alpha = 0.5f))) {
        Column {
            Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onBasculer).padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(nomNutriment(c.nutriment), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (c.active) Color.Unspecified else couleurDiscrete())
                    Text(
                            resumePerte(c),
                            fontSize = 11.sp, color = couleurDiscrete()
                    )
                }
                Switch(checked = c.active, onCheckedChange = { v -> modifier { it.copy(active = v) } },
                        colors = SwitchDefaults.colors(checkedThumbColor = VetNutriColors.Primary))
            }
            if (!ouverte) return@Column
            Divider()
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EditeurPerte(c, profil, bibliographie, cle, ::modifier)
                TextButton(onClick = { viewModel.retirerCinetique(c.nutriment) }) {
                    Text(translate("multiration.retirer"), fontSize = 12.sp, color = MaterialTheme.colors.error)
                }
            }
        }
    }
}
