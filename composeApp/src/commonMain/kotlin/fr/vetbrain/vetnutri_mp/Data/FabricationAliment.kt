package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.FoodKind
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.NutrientEnergy
import fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMin
import fr.vetbrain.vetnutri_mp.Enumer.Reflevel
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import kotlin.math.abs
import kotlin.math.round

/**
 * Fabrication d'un aliment complet à partir de matières premières : formule (programme linéaire),
 * pertes de nutriments dues au procédé, bilan de matière, composition du produit fini et
 * conformité pour chaque animal de la grille.
 */

/** Erreur montrée à l'utilisateur : [cle] désigne un texte `fabrication.erreur.…`. */
class FabricationException(val cle: String, val arguments: List<String> = emptyList()) :
        Exception(cle + arguments.joinToString(prefix = " (", postfix = ")"))

/** Avis joint au résultat : [cle] désigne un texte `fabrication.avis.…`. */
data class AvisFabrication(val cle: String, val arguments: List<String> = emptyList(), val alerte: Boolean = true)

/** D'où vient l'énergie du produit fini. */
enum class ModeEnergie {
    /** Équation des aliments complets du référentiel (DEcom), appliquée à la composition finie. */
    EQUATION_COMPLET,
    /** Somme des énergies des matières premières. */
    SOMME_MATIERES
}

data class ConfigurationFabrication(
        val references: List<ReferenceEv>,
        val poids: List<Double>,
        val coefficientsK: List<Double>,
        val matieres: List<MatierePremiere>,
        val procede: ProcedeFabrication,
        val cinetiques: List<CinetiqueNutriment> = CinetiqueNutriment.PAR_DEFAUT,
        val mode: ModeFormule = ModeFormule.PROCHE_RECETTE,
        val energie: ModeEnergie = ModeEnergie.EQUATION_COMPLET,
        /** Marge ajoutée aux minimums (%). */
        val margeSecurite: Double = 0.0,
        /** Masse de produit fini à fabriquer (kg). */
        val tailleLot: Double = 100.0,
        val besoinsIgnores: Set<String> = emptySet(),
        val ignorerOptimax: Boolean = true,
        /** Stockage au bout duquel les minimums doivent encore être couverts. */
        val conservation: ConservationProduit = ConservationProduit(),
        /** Salmonelles supposées dans les matières premières (log10 UFC/g). */
        val contaminationDepart: Double = AnalyseBacteries.CONTAMINATION_PROPOSEE
)

/** Une matière de la formule. */
data class LigneRecette(
        val matiere: MatierePremiere,
        /** Part du mélange de départ, avant eau et séchage (%). */
        val part: Double,
        /** Masse à peser pour le lot (kg). */
        val masse: Double,
        /** Coût pour le lot ; null si le prix manque. */
        val cout: Double?
)

/** Teneur du produit fini, pour 100 g. */
data class TeneurProduit(
        val nutriment: Nutrient,
        /** Unité du nutriment pour 100 g de produit fini (acides aminés : g, pas % des protéines). */
        val valeur: Double,
        /** Ce que le produit contiendrait sans perte de fabrication. */
        val sansPerte: Double,
        /** Part (%) du mélange dont la teneur n'est pas renseignée : elle compte pour zéro. */
        val partInconnue: Double,
        /** Perte à chaque étape, en % de la quantité apportée par les matières premières. */
        val pertesParEtape: List<Double>,
        /** Fraction de [valeur] encore là à la fin du stockage. */
        val retentionConservation: Double = 1.0
) {
    /** Teneur pour 100 g à la fin du stockage. */
    val enFinDeConservation: Double
        get() = valeur * retentionConservation
    val partielle: Boolean
        get() = partInconnue > 1e-6
    /** Fraction conservée (1 : aucune perte). */
    val retention: Double
        get() = if (sansPerte > 0.0) valeur / sansPerte else 1.0
}

/** Un seuil et la valeur du produit fini, dans la même unité (pour 1000 kcal, ou rapport). */
data class SeuilEvalue(val seuil: SeuilFormule, val valeur: Double, val respecte: Boolean, val partiel: Boolean) {
    /** Apport en % du seuil. */
    val pourcentage: Double
        get() = if (seuil.valeur > 0.0) 100.0 * valeur / seuil.valeur else Double.NaN
}

/** Le produit fini donné seul à un animal de la grille. */
data class ConformiteProfil(
        val reference: ReferenceEv,
        val poids: Double,
        val k: Double,
        /** Quantité par jour qui couvre l'énergie (g). */
        val quantite: Double,
        /** Seuils manqués (« Calcium MIN »). */
        val manques: List<String>,
        /** Seuils manqués alors qu'une teneur n'est pas renseignée. */
        val nonRenseignes: List<String>
)

data class ResultatFabrication(
        val configuration: ConfigurationFabrication,
        val profil: ProfilThermique,
        val recette: List<LigneRecette>,
        val bilan: List<BilanMatiere>,
        /** Chaleur utile de chaque étape pour le lot ; vide si la composition du produit est incomplète, null à une étape qui gèle. */
        val chaleur: List<ChaleurEtape?>,
        /** Masse de matières premières pour le lot (kg). */
        val masseMatieres: Double,
        val teneurs: List<TeneurProduit>,
        /** Humidité du produit fini (%). */
        val humidite: Double,
        /** Énergie du produit fini (kcal pour 100 g), avec le premier référentiel. */
        val energie: Double,
        /** Coût du kilogramme de produit fini ; null si un prix manque. */
        val coutKg: Double?,
        val seuils: List<SeuilEvalue>,
        val conformites: List<ConformiteProfil>,
        val avis: List<AvisFabrication>,
        /** Produit fini : aliment complet, teneurs pour 100 g, à la sortie de l'usine. */
        val produit: AlimentEv,
        /** Estimée de l'humidité ; null pour un produit humide. */
        val activiteEau: ActiviteEau?,
        val bacteries: AnalyseBacteries
) {
    val seuilsManques: List<SeuilEvalue>
        get() = seuils.filter { !it.respecte }

    /** Une grandeur du lot (kWh, kg) ramenée à une tonne de produit fini. */
    fun parTonne(duLot: Double): Double = duLot / configuration.tailleLot * 1000.0
}

/** Numérateur et dénominateur des rapports calculés par l'analyse d'une ration. */
private val composantsRatios: Map<Nutrient, Pair<Nutrient, Nutrient>> = mapOf(
        NutrientAnalysis.NaK to (NutrientMacro.K to NutrientMacro.NA),
        NutrientAnalysis.PCa to (NutrientMacro.CAL to NutrientMacro.PHOS),
        NutrientAnalysis.o6o3 to (NutrientLipid.O6 to NutrientLipid.O3),
        NutrientAnalysis.ZnCu to (NutrientMin.ZN to NutrientMin.CU),
        NutrientAnalysis.PhosphProt to (NutrientMain.PROTEINE to NutrientMacro.PHOS),
        NutrientAnalysis.nonOsPP to (NutrientAnalysis.nonOsProt to NutrientAnalysis.nonOsPhos)
)

/**
 * Humidité d'une matière première (%) : valeur saisie, sinon matière sèche, sinon complément à 100
 * des autres constituants quand ils sont tous connus. Null si rien ne permet de la connaître.
 */
fun humiditeMatiere(aliment: AlimentEv): Double? {
    aliment.valMap[NutrientMain.HUMIDITE]?.value?.let { return it.coerceIn(0.0, 100.0) }
    aliment.valMap[NutrientMain.DM]?.value?.let { return (100.0 - it).coerceIn(0.0, 100.0) }
    val constituants = listOf(NutrientMain.PROTEINE, NutrientMain.LIPIDE, NutrientMain.ENA, NutrientMain.CELLULOSE, NutrientMain.CENDRE)
            .map { aliment.valMap[it]?.value ?: return null }
    return (100.0 - constituants.sum()).coerceIn(0.0, 100.0)
}

class FabricantAliment(private val equationRepository: EquationSource) {

    /** Teneurs pour 100 g de chaque matière ; NaN : non renseignée. */
    private class Teneurs(val valeurs: DoubleArray) {
        val connues: DoubleArray = DoubleArray(valeurs.size) { if (valeurs[it].isNaN()) 0.0 else valeurs[it] }
        val renseignee: Boolean = valeurs.any { !it.isNaN() }
    }

    private suspend fun teneurs(matieres: List<MatierePremiere>, n: Nutrient, reference: ReferenceEv): Teneurs =
            Teneurs(DoubleArray(matieres.size) { i ->
                val ligne = AlimentRation(aliment = matieres[i].aliment, quantite = 100.0)
                val valeur = ligne.getNutrientWithComplementary(n, equationRepository, reference)
                val absolue = if (n is AAEnum) {
                    // Les acides aminés sont enregistrés en % des protéines
                    val proteines = matieres[i].aliment.getNutrient(NutrientMain.PROTEINE)
                    if (valeur == null || proteines == null) null else valeur * proteines / 100.0
                } else valeur
                absolue?.takeIf { it.isFinite() } ?: Double.NaN
            })

    /**
     * Calcule la formule, le bilan de matière et le produit fini. Lance [FabricationException] si
     * la configuration ne permet pas le calcul.
     */
    suspend fun fabriquer(config: ConfigurationFabrication): ResultatFabrication {
        verifier(config)
        val matieres = config.matieres.map { it.copy(etape = it.etape.coerceIn(0, config.procede.etapes.lastIndex)) }
        val n = matieres.size
        val profil = simulerProcede(config.procede)
        val etapes = config.procede.etapes
        val avis = mutableListOf<AvisFabrication>()

        // --- Fraction conservée de chaque nutriment, par matière selon son étape d'entrée
        val retentionsEtapes: Map<String, DoubleArray> =
                config.cinetiques.filter { it.active && it.valable }.associate { it.nutriment to it.retentions(profil) }

        fun retentionsEtapes(nutriment: Nutrient): DoubleArray? {
            retentionsEtapes[nutriment.label]?.let { return it }
            // Somme de deux acides aminés : la perte du plus fragile, par prudence
            val composants = when (nutriment) {
                NutrientAnalysis.MethCys -> listOf(AAEnum.METHIONINE, AAEnum.CYSTEINE)
                NutrientAnalysis.PhenTyr -> listOf(AAEnum.PHENYLALANINE, AAEnum.TYROSINE)
                else -> return null
            }.mapNotNull { retentionsEtapes[it.label] }
            return if (composants.isEmpty()) null else DoubleArray(etapes.size) { e -> composants.minOf { it[e] } }
        }

        fun retention(nutriment: Nutrient): DoubleArray {
            val parEtape = retentionsEtapes(nutriment) ?: return DoubleArray(n) { 1.0 }
            return DoubleArray(n) { i -> (matieres[i].etape until etapes.size).fold(1.0) { r, e -> r * parEtape[e] } }
        }

        // --- Teneurs et énergies par référentiel
        val stockes = matieres.flatMap { it.aliment.valMap.keys }.distinctBy { it.label }.filter {
            it != NutrientMain.ENERGIE && it !is NutrientEnergy && it != NutrientMain.HUMIDITE && it != NutrientMain.DM &&
                    !estNutrimentAnalysisRatio(it)
        }
        val seuils = config.references.flatMap {
            seuilsPourMilleKcal(it, config.poids, config.coefficientsK, config.besoinsIgnores, config.ignorerOptimax)
        }
        val evalues = config.references.flatMap { nutrimentsAvecSeuil(it) }.distinctBy { it.label }
        val calcules = (evalues.filterNot { estNutrimentAnalysisRatio(it) } +
                evalues.flatMap { r -> composantsRatios[r]?.toList().orEmpty() } + NutrientMain.PROTEINE)
                .filter { it != NutrientMain.HUMIDITE && it != NutrientMain.DM }
        val nutriments = (stockes + calcules).distinctBy { it.label }
        val retentions = nutriments.associate { it.label to retention(it) }
        val teneurs: List<Map<String, Teneurs>> = config.references.map { ref ->
            nutriments.associate { it.label to teneurs(matieres, it, ref) }
        }
        val energies: List<DoubleArray> = config.references.map { ref ->
            DoubleArray(n) { AlimentRation(aliment = matieres[it].aliment, quantite = 100.0).getEnergie(ref, equationRepository) }
        }
        config.references.forEachIndexed { r, ref ->
            if (energies[r].none { it > 0.0 }) throw FabricationException("energieAbsente", listOf(ref.nom))
        }

        // Un aliment humide a ses propres vitesses de perte au stockage ; l'humidité dépend de la formule
        var humide = false

        /** Pertes pendant le stockage, les mêmes pour toutes les matières : elles touchent le produit fini. */
        fun stockage(nutriment: Nutrient): Double = VitesseConservation.pour(nutriment.label, humide)?.retention(config.conservation) ?: 1.0

        fun conservees(r: Int, nutriment: Nutrient, stocke: Boolean = false): DoubleArray {
            val t = teneurs[r].getValue(nutriment.label).connues
            val c = retentions.getValue(nutriment.label)
            val reste = if (stocke) stockage(nutriment) else 1.0
            return DoubleArray(n) { t[it] * c[it] * reste }
        }

        // --- Bilan de matière pour 100 kg de matières premières
        val humidites = matieres.map { humiditeMatiere(it.aliment) }
        fun bilan(parts: DoubleArray, facteur: Double): List<BilanMatiere> =
                bilanMatiere(etapes, List(etapes.size) { e ->
                    matieres.indices.filter { matieres[it].etape == e && parts[it] > 0.0 }.map { i ->
                        val masse = parts[i] * facteur
                        EntreeMatiere(matieres[i].aliment.uuid, matieres[i].nom, masse, masse * (humidites[i] ?: 0.0) / 100.0)
                    }
                })
        fun produitHumide(parts: DoubleArray): Boolean = ActiviteEau.estHumide(bilan(parts, 100.0).last().humidite)

        /** Produit fini pour 100 g, avec les équations du référentiel [r]. */
        fun produit(parts: DoubleArray, r: Int, stocke: Boolean = false): AlimentEv {
            val sortie = bilan(parts, 100.0).last()
            val aliment = AlimentEv(nom = "", typeAliment = FoodKind.COMPLET)
            fun total(nutriment: Nutrient): Double {
                val c = conservees(r, nutriment, stocke)
                return parts.indices.sumOf { parts[it] * 100.0 * c[it] } / sortie.masse
            }
            val proteines = total(NutrientMain.PROTEINE)
            nutriments.forEach { nutriment ->
                if (!teneurs[r].getValue(nutriment.label).renseignee) return@forEach
                if (nutriment is AAEnum) {
                    if (proteines > 0.0) aliment.setNutrient(nutriment, 100.0 * total(nutriment) / proteines)
                } else aliment.setNutrient(nutriment, total(nutriment))
            }
            aliment.setNutrient(NutrientMain.HUMIDITE, sortie.humidite)
            aliment.setNutrient(NutrientMain.DM, 100.0 - sortie.humidite)
            return aliment
        }

        /** Énergie du produit pour 100 g : équation des aliments complets, ou somme des matières. */
        suspend fun energieProduit(parts: DoubleArray, r: Int, aliment: AlimentEv): Double {
            val somme = parts.indices.sumOf { parts[it] * 100.0 * energies[r][it] } / bilan(parts, 100.0).last().masse
            if (config.energie == ModeEnergie.SOMME_MATIERES) return somme
            val equation = config.references[r].equationDEcom
            if (equation == null || equation.equationScript.isBlank()) return somme
            val calculee = AlimentRation(aliment = aliment, quantite = 100.0).getEnergie(config.references[r], equationRepository)
            return if (calculee.isFinite() && calculee > 0.0) calculee else somme
        }

        // --- Formule
        val marge = 1.0 + config.margeSecurite / 100.0
        val horsPortee = mutableSetOf<Nutrient>()
        fun lignes(facteurs: DoubleArray): List<LigneFormule> {
            val vues = mutableMapOf<String, LigneFormule>()
            horsPortee.clear()
            seuils.forEach { s ->
                val r = config.references.indexOfFirst { it.uuid == s.reference.uuid }
                val nom = "${s.nutriment.label} ${s.niveau.name} $r"
                // Resserré d'un cheveu : la formule tombe sur le seuil, un arrondi ne doit pas la recaler
                val valeur = if (s.minimum) s.valeur * (if (s.ratio) 1.0 else marge) * (1.0 + SERRAGE) else s.valeur * (1.0 - SERRAGE)
                val ligne = if (s.ratio) {
                    val (haut, bas) = composantsRatios[s.nutriment] ?: return@forEach
                    ligneRatio(nom, valeur, s.minimum, s.prioritaire, conservees(r, haut, s.minimum), conservees(r, bas, s.minimum))
                } else {
                    if (!teneurs[r].getValue(s.nutriment.label).renseignee) return@forEach
                    val e = DoubleArray(n) { energies[r][it] * facteurs[r] }
                    ligneTeneur(nom, valeur, s.minimum, s.prioritaire, conservees(r, s.nutriment, s.minimum), e)
                } ?: return@forEach
                if (!atteignable(ligne, matieres)) {
                    horsPortee += s.nutriment
                    return@forEach
                }
                // Deux référentiels peuvent donner la même ligne : une seule suffit
                val cle = "${ligne.prioritaire} ${s.minimum} ${s.nutriment.label} " + ligne.coefficients.joinToString()
                if (cle !in vues) vues[cle] = ligne
            }
            return vues.values.toList()
        }

        var parts: DoubleArray
        if (config.mode == ModeFormule.RECETTE_FIXE) {
            val total = matieres.sumOf { it.ciblePct ?: 0.0 }
            parts = DoubleArray(n) { (matieres[it].ciblePct ?: 0.0) / total }
            humide = produitHumide(parts)
        } else {
            // L'énergie du produit fini dépend de la formule : point fixe sur le rapport entre
            // l'énergie de l'équation et la somme des matières (et, au moindre coût, sur le coût
            // de l'énergie : Dinkelbach).
            var facteurs = DoubleArray(config.references.size) { 1.0 }
            val prixMax = matieres.maxOf { it.prixKg ?: 0.0 }.takeIf { it > 0.0 } ?: 1.0
            var coutEnergie = 0.0
            var iterations = 0
            humide = produitHumide(DoubleArray(n) { 1.0 / n })
            while (true) {
                iterations++
                val couts = if (config.mode == ModeFormule.MOINDRE_COUT)
                    DoubleArray(n) { ((matieres[it].prixKg ?: 0.0) - coutEnergie * energies[0][it] * facteurs[0]) / prixMax }
                else null
                parts = optimiserParts(matieres, lignes(facteurs), couts)
                val nouveaux = DoubleArray(facteurs.size) { r ->
                    val aliment = produit(parts, r)
                    val somme = parts.indices.sumOf { parts[it] * 100.0 * energies[r][it] } / bilan(parts, 100.0).last().masse
                    if (somme > 0.0) energieProduit(parts, r, aliment) / somme else 1.0
                }
                val nouveauCout = if (couts == null) 0.0
                else parts.indices.sumOf { parts[it] * (matieres[it].prixKg ?: 0.0) } /
                        parts.indices.sumOf { parts[it] * energies[0][it] * nouveaux[0] }.coerceAtLeast(1e-9)
                val ecart = facteurs.indices.maxOf { abs(nouveaux[it] / facteurs[it] - 1.0) }
                val ecartCout = if (couts == null) 0.0 else abs(nouveauCout - coutEnergie) / maxOf(nouveauCout, 1e-12)
                // Une formule qui passe d'un côté à l'autre de la limite est comptée humide : c'est la perte la plus forte
                val devientHumide = produitHumide(parts) || (humide && iterations >= 8)
                val stable = ecart < SERRAGE / 4 && ecartCout < 1e-6 && devientHumide == humide
                humide = devientHumide
                if (stable || iterations >= ITERATIONS_MAX) {
                    if (!stable) avis += AvisFabrication("convergence")
                    break
                }
                // Après quelques essais, moyenne des deux derniers : évite d'osciller entre deux formules
                facteurs = if (iterations < 8) nouveaux else DoubleArray(nouveaux.size) { (nouveaux[it] + facteurs[it]) / 2.0 }
                coutEnergie = nouveauCout
            }
        }

        // --- Résultat
        val masseFinale = bilan(parts, 100.0).last().masse
        val facteurLot = config.tailleLot / masseFinale * 100.0
        val bilanLot = bilan(parts, facteurLot)
        val recette = matieres.indices.map { i ->
            LigneRecette(matieres[i], parts[i] * 100.0, parts[i] * facteurLot, matieres[i].prixKg?.let { it * parts[i] * facteurLot })
        }
        val produits = config.references.indices.map { produit(parts, it) }
        val energiesProduit = config.references.indices.map { energieProduit(parts, it, produits[it]) }

        fun partInconnue(r: Int, nutriment: Nutrient): Double {
            val concernes = composantsRatios[nutriment]?.toList() ?: listOf(nutriment)
            return concernes.maxOf { c ->
                val t = teneurs[r][c.label] ?: return@maxOf 0.0
                parts.indices.sumOf { if (t.valeurs[it].isNaN()) parts[it] else 0.0 } * 100.0
            }
        }

        val teneursProduit = nutriments.filter { teneurs[0].getValue(it.label).renseignee }.map { nutriment ->
            val brutes = teneurs[0].getValue(nutriment.label).connues
            val masseNutriment = DoubleArray(n) { parts[it] * 100.0 * brutes[it] }
            val total = masseNutriment.sum()
            val parEtape = retentionsEtapes(nutriment)
            val pertes = if (parEtape == null || total <= 0.0) List(etapes.size) { 0.0 } else {
                val restant = masseNutriment.copyOf()
                List(etapes.size) { e ->
                    var perdu = 0.0
                    for (i in 0 until n) if (matieres[i].etape <= e) {
                        val avant = restant[i]
                        restant[i] = avant * parEtape[e]
                        perdu += avant - restant[i]
                    }
                    100.0 * perdu / total
                }
            }
            val conserve = conservees(0, nutriment)
            TeneurProduit(
                    nutriment = nutriment,
                    valeur = parts.indices.sumOf { parts[it] * 100.0 * conserve[it] } / masseFinale,
                    sansPerte = total / masseFinale,
                    partInconnue = partInconnue(0, nutriment),
                    pertesParEtape = pertes,
                    retentionConservation = stockage(nutriment)
            )
        }

        // Valeurs pour 100 g par l'analyse de ration de l'application (rapports et équations compris)
        suspend fun analyser(aliments: List<AlimentEv>) = config.references.mapIndexed { r, ref ->
            val ration = Ration(espece = ref.espece.label, alimentMutableList = mutableListOf(AlimentRation(aliment = aliments[r], quantite = 100.0)))
            analyserValeursNutritionnellesRationSelective(ration, nutrimentsAvecSeuil(ref).map { it.label }, equationRepository, ref)
        }
        val analyses = analyser(produits)
        // Un manque se juge à la fin du stockage, un excès sur le produit frais
        val analysesStockees = if (config.conservation.agit) analyser(config.references.indices.map { produit(parts, it, stocke = true) }) else analyses
        val seuilsEvalues = seuils.mapNotNull { s ->
            val r = config.references.indexOfFirst { it.uuid == s.reference.uuid }
            val valeur = (if (s.minimum) analysesStockees else analyses)[r][s.nutriment.label]?.valeur ?: return@mapNotNull null
            val comparable = if (s.ratio) valeur else valeur / energiesProduit[r] * 1000.0
            SeuilEvalue(
                    seuil = s,
                    valeur = comparable,
                    respecte = if (s.minimum) comparable >= s.valeur else comparable <= s.valeur,
                    partiel = partInconnue(r, s.nutriment) > 1e-6
            )
        }
        val conformites = config.references.flatMapIndexed { r, ref ->
            config.coefficientsK.flatMap { k ->
                config.poids.map { poids ->
                    evaluerProfil(ref, poids, k, energiesProduit[r], analyses[r], analysesStockees[r], config) { partInconnue(r, it) > 1e-6 }
                }
            }
        }

        avis += avisProduit(config, matieres, parts, humidites, profil, bilanLot, seuils) { r, nutriment ->
            teneurs[r][nutriment.label]?.renseignee ?: true
        }
        if (horsPortee.isNotEmpty()) avis += AvisFabrication("seuilsHorsPortee", listOf(horsPortee.joinToString { nomTraduitNutriment(it) }))
        val activite = ActiviteEau.depuisHumidite(bilanLot.last().humidite)
        val bacteries = AnalyseBacteries.analyser(
                profil, AnalyseBacteries.humidites(etapes, bilanLot),
                matieres.indices.filter { parts[it] > 0.0 }.map { matieres[it].nom to matieres[it].etape }, config.contaminationDepart
        )
        avis += avisConservation(config.conservation, activite, humide, teneursProduit)
        val prixComplet = recette.all { it.part <= 0.0 || it.cout != null }
        return ResultatFabrication(
                configuration = config.copy(matieres = matieres),
                profil = profil,
                recette = recette,
                bilan = bilanLot,
                chaleur = compositionThermique(produits.first())?.let { bilanChaleur(profil, bilanLot, it, config.procede.temperatureInitiale) }.orEmpty(),
                masseMatieres = recette.sumOf { it.masse },
                teneurs = teneursProduit,
                humidite = bilanLot.last().humidite,
                energie = energiesProduit.first(),
                coutKg = if (prixComplet) recette.sumOf { it.cout ?: 0.0 } / config.tailleLot else null,
                seuils = seuilsEvalues,
                conformites = conformites,
                avis = avis.distinct(),
                produit = produits.first().copy(energieParEspece = mapOf(config.references.first().espece.name to energiesProduit.first())),
                activiteEau = activite,
                bacteries = bacteries
        )
    }

    /** Le produit donné seul, à la quantité qui couvre l'énergie : mêmes règles que l'analyse d'une ration. */
    private fun evaluerProfil(
            reference: ReferenceEv,
            poids: Double,
            k: Double,
            energie: Double,
            frais: Map<String, ValeurNutritionnelle>,
            stocke: Map<String, ValeurNutritionnelle>,
            config: ConfigurationFabrication,
            partielle: (Nutrient) -> Boolean
    ): ConformiteProfil {
        val bee = CalculMetabolique.besoinEnergetiqueStandard(poids, reference) ?: throw FabricationException("beeAbsente", listOf(reference.nom))
        val metabolique = CalculMetabolique.poidsMetabolique(poids, reference)
        val quantite = if (energie > 0.0) bee * k / energie * 100.0 else 0.0
        val manques = mutableListOf<String>()
        val nonRenseignes = mutableListOf<String>()
        nutrimentsAvecSeuil(reference).forEach { nutriment ->
            if (nutriment.label in config.besoinsIgnores) return@forEach
            fun conformite(analyse: Map<String, ValeurNutritionnelle>): ConformiteResult? {
                val pour100g = analyse[nutriment.label] ?: return null
                val valeur = if (estNutrimentAnalysisRatio(nutriment)) pour100g else pour100g.copy(valeur = pour100g.valeur * quantite / 100.0)
                return calculerConformite(valeur, reference, bee, poids, metabolique, besoinEnergetiqueCible = bee * k)
            }
            val conformite = conformite(stocke)?.takeIf { it.status == ConformiteStatus.CARENCE }
                    ?: conformite(frais)?.takeIf { it.status != ConformiteStatus.CARENCE } ?: return@forEach
            val carence = conformite.status == ConformiteStatus.CARENCE
            if (config.ignorerOptimax && !carence && !conformite.isCritical) return@forEach
            val niveau = if (carence) (if (conformite.isCritical) "MIN" else "OPTIMIN") else (if (conformite.isCritical) "MAX" else "OPTIMAX")
            val libelle = "${nomTraduitNutriment(nutriment)} $niveau"
            // Un excès reste un excès même si une teneur manque
            if (carence && partielle(nutriment)) nonRenseignes += libelle else manques += libelle
        }
        return ConformiteProfil(reference, poids, k, quantite, manques, nonRenseignes)
    }

    private fun verifier(config: ConfigurationFabrication) {
        if (config.references.isEmpty()) throw FabricationException("sansReferentiel")
        if (config.poids.isEmpty() || config.coefficientsK.isEmpty()) throw FabricationException("grilleVide")
        if (config.matieres.isEmpty()) throw FabricationException("sansMatiere")
        if (config.procede.etapes.isEmpty()) throw FabricationException("sansEtape")
        if (config.procede.etapes.any { erreursEtape(it).isNotEmpty() }) throw FabricationException("etapeInvalide")
        if (!config.tailleLot.isFinite() || config.tailleLot <= 0.0) throw FabricationException("lotInvalide")
        if (!config.conservation.valable) throw FabricationException("conservationInvalide")
        if (!config.contaminationDepart.isFinite()) throw FabricationException("contaminationInvalide")
        if (!config.margeSecurite.isFinite() || config.margeSecurite < 0.0) throw FabricationException("margeInvalide")
        config.matieres.forEach { m ->
            if (!m.minPct.isFinite() || !m.maxPct.isFinite() || m.minPct < 0.0 || m.maxPct > 100.0 || m.minPct > m.maxPct)
                throw FabricationException("bornesInvalides", listOf(m.nom))
        }
        if (config.mode == ModeFormule.RECETTE_FIXE) {
            if (config.matieres.sumOf { it.ciblePct ?: 0.0 } <= 0.0) throw FabricationException("recetteVide")
        } else {
            if (config.matieres.sumOf { it.minPct } > 100.0 + 1e-9) throw FabricationException("minimumsTropHauts")
            if (config.matieres.sumOf { it.maxPct } < 100.0 - 1e-9) throw FabricationException("maximumsTropBas")
        }
        if (config.mode == ModeFormule.MOINDRE_COUT) {
            val sansPrix = config.matieres.filter { it.prixKg == null }
            if (sansPrix.isNotEmpty()) throw FabricationException("prixManquant", listOf(sansPrix.joinToString { it.nom }))
        }
    }

    private fun avisConservation(c: ConservationProduit, activite: ActiviteEau?, humide: Boolean, teneurs: List<TeneurProduit>): List<AvisFabrication> = buildList {
        if (activite != null && activite.moyenne > ActiviteEau.SEUIL_SUR)
            add(AvisFabrication("activiteEau", listOf((round(activite.moyenne * 100.0) / 100.0).toString(), formaterQuantite(ActiviteEau.humiditePour(ActiviteEau.SEUIL_SUR)))))
        if (!c.agit) return@buildList
        // Sauf pour la thiamine, les vitesses viennent de croquettes : un aliment humide a une autre chimie
        if (humide) add(AvisFabrication("conservationHumide"))
        val sansMesure = teneurs.filter { it.nutriment is NutrientVitam && it.sansPerte > 0.0 && VitesseConservation.pour(it.nutriment.label) == null }
        if (sansMesure.isNotEmpty()) add(AvisFabrication("conservationSansMesure", listOf(sansMesure.joinToString { nomTraduitNutriment(it.nutriment) }), alerte = false))
    }

    private fun avisProduit(
            config: ConfigurationFabrication,
            matieres: List<MatierePremiere>,
            parts: DoubleArray,
            humidites: List<Double?>,
            profil: ProfilThermique,
            bilan: List<BilanMatiere>,
            seuils: List<SeuilFormule>,
            renseigne: (Int, Nutrient) -> Boolean
    ): List<AvisFabrication> = buildList {
        addAll(avisProcede(config.procede, profil))
        val sansHumidite = matieres.indices.filter { parts[it] > 0.0 && humidites[it] == null }
        if (sansHumidite.isNotEmpty()) add(AvisFabrication("humiditeInconnue", listOf(sansHumidite.joinToString { matieres[it].nom })))
        bilan.filter { it.humiditeHorsPortee }.forEach { b ->
            val detente = config.procede.etapes[b.etape].type == TypeEtape.EXTRUSION && b.eauRetiree > 0.0
            add(AvisFabrication(if (detente) "detenteTropSeche" else "humiditeHorsPortee", listOf((b.etape + 1).toString(), formaterQuantite(b.humidite))))
        }
        // Aucune formule ne peut convenir à tous les profils : la densité minimale de l'un dépasse
        // la densité maximale d'un autre
        val contradictoires = seuils.filter { !it.ratio }.groupBy { it.nutriment.label }.values.mapNotNull { groupe ->
            val minimum = groupe.filter { it.niveau == Reflevel.MIN || it.niveau == Reflevel.OPTIMIN }.maxOfOrNull { it.valeur }
            val maximum = groupe.filter { it.niveau == Reflevel.MAX }.minOfOrNull { it.valeur }
            if (minimum != null && maximum != null && minimum > maximum) nomTraduitNutriment(groupe.first().nutriment) else null
        }
        if (contradictoires.isNotEmpty()) add(AvisFabrication("seuilsContradictoires", listOf(contradictoires.joinToString())))
        val inconnus = seuils.filter { s ->
            !s.ratio && !renseigne(config.references.indexOfFirst { it.uuid == s.reference.uuid }, s.nutriment)
        }.map { nomTraduitNutriment(it.nutriment) }.distinct()
        if (inconnus.isNotEmpty()) add(AvisFabrication("sansDonnee", listOf(inconnus.joinToString())))
        if (config.energie == ModeEnergie.EQUATION_COMPLET) {
            val sans = config.references.filter { it.equationDEcom?.equationScript.isNullOrBlank() }
            if (sans.isNotEmpty()) add(AvisFabrication("equationAbsente", listOf(sans.joinToString { it.nom })))
        }
        if (config.references.any { it.espece == Espece.CHAT } && config.procede.etapes.any { it.type == TypeEtape.STERILISATION })
            add(AvisFabrication("taurineChat", alerte = false))
        val naturelles = vitaminesNaturelles(config, matieres, parts, profil)
        if (naturelles.isNotEmpty()) add(AvisFabrication("vitaminesNaturelles", listOf(naturelles.joinToString { nomTraduitNutriment(it) })))
        // Publications contradictoires : aucune perte mesurée dans un essai, plus de la moitié perdue dans un autre.
        // Elles portent sur un prémélange : l'avis précédent suffit pour les formes naturelles
        val stables = listOf(NutrientVitam.VITB9, NutrientVitam.VITB12).filter { it !in naturelles }.map { it.label }
        if (config.procede.etapes.any { it.type == TypeEtape.STERILISATION } &&
                stables.any { label -> config.cinetiques.none { it.nutriment == label && it.active && (it.dReference != null || it.perteSaisie) } })
            add(AvisFabrication("vitaminesB9B12Conserve", alerte = false))
    }

    /**
     * Vitamines apportées surtout (plus de la moitié) par des ingrédients naturels qui passent par la chaleur, alors
     * que la perte calculée est celle de la forme d'un prémélange. Une perte ou un D choisis par l'utilisateur
     * valent pour sa recette : plus rien à signaler. Un prémélange se reconnaît à son type (complémentaire). Une étape
     * qui refroidit un produit encore chaud (enrobage) ne compte pas.
     */
    private fun vitaminesNaturelles(
            config: ConfigurationFabrication, matieres: List<MatierePremiere>, parts: DoubleArray, profil: ProfilThermique
    ): List<NutrientVitam> = FORMES_NATURELLES_FRAGILES.filter { (vitamine, seuil) ->
        val proposee = CinetiqueNutriment.PAR_DEFAUT.first { it.nutriment == vitamine.label }
        if (config.cinetiques.any { it.nutriment == vitamine.label && it.active && (it.perteSaisie || it.dReference != proposee.dReference) }) return@filter false
        val apports = matieres.indices.map { parts[it] * (matieres[it].aliment.getNutrient(vitamine) ?: 0.0) }
        val chauffantes = config.procede.etapes.indices.filter { config.procede.etapes[it].consigne >= seuil && profil.temperatureMax(it) >= seuil }
        val naturels = matieres.indices.filter { i ->
            matieres[i].aliment.typeAliment != FoodKind.COMPLET && matieres[i].aliment.typeAliment != FoodKind.COMPLEMENTAIRE &&
                    chauffantes.any { it >= matieres[i].etape }
        }
        naturels.sumOf { apports[it] } > apports.sum() / 2.0
    }.keys.toList()

    companion object {
        /**
         * Vitamines dont la forme naturelle se perd plus vite que celle d'un prémélange, et température du cœur (°C)
         * à partir de laquelle le signaler : repères arrondis, d'après les essais des sources `…Naturelle` de [SourcesThermiques].
         */
        private val FORMES_NATURELLES_FRAGILES = mapOf(
                NutrientVitam.VITE to 100.0, NutrientVitam.VITB6 to 100.0, NutrientVitam.VITB9 to 70.0, NutrientVitam.VITB12 to 100.0
        )

        /** Marge numérique des seuils dans le programme linéaire. */
        private const val SERRAGE = 2e-4
        private const val ITERATIONS_MAX = 40

        /** Avis qui ne dépendent que du procédé (affichés avant tout calcul de formule). */
        fun avisProcede(procede: ProcedeFabrication, profil: ProfilThermique): List<AvisFabrication> = buildList {
            if (procede.etapes.any { it.type == TypeEtape.STERILISATION } && profil.f0 < ProfilThermique.F0_MINIMAL)
                add(AvisFabrication("f0Insuffisant", listOf(formaterQuantite(profil.f0))))
            if (procede.etapes.any { it.type == TypeEtape.PASTEURISATION } && profil.p70 < ProfilThermique.P70_REPERE)
                add(AvisFabrication("p70Insuffisant", listOf(formaterQuantite(profil.p70))))
            procede.etapes.forEachIndexed { i, e ->
                if (e.type != TypeEtape.CONGELATION) return@forEachIndexed
                val sortie = profil.temperatureSortie(i)
                if (!e.gele) add(AvisFabrication("congelationTiede", listOf((i + 1).toString(), formaterQuantite(MILIEU_CONGELATION_MAX))))
                else if (sortie > cibleCongelation(e.consigne) + 0.5) add(AvisFabrication("congelationIncomplete", listOf((i + 1).toString(), formaterQuantite(sortie))))
            }
            // Sans stérilisation, des spores survivent : elles germent si le cœur reste tiède
            if (procede.etapes.any { it.type == TypeEtape.PASTEURISATION } && procede.etapes.none { it.type == TypeEtape.STERILISATION }) {
                val fin = profil.points.last().produit
                val tiede = profil.dureeRefroidissement(ProfilThermique.FROID_HAUT, ProfilThermique.FROID_BAS)
                if (tiede > ProfilThermique.FROID_DUREE_MAX) add(AvisFabrication("refroidissementLent", listOf(formaterQuantite(tiede))))
                else if (fin > ProfilThermique.FROID_BAS) add(AvisFabrication("refroidissementIncomplet", listOf(formaterQuantite(fin))))
            }
        }
    }
}
