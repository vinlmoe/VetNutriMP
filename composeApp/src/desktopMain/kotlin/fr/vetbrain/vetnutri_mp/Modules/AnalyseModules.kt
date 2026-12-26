package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Data.CalculMetabolique
import fr.vetbrain.vetnutri_mp.Data.ConformiteStatus
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.EquationSource
import fr.vetbrain.vetnutri_mp.Data.NiveauBorne
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.RationAnalysisCalculations
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Data.VariablesEtape
import fr.vetbrain.vetnutri_mp.Data.analyserValeursNutritionnellesRationAvecEquations
import fr.vetbrain.vetnutri_mp.Data.calculerBesoinAbsolu
import fr.vetbrain.vetnutri_mp.Data.calculerConformite
import fr.vetbrain.vetnutri_mp.Data.calculerContributionsIngredients
import fr.vetbrain.vetnutri_mp.Data.calculerPositionsReferences
import fr.vetbrain.vetnutri_mp.Data.defaultEnergyNeed
import fr.vetbrain.vetnutri_mp.Data.estNutrimentAnalysisRatio
import fr.vetbrain.vetnutri_mp.Enumer.AAEnum
import fr.vetbrain.vetnutri_mp.Enumer.CustomNutrient
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientAnalysis
import fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMin
import fr.vetbrain.vetnutri_mp.Enumer.NutrientOther
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Enumer.Reflevel
import fr.vetbrain.vetnutri_mp.Enumer.UnitReqEnum
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.EquationEvaluator

/** Nutriments de l'application, dans l'ordre de ses écrans ; les personnalisés viennent après. */
internal fun nutrimentsDeLApplication(): List<Nutrient> =
    NutrientMain.entries + NutrientMacro.entries + NutrientMin.entries + NutrientVitam.entries +
        NutrientLipid.entries + AAEnum.entries + NutrientAnalysis.entries + NutrientOther.entries

internal fun uniteDe(n: Nutrient): String = if (n is CustomNutrient) n.unite else n.ue.displayName.ifBlank { n.unite }

/** Apport d'un nutriment et ses seuils, par jour ou dans l'unité demandée à [AnalyseRation.exprimer]. */
internal data class LigneAnalyse(
    val nutriment: Nutrient,
    val valeur: Double,
    val complet: Boolean,
    val statut: ConformiteStatus? = null,
    val critique: Boolean? = null,
    val min: Double? = null,
    val optimin: Double? = null,
    val optimax: Double? = null,
    val max: Double? = null,
    val maladieMin: Double? = null,
    val maladieMax: Double? = null,
    val pctBas: Double? = null,
    val niveauBas: NiveauBorne? = null,
    val pctHaut: Double? = null,
    val niveauHaut: NiveauBorne? = null,
    val unite: String = uniteDe(nutriment)
) {
    val etiquette: String get() = nutriment.label
    val rapport: Boolean get() = estNutrimentAnalysisRatio(nutriment)
    val aSeuil: Boolean get() = listOf(min, optimin, optimax, max, maladieMin, maladieMax).any { it != null }

    /** Teneur inconnue dans tous les aliments : l'application la compte pour zéro, un document le dit. */
    val sansDonnee: Boolean get() = !complet && valeur == 0.0

    /** Un aliment au moins n'a pas de teneur connue : l'apport est un minimum. */
    val minimum: Boolean get() = !complet && !rapport && valeur != 0.0

    val carence: Boolean get() = statut == ConformiteStatus.CARENCE || statut == ConformiteStatus.CARENCE_MALADIE
    val exces: Boolean get() = statut == ConformiteStatus.EXCES || statut == ConformiteStatus.EXCES_MALADIE

    fun diviser(par: Double?, suffixe: String): LigneAnalyse {
        fun d(x: Double?): Double? = if (x == null || par == null) null else x / par
        return copy(
            valeur = d(valeur) ?: Double.NaN, min = d(min), optimin = d(optimin), optimax = d(optimax), max = d(max),
            maladieMin = d(maladieMin), maladieMax = d(maladieMax), unite = unite + suffixe
        )
    }
}

/** Énergie d'une ration, telle que l'écran d'analyse la calcule (kcal par jour, g par jour). */
internal data class BilanRation(
    val poids: Double?,
    val poidsMetabolique: Double?,
    val besoinEntretien: Double?,
    val coefficient: Double,
    val besoinApresK: Double?,
    val energieAdditionnelle: Double,
    val besoin: Double?,
    val apport: Double,
    val quantite: Double
) {
    val couverture: Double? = besoin?.takeIf { it > 0 }?.let { RationAnalysisCalculations.calculerPourcentageCouverture(apport, it) }
    val densite: Double? = if (quantite > 0) apport / quantite * 1000 else null
}

/** À quoi rapporter un apport. [cle] : fin du nom d'une valeur dans un document (« PROTEINE.densite »). */
internal enum class Expression(val cle: String) {
    JOUR("jour"), KG("kg"), KG_METABOLIQUE("kg_metabolique"), ENTRETIEN("1000kcal"), DENSITE("densite");

    companion object {
        fun de(cle: String): Expression? = entries.firstOrNull { it.cle.equals(cle, ignoreCase = true) }
    }
}

/** Part d'un aliment de la ration dans un apport ; [rang] : sa ligne dans la ration. */
internal data class Contribution(val rang: Int, val apport: Double, val part: Double)

/** Analyse d'une ration, faite par les mêmes fonctions que l'écran d'analyse. */
internal class AnalyseRation(
    val ration: Ration,
    val reference: ReferenceEv?,
    val bilan: BilanRation,
    val lignes: List<LigneAnalyse>,
    private val equations: EquationSource
) {
    fun ligne(etiquette: String): LigneAnalyse? = lignes.firstOrNull { it.etiquette == etiquette }

    /** Apports et seuils dans une autre unité ; les rapports et l'énergie ne changent pas. */
    fun exprimer(expression: Expression): List<LigneAnalyse> {
        val (par, suffixe) = when (expression) {
            Expression.JOUR -> return lignes
            Expression.KG -> bilan.poids to "/kg"
            Expression.KG_METABOLIQUE -> bilan.poidsMetabolique to translate("documents.unite.parKgMetabolique")
            Expression.ENTRETIEN -> bilan.besoinEntretien?.div(1000) to "/1000 kcal"
            Expression.DENSITE -> (bilan.apport / 1000) to translate("documents.unite.pourDensite")
        }
        return lignes.map { if (it.rapport || it.nutriment == NutrientMain.ENERGIE) it else it.diviser(par?.takeIf { p -> p > 0 }, suffixe) }
    }

    suspend fun contributions(nutriment: Nutrient): List<Contribution> {
        val parts = calculerContributionsIngredients(ration, nutriment, reference, equations)
        val total = parts.sumOf { it.contribution }
        return parts.map { Contribution(it.index, it.contribution, it.contribution / total * 100) }
    }
}

/**
 * Même enchaînement que l'écran d'analyse et que `BilanPlanEvolutif`. [ration] porte ses aliments ;
 * sans référentiel, les apports sont connus, pas les besoins ni les seuils.
 */
internal suspend fun analyserRation(
    consultation: ConsultationEv, ration: Ration, reference: ReferenceEv?, maladies: List<ReferenceEv>,
    equations: EquationSource
): AnalyseRation {
    val vue = VariablesEtape.consultationPourEtape(consultation, ration)
    val poids = vue.effectiveWeight
    val mw = if (poids == null || reference == null) null else CalculMetabolique.poidsMetabolique(poids, reference, vue.suppVarp)
    val bee = if (poids == null || reference == null) null else CalculMetabolique.besoinEnergetiqueStandard(poids, reference, vue.suppVarp)
    val k = RationAnalysisCalculations.calculerCoefficientGlobal(vue)
    val apresK = RationAnalysisCalculations.calculerBesoinApresK(bee, k)
    val additionnelle = if (poids != null && bee != null && apresK != null && mw != null) {
        EquationEvaluator.calculerEnergieAdditionnelle(
            referencesMaladies = maladies, poidsCorps = poids, besoinEnergetiqueApresK = apresK,
            besoinEnergetiqueStandard = bee, poidsMetabolique = mw, variablesSupp = vue.suppVarp, ration = ration,
            referenceEv = reference, equationRepository = equations
        )
    } else 0.0
    val total = RationAnalysisCalculations.calculerBesoinTotal(apresK, additionnelle)
    val bilan = BilanRation(
        poids = poids, poidsMetabolique = mw, besoinEntretien = bee, coefficient = k, besoinApresK = apresK,
        energieAdditionnelle = additionnelle, besoin = total,
        apport = EquationEvaluator.calculerApportEnergetiqueRation(ration, equations, reference),
        quantite = ration.alimentMutableList.sumOf { it.quantite }
    )

    val valeurs = analyserValeursNutritionnellesRationAvecEquations(ration, equations, reference)
    val (basses, hautes) = calculerPositionsReferences(valeurs.values, reference, bee, poids, mw, maladies)
    val connues = nutrimentsDeLApplication().map { it.label }
    // L'analyse rend aussi des grandeurs intermédiaires de l'énergie : elles n'ont pas de sens dans un document
    val personnels = valeurs.filterValues { it.nutriment is CustomNutrient }.keys - connues.toSet()
    val lignes = (connues + personnels.sorted()).mapNotNull { etiquette ->
        val v = valeurs[etiquette] ?: return@mapNotNull null
        fun seuil(r: ReferenceEv?, niveau: Reflevel): Double? {
            if (r == null || !r.contientNutriment(v.nutriment, niveau)) return null
            val quantite = r.obtenirNutriment(v.nutriment, niveau)
            return if (estNutrimentAnalysisRatio(v.nutriment)) quantite
            else calculerBesoinAbsolu(quantite, UnitReqEnum.getById(r.obtenirUniteNutriment(v.nutriment, niveau)), bee, poids, mw)
        }
        val conformite = calculerConformite(v, reference, bee, poids, mw, maladies, total)
        LigneAnalyse(
            nutriment = v.nutriment, valeur = v.valeur, complet = v.complete,
            statut = conformite?.status, critique = conformite?.isCritical,
            // L'énergie, sans seuil au référentiel, est jugée à ±10 % du besoin total
            min = seuil(reference, Reflevel.MIN) ?: defaultEnergyNeed(v.nutriment, Reflevel.MIN, total), optimin = seuil(reference, Reflevel.OPTIMIN),
            optimax = seuil(reference, Reflevel.OPTIMAX),
            max = seuil(reference, Reflevel.MAX) ?: defaultEnergyNeed(v.nutriment, Reflevel.MAX, total),
            maladieMin = maladies.mapNotNull { seuil(it, Reflevel.MIN) }.maxOrNull(),
            maladieMax = maladies.mapNotNull { seuil(it, Reflevel.MAX) }.minOrNull(),
            pctBas = basses[etiquette]?.pourcentage, niveauBas = basses[etiquette]?.niveau,
            pctHaut = hautes[etiquette]?.pourcentage, niveauHaut = hautes[etiquette]?.niveau
        ).takeUnless { it.sansDonnee && !it.aSeuil }
    }
    return AnalyseRation(ration, reference, bilan, lignes, equations)
}
