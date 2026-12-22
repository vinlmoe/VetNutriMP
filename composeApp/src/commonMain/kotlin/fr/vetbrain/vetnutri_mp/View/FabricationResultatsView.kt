package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Components.AdaptiveTabRow
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.PuceFiltre
import fr.vetbrain.vetnutri_mp.Data.AvisFabrication
import fr.vetbrain.vetnutri_mp.Data.ConformiteProfil
import fr.vetbrain.vetnutri_mp.Data.ModeFormule
import fr.vetbrain.vetnutri_mp.Data.ProfilThermique
import fr.vetbrain.vetnutri_mp.Data.ResultatFabrication
import fr.vetbrain.vetnutri_mp.Data.RoleExploration
import fr.vetbrain.vetnutri_mp.Data.SeuilEvalue
import fr.vetbrain.vetnutri_mp.Data.TeneurProduit
import fr.vetbrain.vetnutri_mp.Data.TypeEtape
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.ExcelPlatform.isCsvFileOperationsSupported
import fr.vetbrain.vetnutri_mp.ExcelPlatform.saveCsvFileForExport
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import fr.vetbrain.vetnutri_mp.ViewModel.MultiRationViewModel
import kotlinx.coroutines.launch

/** Barre d'une grandeur : une seule teinte, la valeur est toujours écrite à côté. */
private val TeinteBarre = Color(0xFF257DE0)

@Composable
internal fun ResultatsFabrication(viewModel: FabricationAlimentViewModel, exploration: MultiRationViewModel, modifier: Modifier) {
    val resultat by viewModel.resultat.collectAsState()
    val profil by viewModel.profil.collectAsState()
    val p by viewModel.parametres.collectAsState()
    val parametresDuResultat by viewModel.parametresDuResultat.collectAsState()
    val enCours by viewModel.calculEnCours.collectAsState()
    val erreur by viewModel.erreur.collectAsState()
    val message by viewModel.message.collectAsState()
    var onglet by remember { mutableStateOf(0) }
    val onglets = listOf("formule", "diagramme", "temperatures", "pertes", "conformite", "publications")
    val r = resultat
    val perime = r != null && parametresDuResultat != p

    Column(modifier) {
        erreur?.let { Bandeau(it, MaterialTheme.colors.error, Icons.Default.Warning) { viewModel.effacerErreur() } }
        message?.let { Bandeau(it, VertConforme, Icons.Default.CheckCircle) { viewModel.effacerMessage() } }
        if (perime) {
            Bandeau(translate("multiration.parametresModifies"), AmbreAvertissement, Icons.Default.Warning,
                    action = translate("multiration.recalculer") to { viewModel.lancerCalcul() },
                    actionActive = !enCours && viewModel.problemes(p).isEmpty())
        }
        AdaptiveTabRow(tabCount = onglets.size, selectedTabIndex = onglet, backgroundColor = MaterialTheme.colors.surface, minTabWidth = 118.dp) {
            onglets.forEachIndexed { i, cle ->
                Tab(
                        selected = onglet == i,
                        onClick = { onglet = i },
                        selectedContentColor = VetNutriColors.Primary,
                        unselectedContentColor = couleurDiscrete(),
                        text = { Text(translate("fabrication.resultats.$cle"), fontSize = 13.sp, maxLines = 1, softWrap = false) }
                )
            }
        }
        Divider()
        key(onglet) {
            Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (onglets[onglet]) {
                    "formule" -> if (r == null) DemarrageFabrication() else OngletFormule(viewModel, exploration, r, perime)
                    // Le procédé se lit sans attendre la formule : le diagramme et les courbes suivent la saisie
                    "diagramme" -> DiagrammeFabrication(p.procede, profil, r.takeIf { it?.configuration?.procede == p.procede })
                    "temperatures" -> CourbesFabrication(viewModel, p, profil)
                    "pertes" -> if (r == null) SansResultat() else OngletPertes(r)
                    // Les sources ne dépendent que de la saisie
                    "publications" -> OngletPublications(viewModel, p)
                    else -> if (r == null) SansResultat() else OngletConformite(r)
                }
            }
        }
    }
}

@Composable
private fun SansResultat() {
    Text(translate("fabrication.sansResultat"), fontSize = 13.sp, color = couleurDiscrete(), modifier = Modifier.padding(16.dp))
}

@Composable
private fun DemarrageFabrication() {
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, bordure)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(translate("fabrication.vide.titre"), style = MaterialTheme.typography.h6)
            listOf("etape1", "etape2", "etape3", "etape4").forEachIndexed { i, cle ->
                Row(verticalAlignment = Alignment.Top) {
                    NumeroEtape(i + 1)
                    Spacer(Modifier.width(12.dp))
                    Text(translate("fabrication.vide.$cle"), fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
    }
}

/** Avis du calcul ou du procédé. */
@Composable
internal fun BandeauxAvis(avis: List<AvisFabrication>) {
    avis.forEach { a ->
        Bandeau(
                translate("fabrication.avis.${a.cle}", *a.arguments.toTypedArray()),
                if (a.alerte) AmbreAvertissement else VetNutriColors.PrimaryVariant,
                if (a.alerte) Icons.Default.Warning else Icons.Default.Info
        )
    }
}

/** Carte à titre des onglets de résultat. */
@Composable
internal fun CarteResultat(titre: String, aide: String? = null, contenu: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, bordure)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TitreSection(titre, aide)
            contenu()
        }
    }
}

// --- Formule -----------------------------------------------------------------------------------------

@Composable
private fun OngletFormule(viewModel: FabricationAlimentViewModel, exploration: MultiRationViewModel, r: ResultatFabrication, perime: Boolean) {
    val scope = rememberCoroutineScope()
    val enregistre by viewModel.alimentEnregistre.collectAsState()
    var dialogue by remember { mutableStateOf(false) }
    val respectes = r.seuils.count { it.respecte }

    FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 8.dp) {
        Indicateur(translate("fabrication.kpi.seuils"), "$respectes / ${r.seuils.size}", null,
                couleur = if (respectes == r.seuils.size) VertConforme else RougeSeuils)
        Indicateur(translate("fabrication.kpi.energie"), nombre(r.energie, 0), "kcal/100 g")
        Indicateur(translate("fabrication.kpi.humidite"), nombre(r.humidite, 1) + " %", null)
        r.teneurs.firstOrNull { it.nutriment == NutrientMain.PROTEINE }?.let {
            Indicateur(nomTraduitNutriment(NutrientMain.PROTEINE), nombre(it.valeur, 1) + " %", null)
        }
        r.coutKg?.let { Indicateur(translate("fabrication.kpi.cout"), nombre(it, 2), translate("fabrication.kpi.coutUnite")) }
        IndicateurSanitaire(r.configuration.procede.etapes.map { it.type }, r.profil)
    }
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        Button(
                onClick = { dialogue = true },
                enabled = !perime,
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(translate("fabrication.enregistrerAliment"), fontSize = 12.sp)
        }
        enregistre?.let { aliment ->
            OutlinedButton(onClick = {
                exploration.ajouterAliment(RoleExploration.ENERGIE, aliment)
                exploration.afficherFabrication(false)
            }) { Text(translate("fabrication.versExploration"), fontSize = 12.sp) }
        }
        if (r.configuration.mode != ModeFormule.RECETTE_FIXE) {
            OutlinedButton(onClick = { viewModel.reprendreFormule() }) { Text(translate("fabrication.reprendreFormule"), fontSize = 12.sp) }
        }
        if (isCsvFileOperationsSupported()) {
            TextButton(onClick = { scope.launch { saveCsvFileForExport(viewModel.csvFabrication(), "fabrication-aliment.csv") } }) {
                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(translate("fabrication.exporter"), fontSize = 12.sp)
            }
        }
    }
    BandeauxAvis(r.avis)

    CarteResultat(translate("fabrication.formule.titre"), translate("fabrication.formule.aide", nombre(r.configuration.tailleLot, 1), nombre(r.masseMatieres, 1))) {
        val maximum = r.recette.maxOf { it.part }.coerceAtLeast(1e-9)
        r.recette.sortedByDescending { it.part }.forEach { l ->
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(l.matiere.nom, fontSize = 13.sp, color = if (l.part > 0.0) Color.Unspecified else couleurDiscrete(), modifier = Modifier.weight(1f))
                    Text("${nombre(l.part, 2)} %", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                BarreGrandeur((l.part / maximum).toFloat())
                Text(
                        listOfNotNull(
                                "${nombre(l.masse, 2)} kg",
                                "${l.matiere.etape + 1}. ${nomEtape(r.configuration.procede.etapes[l.matiere.etape])}",
                                l.cout?.takeIf { l.part > 0.0 }?.let { translate("fabrication.coutLigne", nombre(it, 2)) }
                        ).joinToString(" · "),
                        fontSize = 11.sp, color = couleurDiscrete()
                )
            }
        }
    }
    val manques = r.seuilsManques
    if (manques.isNotEmpty()) {
        CarteResultat(translate("fabrication.manques.titre", manques.size.toString()), translate("fabrication.manques.aide")) {
            manques.forEach { LigneSeuil(it, r.configuration.references.size > 1) }
        }
    }
    if (dialogue) DialogueEnregistrerAliment(viewModel, r) { dialogue = false }
}

/** F0 d'une stérilisation, ou valeur pasteurisatrice d'une pasteurisation. */
@Composable
internal fun IndicateurSanitaire(types: List<TypeEtape>, profil: ProfilThermique) {
    if (TypeEtape.STERILISATION in types)
        Indicateur(translate("fabrication.kpi.f0"), nombre(profil.f0, 1) + " min", translate("fabrication.kpi.minimum", nombre(ProfilThermique.F0_MINIMAL, 0)),
                couleur = if (profil.f0 >= ProfilThermique.F0_MINIMAL) VertConforme else RougeSeuils)
    if (TypeEtape.PASTEURISATION in types)
        Indicateur(translate("fabrication.kpi.p70"), nombre(profil.p70, 0) + " min", translate("fabrication.kpi.minimum", nombre(ProfilThermique.P70_REPERE, 0)),
                couleur = if (profil.p70 >= ProfilThermique.P70_REPERE) VertConforme else RougeSeuils)
}

@Composable
private fun BarreGrandeur(part: Float, couleur: Color = TeinteBarre, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).padding(vertical = 1.dp)) {
        if (part > 0f) Box(
                Modifier.fillMaxWidth(part.coerceIn(0.004f, 1f)).fillMaxHeight()
                        .background(couleur, RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp))
        )
    }
}

@Composable
private fun DialogueEnregistrerAliment(viewModel: FabricationAlimentViewModel, r: ResultatFabrication, onDismiss: () -> Unit) {
    val courante by viewModel.fabricationCourante.collectAsState()
    var nom by remember { mutableStateOf(courante?.nom ?: "") }
    var avecPartielles by remember { mutableStateOf(true) }
    var citer by remember { mutableStateOf(true) }
    val partielles = r.teneurs.filter { it.partielle }
    AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(translate("fabrication.enregistrerAlimentTitre")) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = nom, onValueChange = { nom = it }, singleLine = true,
                            label = { Text(translate("fabrication.nomAliment"), fontSize = 11.sp) }, modifier = Modifier.fillMaxWidth())
                    Text(translate("fabrication.enregistrerAlimentAide"), fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { citer = !citer }) {
                        Checkbox(checked = citer, onCheckedChange = { citer = it }, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
                        Text(translate("fabrication.publications.citerFiche"), fontSize = 12.sp)
                    }
                    if (partielles.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { avecPartielles = !avecPartielles }) {
                            Checkbox(checked = avecPartielles, onCheckedChange = { avecPartielles = it },
                                    colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
                            Text(translate("fabrication.garderPartielles", partielles.size.toString()), fontSize = 12.sp)
                        }
                        Text(
                                partielles.sortedByDescending { it.partInconnue }.joinToString { "${nomNutriment(it.nutriment.label)} (${nombreSignificatif(it.partInconnue)} %)" },
                                fontSize = 11.sp, color = couleurDiscrete()
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.enregistrerAliment(nom, avecPartielles, citer)
                    onDismiss()
                }, enabled = nom.isNotBlank()) { Text(translate("multiration.enregistrer")) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(translate("multiration.annuler")) } }
    )
}

// --- Pertes --------------------------------------------------------------------------------------------

@Composable
private fun OngletPertes(r: ResultatFabrication) {
    var toutes by remember { mutableStateOf(false) }
    var ouvert by remember { mutableStateOf<String?>(null) }
    val detruits = r.teneurs.filter { it.retention < 1.0 - 1e-6 }.sortedBy { it.retention }
    val autres = r.teneurs.filter { it.retention >= 1.0 - 1e-6 }.sortedBy { nomNutriment(it.nutriment.label) }

    CarteResultat(translate("fabrication.pertesResultat.titre"), translate("fabrication.pertesResultat.aide")) {
        FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
            PuceFiltre(translate("fabrication.pertesResultat.detruits", detruits.size.toString()), !toutes, { toutes = false })
            PuceFiltre(translate("fabrication.pertesResultat.tous", r.teneurs.size.toString()), toutes, { toutes = true })
        }
        if (detruits.isEmpty() && !toutes) Text(translate("fabrication.pertesResultat.aucune"), fontSize = 12.sp, color = couleurDiscrete())
        (if (toutes) detruits + autres else detruits).forEach { t ->
            LigneTeneur(r, t, ouvert == t.nutriment.label) { ouvert = if (ouvert == t.nutriment.label) null else t.nutriment.label }
        }
    }
}

@Composable
private fun LigneTeneur(r: ResultatFabrication, t: TeneurProduit, ouverte: Boolean, onBasculer: () -> Unit) {
    val unite = t.nutriment.ue.displayName
    val detruit = t.retention < 1.0 - 1e-6
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).clickable(enabled = detruit, onClick = onBasculer).padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(nomNutriment(t.nutriment.label), fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (detruit) {
                Text(translate("fabrication.conserve", nombre(t.retention * 100.0, 0)), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Icon(if (ouverte) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
        if (detruit) BarreGrandeur(t.retention.toFloat())
        Text(
                (if (detruit) translate("fabrication.avantApres", nombreSignificatif(t.sansPerte), nombreSignificatif(t.valeur), unite)
                else translate("fabrication.pour100g", nombreSignificatif(t.valeur), unite)) +
                        (if (r.energie > 0.0) " · " + translate("fabrication.pour1000kcal", nombreSignificatif(t.valeur / r.energie * 1000.0), unite) else ""),
                fontSize = 11.sp, color = couleurDiscrete()
        )
        if (t.partielle) Text(translate("fabrication.partInconnue", nombreSignificatif(t.partInconnue)), fontSize = 11.sp, color = AmbreAvertissement)
        if (ouverte) {
            Column(Modifier.padding(start = 12.dp, top = 4.dp)) {
                t.pertesParEtape.forEachIndexed { i, perte ->
                    if (perte >= 0.05) Row {
                        Text("${i + 1}. ${nomEtape(r.configuration.procede.etapes[i])}", fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("−${nombre(perte, 1)} %", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

/** Trois chiffres significatifs, sans notation scientifique. */
internal fun nombreSignificatif(v: Double): String {
    val a = kotlin.math.abs(v)
    return nombre(v, when {
        a >= 100.0 -> 0
        a >= 10.0 -> 1
        a >= 1.0 -> 2
        a >= 0.1 -> 3
        a >= 0.01 -> 4
        else -> 6
    })
}

// --- Conformité -------------------------------------------------------------------------------------------

@Composable
private fun OngletConformite(r: ResultatFabrication) {
    var choisie by remember(r) { mutableStateOf<ConformiteProfil?>(null) }
    r.configuration.references.forEach { ref ->
        val lignes = r.conformites.filter { it.reference.uuid == ref.uuid }
        val conformes = lignes.count { it.manques.isEmpty() && it.nonRenseignes.isEmpty() }
        CarteResultat(ref.nom, translate("fabrication.conformite.aide", conformes.toString(), lignes.size.toString())) {
            GrilleConformite(lignes, choisie) { choisie = if (choisie == it) null else it }
            choisie?.takeIf { it.reference.uuid == ref.uuid }?.let { DetailProfil(it) }
        }
    }
    CarteResultat(translate("fabrication.conformite.seuils"), translate("fabrication.conformite.seuilsAide")) {
        r.seuils.sortedWith(compareBy({ it.respecte }, { nomTraduitNutriment(it.seuil.nutriment) })).forEach {
            LigneSeuil(it, r.configuration.references.size > 1)
        }
    }
}

@Composable
private fun GrilleConformite(lignes: List<ConformiteProfil>, choisie: ConformiteProfil?, onChoix: (ConformiteProfil) -> Unit) {
    val poids = lignes.map { it.poids }.distinct().sorted()
    val ks = lignes.map { it.k }.distinct().sorted()
    val parCase = lignes.associateBy { it.poids to it.k }
    val largeur: Dp = 52.dp
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(translate("fabrication.conformite.axes"), fontSize = 11.sp, color = couleurDiscrete(), modifier = Modifier.width(64.dp))
            poids.forEach { Text(nombre(it, 2), fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.width(largeur)) }
        }
        ks.forEach { k ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(nombre(k, 2), fontSize = 11.sp, modifier = Modifier.width(64.dp))
                poids.forEach { w ->
                    val c = parCase[w to k]
                    val total = c?.let { it.manques.size + it.nonRenseignes.size } ?: 0
                    val couleur = when {
                        c == null -> GrisNonEvaluable
                        c.manques.isNotEmpty() -> RougeSeuils
                        c.nonRenseignes.isNotEmpty() -> AmbreAvertissement
                        else -> VertConforme
                    }
                    Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.width(largeur).height(40.dp).padding(1.dp)
                                    .background(couleur, RoundedCornerShape(3.dp))
                                    .border(if (c != null && c == choisie) 2.dp else 0.dp, if (c != null && c == choisie) Color.Black else Color.Transparent, RoundedCornerShape(3.dp))
                                    .clickable(enabled = c != null) { c?.let(onChoix) }
                    ) {
                        // Le nombre (ou la coche) porte l'information, pas la couleur seule
                        Text(if (total == 0) "✓" else total.toString(), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    Aide(translate("fabrication.conformite.legende"))
}

@Composable
private fun DetailProfil(c: ConformiteProfil) {
    Column(Modifier.fillMaxWidth().background(VetNutriColors.Primary.copy(alpha = 0.05f), RoundedCornerShape(6.dp)).padding(10.dp)) {
        Text(translate("fabrication.conformite.profil", nombre(c.poids, 2), nombre(c.k, 2), nombre(c.quantite, 0)), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        if (c.manques.isEmpty() && c.nonRenseignes.isEmpty()) LigneEtat(Icons.Default.CheckCircle, translate("fabrication.conformite.toutRespecte"), VertConforme)
        c.manques.forEach { LigneEtat(Icons.Default.Warning, it, RougeSeuils) }
        c.nonRenseignes.forEach { LigneEtat(Icons.Default.Warning, translate("fabrication.conformite.nonRenseigne", it), AmbreAvertissement) }
    }
}

@Composable
private fun LigneSeuil(e: SeuilEvalue, avecReference: Boolean) {
    val s = e.seuil
    val unite = if (s.ratio) "" else " " + s.nutriment.ue.displayName + "/1000 kcal"
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
                if (e.respecte) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = translate(if (e.respecte) "fabrication.conformite.respecte" else "fabrication.conformite.manque"),
                tint = if (e.respecte) VertConforme else RougeSeuils,
                modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text("${nomTraduitNutriment(s.nutriment)} · ${translate("multiration.niveau.${s.niveau.name}")}", fontSize = 13.sp)
            Text(
                    listOfNotNull(
                            translate(if (s.minimum) "fabrication.auMoins" else "fabrication.auPlus", nombreSignificatif(s.valeur) + unite),
                            if (avecReference) s.reference.nom else null,
                            if (e.partiel) translate("fabrication.partielle") else null
                    ).joinToString(" · "),
                    fontSize = 11.sp, color = couleurDiscrete(), maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(nombreSignificatif(e.valeur), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            if (e.pourcentage.isFinite()) Text("${nombre(e.pourcentage, 0)} %", fontSize = 11.sp, color = couleurDiscrete())
        }
    }
}
