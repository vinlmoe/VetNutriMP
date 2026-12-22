package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Components.AdaptiveTabRow
import fr.vetbrain.vetnutri_mp.Components.DropdownField
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.PuceFiltre
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Data.CinetiqueNutriment
import fr.vetbrain.vetnutri_mp.Data.ErreurEtape
import fr.vetbrain.vetnutri_mp.Data.EtapeFabrication
import fr.vetbrain.vetnutri_mp.Data.FiabiliteCinetique
import fr.vetbrain.vetnutri_mp.Data.MatiereSaisie
import fr.vetbrain.vetnutri_mp.Data.ModeEnergie
import fr.vetbrain.vetnutri_mp.Data.ModeFormule
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.ProcedeType
import fr.vetbrain.vetnutri_mp.Data.TypeEtape
import fr.vetbrain.vetnutri_mp.Data.erreursEtape
import fr.vetbrain.vetnutri_mp.Data.humiditeMatiere
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Data.rangEtape
import fr.vetbrain.vetnutri_mp.Data.estNutrimentAnalysisRatio
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.NutrientEnergy
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientResolver
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import fr.vetbrain.vetnutri_mp.ViewModel.MultiRationViewModel

/**
 * Fabrication d'un aliment complet à partir de matières premières, second usage de l'écran
 * d'exploration multiration : configuration à gauche, formule, diagramme de fabrication, courbes de
 * température, pertes et conformité à droite. Sous [AppSizes.breakpointCompact] : deux onglets.
 */
@Composable
internal fun FabricationAlimentView(
        viewModel: FabricationAlimentViewModel,
        exploration: MultiRationViewModel,
        onNavigateBack: () -> Unit,
        modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) { viewModel.ouvrir(exploration.parametres.value) }
    val courante by viewModel.fabricationCourante.collectAsState()
    val resultat by viewModel.resultat.collectAsState()

    Column(modifier.fillMaxSize()) {
        TopBarSimple(
                title = translate("fabrication.titre") + (courante?.let { " — ${it.nom}" } ?: ""),
                onNavigateBack = onNavigateBack
        )
        ChoixModeMultiration(fabrication = true) { exploration.afficherFabrication(it) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth < AppSizes.breakpointCompact) {
                var onglet by remember { mutableStateOf(0) }
                // Seul un nouveau résultat change d'onglet, pas le retour sur l'écran
                var dernier by remember { mutableStateOf(resultat) }
                LaunchedEffect(resultat) {
                    if (resultat != null && resultat !== dernier) onglet = 1
                    dernier = resultat
                }
                Column(Modifier.fillMaxSize()) {
                    TabRow(selectedTabIndex = onglet, backgroundColor = MaterialTheme.colors.surface) {
                        Tab(selected = onglet == 0, onClick = { onglet = 0 },
                                text = { Text(translate("multiration.panneau.configuration"), fontSize = 13.sp) })
                        Tab(selected = onglet == 1, onClick = { onglet = 1 },
                                text = { Text(translate("multiration.panneau.resultats"), fontSize = 13.sp) })
                    }
                    if (onglet == 0) PanneauFabrication(viewModel, exploration, Modifier.fillMaxSize())
                    else ResultatsFabrication(viewModel, exploration, Modifier.fillMaxSize().padding(horizontal = 8.dp))
                }
            } else {
                val largeurConfiguration = if (maxWidth < 1100.dp) 360.dp else 430.dp
                Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
                    PanneauFabrication(viewModel, exploration, Modifier.width(largeurConfiguration).fillMaxHeight())
                    Spacer(Modifier.width(12.dp))
                    ResultatsFabrication(viewModel, exploration, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun PanneauFabrication(viewModel: FabricationAlimentViewModel, exploration: MultiRationViewModel, modifier: Modifier) {
    val p by viewModel.parametres.collectAsState()
    val references by viewModel.references.collectAsState()
    var onglet by remember { mutableStateOf(0) }
    val problemes = viewModel.problemes(p)
    val onglets = listOf("animaux", "matieres", "procede", "pertes", "options", "enregistrees")

    Card(modifier = modifier, elevation = 1.dp, border = BorderStroke(1.dp, bordure)) {
        Column(Modifier.fillMaxSize()) {
            BlocCalculFabrication(viewModel, problemes)
            AdaptiveTabRow(tabCount = onglets.size, selectedTabIndex = onglet, backgroundColor = MaterialTheme.colors.surface, minTabWidth = 104.dp) {
                onglets.forEachIndexed { i, cle ->
                    Tab(
                            selected = onglet == i,
                            onClick = { onglet = i },
                            selectedContentColor = VetNutriColors.Primary,
                            unselectedContentColor = couleurDiscrete(),
                            text = { Text(translate("fabrication.onglet.$cle"), fontSize = 13.sp, maxLines = 1, softWrap = false) }
                    )
                }
            }
            Divider()
            Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (onglets[onglet]) {
                    "animaux" -> {
                        Aide(translate("fabrication.animauxAide"))
                        EditeurAnimaux(p.animaux, references, onEspece = { viewModel.choisirEspece(it) }) { viewModel.modifierAnimaux(it) }
                    }
                    "matieres" -> OngletMatieres(viewModel, exploration, p)
                    "procede" -> OngletProcede(viewModel, p)
                    "pertes" -> OngletCinetiques(viewModel, p)
                    "options" -> OngletOptionsFabrication(viewModel, p)
                    else -> OngletFabricationsEnregistrees(viewModel)
                }
            }
        }
    }
}

/** Ce qui bloque le calcul, et son bouton. */
@Composable
private fun BlocCalculFabrication(viewModel: FabricationAlimentViewModel, problemes: List<String>) {
    val enCours by viewModel.calculEnCours.collectAsState()
    Column(Modifier.fillMaxWidth().background(VetNutriColors.Primary.copy(alpha = 0.06f)).padding(12.dp)) {
        if (problemes.isEmpty()) LigneEtat(Icons.Default.CheckCircle, translate("fabrication.pret"), VertConforme)
        else problemes.forEach { LigneEtat(Icons.Default.Warning, it, MaterialTheme.colors.error) }
        Spacer(Modifier.height(8.dp))
        Button(
                onClick = { viewModel.lancerCalcul() },
                enabled = problemes.isEmpty() && !enCours,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
        ) {
            if (enCours) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(translate("fabrication.calculer"))
        }
    }
}

// --- Champs ----------------------------------------------------------------------------------------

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
    fun lire(t: String): Double? = if (t.isBlank()) (if (facultatif) null else Double.NaN) else MultiRationViewModel.nombre(t)
    var texte by remember(cle) { mutableStateOf(valeur?.let { nombre(it, 4) } ?: "") }
    OutlinedTextField(
            value = texte,
            onValueChange = {
                texte = it
                onValeur(lire(it))
            },
            label = { Text(libelle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            isError = invalide || lire(texte)?.isNaN() == true,
            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
            modifier = modifier
    )
}

// --- Matières premières ------------------------------------------------------------------------------

@Composable
private fun OngletMatieres(viewModel: FabricationAlimentViewModel, exploration: MultiRationViewModel, p: ParametresFabrication) {
    val revision by viewModel.revision.collectAsState()
    var ajout by remember { mutableStateOf(false) }

    TitreSection(translate("fabrication.mode.titre"))
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        ModeFormule.entries.forEach { m ->
            PuceFiltre(translate("fabrication.modeFormule.${m.name}"), p.mode == m, { viewModel.modifier { it.copy(mode = m) } })
        }
    }
    Aide(translate("fabrication.modeFormule.${p.mode.name}.aide"))

    TitreSection(translate("fabrication.matieres"), aide = translate("fabrication.matieresAide"))
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        Button(
                onClick = { ajout = true },
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(translate("fabrication.ajouterMatiere"), fontSize = 12.sp)
        }
        OutlinedButton(onClick = { viewModel.reprendreExploration(exploration.parametres.value) }) {
            Text(translate("fabrication.reprendreExploration"), fontSize = 12.sp)
        }
    }
    if (p.matieres.isEmpty()) Text(translate("fabrication.aucuneMatiere"), fontSize = 12.sp, color = couleurDiscrete())
    p.matieres.forEach { m -> CarteMatiere(viewModel, p, m, revision) }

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
                    val humidite = humiditeMatiere(m.aliment)
                    val proteines = m.aliment.valMap[NutrientMain.PROTEINE]?.value
                    Text(
                            listOfNotNull(
                                    if (humidite == null) translate("fabrication.humiditeInconnue") else translate("fabrication.humiditeValeur", nombre(humidite, 1)),
                                    proteines?.let { translate("fabrication.proteinesValeur", nombre(it, 1)) }
                            ).joinToString(" · "),
                            fontSize = 11.sp,
                            color = if (humidite == null) AmbreAvertissement else couleurDiscrete()
                    )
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
            if (p.procede.etapes.isNotEmpty()) {
                val rang = p.rangEtape(m)
                DropdownField(
                        label = translate("fabrication.etapeEntree"),
                        selectedValue = p.procede.etapes[rang],
                        options = p.procede.etapes,
                        onValueChange = { e -> modifier { it.copy(etapeId = e.id) } },
                        valueToString = { e -> "${p.procede.etapes.indexOf(e) + 1}. ${nomEtape(e)}" },
                        modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

// --- Procédé -----------------------------------------------------------------------------------------

@Composable
private fun OngletProcede(viewModel: FabricationAlimentViewModel, p: ParametresFabrication) {
    val revision by viewModel.revision.collectAsState()
    var aRemplacer by remember { mutableStateOf<ProcedeType?>(null) }
    var ouverte by remember { mutableStateOf<String?>(null) }
    val intact = viewModel.procedeIntact(p.procede)

    TitreSection(translate("fabrication.procedeType"), aide = translate("fabrication.procedeTypeAide"))
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        ProcedeType.entries.forEach { t ->
            PuceFiltre(translate("fabrication.procede.${t.name}"), intact == t, {
                if (intact != null || p.procede.etapes.isEmpty()) viewModel.choisirProcede(t) else aRemplacer = t
            })
        }
    }
    TitreSection(translate("fabrication.etapes"), aide = translate("fabrication.etapesAide"))
    ChampMesure(translate("fabrication.temperatureInitiale"), p.procede.temperatureInitiale, revision, Modifier.fillMaxWidth()) {
        viewModel.modifierTemperatureInitiale(it ?: Double.NaN)
    }
    p.procede.etapes.forEachIndexed { i, e ->
        CarteEtape(viewModel, e, i, p.procede.etapes.lastIndex, revision, ouverte == e.id) { ouverte = if (ouverte == e.id) null else e.id }
    }
    DropdownField<TypeEtape>(
            label = translate("fabrication.ajouterEtape"),
            selectedValue = null,
            options = TypeEtape.entries,
            onValueChange = { viewModel.ajouterEtape(it) },
            valueToString = { translate("fabrication.etape.${it.name}") },
            modifier = Modifier.fillMaxWidth()
    )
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

@Composable
private fun CarteEtape(
        viewModel: FabricationAlimentViewModel,
        e: EtapeFabrication,
        rang: Int,
        dernier: Int,
        revision: Int,
        ouverte: Boolean,
        onBasculer: () -> Unit
) {
    val erreurs = erreursEtape(e)
    val cle = "${e.id}-$revision"
    fun modifier(transformation: (EtapeFabrication) -> EtapeFabrication) = viewModel.modifierEtape(e.id, transformation)

    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, if (erreurs.isEmpty()) bordure else MaterialTheme.colors.error.copy(alpha = 0.5f))) {
        Column {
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
                            ).joinToString(" · "),
                            fontSize = 11.sp, color = couleurDiscrete()
                    )
                }
                Icon(if (ouverte) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
            }
            if (!ouverte) return@Column
            Divider()
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    if (e.type.ajouteEau || e.type.retireEau || e.humiditeSortie != null)
                        ChampMesure(translate("fabrication.humiditeSortie"), e.humiditeSortie, cle, Modifier.weight(1f), facultatif = true,
                                invalide = ErreurEtape.HUMIDITE in erreurs) { v -> modifier { it.copy(humiditeSortie = v) } }
                }
                Aide(translate("fabrication.inertieAide"))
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

@Composable
private fun OngletCinetiques(viewModel: FabricationAlimentViewModel, p: ParametresFabrication) {
    val revision by viewModel.revision.collectAsState()
    val bibliographie by viewModel.bibliographie.collectAsState()
    var ouverte by remember { mutableStateOf<String?>(null) }

    TitreSection(translate("fabrication.pertes"), aide = translate("fabrication.pertesAide"))
    Bandeau(translate("fabrication.pertesLimites"), AmbreAvertissement, Icons.Default.Warning)
    p.cinetiques.forEach { c ->
        CarteCinetique(viewModel, c, revision, bibliographie, ouverte == c.nutriment) { ouverte = if (ouverte == c.nutriment) null else c.nutriment }
    }
    val presents = p.cinetiques.map { it.nutriment }.toSet()
    DropdownField(
            label = translate("fabrication.ajouterNutriment"),
            selectedValue = null,
            options = remember(presents) {
                NutrientResolver.getAllNutrientLabels().mapNotNull { NutrientResolver.AllNutrientResolver(it) }
                        .filter {
                            it.label !in presents && it != NutrientMain.ENERGIE && it != NutrientMain.HUMIDITE && it != NutrientMain.DM &&
                                    it !is NutrientEnergy && !estNutrimentAnalysisRatio(it)
                        }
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
private fun CarteCinetique(viewModel: FabricationAlimentViewModel, c: CinetiqueNutriment, revision: Int, bibliographie: List<BiblioRef>, ouverte: Boolean, onBasculer: () -> Unit) {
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
                            listOfNotNull(
                                    c.dReference?.let { translate("fabrication.dResume", nombre(it, 1), nombre(c.temperatureReference, 1), nombre(c.z, 1)) },
                                    if (c.perteExtrusion > 0.0) translate("fabrication.extrusionResume", nombre(c.perteExtrusion, 0)) else null,
                                    translate("fabrication.fiabilite.${c.fiabilite.name}")
                            ).joinToString(" · "),
                            fontSize = 11.sp, color = couleurDiscrete()
                    )
                }
                Switch(checked = c.active, onCheckedChange = { v -> modifier { it.copy(active = v) } },
                        colors = SwitchDefaults.colors(checkedThumbColor = VetNutriColors.Primary))
            }
            if (!ouverte) return@Column
            Divider()
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChampMesure(translate("fabrication.d"), c.dReference, cle, Modifier.weight(1f), facultatif = true, invalide = !c.valable) { v ->
                        modifier { it.copy(dReference = v) }
                    }
                    ChampMesure(translate("fabrication.tRef"), c.temperatureReference, cle, Modifier.weight(1f)) { v ->
                        modifier { it.copy(temperatureReference = v ?: Double.NaN) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChampMesure(translate("fabrication.z"), c.z, cle, Modifier.weight(1f), invalide = !c.valable) { v -> modifier { it.copy(z = v ?: Double.NaN) } }
                    ChampMesure(translate("fabrication.perteExtrusion"), c.perteExtrusion, cle, Modifier.weight(1f), invalide = !c.valable) { v ->
                        modifier { it.copy(perteExtrusion = v ?: Double.NaN) }
                    }
                }
                Aide(translate("fabrication.dAide"))
                if (c.fiabilite != FiabiliteCinetique.SAISIE) Aide(translate("fabrication.fiabilite.${c.fiabilite.name}.aide"))
                OrigineConstantes(c, bibliographie, cle, ::modifier)
                TextButton(onClick = { viewModel.retirerCinetique(c.nutriment) }) {
                    Text(translate("multiration.retirer"), fontSize = 12.sp, color = MaterialTheme.colors.error)
                }
            }
        }
    }
}

// --- Options et fabrications enregistrées ------------------------------------------------------------------

@Composable
private fun OngletOptionsFabrication(viewModel: FabricationAlimentViewModel, p: ParametresFabrication) {
    val revision by viewModel.revision.collectAsState()
    val references by viewModel.references.collectAsState()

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
    Divider()

    TitreSection(translate("fabrication.energieTitre"))
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        ModeEnergie.entries.forEach { m ->
            PuceFiltre(translate("fabrication.energie.${m.name}"), p.energie == m, { viewModel.modifier { it.copy(energie = m) } })
        }
    }
    Aide(translate("fabrication.energie.${p.energie.name}.aide"))
    Divider()

    TitreSection(translate("multiration.seuilsTitre"))
    Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { viewModel.modifierAnimaux { it.copy(ignorerOptimax = !it.ignorerOptimax) } }
    ) {
        Text(translate("multiration.ignorerOptimax"), fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = p.animaux.ignorerOptimax, onCheckedChange = { v -> viewModel.modifierAnimaux { it.copy(ignorerOptimax = v) } },
                colors = SwitchDefaults.colors(checkedThumbColor = VetNutriColors.Primary))
    }
    EditeurBesoins(p.animaux, references) { viewModel.modifierAnimaux(it) }
}

@Composable
private fun OngletFabricationsEnregistrees(viewModel: FabricationAlimentViewModel) {
    val fabrications by viewModel.fabrications.collectAsState()
    val courante by viewModel.fabricationCourante.collectAsState()
    var nom by remember(courante?.uuid) { mutableStateOf(courante?.nom ?: "") }
    var aSupprimer by remember { mutableStateOf<String?>(null) }

    TitreSection(translate("fabrication.enregistrerTitre"), aide = translate("fabrication.enregistrerAide"))
    OutlinedTextField(
            value = nom,
            onValueChange = { nom = it },
            label = { Text(translate("multiration.nom"), fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
    )
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        Button(
                onClick = { viewModel.enregistrerFabrication(nom) },
                enabled = nom.isNotBlank(),
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
        ) { Text(if (courante != null) translate("multiration.mettreAJour") else translate("multiration.enregistrer"), fontSize = 12.sp) }
        if (courante != null) {
            OutlinedButton(onClick = { viewModel.enregistrerFabrication(nom, commeNouvelle = true) }, enabled = nom.isNotBlank()) {
                Text(translate("multiration.enregistrerNouvelle"), fontSize = 12.sp)
            }
        }
    }
    TextButton(onClick = { viewModel.nouvelleFabrication() }) {
        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(translate("fabrication.nouvelle"), fontSize = 12.sp)
    }

    Divider()
    TitreSection(translate("fabrication.enregistrees"))
    if (fabrications.isEmpty()) Text(translate("fabrication.aucuneEnregistree"), fontSize = 12.sp, color = couleurDiscrete())
    fabrications.forEach { f ->
        val active = f.uuid == courante?.uuid
        val forme = RoundedCornerShape(6.dp)
        Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                        .clip(forme)
                        .background(if (active) VetNutriColors.Primary.copy(alpha = 0.1f) else Color.Transparent)
                        .border(1.dp, if (active) VetNutriColors.Primary.copy(alpha = 0.4f) else bordure, forme)
                        .clickable { viewModel.chargerFabrication(f.uuid) }
                        .padding(start = 10.dp)
        ) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(f.nom, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(Espece.entries.firstOrNull { it.name == f.espece }?.translateEnum() ?: f.espece, fontSize = 11.sp, color = couleurDiscrete())
            }
            TextButton(onClick = { viewModel.chargerFabrication(f.uuid) }) { Text(translate("multiration.charger"), fontSize = 12.sp) }
            IconButton(onClick = { aSupprimer = f.uuid }) {
                Icon(Icons.Default.Close, contentDescription = translate("multiration.supprimer"), tint = MaterialTheme.colors.error, modifier = Modifier.size(18.dp))
            }
        }
    }
    aSupprimer?.let { uuid ->
        AlertDialog(
                onDismissRequest = { aSupprimer = null },
                title = { Text(translate("fabrication.supprimerTitre")) },
                text = { Text(translate("fabrication.supprimerTexte", fabrications.firstOrNull { it.uuid == uuid }?.nom ?: "")) },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.supprimerFabrication(uuid)
                        aSupprimer = null
                    }) { Text(translate("multiration.supprimer"), color = MaterialTheme.colors.error) }
                },
                dismissButton = { TextButton(onClick = { aSupprimer = null }) { Text(translate("multiration.annuler")) } }
        )
    }
}
