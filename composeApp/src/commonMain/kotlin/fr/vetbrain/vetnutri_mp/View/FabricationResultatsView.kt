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
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Localization.pourcent
import fr.vetbrain.vetnutri_mp.Components.AdaptiveTabRow
import fr.vetbrain.vetnutri_mp.Components.ActionMenu
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.MenuActions
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AvisFabrication
import fr.vetbrain.vetnutri_mp.Data.ConformiteProfil
import fr.vetbrain.vetnutri_mp.Data.ModeFormule
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.ProfilThermique
import fr.vetbrain.vetnutri_mp.Data.ResultatFabrication
import fr.vetbrain.vetnutri_mp.Data.SeuilEvalue
import fr.vetbrain.vetnutri_mp.Data.TypeEtape
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.ExcelPlatform.isCsvFileOperationsSupported
import fr.vetbrain.vetnutri_mp.ExcelPlatform.saveCsvFileForExport
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.EtapeAtelier
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombreSignificatif
import kotlinx.coroutines.launch

/** Barre d'une grandeur : une seule teinte, la valeur est toujours écrite à côté. */
private val TeinteBarre = Color(0xFF257DE0)

/** Ce que dit le résultat, rangé par question : quoi mélanger, comment, est-ce équilibré, est-ce sûr, d'où vient le calcul. */
private val rubriques = listOf("formule", "fabrication", "nutriments", "securite", "publications")

@Composable
internal fun ResultatsFabrication(
        viewModel: FabricationAlimentViewModel,
        p: ParametresFabrication,
        problemes: Map<EtapeAtelier, List<String>>,
        onVersExploration: (AlimentEv) -> Unit,
        largeur: Dp
) {
    val resultat by viewModel.resultat.collectAsState()
    val profil by viewModel.profil.collectAsState()
    val parametresDuResultat by viewModel.parametresDuResultat.collectAsState()
    val enCours by viewModel.calculEnCours.collectAsState()
    var rubrique by remember { mutableStateOf(0) }
    val r = resultat
    val perime = r != null && parametresDuResultat != p
    val manques = problemes.filterValues { it.isNotEmpty() }
    val large = largeur >= AppSizes.breakpointWideScreen
    val compact = largeur < AppSizes.breakpointCompact

    if (r == null) {
        ColonneDefilante(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            when {
                manques.isNotEmpty() -> ManquesAtelier(viewModel, p, manques)
                enCours -> CalculEnCours()
                else -> Button(onClick = { viewModel.lancerCalcul() }) { Text(translate("fabrication.calculer")) }
            }
        }
        return
    }
    val entete: @Composable ColumnScope.() -> Unit = {
        if (perime) {
            if (manques.isNotEmpty()) ManquesAtelier(viewModel, p, manques)
            else Bandeau(translate("multiration.parametresModifies"), AmbreAvertissement, Icons.Default.Warning,
                    action = translate("multiration.recalculer") to { viewModel.lancerCalcul() }, actionActive = !enCours)
        }
        Verdict(viewModel, r, perime, compact, onVersExploration)
        AdaptiveTabRow(tabCount = rubriques.size, selectedTabIndex = rubrique, backgroundColor = MaterialTheme.colors.surface, minTabWidth = 104.dp) {
            rubriques.forEachIndexed { i, cle ->
                Tab(
                        selected = rubrique == i,
                        onClick = { rubrique = i },
                        selectedContentColor = VetNutriColors.Primary,
                        unselectedContentColor = couleurDiscrete(),
                        text = { Text(translate("fabrication.resultats.$cle"), fontSize = 14.sp, maxLines = 1, softWrap = false) }
                )
            }
        }
    }
    val contenu: @Composable () -> Unit = {
        when (rubriques[rubrique]) {
            "formule" -> DeuxColonnesOuUne(large, 0.58f, { OngletFormule(r) }, { PointsAVerifier(r) }, droiteDAbord = true)
            // Le procédé se lit sans attendre la formule : le diagramme et les courbes suivent la saisie
            "fabrication" -> DeuxColonnesOuUne(largeur >= 1200.dp, 0.5f,
                    { DiagrammeFabrication(p.procede, profil, r.takeIf { it.configuration.procede == p.procede }) },
                    { CourbesFabrication(viewModel, p, profil) })
            "nutriments" -> DeuxColonnesOuUne(large, 0.5f, { OngletConformite(r) }, {
                OngletPertes(viewModel, r)
                CarteConservation(r)
            })
            "securite" -> OngletBacteries(viewModel, p, profil, r)
            else -> OngletPublications(viewModel, p)
        }
    }
    // Sur un téléphone, l'en-tête défile avec le reste : il prendrait la moitié de l'écran
    if (compact) ColonneDefilante(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
        entete()
        key(rubrique) { contenu() }
    }
    else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        entete()
        key(rubrique) { ColonneDefilante(Modifier.weight(1f).padding(top = 10.dp)) { contenu() } }
    }
}

/** Deux colonnes dans une même page qui défile ; l'une sous l'autre faute de place ([droiteDAbord] : la droite en tête). */
@Composable
private fun DeuxColonnesOuUne(cote: Boolean, partGauche: Float, gauche: @Composable () -> Unit, droite: @Composable () -> Unit, droiteDAbord: Boolean = false) {
    if (cote) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(partGauche), verticalArrangement = Arrangement.spacedBy(10.dp)) { gauche() }
        Column(Modifier.weight(1f - partGauche), verticalArrangement = Arrangement.spacedBy(10.dp)) { droite() }
    }
    else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (droiteDAbord) droite()
        gauche()
        if (!droiteDAbord) droite()
    }
}

@Composable
private fun CalculEnCours() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 24.dp)) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = VetNutriColors.Primary)
        Spacer(Modifier.width(12.dp))
        Text(translate("fabrication.calculEnCours"), fontSize = 14.sp)
    }
}

/** Ce qui manque pour calculer, avec le chemin pour le compléter. */
@Composable
private fun ManquesAtelier(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, manques: Map<EtapeAtelier, List<String>>) {
    val revision by viewModel.revision.collectAsState()
    Panneau {
        TitreSection(translate("fabrication.manqueTitre"))
        manques.forEach { (etape, textes) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(translate("fabrication.atelier.${etape.name}"), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    textes.forEach { LigneEtat(Icons.Default.Warning, it, AmbreAvertissement) }
                }
                // La contamination de départ est une saisie du résultat : elle se corrige ici
                if (etape == EtapeAtelier.RESULTAT) ChampContamination(viewModel, p, revision)
                else OutlinedButton(onClick = { viewModel.allerA(etape) }) { Text(translate("fabrication.completer")) }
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

// --- Verdict et formule ------------------------------------------------------------------------------

/** L'essentiel en une ligne, puis ce qu'on fait du résultat. */
@Composable
private fun Verdict(viewModel: FabricationAlimentViewModel, r: ResultatFabrication, perime: Boolean, compact: Boolean, onVersExploration: (AlimentEv) -> Unit) {
    val scope = rememberCoroutineScope()
    val enregistre by viewModel.alimentEnregistre.collectAsState()
    val courante by viewModel.fabricationCourante.collectAsState()
    var enregistrement by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    // Le nom et les choix donnés à l'enregistrement servent aussi à l'export
    val options = remember(courante?.uuid) { OptionsFiche(courante?.nom ?: "") }
    val respectes = r.seuils.count { it.respecte }
    val complet = respectes == r.seuils.size

    FlowRow(mainAxisSpacing = 28.dp, crossAxisSpacing = 6.dp, modifier = Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (complet) Icons.Default.CheckCircle else Icons.Default.Warning, contentDescription = null, tint = if (complet) VertConforme else RougeSeuils, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                    if (complet) translate("fabrication.verdict.complet") else translate("fabrication.verdict.partiel", respectes.toString(), r.seuils.size.toString()),
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (complet) VertConforme else RougeSeuils
            )
        }
        Mesure(translate("fabrication.kpi.energie"), "${nombre(r.energie, 0)} kcal/100 g")
        Mesure(translate("fabrication.kpi.humidite"), pourcent(nombre(r.humidite, 1)))
        r.teneurs.firstOrNull { it.nutriment == NutrientMain.PROTEINE }?.let { Mesure(nomTraduitNutriment(NutrientMain.PROTEINE), pourcent(nombre(it.valeur, 1))) }
        r.coutKg?.let { Mesure(translate("fabrication.kpi.cout"), "${nombre(it, 2)} ${translate("fabrication.kpi.coutUnite")}") }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        Button(
                onClick = { enregistrement = true },
                enabled = !perime,
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(translate("fabrication.enregistrerAliment"))
        }
        if (!compact) OutlinedButton(onClick = { export = true }, enabled = !perime) { Text(translate("fabrication.exporterAliment")) }
        MenuActions(listOfNotNull(
                ActionMenu(translate("fabrication.exporterAliment"), Icons.Default.FileDownload, { export = true }, active = !perime).takeIf { compact },
                ActionMenu(translate("fabrication.exporter"), Icons.Default.TableChart,
                        { scope.launch { saveCsvFileForExport(viewModel.csvFabrication(), "fabrication-aliment.csv") } }).takeIf { isCsvFileOperationsSupported() },
                ActionMenu(translate("fabrication.reprendreFormule"), Icons.Default.PushPin, { viewModel.reprendreFormule() })
                        .takeIf { r.configuration.mode != ModeFormule.RECETTE_FIXE }
        ))
    }
    enregistre?.let { aliment ->
        Bandeau(translate("fabrication.message.alimentEnregistre", aliment.nom ?: ""), VertConforme, Icons.Default.CheckCircle,
                action = translate("fabrication.versExploration") to { onVersExploration(aliment) })
    }
    if (enregistrement) DialogueEnregistrerAliment(viewModel, r, options) { enregistrement = false }
    if (export) DialogueExporterAliment(viewModel, r, options) { export = false }
}

/** Une valeur du produit fini : libellé discret au-dessus, valeur dessous. */
@Composable
private fun Mesure(titre: String, valeur: String) = Column {
    Text(titre, fontSize = 11.sp, color = couleurDiscrete())
    Text(valeur, fontSize = 15.sp, fontWeight = FontWeight.Bold)
}

/** Avis du calcul et seuils manqués ; rien à montrer si tout va bien. */
@Composable
private fun PointsAVerifier(r: ResultatFabrication) {
    val manques = r.seuilsManques
    if (manques.isNotEmpty()) CarteResultat(translate("fabrication.manques.titre", manques.size.toString()), translate("fabrication.manques.aide")) {
        manques.forEach { LigneSeuil(it, r.configuration.references.size > 1) }
    }
    if (r.avis.isNotEmpty()) CarteResultat(translate("fabrication.avisTitre")) {
        r.avis.forEach { a ->
            LigneEtat(if (a.alerte) Icons.Default.Warning else Icons.Default.Info, translate("fabrication.avis.${a.cle}", *a.arguments.toTypedArray()),
                    if (a.alerte) AmbreAvertissement else VetNutriColors.PrimaryVariant)
        }
    }
}

@Composable
private fun OngletFormule(r: ResultatFabrication) {
    CarteResultat(translate("fabrication.formule.titre"), translate("fabrication.formule.aide", nombre(r.configuration.tailleLot, 1), nombre(r.masseMatieres, 1))) {
        val maximum = r.recette.maxOf { it.part }.coerceAtLeast(1e-9)
        val (utilisees, ecartees) = r.recette.sortedByDescending { it.part }.partition { it.part > 0.0 }
        utilisees.forEach { l ->
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(l.matiere.nom, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("${nombre(l.masse, 2)} kg", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(pourcent(nombre(l.part, 2)), fontSize = 14.sp, textAlign = TextAlign.End, modifier = Modifier.width(76.dp))
                }
                BarreGrandeur((l.part / maximum).toFloat())
                Text(
                        listOfNotNull(
                                translate("fabrication.entreA", "${l.matiere.etape + 1}. ${nomEtape(r.configuration.procede.etapes[l.matiere.etape])}"),
                                l.cout?.let { translate("fabrication.coutLigne", nombre(it, 2)) }
                        ).joinToString(", "),
                        fontSize = 12.sp, color = couleurDiscrete()
                )
            }
        }
        if (ecartees.isNotEmpty()) Text(translate("fabrication.nonUtilisees", ecartees.joinToString { it.matiere.nom }), fontSize = 12.sp, color = couleurDiscrete())
    }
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
internal fun BarreGrandeur(part: Float, couleur: Color = TeinteBarre, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).padding(vertical = 1.dp)) {
        if (part > 0f) Box(
                Modifier.fillMaxWidth(part.coerceIn(0.004f, 1f)).fillMaxHeight()
                        .background(couleur, RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp))
        )
    }
}

@Composable
private fun DialogueEnregistrerAliment(viewModel: FabricationAlimentViewModel, r: ResultatFabrication, options: OptionsFiche, onDismiss: () -> Unit) {
    DialogueAdaptatif(
            titre = translate("fabrication.enregistrerAlimentTitre"),
            onDismiss = onDismiss,
            boutons = {
                TextButton(onClick = onDismiss) { Text(translate("multiration.annuler")) }
                Button(
                        onClick = {
                            viewModel.enregistrerAliment(options.nom, options.avecPartielles, options.citer)
                            onDismiss()
                        },
                        enabled = options.nom.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
                ) { Text(translate("multiration.enregistrer")) }
            }
    ) {
        ChampNomAliment(options)
        Text(translate("fabrication.enregistrerAlimentAide"), fontSize = 12.sp)
        ChampsFiche(options, r)
    }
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
            if (e.pourcentage.isFinite()) Text(pourcent(nombre(e.pourcentage, 0)), fontSize = 11.sp, color = couleurDiscrete())
        }
    }
}
