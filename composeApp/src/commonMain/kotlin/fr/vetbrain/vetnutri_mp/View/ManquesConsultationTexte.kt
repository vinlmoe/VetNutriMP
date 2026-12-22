package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Data.ManquesConsultation
import fr.vetbrain.vetnutri_mp.Enumer.VariableKind
import fr.vetbrain.vetnutri_mp.Localization.translate

/** Nom en clair d'une variable d'équation, avec son unité (« Poids adulte (kg) » et non « AW »). */
fun nomVariable(variable: VariableKind): String = translate("variable.nom.${variable.name}")

/** Ce qui manque à une consultation, un élément par entrée. */
fun ManquesConsultation.enTexte(): List<String> = buildList {
    if (date) add(translate("consultation.manque.date"))
    if (poids) add(translate("consultation.manque.poids"))
    if (referentiel) add(translate("consultation.manque.referentiel"))
    variables.forEach { add(nomVariable(it)) }
    if (groupes.isNotEmpty()) add(translate("consultation.manque.groupes", groupes.joinToString()))
}
