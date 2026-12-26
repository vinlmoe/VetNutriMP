package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.ui.graphics.Color
import fr.vetbrain.vetnutri_mp.Data.determinerCategorieNutriment
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Data.obtenirTitreCategorie
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Localization.translate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.number
import kotlinx.datetime.plus

/** Graphiques d'une consultation : nom dans un document, et clé de son libellé. */
internal enum class NomFigure(val cle: String, val parRation: Boolean = false, val aChoix: Boolean = false) {
    POIDS("poids"), COUVERTURE("couverture", true, true), ENERGIE("energie"), ORIGINE("origine"),
    CONTRIBUTIONS("contributions", true, true), EVOLUTION("evolution", aChoix = true);

    val libelle: String get() = translate("documents.figure.$cle")
}

private const val LARGEUR = 16.0

/**
 * Graphique nommé (« poids », « ration2.couverture.CAL+PHOS », « evolution.besoin ») ; null s'il n'y a rien
 * à montrer (aucune pesée, aucune analyse). [historique] : dossiers de toutes les consultations de l'animal.
 */
internal suspend fun DossierConsultation.figure(texte: String, historique: suspend () -> List<DossierConsultation>): FigureModule? {
    val nom = NomElement.lire(texte)
    val figure = NomFigure.entries.firstOrNull { it.cle == nom?.nom && (nom.choix == null || it.aChoix) }
        ?: throw ErreurModule(
            translate("documents.erreur.figureInconnue", texte, NomFigure.entries.joinToString(", ") { if (it == NomFigure.EVOLUTION) "evolution.besoin" else it.cle })
        )
    val i = rang(nom!!.ration)
    val nutriments = if (figure == NomFigure.EVOLUTION) null else nom.choix?.let { nutrimentsChoisis(it) }
    return when (figure) {
        NomFigure.POIDS -> figurePoids()
        NomFigure.COUVERTURE -> i?.let { figureCouverture(it, nutriments) }
        NomFigure.ENERGIE -> figureEnergie()
        NomFigure.ORIGINE -> figureOrigine()
        NomFigure.CONTRIBUTIONS -> i?.let { figureContributions(it, nutriments) }
        NomFigure.EVOLUTION -> figureEvolution(nom.choix ?: throw ErreurModule(translate("documents.erreur.evolutionSansValeur")), historique())
    }
}

/** « CAL+PHOS » : nutriments, quelle que soit la casse. */
internal fun nutrimentsChoisis(choix: String): List<Nutrient> {
    val connus = tousLesNutriments()
    return choix.split('+').map { it.trim() }.filter { it.isNotEmpty() }.map { demande ->
        connus.firstOrNull { it.label.equals(demande, ignoreCase = true) }
            ?: throw ErreurModule(translate("documents.erreur.nutrimentInconnu", demande) + suggestion(demande, connus.map { it.label }))
    }
}

/** À la place d'une figure sans données : le document garde sa mise en page et dit ce qui manque. */
internal fun figureVide(): FigureModule = FigureModule(LARGEUR, 3.0, translate("documents.figure.sansDonnees")) {
    texte(largeur / 2, hauteur / 2, translate("documents.figure.sansDonnees"), 10.0, ENCRE_2, cale = Cale.CENTRE)
}

/** Point d'une courbe. [texte] : sa valeur écrite ; [minimum] : la vraie valeur est au moins celle-là. */
private class PointCourbe(val date: LocalDate, val valeur: Double, val texte: String, val minimum: Boolean = false)

private fun DossierConsultation.figurePoids(): FigureModule? {
    if (pesees.isEmpty()) return null
    val plusGrand = pesees.maxOf { it.poids }
    return courbe(
        pesees.map { PointCourbe(it.date, it.poids, poidsLisible(it.poids, plusGrand) + "${INSECABLE}kg") },
        translate("documents.figure.poids.titre", animal.nom), translate("documents.figure.poids.axe"), consultation.idealWeight?.takeIf { it > 0 }
    )
}

private fun DossierConsultation.figureEvolution(cle: String, historique: List<DossierConsultation>): FigureModule? {
    val suivi = historique.map { it to it.valeurs() }
    // Une consultation sans ration n'a pas toutes les clés
    val valeurs = suivi.mapNotNull { (d, v) -> v.nommee(cle)?.let { d.consultation.date to it } }
    if (valeurs.isEmpty()) throw ErreurModule(translate("documents.erreur.valeurInconnue", cle) + suggestion(cle, suivi.flatMap { it.second }.map { it.cle }.distinct()))
    val unite = valeurs.firstNotNullOfOrNull { it.second.unite.takeIf { u -> u.isNotEmpty() } }
    val points = valeurs.mapNotNull { (date, v) ->
        if (date == null || v.valeur == null) return@mapNotNull null
        val texte = v.texte.orEmpty()
        // L'unité est sur l'axe
        PointCourbe(date, v.valeur, if (unite == null) texte else texte.removeSuffix(unite).trimEnd(' ', '\u00a0'), texte.startsWith("≥"))
    }.sortedBy { it.date }
    if (points.isEmpty()) return null
    val description = valeurs.first().second.description
    val uniteAxe = unite?.removeSuffix("/1000 kcal")
    return courbe(points, "$description, ${animal.nom}", description + if (uniteAxe.isNullOrEmpty()) "" else " ($uniteAxe)", null)
}

/** Une valeur au fil du temps, avec un repère horizontal facultatif. */
private fun courbe(points: List<PointCourbe>, titre: String, axe: String, ideal: Double?): FigureModule = FigureModule(LARGEUR, 8.0, titre) {
    val zone = cadre(titre, notes = if (points.any { it.minimum }) listOf(translate("documents.figure.cercleVide")) else emptyList())
    var bas = minOf(points.minOf { it.valeur }, ideal ?: Double.MAX_VALUE)
    var haut = maxOf(points.maxOf { it.valeur }, ideal ?: -Double.MAX_VALUE)
    // Une seule valeur, ou des valeurs presque égales : l'axe ne grossit pas un écart sans portée
    if (points.maxOf { it.valeur } - points.minOf { it.valeur } < 0.05 * points.maxOf { abs(it.valeur) }) {
        val moyenne = points.map { it.valeur }.average()
        bas = minOf(bas, moyenne * 0.9)
        haut = maxOf(haut, moyenne * 1.1)
    }
    if (haut <= bas) haut = bas + 1
    val etendue = haut - bas
    bas -= etendue * 0.08
    haut += etendue * 0.15
    val graduations = graduer(bas, haut)
    val noms = nommerGraduations(graduations)
    val gauche = zone.gauche + 14 + noms.maxOf { largeurDe(it) } + 5
    val fond = zone.bas - 14
    fun y(v: Double) = fond - (v - bas) / (haut - bas) * (fond - zone.haut)
    texteVertical(zone.gauche + 5, (zone.haut + fond) / 2, axe)
    graduations.forEachIndexed { i, v ->
        ligne(gauche, y(v), zone.droite, y(v), GRILLE)
        texte(gauche - 5, y(v), noms[i], couleur = ENCRE_2, cale = Cale.DROITE)
    }
    val debut = points.first().date
    val jours = maxOf(1, debut.daysUntil(points.last().date))
    val margeGauche = maxOf(12.0, largeurDe(points.first().texte, 8.5) / 2 + 4)
    val margeDroite = if (points.size > 1) largeurDe(points.last().texte, 8.5) + 10 else margeGauche
    fun x(d: LocalDate): Double = if (points.size == 1) (gauche + zone.droite) / 2
    else gauche + margeGauche + debut.daysUntil(d) * (zone.droite - margeDroite - gauche - margeGauche) / jours
    reperesDates(debut, points.last().date).fold(-1e9) { precedent, (date, nom) ->
        val l = largeurDe(nom)
        if (x(date) - l / 2 < precedent + 8 || x(date) < gauche || x(date) + l / 2 > zone.droite + 8) precedent
        else {
            ligne(x(date), fond, x(date), fond + 3, ENCRE_2)
            texte(x(date), fond + 9, nom, couleur = ENCRE_2, cale = Cale.CENTRE)
            x(date) + l / 2
        }
    }
    if (ideal != null) {
        ligne(gauche, y(ideal), zone.droite, y(ideal), ENCRE_2, 0.8, tirets = true)
        val nom = translate("documents.figure.poidsIdeal", nombre(ideal, 2, false) + "${INSECABLE}kg")
        rectangle(gauche + 2, y(ideal) - 13, largeurDe(nom) + 4, 10.0, Color.White)
        texte(gauche + 4, y(ideal) - 8, nom, couleur = ENCRE_2)
    }
    if (points.size > 1) ligneBrisee(points.map { x(it.date) to y(it.valeur) }, PALETTE[0], 1.7)
    points.forEach { p ->
        if (p.minimum) rond(x(p.date), y(p.valeur), 3.4, Color.White, PALETTE[0], 1.4) else rond(x(p.date), y(p.valeur), 4.2, PALETTE[0], Color.White, 1.2)
    }
    // Premier texte à l'opposé de la courbe ; dernier texte à droite
    val premier = points.first()
    val dessous = points.size > 1 && points[1].valeur > premier.valeur
    texte(x(premier.date), y(premier.valeur) + if (dessous) 12 else -12, premier.texte, 8.5, cale = Cale.CENTRE)
    if (points.size > 1) texte(x(points.last().date) + 8, y(points.last().valeur), points.last().texte, 8.5)
}

/** Débuts de mois (ou d'année), au plus six ; sur moins de deux mois, les jours. */
private fun reperesDates(debut: LocalDate, fin: LocalDate): List<Pair<LocalDate, String>> {
    val jours = debut.daysUntil(fin)
    if (jours == 0) return listOf(debut to dateCourte(debut))
    if (jours < 62) {
        val pas = listOf(1, 2, 7, 14, 21).firstOrNull { jours / it <= 5 } ?: 21
        return (0..jours step pas).map { debut.plus(it, DateTimeUnit.DAY) }.map { it to dateCourte(it) }
    }
    val mois = jours / 30.4
    val pas = listOf(1, 2, 3, 6, 12, 24, 36, 60, 120).firstOrNull { mois / it <= 6 } ?: 240
    var date = LocalDate(debut.year, 1, 1)
    return buildList {
        while (date <= fin) {
            if (date >= debut) add(date to if (pas >= 12) date.year.toString() else moisCourt(date))
            date = date.plus(pas, DateTimeUnit.MONTH)
        }
        if (isEmpty()) add(debut to moisCourt(debut))
    }
}

private enum class EtatSeuil(val cle: String, val couleur: Color) {
    CONFORME("conforme", couleur(0x0AAC23)), OPTIMUM("horsOptimum", couleur(0xF18A59)), MINMAX("horsMinMax", couleur(0xDC3C3D));

    fun marquer(t: Toile, x: Double, y: Double) = when (this) {
        CONFORME -> t.rond(x, y, 3.9, couleur, Color.White)
        OPTIMUM -> t.triangle(x, y, 3.9, couleur, Color.White)
        MINMAX -> t.carre(x, y, 3.9, couleur, Color.White)
    }
}

private class LigneCouverture(val l: LigneAnalyse, val nom: String, val pct: Double, val debut: Double, val fin: Double, val etat: EtatSeuil?)

private fun DossierConsultation.figureCouverture(i: Int, choix: List<Nutrient>?): FigureModule? {
    val a = analyses.getOrNull(i) ?: return null
    val voulus = a.lignes.filter {
        it.nutriment != NutrientMain.ENERGIE && (it.pctBas != null || it.pctHaut != null) && (choix == null || it.nutriment in choix)
    }
    val (connus, vides) = voulus.partition { !it.sansDonnee && it.valeur > 0 }
    if (connus.isEmpty()) return null
    // Bande conseillée : du seuil bas au seuil haut les plus exigeants. 100 % = seuil bas, ou seuil haut s'il est seul.
    val lignes = connus.mapNotNull { l ->
        val bas = listOfNotNull(l.min, l.optimin, l.maladieMin).maxOrNull()?.takeIf { it > 0 }
        val haut = listOfNotNull(l.max, l.optimax, l.maladieMax).minOrNull()
        val base = (bas ?: haut)?.takeIf { it > 0 } ?: return@mapNotNull null
        LigneCouverture(
            l, nomTraduitNutriment(l.nutriment) + if (bas == null) " *" else "", l.valeur / base * 100, if (bas == null) 0.0 else 100.0,
            if (haut == null) Double.POSITIVE_INFINITY else haut / base * 100,
            when {
                l.incomplet -> null
                !l.carence && !l.exces -> EtatSeuil.CONFORME
                l.critique == true -> EtatSeuil.MINMAX
                else -> EtatSeuil.OPTIMUM
            }
        )
    }
    if (lignes.isEmpty()) return null
    val groupes = lignes.groupBy { obtenirTitreCategorie(determinerCategorieNutriment(it.l.etiquette, it.l.nutriment)) }
    val min = maxOf(10.0, minOf(50.0, lignes.minOf { it.pct }) / 1.3)
    val max = minOf(3000.0, maxOf(200.0, lignes.maxOf { it.pct }) * 1.3)
    // Maximum d'une maladie sous l'optimum du référentiel général
    val incompatibles = lignes.filter { it.fin < it.debut }.map { nomTraduitNutriment(it.l.nutriment) }
    val notes = listOfNotNull(
        translate("documents.figure.couverture.noteBande"),
        translate("documents.figure.couverture.noteCercle").takeIf { lignes.any { it.etat == null } },
        translate("documents.figure.couverture.noteBord").takeIf { lignes.any { it.pct < min || it.pct > max } },
        translate("documents.figure.couverture.noteMaladie", incompatibles.joinToString(", ")).takeIf { incompatibles.isNotEmpty() },
        translate("documents.note.sansDonnee", vides.joinToString(", ") { nomTraduitNutriment(it.nutriment) }).takeIf { vides.isNotEmpty() }
    )
    val titre = translate("documents.figure.couverture.titre")
    val hauteur = minOf(24.0, 5.5 + 0.42 * lignes.size + 0.12 * groupes.size)
    return FigureModule(LARGEUR, hauteur, "$titre, ${animal.nom}") {
        val zone = cadre(
            titre, listOfNotNull(translate("documents.figure.ration", rations[i].name), a.reference?.nom).joinToString(", "), notes,
            EtatSeuil.entries.map { e -> Legende(translate("documents.figure.couverture.${e.cle}")) { x, y -> e.marquer(this, x, y) } }
        )
        val placeCategorie = minOf(95.0, groupes.keys.maxOf { largeurDe(it, 8.0, true) })
        val gauche = zone.gauche + placeCategorie + 8 + lignes.maxOf { largeurDe(it.nom) } + 5
        val fond = zone.bas - 25
        val ecart = 4.0
        val pas = (fond - zone.haut - ecart * (groupes.size - 1)) / lignes.size
        fun x(p: Double) = gauche + (log10(p.coerceIn(min, max)) - log10(min)) / (log10(max) - log10(min)) * (zone.droite - 6 - gauche) + 3
        val graduations = listOf(10.0, 25.0, 50.0, 100.0, 200.0, 400.0, 800.0, 1600.0, 3000.0).filter { it in min..max }
        graduations.forEach { ligne(x(it), zone.haut, x(it), fond, GRILLE) }
        graduations.fold(-1e9) { precedent, g ->
            val l = largeurDe(pour100(g))
            if (x(g) - l / 2 < precedent + 4) precedent else {
                texte(x(g), fond + 8, pour100(g), couleur = ENCRE_2, cale = Cale.CENTRE)
                x(g) + l / 2
            }
        }
        texte((gauche + zone.droite) / 2, fond + 20, translate("documents.figure.couverture.axe"), 8.5, ENCRE_2, cale = Cale.CENTRE)
        var y = zone.haut
        val positions = mutableListOf<Pair<LigneCouverture, Double>>()
        groupes.forEach { (categorie, membres) ->
            texte(zone.gauche, y + pas / 2, Toile.couper(categorie, placeCategorie + 1, 8.0, true), 8.0, gras = true)
            membres.forEach { m ->
                positions += m to y + pas / 2
                y += pas
            }
            y += ecart
        }
        positions.forEach { (m, centre) ->
            texte(gauche - 5, centre, m.nom, couleur = ENCRE_2, cale = Cale.DROITE)
            val (de, vers) = minOf(m.debut, m.fin) to maxOf(m.debut, m.fin)
            rectangle(x(de), centre - 3.6, x(vers) - x(de), 7.2, BANDE)
        }
        ligne(x(100.0), zone.haut, x(100.0), fond, ENCRE_2, 0.8, tirets = true)
        positions.forEach { (m, centre) -> m.etat?.marquer(this, x(m.pct), centre) ?: rond(x(m.pct), centre, 3.2, Color.White, ENCRE_2, 1.2) }
    }
}

private fun DossierConsultation.figureEnergie(): FigureModule? {
    val bilans = analyses.filter { it.bilan.couverture != null }
    if (bilans.isEmpty()) return null
    val titre = translate("documents.figure.energie.titre")
    return FigureModule(LARGEUR, 3.2 + 1.3 * bilans.size, "$titre, ${animal.nom}") {
        val zone = cadre(titre, translate("documents.figure.energie.sousTitre"))
        val noms = bilans.map { Toile.couper(it.ration.name.ifBlank { "?" }, 150.0, 8.5) }
        val details = bilans.map { translate("documents.figure.energie.detail", nombre(it.bilan.apport, 0), nombre(it.bilan.besoin!!, 0)) }
        val gauche = zone.gauche + maxOf(noms.maxOf { largeurDe(it, 8.5) }, details.maxOf { largeurDe(it) }) + 7
        val fond = zone.bas - 25
        val plusGrand = bilans.maxOf { it.bilan.couverture!! }
        val max = maxOf(125.0, plusGrand * 1.15)
        fun x(p: Double) = gauche + p / max * (zone.droite - gauche)
        axePourcents(zone, fond, graduer(0.0, max, if (plusGrand > 200) 6 else 5), translate("documents.figure.energie.axe"), gauche, ::x)
        val pas = (fond - zone.haut) / bilans.size
        bilans.forEachIndexed { i, a ->
            val centre = zone.haut + pas * (i + 0.5)
            val couverture = a.bilan.couverture!!
            val h = Toile.hauteurDe(noms[i], 8.5) + 10
            texte(gauche - 7, centre - h / 2 + 5.3, noms[i], 8.5, cale = Cale.DROITE)
            texte(gauche - 7, centre + h / 2 - 5, details[i], couleur = ENCRE_2, cale = Cale.DROITE)
            rectangle(gauche, centre - pas * 0.225, x(couverture) - gauche, pas * 0.45, PALETTE[0])
            val dedans = couverture > 20
            texte(x(couverture) + if (dedans) -5 else 5, centre, pour100(couverture), 9.0, if (dedans) Color.White else ENCRE, true, if (dedans) Cale.DROITE else Cale.GAUCHE)
        }
        ligne(x(100.0), zone.haut, x(100.0), fond, ENCRE_2, 0.9, tirets = true)
    }
}

private fun Toile.axePourcents(zone: Zone, fond: Double, graduations: List<Double>, axe: String, gauche: Double, x: (Double) -> Double) {
    graduations.forEach {
        ligne(x(it), zone.haut, x(it), fond, GRILLE)
        texte(x(it), fond + 8, pour100(it), couleur = ENCRE_2, cale = Cale.CENTRE)
    }
    texte((gauche + zone.droite) / 2, fond + 20, axe, 8.5, ENCRE_2, cale = Cale.CENTRE)
}

private fun DossierConsultation.figureOrigine(): FigureModule? {
    // Coefficients de l'application : 3,5 kcal/g de protéines et de glucides, 8,5 kcal/g de lipides
    val coefficients = listOf("PROTEINE" to 3.5, "LIPIDE" to 8.5, "ENA" to 3.5)
    val barres = analyses.mapNotNull { a ->
        val energies = coefficients.map { (cle, c) -> (a.ligne(cle)?.valeur ?: 0.0) * c }
        val total = energies.sum()
        if (total > 0) Barre(a.ration.name, energies.map { it / total * 100 }) else null
    }
    if (barres.isEmpty()) return null
    val titre = translate("documents.figure.origine.titre")
    return barresEmpilees(
        barres, listOf("proteines", "lipides", "glucides").map { translate("documents.figure.origine.$it") }, PALETTE.take(3), titre, null,
        translate("documents.figure.origine.axe"), 3.6 + 1.1 * barres.size, "$titre, ${animal.nom}"
    )
}

/** Principaux apports, quand le document n'en choisit pas. */
private val APPORTS_PRINCIPAUX = listOf("ENERGIE", "PROTEINE", "LIPIDE", "ENA", "CELLULOSE", "CAL", "PHOS", "NA", "K", "ZN", "O6", "O3")

private suspend fun DossierConsultation.figureContributions(i: Int, choix: List<Nutrient>?): FigureModule? {
    val a = analyses.getOrNull(i) ?: return null
    val nutriments = choix ?: tousLesNutriments().let { tous -> APPORTS_PRINCIPAUX.mapNotNull { cle -> tous.firstOrNull { it.label == cle } } }
    val noms = rations[i].alimentMutableList.map { it.aliment?.nom?.ifBlank { null } ?: translate("documents.alimentSansNom") }
    // Un aliment présent deux fois dans la ration ne fait qu'une part
    suspend fun parts(n: Nutrient): Map<String, Double> =
        a.contributions(n).filter { it.part.isFinite() && it.part > 0 }.groupBy { noms[it.rang] }.mapValues { (_, l) -> l.sumOf { it.part } }
    val barres = nutriments.distinct().map { it to parts(it) }.filter { it.second.isNotEmpty() }
    if (barres.isEmpty()) return null
    // Couleur d'un aliment : sa place dans la ration. Au-delà de huit, les moins énergétiques sont réunis.
    var aliments = noms.distinct().filter { nom -> barres.any { nom in it.second } }
    val reunis = aliments.size > PALETTE.size
    if (reunis) {
        val energie = parts(NutrientMain.ENERGIE)
        val gardes = aliments.sortedByDescending { energie[it] ?: 0.0 }.take(PALETTE.size - 1).toSet()
        aliments = aliments.filter { it in gardes }
    }
    val titre = translate("documents.figure.contributions.titre")
    return barresEmpilees(
        barres.map { (n, p) -> Barre(nomTraduitNutriment(n), aliments.map { p[it] ?: 0.0 } + if (reunis) listOf(p.filterKeys { it !in aliments }.values.sum()) else emptyList()) },
        aliments + if (reunis) listOf(translate("documents.figure.contributions.autres")) else emptyList(),
        PALETTE.take(aliments.size) + if (reunis) listOf(AUTRES) else emptyList(), titre, translate("documents.figure.ration", rations[i].name),
        translate("documents.figure.contributions.axe"), 4 + 0.7 * barres.size + 0.5 * ceil((aliments.size + if (reunis) 1 else 0) / 2.0), "$titre, ${animal.nom}"
    )
}

private class Barre(val nom: String, val parts: List<Double>)

/** Barres horizontales de 100 %, une couleur par série, part écrite dans les segments assez larges. */
private fun barresEmpilees(
    barres: List<Barre>, series: List<String>, couleurs: List<Color>, titre: String, sousTitre: String?, axe: String, hauteur: Double, description: String
): FigureModule = FigureModule(LARGEUR, hauteur, description) {
    val large = series.maxOf { largeurDe(it) } > 125
    val zone = cadre(
        titre, sousTitre, legende = series.mapIndexed { i, nom -> Legende(nom) { x, y -> rectangle(x - 4.5, y - 4.5, 9.0, 9.0, couleurs[i]) } },
        colonnes = if (large) 2 else minOf(3, series.size)
    )
    val noms = barres.map { Toile.couper(it.nom.ifBlank { "?" }, 150.0) }
    val gauche = zone.gauche + noms.maxOf { largeurDe(it) } + 6
    val fond = zone.bas - 25
    fun x(p: Double) = gauche + p / 100 * (zone.droite - 6 - gauche)
    axePourcents(zone, fond, listOf(0.0, 25.0, 50.0, 75.0, 100.0), axe, gauche, ::x)
    val pas = (fond - zone.haut) / barres.size
    barres.forEachIndexed { i, b ->
        val centre = zone.haut + pas * (i + 0.5)
        val lignes = noms[i].count { it == '\n' }
        texte(gauche - 6, centre - lignes * 8.0 * Toile.INTERLIGNE / 2, noms[i], couleur = ENCRE_2, cale = Cale.DROITE)
        var cumul = 0.0
        b.parts.forEachIndexed { k, part ->
            if (part > 0) {
                rectangle(x(cumul), centre - pas * 0.31, x(cumul + part) - x(cumul), pas * 0.62, couleurs[k], Color.White, 1.2)
                if (part >= 7) texte((x(cumul) + x(cumul + part)) / 2, centre, pour100(part), couleur = couleurs[k].encreDessus(), cale = Cale.CENTRE)
                cumul += part
            }
        }
    }
}
