package fr.vetbrain.vetnutri_mp.Utils

import fr.vetbrain.vetnutri_mp.Localization.translate
import java.awt.Desktop
import java.net.URI

actual object PlatformUrlOpener {
    actual fun openUrl(url: String) {
        try {
            val schema = URI(url.trim()).scheme?.lowercase()
            if (schema != "https" && schema != "http" && schema != "mailto") {
                throw UpdateException(translate("lien.adresseRefusee", url))
            }
            val desktop = Desktop.getDesktop()
            if (desktop.isSupported(Desktop.Action.BROWSE)) {
                desktop.browse(URI(url))
            } else {
                // Fallback pour les systèmes sans Desktop
                val os = System.getProperty("os.name").lowercase()
                // Commande et adresse en arguments séparés (jamais une ligne de commande
                // recomposée : une adresse avec des espaces y ajouterait des arguments).
                val commande = when {
                    os.contains("mac") -> listOf("open", url)
                    os.contains("win") -> listOf("rundll32", "url.dll,FileProtocolHandler", url)
                    else -> listOf("xdg-open", url)
                }
                ProcessBuilder(commande).start()
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw UpdateException(translate("lien.ouvertureImpossible", url), e)
        }
    }
}
