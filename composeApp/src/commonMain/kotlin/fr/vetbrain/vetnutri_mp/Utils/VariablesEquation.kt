package fr.vetbrain.vetnutri_mp.Utils

import fr.vetbrain.vetnutri_mp.Enumer.CustomNutrient
import fr.vetbrain.vetnutri_mp.Enumer.CustomNutrientRegistry
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientLipid
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMacro
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMin
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Enumer.VariableKind
import fr.vetbrain.vetnutri_mp.Localization.translateEnum

/**
 * Variables qu'une équation peut citer : exactement celles qu'`EquationEvaluator` renseigne au
 * calcul. Une autre variable donnerait une équation sans résultat ; l'éditeur la signale et ne la
 * propose pas.
 */
object VariablesEquation {
    /** Nutriments renseignés au calcul (nutriments personnalisés compris). */
    fun nutriments(): List<Nutrient> =
            NutrientMain.entries + NutrientLipid.entries + NutrientVitam.entries + NutrientMacro.entries +
                    NutrientMin.entries + CustomNutrientRegistry.all()

    private fun variableAnimal(nom: String): VariableKind? =
            VariableKind.entries.find { it.label == nom || it.variable == nom }

    fun estNutriment(nom: String): Boolean = nutriments().any { it.label == nom }

    fun estConnue(nom: String): Boolean = variableAnimal(nom) != null || estNutriment(nom)

    /** « Semaine de gestation (wG) », « Protéines (PROTEINE) » ; null si la variable est inconnue. */
    fun libelle(nom: String): String? =
            variableAnimal(nom)?.let { "${it.translateEnum()} (${it.label})" }
                    ?: nutriments().find { it.label == nom }?.let {
                        "${if (it is CustomNutrient) it.nameToString() else it.translateEnum()} ($nom)"
                    }

    /** Liste du menu « Ajouter une variable » : libellé affiché → texte ajouté au script. */
    fun proposees(): List<Pair<String, String>> =
            (VariableKind.entries.map { it.label } + nutriments().map { it.label })
                    .distinct()
                    .map { (libelle(it) ?: it) to it }
                    .sortedBy { Recherche.normaliser(it.first) }
}
