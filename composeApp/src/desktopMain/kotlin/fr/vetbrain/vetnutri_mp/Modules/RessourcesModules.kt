package fr.vetbrain.vetnutri_mp.Modules

import fr.vetbrain.vetnutri_mp.Localization.translate

private val TEXTE_A_TRADUIRE = Regex("""\{\{([a-z][A-Za-z0-9]*(?:\.[A-Za-z0-9]+)+)\}\}""")

/**
 * Fichier livré dans `resources/modules` ; « {{clé}} » y est remplacé par son texte dans la langue de
 * l'interface, passé par [ecrire] (guillemets doublés dans une macro…).
 */
internal fun ressourceModule(nom: String, ecrire: (String) -> String = { it }): String {
    val flux = LienDocuments::class.java.getResourceAsStream("/modules/$nom") ?: error("Ressource absente : modules/$nom")
    val texte = flux.use { it.readBytes().decodeToString() }
    return TEXTE_A_TRADUIRE.replace(texte) { ecrire(translate(it.groupValues[1])) }
}
