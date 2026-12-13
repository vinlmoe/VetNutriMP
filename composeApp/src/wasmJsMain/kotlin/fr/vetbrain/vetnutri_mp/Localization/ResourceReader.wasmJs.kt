package fr.vetbrain.vetnutri_mp.Localization

import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope

/**
 * Ressources de la version web : seules les traductions (`strings_*.json`) sont servies avec le site ;
 * `main` les télécharge avant d'afficher l'interface et les dépose ici. Les données initiales des
 * applications installées ne sont pas embarquées (la version web lit la base partagée du serveur).
 */
object RessourcesWeb {
    private val contenus = mutableMapOf<String, String>()

    fun deposer(nom: String, contenu: String) {
        contenus[nom] = contenu
    }

    fun lire(nom: String): String? = contenus[nom]
}

actual open class ResourceReader actual constructor() {
    actual open fun readResource(name: String): String =
            RessourcesWeb.lire(name) ?: throw IllegalStateException("Ressource absente de la version web : $name")

    actual open fun readResourceOptimized(name: String): String = readResource(name)

    actual open fun readApiEnvelopeOptimized(name: String): ApiEnvelope =
            throw UnsupportedOperationException("Pas de données initiales dans la version web.")

    actual open fun readJsonVersion(name: String): String? = null

    actual open fun readUserFile(filename: String): String? = null

    actual open fun writeUserFile(filename: String, content: String): Boolean = false
}
