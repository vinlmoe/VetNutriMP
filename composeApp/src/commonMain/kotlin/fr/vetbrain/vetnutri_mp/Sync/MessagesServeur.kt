package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.translate

/**
 * Message d'un refus du serveur dans la langue de l'interface. Le serveur n'écrit qu'en français, avec un code
 * stable : son texte, plus précis, est gardé en français ; ailleurs, la clé `serveur.<code>` le traduit (à défaut,
 * le texte du serveur vaut mieux que rien). Un code ajouté au serveur s'ajoute aux clés `serveur.…`.
 */
internal fun messageDuServeur(code: String, message: String, statut: Int): String {
    val traduit = if (code.isBlank()) null else "serveur.$code".let { cle -> translate(cle).takeIf { it != cle } }
    if (message.isNotBlank()) return if (LocalizationManager.currentLocale == "fr") message else traduit ?: message
    return traduit ?: when (statut) {
        401 -> translate("sync.erreur.sessionExpiree")
        403 -> translate("sync.erreur.nonAutorise")
        404 -> translate("serveur.not_found")
        429 -> translate("sync.erreur.tropDeDemandes")
        503 -> translate("sync.erreur.serveurOccupe")
        else -> translate("sync.erreur.serveur", "$statut")
    }
}
