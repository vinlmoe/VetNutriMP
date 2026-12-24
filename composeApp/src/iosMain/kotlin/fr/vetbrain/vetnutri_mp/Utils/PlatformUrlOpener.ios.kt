package fr.vetbrain.vetnutri_mp.Utils

import fr.vetbrain.vetnutri_mp.Localization.translate
import platform.Foundation.NSURL
import platform.UIKit.UIApplication

/**
 * Implémentation iOS pour PlatformUrlOpener
 * Fonctionnalité complète sur iOS
 */
actual object PlatformUrlOpener {
    actual fun openUrl(url: String) {
        try {
            val nsUrl = NSURL.URLWithString(url)
                ?: throw UpdateException(translate("lien.adresseRefusee", url))
            
            UIApplication.sharedApplication.openURL(nsUrl)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw UpdateException(translate("lien.ouvertureImpossible", url), e)
        }
    }
}