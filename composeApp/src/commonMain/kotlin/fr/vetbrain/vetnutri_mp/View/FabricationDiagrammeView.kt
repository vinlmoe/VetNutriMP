package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.PuceFiltre
import fr.vetbrain.vetnutri_mp.Data.BilanMatiere
import fr.vetbrain.vetnutri_mp.Data.EtapeFabrication
import fr.vetbrain.vetnutri_mp.Data.MesureTemperature
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.ProcedeFabrication
import fr.vetbrain.vetnutri_mp.Data.ProfilThermique
import fr.vetbrain.vetnutri_mp.Data.ResultatFabrication
import fr.vetbrain.vetnutri_mp.Data.TypeEtape
import fr.vetbrain.vetnutri_mp.Data.temperatureApresFiliere
import fr.vetbrain.vetnutri_mp.Data.comparerMesures
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

// --- Diagramme de fabrication ----------------------------------------------------------------------------

private val TeinteFleche = Color(0xFF7A8A8A)

/** Chaleur du produit : une seule teinte, du clair (froid) au soutenu (stérilisation). */
internal fun teinteChaleur(temperature: Double): Color {
    val part = ((temperature - 20.0) / 110.0).coerceIn(0.0, 1.0).toFloat()
    val clair = Color(0xFFFBE3D6)
    val fort = Color(0xFFC4490E)
    return Color(
            clair.red + (fort.red - clair.red) * part,
            clair.green + (fort.green - clair.green) * part,
            clair.blue + (fort.blue - clair.blue) * part
    )
}

/**
 * Diagramme de fabrication : une étape par cadre, de haut en bas ; à gauche ce qui entre, à droite
 * l'eau ajoutée ou évaporée, entre deux cadres la masse et l'humidité. Sans formule calculée
 * ([resultat] null), seules les températures et les durées sont connues.
 */
@Composable
internal fun DiagrammeFabrication(procede: ProcedeFabrication, profil: ProfilThermique?, resultat: ResultatFabrication?) {
    if (profil == null) {
        Text(translate("fabrication.erreur.etapeInvalide"), fontSize = 13.sp, color = MaterialTheme.colors.error, modifier = Modifier.padding(16.dp))
        return
    }
    Text(
            if (resultat == null) translate("fabrication.diagramme.sansFormule")
            else translate("fabrication.diagramme.aide", nombre(resultat.configuration.tailleLot, 1)),
            fontSize = 12.sp, color = couleurDiscrete()
    )
    if (resultat != null) {
        val fournie = resultat.chaleur.filterNotNull().sumOf { it.total.coerceAtLeast(0.0) }
        if (fournie > 0.0) Text(translate("fabrication.diagramme.chaleurTotale", nombre(resultat.parTonne(fournie), 0)), fontSize = 12.sp, color = couleurDiscrete())
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val etroit = maxWidth < AppSizes.breakpointCompact
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            procede.etapes.forEachIndexed { i, e ->
                val bilan = resultat?.bilan?.getOrNull(i)
                if (i > 0) FlecheVersLeBas(resultat?.bilan?.getOrNull(i - 1)?.let {
                    translate("fabrication.diagramme.flux", nombre(it.masse, 1), nombre(it.humidite, 1))
                })
                if (etroit) {
                    if (bilan != null && bilan.entrees.isNotEmpty()) {
                        Entrees(bilan, Modifier.fillMaxWidth(), TextAlign.Center)
                        FlecheVersLeBas(null)
                    }
                    CadreEtape(e, i, profil, resultat, Modifier.fillMaxWidth())
                    if (bilan != null) Eau(bilan, Modifier.fillMaxWidth().padding(top = 4.dp), TextAlign.Center)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            if (bilan != null && bilan.entrees.isNotEmpty()) {
                                Entrees(bilan, Modifier.weight(1f), TextAlign.End)
                                FlecheVersLaDroite()
                            }
                        }
                        CadreEtape(e, i, profil, resultat, Modifier.width(320.dp))
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            if (bilan != null && (bilan.eauAjoutee > 1e-6 || bilan.eauRetiree > 1e-6)) {
                                FlecheVersLaDroite(versLaGauche = bilan.eauAjoutee > 1e-6)
                                Eau(bilan, Modifier.weight(1f), TextAlign.Start)
                            }
                        }
                    }
                }
            }
            FlecheVersLeBas(null)
            Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.background(VetNutriColors.Primary, RoundedCornerShape(22.dp)).padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                val fin = resultat?.bilan?.lastOrNull()
                Text(
                        translate("fabrication.diagramme.produit") +
                                (fin?.let { " · " + translate("fabrication.diagramme.flux", nombre(it.masse, 1), nombre(it.humidite, 1)) } ?: ""),
                        color = VetNutriColors.OnPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun CadreEtape(e: EtapeFabrication, i: Int, profil: ProfilThermique, resultat: ResultatFabrication?, modifier: Modifier) {
    val maximum = profil.temperatureMax(i)
    val critique = e.type == TypeEtape.STERILISATION || e.type == TypeEtape.PASTEURISATION
    val forme = RoundedCornerShape(8.dp)
    Row(modifier.height(IntrinsicSize.Min).background(MaterialTheme.colors.surface, forme).border(1.dp, if (critique) AmbreAvertissement else TeinteFleche, forme)) {
        Box(Modifier.width(8.dp).fillMaxHeight().background(teinteChaleur(maximum), RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp)))
        Column(Modifier.weight(1f).padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NumeroEtape(i + 1)
                Spacer(Modifier.width(8.dp))
                Text(nomEtape(e), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            }
            Text(translate("fabrication.diagramme.milieu", nombre(e.consigne, 1), nombre(e.dureeTotale, 1)), fontSize = 12.sp)
            Text(translate("fabrication.diagramme.produitT", nombre(maximum, 0), nombre(profil.temperatureSortie(i), 0)), fontSize = 12.sp)
            resultat?.let { temperatureApresFiliere(profil, it.bilan, i) }?.takeIf { it < profil.temperatureSortie(i) - 1.0 }?.let {
                Text(translate("fabrication.diagramme.detente", nombre(it, 0)), fontSize = 12.sp)
            }
            resultat?.chaleur?.getOrNull(i)?.let { c ->
                val parTonne = resultat.parTonne(c.total)
                if (abs(parTonne) >= 0.5) Text(translate(if (parTonne > 0.0) "fabrication.diagramme.chaleurFournie" else "fabrication.diagramme.chaleurRetiree", nombre(abs(parTonne), 0)), fontSize = 12.sp)
            }
            // Perte la plus forte de l'étape, tous nutriments
            resultat?.teneurs?.maxByOrNull { it.pertesParEtape.getOrElse(i) { 0.0 } }?.let { t ->
                val perte = t.pertesParEtape.getOrElse(i) { 0.0 }
                if (perte >= 1.0) Text(translate("fabrication.diagramme.perte", nomNutriment(t.nutriment.label), nombre(perte, 0)), fontSize = 11.sp, color = couleurDiscrete())
            }
            if (critique) {
                val sterilisation = e.type == TypeEtape.STERILISATION
                val effet = if (sterilisation) profil.tempsEquivalents(ProfilThermique.TREF_F0, ProfilThermique.Z_F0)[i]
                else profil.tempsEquivalents(ProfilThermique.TREF_P70, ProfilThermique.Z_P70)[i]
                LigneEtat(Icons.Default.Warning, translate(if (sterilisation) "fabrication.diagramme.critiqueF0" else "fabrication.diagramme.critiqueP70", nombre(effet, 1)), AmbreAvertissement)
            }
        }
    }
}

@Composable
private fun Entrees(bilan: BilanMatiere, modifier: Modifier, alignement: TextAlign) {
    Column(modifier) {
        bilan.entrees.sortedByDescending { it.masse }.forEach {
            Text("${it.nom} · ${nombre(it.masse, 2)} kg", fontSize = 12.sp, textAlign = alignement, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Eau(bilan: BilanMatiere, modifier: Modifier, alignement: TextAlign) {
    val texte = when {
        bilan.eauAjoutee > 1e-6 -> translate("fabrication.diagramme.eauAjoutee", nombre(bilan.eauAjoutee, 1))
        bilan.eauRetiree > 1e-6 -> translate("fabrication.diagramme.eauEvaporee", nombre(bilan.eauRetiree, 1))
        else -> return
    }
    Text(texte, fontSize = 12.sp, textAlign = alignement, modifier = modifier)
}

@Composable
private fun FlecheVersLeBas(texte: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Texte à droite du trait : un vide de même largeur le garde centré
        Spacer(Modifier.width(if (texte == null) 0.dp else 170.dp))
        Canvas(Modifier.width(16.dp).height(30.dp)) {
            val x = size.width / 2
            val pointe = 6.dp.toPx()
            drawLine(TeinteFleche, Offset(x, 0f), Offset(x, size.height - pointe), 2.dp.toPx())
            drawPath(Path().apply {
                moveTo(x, size.height)
                lineTo(x - pointe * 0.8f, size.height - pointe)
                lineTo(x + pointe * 0.8f, size.height - pointe)
                close()
            }, TeinteFleche)
        }
        if (texte != null) Text(texte, fontSize = 11.sp, color = couleurDiscrete(), modifier = Modifier.width(170.dp).padding(start = 4.dp))
    }
}

@Composable
private fun FlecheVersLaDroite(versLaGauche: Boolean = false) {
    Canvas(Modifier.padding(horizontal = 4.dp).width(30.dp).height(16.dp)) {
        val y = size.height / 2
        val pointe = 6.dp.toPx()
        val fin = if (versLaGauche) 0f else size.width
        val base = if (versLaGauche) pointe else size.width - pointe
        drawLine(TeinteFleche, Offset(if (versLaGauche) size.width else 0f, y), Offset(base, y), 2.dp.toPx())
        drawPath(Path().apply {
            moveTo(fin, y)
            lineTo(base, y - pointe * 0.8f)
            lineTo(base, y + pointe * 0.8f)
            close()
        }, TeinteFleche)
    }
}

// --- Courbes de température ---------------------------------------------------------------------------------

/** Teintes dans l'ordre fixe d'une palette vérifiée pour les daltoniens ; huit courbes au plus. */
private val teintesCourbes = listOf(
        Color(0xFF257DE0), Color(0xFFF47230), Color(0xFF00B894), Color(0xFFF2A600),
        Color(0xFFEE7FAC), Color(0xFF008A17), Color(0xFF6A4CE2), Color(0xFFEC4647)
)

private class CourbeTemps(val nom: String, val valeurs: DoubleArray, val couleur: Color, val pointilles: Boolean = false)

/** Relevés faits dans l'atelier : des points, jamais une courbe. */
private class PointsMesures(val nom: String, val mesures: List<MesureTemperature>)

private class RepereHorizontal(val valeur: Double, val nom: String)

@Composable
internal fun CourbesFabrication(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, profil: ProfilThermique?) {
    if (profil == null) {
        Text(translate("fabrication.erreur.etapeInvalide"), fontSize = 13.sp, color = MaterialTheme.colors.error, modifier = Modifier.padding(16.dp))
        return
    }
    val types = profil.etapes.map { it.type }
    // Une extrusion dure une minute sur une heure de procédé : à l'échelle du temps elle ne se verrait pas
    var tempsReel by remember(profil.etapes.size) { mutableStateOf(profil.etapes.none { it.dureeTotale < 0.03 * profil.dureeTotale }) }
    // Instant montré, commun aux trois graphiques
    var curseur by remember(profil) { mutableStateOf<Int?>(null) }

    FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 8.dp) {
        IndicateurSanitaire(types, profil)
        Indicateur(translate("fabrication.kpi.tMax"), nombre(profil.points.maxOf { it.produit }, 0) + " °C", null)
        Indicateur(translate("fabrication.kpi.duree"), duree(profil.dureeTotale), null)
    }
    BandeauxAvis(viewModel.avisProcede(p, profil))
    if (TypeEtape.STERILISATION in types || TypeEtape.PASTEURISATION in types) Aide(translate("fabrication.validationSanitaire"))
    FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
        PuceFiltre(translate("fabrication.courbes.etapesEgales"), !tempsReel, { tempsReel = false })
        PuceFiltre(translate("fabrication.courbes.tempsReel"), tempsReel, { tempsReel = true })
    }

    val comparaison = remember(p.procede, profil) { comparerMesures(p.procede, profil) }
    CarteResultat(translate("fabrication.courbes.temperature"), translate("fabrication.courbes.temperatureAide")) {
        GrapheTemps(profil, listOf(
                CourbeTemps(translate("fabrication.courbes.produit"), DoubleArray(profil.points.size) { profil.points[it].produit }, teintesCourbes[0]),
                CourbeTemps(translate("fabrication.courbes.milieu"), DoubleArray(profil.points.size) { profil.points[it].milieu }, teintesCourbes[1], pointilles = true)
        ), "°C", tempsReel, curseur, { curseur = it }, mesures = comparaison?.let { PointsMesures(translate("fabrication.courbes.mesures"), it.mesures) })
        comparaison?.let { Text(resumeComparaison(it), fontSize = 12.sp) }
    }

    // Pertes : une teinte par nutriment, gardée tant qu'il est affiché
    val actives = p.cinetiques.filter { it.agit }
    val teintes = remember {
        mutableStateMapOf<String, Int>().apply {
            listOf(NutrientVitam.VITB1, NutrientVitam.VITA, NutrientVitam.VITB9, NutrientVitam.VITE).forEachIndexed { i, n -> put(n.label, i) }
        }
    }
    CarteResultat(translate("fabrication.courbes.retention"), translate("fabrication.courbes.retentionAide")) {
        FlowRow(mainAxisSpacing = 6.dp, crossAxisSpacing = 6.dp) {
            actives.forEach { c ->
                val affichee = c.nutriment in teintes
                PuceFiltre(nomNutriment(c.nutriment), affichee, {
                    if (affichee) teintes.remove(c.nutriment)
                    else teintesCourbes.indices.firstOrNull { it !in teintes.values }?.let { teintes[c.nutriment] = it }
                })
            }
        }
        val courbes = remember(profil, actives, teintes.toMap()) {
            actives.filter { it.nutriment in teintes }.map { c ->
                val valeurs = c.courbeRetention(profil)
                CourbeTemps(nomNutriment(c.nutriment), DoubleArray(valeurs.size) { valeurs[it] * 100.0 }, teintesCourbes[teintes.getValue(c.nutriment)])
            }
        }
        if (courbes.isEmpty()) Text(translate("fabrication.courbes.aucuneRetention"), fontSize = 12.sp, color = couleurDiscrete())
        else GrapheTemps(profil, courbes, "%", tempsReel, curseur, { curseur = it }, minimum = 0.0, maximum = 100.0)
    }

    val sterilisation = TypeEtape.STERILISATION in types
    if (sterilisation || TypeEtape.PASTEURISATION in types) {
        val nom = translate(if (sterilisation) "fabrication.kpi.f0" else "fabrication.kpi.p70")
        val seuil = if (sterilisation) ProfilThermique.F0_MINIMAL else ProfilThermique.P70_REPERE
        CarteResultat(translate("fabrication.courbes.cumul", nom), translate(if (sterilisation) "fabrication.courbes.f0Aide" else "fabrication.courbes.p70Aide")) {
            val cumul = remember(profil) {
                if (sterilisation) profil.cumulEquivalent(ProfilThermique.TREF_F0, ProfilThermique.Z_F0)
                else profil.cumulEquivalent(ProfilThermique.TREF_P70, ProfilThermique.Z_P70)
            }
            GrapheTemps(profil, listOf(CourbeTemps(nom, cumul, teintesCourbes[0])), "min", tempsReel, curseur, { curseur = it }, minimum = 0.0,
                    repere = RepereHorizontal(seuil, translate("fabrication.courbes.repere", nombre(seuil, 0))))
        }
    }
    TableauEtapes(profil)
}

/** Les chiffres des courbes, étape par étape. */
@Composable
private fun TableauEtapes(profil: ProfilThermique) {
    // Une extrusion ou un séchage n'a pas de valeur pasteurisatrice utile : la colonne ne vaut que
    // pour une étape faite pour assainir
    val sterilisation = profil.etapes.any { it.type == TypeEtape.STERILISATION }
    val effets = when {
        sterilisation -> profil.tempsEquivalents(ProfilThermique.TREF_F0, ProfilThermique.Z_F0)
        profil.etapes.any { it.type == TypeEtape.PASTEURISATION } -> profil.tempsEquivalents(ProfilThermique.TREF_P70, ProfilThermique.Z_P70)
        else -> null
    }
    CarteResultat(translate("fabrication.tableau.titre")) {
        @Composable
        fun Ligne(cellules: List<String>, entete: Boolean) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                cellules.forEachIndexed { i, t ->
                    Text(t, fontSize = if (entete) 11.sp else 12.sp, color = if (entete) couleurDiscrete() else Color.Unspecified,
                            textAlign = if (i == 0) TextAlign.Start else TextAlign.End, modifier = Modifier.weight(if (i == 0) 2f else 1f))
                }
            }
        }
        Ligne(listOf("etape", "duree", "tMax", "tSortie").map { translate("fabrication.tableau.$it") } +
                listOfNotNull(effets?.let { if (sterilisation) "F0 (min)" else "P70 (min)" }), entete = true)
        Divider()
        profil.etapes.forEachIndexed { i, e ->
            Ligne(listOfNotNull("${i + 1}. ${nomEtape(e)}", duree(e.dureeTotale), nombre(profil.temperatureMax(i), 0) + " °C",
                    nombre(profil.temperatureSortie(i), 0) + " °C",
                    effets?.let { if (it[i] < 0.005) "0" else nombre(it[i], if (it[i] < 100.0) 2 else 0) }), entete = false)
        }
    }
}

private fun duree(minutes: Double): String =
        if (minutes < 60.0) "${nombre(minutes, 1)} min"
        else {
            val total = kotlin.math.round(minutes).toLong()
            "${total / 60} h ${(total % 60).toString().padStart(2, '0')}"
        }

/** Pas « rond » d'une échelle d'environ cinq graduations. */
private fun pasEchelle(etendue: Double): Double {
    val brut = etendue / 5.0
    val puissance = 10.0.pow(floor(log10(brut)))
    return puissance * listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * puissance >= brut * 0.999 }
}

/**
 * Courbes en fonction du temps, bande par étape. Le survol (ou un appui) montre les valeurs de
 * l'instant pointé dans la ligne de lecture au-dessus du graphique.
 */
@Composable
private fun GrapheTemps(
        profil: ProfilThermique,
        courbes: List<CourbeTemps>,
        unite: String,
        tempsReel: Boolean,
        curseur: Int?,
        onCurseur: (Int?) -> Unit,
        minimum: Double? = null,
        maximum: Double? = null,
        repere: RepereHorizontal? = null,
        mesures: PointsMesures? = null
) {
    val mesureur = rememberTextMeasurer()
    val points = profil.points
    val etapes = profil.etapes
    // Abscisse de chaque point, de 0 à 1
    val abscisses = remember(profil, tempsReel) {
        FloatArray(points.size) { i ->
            val pt = points[i]
            if (tempsReel) (pt.temps / profil.dureeTotale).toFloat()
            else ((pt.etape + ((pt.temps - profil.bornes[pt.etape]) / etapes[pt.etape].dureeTotale)) / etapes.size).toFloat()
        }
    }
    fun abscisse(temps: Double): Float {
        if (tempsReel) return (temps / profil.dureeTotale).toFloat()
        val i = etapes.indices.last { profil.bornes[it] <= temps }
        return ((i + (temps - profil.bornes[i]) / etapes[i].dureeTotale) / etapes.size).toFloat()
    }
    val limites = remember(courbes, minimum, maximum, repere?.valeur, mesures?.mesures) {
        val valeurs = courbes.flatMap { listOf(it.valeurs.min(), it.valeurs.max()) } + listOfNotNull(repere?.valeur) + mesures?.mesures.orEmpty().map { it.temperature }
        val bas = minimum ?: valeurs.min()
        val haut = maximum ?: valeurs.max()
        val pas = pasEchelle((haut - bas).coerceAtLeast(1e-6))
        Triple(minimum ?: (floor(bas / pas) * pas), maximum ?: (ceil(haut / pas) * pas), pas)
    }
    val (yMin, yMax, pas) = limites
    val lecture = curseur?.takeIf { it in points.indices }

    // Légende et lecture : le texte garde la couleur du texte, la pastille porte la teinte
    FlowRow(mainAxisSpacing = 14.dp, crossAxisSpacing = 4.dp) {
        courbes.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.width(18.dp).height(10.dp)) {
                    drawLine(c.couleur, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 3.dp.toPx(),
                            pathEffect = if (c.pointilles) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())) else null)
                }
                Spacer(Modifier.width(5.dp))
                Text(c.nom + if (lecture == null) "" else " : ${nombre(c.valeurs[lecture], 1)} $unite", fontSize = 12.sp)
            }
        }
        if (mesures != null) Row(verticalAlignment = Alignment.CenterVertically) {
            val trait = MaterialTheme.colors.onSurface
            Canvas(Modifier.width(18.dp).height(10.dp)) { drawCircle(trait, 4.dp.toPx(), style = Stroke(1.5.dp.toPx())) }
            Spacer(Modifier.width(5.dp))
            Text(mesures.nom, fontSize = 12.sp)
        }
    }
    Text(
            if (lecture == null) translate("fabrication.courbes.survol")
            else "${points[lecture].etape + 1}. ${nomEtape(etapes[points[lecture].etape])} · ${duree(points[lecture].temps)}",
            fontSize = 11.sp, color = couleurDiscrete()
    )

    val encre = MaterialTheme.colors.onSurface
    val discret = couleurDiscrete()
    val fond = MaterialTheme.colors.surface
    val marges = remember { floatArrayOf(44f, 22f, 10f, 24f) } // gauche, haut, droite, bas (dp)
    Canvas(
            Modifier.fillMaxWidth().height(260.dp).pointerInput(profil, tempsReel) {
                fun viser(x: Float) {
                    val gauche = marges[0].dp.toPx()
                    val largeur = size.width - gauche - marges[2].dp.toPx()
                    if (largeur <= 0f) return
                    val part = ((x - gauche) / largeur).coerceIn(0f, 1f)
                    onCurseur(abscisses.indices.minByOrNull { abs(abscisses[it] - part) })
                }
                awaitEachGesture {
                    // Le glissement vertical n'est pas capté : la page continue de défiler au doigt
                    val evenement = awaitPointerEvent()
                    when (evenement.type) {
                        PointerEventType.Exit -> onCurseur(null)
                        PointerEventType.Move, PointerEventType.Enter, PointerEventType.Press -> evenement.changes.firstOrNull()?.let { viser(it.position.x) }
                        else -> Unit
                    }
                }
            }
    ) {
        val gauche = marges[0].dp.toPx()
        val haut = marges[1].dp.toPx()
        val largeur = size.width - gauche - marges[2].dp.toPx()
        val hauteur = size.height - haut - marges[3].dp.toPx()
        if (largeur <= 0f || hauteur <= 0f) return@Canvas
        val bas = haut + hauteur
        fun x(part: Float) = gauche + part * largeur
        fun y(v: Double) = bas - ((v - yMin) / (yMax - yMin) * hauteur).toFloat()
        val style = TextStyle(fontSize = 10.sp, color = discret)

        // Bandes et numéros d'étapes
        var derniereBorne = Float.NEGATIVE_INFINITY
        etapes.forEachIndexed { i, _ ->
            val a = x(if (tempsReel) (profil.bornes[i] / profil.dureeTotale).toFloat() else i.toFloat() / etapes.size)
            val b = x(if (tempsReel) (profil.bornes[i + 1] / profil.dureeTotale).toFloat() else (i + 1f) / etapes.size)
            if (i % 2 == 1) drawRect(encre.copy(alpha = 0.04f), Offset(a, haut), Size(b - a, hauteur))
            val numero = mesureur.measure((i + 1).toString(), TextStyle(fontSize = 11.sp, color = encre, fontWeight = FontWeight.Bold))
            if (b - a >= numero.size.width) drawText(numero, topLeft = Offset((a + b - numero.size.width) / 2, 2.dp.toPx()))
            // Instant de chaque limite d'étape, s'il y a la place
            val borne = mesureur.measure(duree(profil.bornes[i]), style)
            if (a - derniereBorne >= 0f && a + borne.size.width <= size.width) {
                drawText(borne, topLeft = Offset(a, bas + 5.dp.toPx()))
                derniereBorne = a + borne.size.width + 6.dp.toPx()
            }
        }
        // Graduations
        var v = ceil(yMin / pas - 1e-9) * pas
        while (v <= yMax + pas * 1e-6) {
            drawLine(encre.copy(alpha = 0.12f), Offset(gauche, y(v)), Offset(gauche + largeur, y(v)), 1f)
            val texte = mesureur.measure(nombre(v, 2), style)
            drawText(texte, topLeft = Offset(gauche - texte.size.width - 5.dp.toPx(), y(v) - texte.size.height / 2))
            v += pas
        }
        drawText(mesureur.measure(unite, style), topLeft = Offset(2.dp.toPx(), 2.dp.toPx()))
        repere?.takeIf { it.valeur in yMin..yMax }?.let {
            drawLine(encre.copy(alpha = 0.7f), Offset(gauche, y(it.valeur)), Offset(gauche + largeur, y(it.valeur)), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
            val texte = mesureur.measure(it.nom, TextStyle(fontSize = 10.sp, color = encre, background = fond))
            drawText(texte, topLeft = Offset(gauche + 4.dp.toPx(), y(it.valeur) - texte.size.height - 1.dp.toPx()))
        }
        clipRect(gauche, haut - 2.dp.toPx(), gauche + largeur + 2.dp.toPx(), bas + 2.dp.toPx()) {
            courbes.forEach { c ->
                val trace = Path()
                points.indices.forEach { i ->
                    val px = x(abscisses[i])
                    val py = y(c.valeurs[i])
                    if (i == 0) trace.moveTo(px, py) else trace.lineTo(px, py)
                }
                drawPath(trace, c.couleur, style = Stroke(
                        2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round,
                        pathEffect = if (c.pointilles) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())) else null
                ))
            }
            mesures?.mesures?.forEach { m ->
                val centre = Offset(x(abscisse(m.temps)), y(m.temperature))
                drawCircle(fond, 4.dp.toPx(), centre)
                drawCircle(encre, 4.dp.toPx(), centre, style = Stroke(1.5.dp.toPx()))
            }
        }
        if (lecture != null) {
            val px = x(abscisses[lecture])
            drawLine(encre.copy(alpha = 0.5f), Offset(px, haut), Offset(px, bas), 1.dp.toPx())
            courbes.forEach { c ->
                val centre = Offset(px, y(c.valeurs[lecture]))
                drawCircle(fond, 6.dp.toPx(), centre)
                drawCircle(c.couleur, 4.dp.toPx(), centre)
            }
        }
    }
}
