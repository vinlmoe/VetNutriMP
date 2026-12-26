package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.ui.graphics.Color
import fr.vetbrain.vetnutri_mp.Data.StatistiquesBoite
import fr.vetbrain.vetnutri_mp.Data.estNutrimentAnalysisRatio
import fr.vetbrain.vetnutri_mp.Data.nomTraduitNutriment
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Localization.deuxPoints
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Rations d'un groupe : des identifiants seulement, les valeurs se relisent dans la base. */
@Serializable
internal data class GroupeRations(val nom: String, val rations: List<String>)

/** Comparaison enregistrée. [cle] : son nom dans un document, donné une fois pour toutes. */
@Serializable
internal data class Comparaison(val cle: String, val nom: String, val groupes: List<GroupeRations>)

/** Où garder un texte : un fichier sur l'ordinateur, la mémoire de la page dans le navigateur. */
internal interface Carnet {
    /** Null : encore rien. */
    fun lire(): String?
    fun ecrire(texte: String)

    /** Change à chaque écriture. */
    fun date(): Long

    /** Nom à montrer si le contenu est illisible. */
    val nom: String
}

/** Rien n'est gardé après la fermeture de la page : la version web n'écrit pas sur le poste. */
internal class CarnetEnMemoire : Carnet {
    private var texte: String? = null
    private var ecritures = 0L
    override val nom = ""
    override fun lire(): String? = texte
    override fun date(): Long = ecritures
    override fun ecrire(texte: String) {
        this.texte = texte
        ecritures++
    }
}

/** Comparaisons de rations par groupes, gardées à côté de la base et jamais dedans. */
internal class Comparaisons(private val carnet: Carnet) {
    fun lire(): List<Comparaison> {
        val texte = carnet.lire() ?: return emptyList()
        return try {
            JSON.decodeFromString<List<Comparaison>>(texte)
        } catch (e: IllegalArgumentException) {
            AppLog.w("Comparaisons", "Comparaisons illisibles : ${e.message}")
            throw ErreurModule(translate("documents.erreur.comparaisonsIllisibles", carnet.nom))
        }
    }

    fun trouver(cle: String): Comparaison {
        val toutes = lire()
        return toutes.firstOrNull { it.cle.equals(cle, ignoreCase = true) }
            ?: toutes.firstOrNull { Recherche.normaliser(it.nom) == Recherche.normaliser(cle) }
            ?: throw ErreurModule(translate("documents.erreur.comparaisonInconnue", cle) + suggestion(cle, toutes.map { it.cle }))
    }

    /** Remplace celle de même clé, ou l'ajoute. */
    fun enregistrer(comparaison: Comparaison) {
        val toutes = lire()
        ecrire(if (toutes.any { it.cle == comparaison.cle }) toutes.map { if (it.cle == comparaison.cle) comparaison else it } else toutes + comparaison)
    }

    fun oublier(cle: String) = ecrire(lire().filter { it.cle != cle })

    fun nouvelleCle(nom: String): String = cleLibre(nom, "comparaison", lire().map { it.cle })

    /** Une figure écrite avant n'est plus à jour. */
    fun date(): Long = carnet.date()

    private fun ecrire(comparaisons: List<Comparaison>) = carnet.ecrire(JSON.encodeToString(comparaisons))

    private companion object {
        val JSON = Json { prettyPrint = true; ignoreUnknownKeys = true }
    }
}

/** Clé libre tirée du nom : « Croquettes / ménagère » donne « croquettes-menagere ». */
internal fun cleLibre(nom: String, defaut: String, prises: List<String>): String {
    val base = Recherche.normaliser(nom).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trim('-').ifEmpty { defaut }
    return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in prises }
}

internal val GROUPES_MAX = PALETTE.size
internal const val VALEURS_MAX = 12

/** En dessous, les quartiles n'ont pas de sens : les points seuls. */
internal const val BOITE_MIN = 3

/** Valeurs d'une ration qui ne sont pas des nutriments. */
internal enum class ValeurBilan(val cle: String, val unite: String, val lire: (BilanRation) -> Double?) {
    ENERGIE("energie", "kcal/j", { it.apport }), COUVERTURE("couverture", "%", { it.couverture }), DENSITE("densite", "kcal/kg", { it.densite }),
    QUANTITE("quantite", "g/j", { it.quantite }), BESOIN("besoin", "kcal/j", { it.besoin }), COEFFICIENT("coefficient", "", { it.coefficient });

    val libelle: String get() = translate("documents.groupes.valeur.$cle")
}

/** Valeur comparée : une colonne du bilan, ou un nutriment et la façon de l'exprimer. */
internal class ValeurComparee(val bilan: ValeurBilan?, val nutriment: Nutrient?, val expression: Expression) {
    val cle: String get() = bilan?.cle ?: (nutriment!!.label + if (expression == Expression.JOUR) "" else ".${expression.cle}")

    companion object {
        /** « energie+PROTEINE.densite » */
        fun lire(texte: String): List<ValeurComparee> {
            val nutriments = tousLesNutriments()
            val valeurs = texte.split('+').map { it.trim() }.filter { it.isNotEmpty() }.map { v ->
                ValeurBilan.entries.firstOrNull { it.cle.equals(v, ignoreCase = true) }?.let { return@map ValeurComparee(it, null, Expression.JOUR) }
                val nom = v.substringBefore('.')
                val nutriment = nutriments.firstOrNull { it.label.equals(nom, ignoreCase = true) }
                val expression = if ('.' in v) Expression.de(v.substringAfter('.')) else Expression.JOUR
                if (nutriment == null || expression == null) {
                    throw ErreurModule(translate("documents.erreur.valeurInconnue", v) + suggestion(nom, ValeurBilan.entries.map { it.cle } + nutriments.map { it.label }))
                }
                // Un rapport (Ca/P) ne s'exprime que d'une façon
                ValeurComparee(null, nutriment, if (estNutrimentAnalysisRatio(nutriment)) Expression.JOUR else expression)
            }.distinctBy { it.cle }
            if (valeurs.isEmpty()) throw ErreurModule(translate("documents.erreur.aucuneValeur"))
            if (valeurs.size > VALEURS_MAX) throw ErreurModule(translate("documents.erreur.tropDeValeurs", VALEURS_MAX.toString()))
            return valeurs
        }
    }
}

/** Valeur d'une ration dans son groupe ([groupe] : rang). [complet] faux : c'est un minimum. */
internal class DonneeGroupe(val groupe: Int, val ration: RationResume, val valeur: Double, val complet: Boolean)

/** Une valeur comparée, avec ses rations. */
internal class PanneauGroupes(val description: String, val unite: String, val donnees: List<DonneeGroupe>) {
    val intitule: String get() = if (unite.isBlank()) description else "$description ($unite)"
}

internal class DonneesGroupes(val nom: String, val groupes: List<String>, val panneaux: List<PanneauGroupes>, val notes: List<String>)

/** Valeurs de chaque ration de la comparaison, relues dans la base. */
internal suspend fun SourceModules.donneesGroupes(comparaison: Comparaison, valeurs: List<ValeurComparee>): DonneesGroupes {
    val demandees = comparaison.groupes.flatMap { it.rations }.distinct()
    val analyses = analyses(demandees)
    if (analyses.isEmpty()) throw ErreurModule(translate("documents.erreur.comparaisonSansRation"))
    val lignes = valeurs.map { it.expression }.distinct().associateWith { e ->
        analyses.mapValues { (_, a) -> a.second.exprimer(e).associateBy { it.etiquette } }
    }
    val panneaux = valeurs.map { v ->
        var unite = v.bilan?.unite.orEmpty()
        val donnees = comparaison.groupes.flatMapIndexed { g, groupe ->
            groupe.rations.mapNotNull { id ->
                val (ration, analyse) = analyses[id] ?: return@mapNotNull null
                if (v.bilan != null) return@mapNotNull v.bilan.lire(analyse.bilan)?.let { DonneeGroupe(g, ration, it, true) }
                val l = lignes.getValue(v.expression).getValue(id)[v.nutriment!!.label]?.takeUnless { it.sansDonnee || !it.valeur.isFinite() } ?: return@mapNotNull null
                unite = l.unite
                DonneeGroupe(g, ration, l.valeur, l.complet || l.rapport)
            }
        }
        PanneauGroupes(v.bilan?.libelle ?: nomTraduitNutriment(v.nutriment!!), unite, donnees)
    }
    val absentes = demandees.size - analyses.size
    val sans = panneaux.filter { it.donnees.isEmpty() }.map { it.description }
    return DonneesGroupes(
        comparaison.nom, comparaison.groupes.map { it.nom }, panneaux.filter { it.donnees.isNotEmpty() }, listOfNotNull(
            translate("documents.groupes.noteAbsentes", absentes.toString()).takeIf { absentes > 0 },
            translate("documents.note.sansDonnee", sans.joinToString(", ")).takeIf { sans.isNotEmpty() }
        )
    )
}

/** « groupes.croquettes-menagere.PROTEINE.densite+CAL.densite » : comparaison et valeurs ; null pour un autre nom. */
internal fun lireNomGroupes(nom: String): Pair<String, String>? {
    if (!nom.startsWith("groupes.", ignoreCase = true)) return null
    val reste = nom.substring("groupes.".length)
    val valeurs = reste.substringAfter('.', "")
    if (valeurs.isBlank()) throw ErreurModule(translate("documents.erreur.groupesSansValeur", nom.trimEnd('.')))
    return reste.substringBefore('.') to valeurs
}

internal suspend fun SourceModules.donneesGroupes(nom: Pair<String, String>, comparaisons: Comparaisons): DonneesGroupes =
    donneesGroupes(comparaisons.trouver(nom.first), ValeurComparee.lire(nom.second))

/** Boîte à moustaches par groupe et par valeur, chaque ration étant aussi montrée par un point. */
internal fun DonneesGroupes.figure(): FigureModule? {
    if (panneaux.isEmpty()) return null
    val colonnes = floor(16 / (1.2 + 1.7 * groupes.size)).toInt().coerceIn(1, panneaux.size)
    val rangees = (panneaux.size + colonnes - 1) / colonnes
    val statistiques = panneaux.map { p ->
        groupes.indices.map { g -> p.donnees.filter { it.groupe == g } }.map { d -> d to if (d.size >= BOITE_MIN) StatistiquesBoite.de(d.map { it.valeur }) else null }
    }
    val boites = statistiques.any { p -> p.any { it.second != null } }
    val toutesNotes = listOfNotNull(
        translate(if (boites) "documents.groupes.noteBoite" else "documents.groupes.notePoints"),
        translate("documents.figure.cercleVide").takeIf { panneaux.any { p -> p.donnees.any { !it.complet } } }
    ) + notes
    val titre = nom.ifBlank { translate("documents.groupes.titre") }
    return FigureModule(16.0, 2.6 + rangees * minOf(5.6, maxOf(3.6, 21.5 / rangees)), "$titre${deuxPoints()} ${panneaux.joinToString(", ") { it.intitule }}") {
        val zone = cadre(titre, notes = toutesNotes)
        val l = (zone.droite + 6 - zone.gauche - 12.0 * (colonnes - 1)) / colonnes
        val h = (zone.hauteur - 10.0 * (rangees - 1)) / rangees
        panneaux.forEachIndexed { i, p ->
            panneau(p, statistiques[i], groupes, zone.gauche + (i % colonnes) * (l + 12), zone.haut + (i / colonnes) * (h + 10), l, h)
        }
    }
}

private fun Toile.panneau(p: PanneauGroupes, statistiques: List<Pair<List<DonneeGroupe>, StatistiquesBoite?>>, groupes: List<String>, x0: Double, y0: Double, l: Double, h: Double) {
    val intitule = Toile.couper(p.intitule, l, 8.5, true)
    texte(x0, y0 + 5, intitule, 8.5, gras = true)
    val haut = y0 + Toile.hauteurDe(intitule, 8.5) + 5
    var bas = p.donnees.minOf { it.valeur }
    var sommet = p.donnees.maxOf { it.valeur }
    if (sommet - bas < 1e-9 * maxOf(1.0, abs(sommet))) {
        val marge = maxOf(abs(sommet) * 0.05, 1e-6)
        bas -= marge
        sommet += marge
    }
    val etendue = sommet - bas
    val noms = groupes.map { Toile.couper(it, (l - 25) / groupes.size - 4) }
    val fond = y0 + h - noms.maxOf { Toile.hauteurDe(it, 8.0) } - 5
    // Place de l'effectif sous les points
    val plancher = bas - etendue * 0.17
    val plafond = sommet + etendue * 0.06
    fun y(v: Double) = fond - (v - plancher) / (plafond - plancher) * (fond - haut)
    val graduations = graduer(plancher, plafond, 4)
    val textes = nommerGraduations(graduations)
    val gauche = x0 + textes.maxOf { largeurDe(it) } + 5
    graduations.forEachIndexed { i, v ->
        ligne(gauche, y(v), x0 + l, y(v), GRILLE)
        texte(gauche - 4, y(v), textes[i], couleur = ENCRE_2, cale = Cale.DROITE)
    }
    val pas = (x0 + l - gauche) / groupes.size
    statistiques.forEachIndexed { g, (donnees, boite) ->
        val centre = gauche + pas * (g + 0.5)
        val couleur = PALETTE[g]
        val demi = minOf(pas * 0.31, 30.0)
        texte(centre, fond + 9, noms[g], cale = Cale.CENTRE)
        val effectif = "n${INSECABLE}=$INSECABLE${donnees.size}"
        // Fond blanc : une ligne de la grille ne barre pas l'effectif
        rectangle(centre - largeurDe(effectif, 7.5) / 2 - 2, fond - 11, largeurDe(effectif, 7.5) + 4, 9.5, Color.White)
        texte(centre, fond - 6, effectif, 7.5, ENCRE_2, cale = Cale.CENTRE)
        if (boite != null) {
            ligne(centre, y(boite.moustacheHaute), centre, y(boite.q3), couleur, 1.0)
            ligne(centre, y(boite.q1), centre, y(boite.moustacheBasse), couleur, 1.0)
            rectangle(centre - demi, y(boite.q3), demi * 2, y(boite.q1) - y(boite.q3), couleur.eclaircie(0.18), couleur, 1.0)
            ligne(centre - demi, y(boite.mediane), centre + demi, y(boite.mediane), couleur, 2.0)
        }
        decalages(donnees, etendue).forEach { (d, decalage) ->
            val x = centre + decalage * minOf(pas, 100.0)
            if (d.complet) rond(x, y(d.valeur), 3.0, couleur, Color.White, 0.7) else rond(x, y(d.valeur), 2.6, Color.White, couleur, 1.2)
        }
    }
}

/** Points de même hauteur écartés côte à côte ; toujours pareil, pour qu'une figure relue ne change que si les valeurs changent. */
private fun decalages(donnees: List<DonneeGroupe>, etendue: Double): List<Pair<DonneeGroupe, Double>> =
    donnees.groupBy { if (etendue > 0) floor(it.valeur / (etendue / 22)) else 0.0 }.values.flatMap { voisins ->
        val ecart = minOf(0.11, 0.56 / maxOf(1, voisins.size - 1))
        voisins.mapIndexed { i, d -> d to (i - (voisins.size - 1) / 2.0) * ecart }
    }

/** Une ligne par ration et par valeur : ce qu'un logiciel de statistiques attend. */
internal fun DonneesGroupes.brutes(): TableauModule = TableauModule(
    nom.ifBlank { translate("documents.groupes.titre") },
    listOf("groupe", "animal", "date", "ration", "mesure", "unite", "valeur").map { Colonne(translate("documents.copie.colonne.$it"), it == "valeur") },
    panneaux.flatMap { p ->
        p.donnees.map { d ->
            LigneTableau(listOf(groupes[d.groupe], d.ration.animal, d.ration.date?.toString() ?: ABSENT, d.ration.nom, p.description, p.unite, (if (d.complet) "" else "≥") + d.valeur))
        }
    }, notes
)

/** Effectif, médiane, quartiles et étendue de chaque groupe. */
internal fun DonneesGroupes.tableau(): TableauModule? {
    if (panneaux.isEmpty()) return null
    fun entre(a: Double, b: Double) = translate("documents.groupes.entre", nombre(a), nombre(b))
    return TableauModule(
        nom.ifBlank { translate("documents.groupes.titre") },
        listOf(
            Colonne(translate("documents.groupes.colonne.groupe")), Colonne(translate("documents.groupes.colonne.rations"), true),
            Colonne(translate("documents.groupes.colonne.mediane"), true), Colonne(translate("documents.groupes.colonne.quartiles"), true),
            Colonne(translate("documents.groupes.colonne.etendue"), true)
        ),
        panneaux.flatMap { p ->
            groupes.mapIndexedNotNull { g, nom ->
                val d = p.donnees.filter { it.groupe == g }
                val s = StatistiquesBoite.de(d.map { it.valeur }) ?: return@mapIndexedNotNull null
                LigneTableau(
                    listOf(
                        nom, d.size.toString(), nombre(s.mediane) + if (d.any { !it.complet }) "$INSECABLE*" else "",
                        if (d.size >= BOITE_MIN) entre(s.q1, s.q3) else ABSENT, if (d.size > 1) entre(d.minOf { it.valeur }, d.maxOf { it.valeur }) else ABSENT
                    ), groupe = p.intitule
                )
            }
        },
        listOfNotNull(translate("documents.groupes.noteMinimum").takeIf { panneaux.any { p -> p.donnees.any { !it.complet } } }) + notes
    )
}
