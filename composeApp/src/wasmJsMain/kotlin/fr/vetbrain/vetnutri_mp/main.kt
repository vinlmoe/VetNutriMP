package fr.vetbrain.vetnutri_mp

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import fr.vetbrain.vetnutri_mp.EnLigne.ConteneurWeb
import fr.vetbrain.vetnutri_mp.EnLigne.InstantaneNavigateur
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.RessourcesWeb
import fr.vetbrain.vetnutri_mp.Sync.configurerClientSync
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.corrigerSelectionDesChamps
import fr.vetbrain.vetnutri_mp.Utils.langueDuNavigateur
import fr.vetbrain.vetnutri_mp.Utils.masquerAttente
import fr.vetbrain.vetnutri_mp.Utils.noterErreursDejaSignalees
import fr.vetbrain.vetnutri_mp.Utils.origineDuSite
import fr.vetbrain.vetnutri_mp.Utils.retirerCadreImpression
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.View.AppWeb
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch

/** Langues dont le site sert les textes (`strings_<langue>.json`, à côté de `index.html`). */
private val LANGUES = setOf("fr", "en", "zh", "de", "es", "it", "ja", "ro", "uk")

private fun lireTexteJs(adresse: String): Promise<JsString?> = js(
        """fetch(adresse, { credentials: 'same-origin' }).then(r => r.ok ? r.text() : null).catch(() => null)"""
)

private suspend fun lireTexte(adresse: String): String? = lireTexteJs(adresse).await<JsString?>()?.toString()

/**
 * Point d'entrée de la version web : textes de l'interface, puis l'application dans l'élément
 * `vetnutri` de `index.html`. Aucune donnée n'est gardée sur le poste : la session est le cookie
 * du navigateur, les données sont relues sur le serveur à chaque ouverture.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    corrigerSelectionDesChamps()
    noterErreursDejaSignalees()
    MainScope().launch {
        val langue = langueDuNavigateur().substringBefore('-').lowercase().takeIf { it in LANGUES } ?: "fr"
        for (nom in setOf("strings_fr.json", "strings_$langue.json")) {
            try {
                lireTexte(nom)?.let { RessourcesWeb.deposer(nom, it) }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("main", "Textes $nom illisibles : ${e.message}")
            }
        }
        LocalizationManager.initialize(langue)
        val conteneur = ConteneurWeb(
                http = HttpClient(Js) { configurerClientSync() },
                adresseServeur = origineDuSite(),
                chargerInstantane = { InstantaneNavigateur.charger() }
        )
        conteneur.nettoyagePage = ::retirerCadreImpression
        ComposeViewport(viewportContainerId = "vetnutri") {
            if (fr.vetbrain.vetnutri_mp.Essai.galerieDemandee()) fr.vetbrain.vetnutri_mp.Essai.GalerieGraphique() else AppWeb(conteneur)
        }
        masquerAttente()
    }
}
