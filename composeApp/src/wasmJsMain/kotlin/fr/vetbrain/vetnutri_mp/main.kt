package fr.vetbrain.vetnutri_mp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import fr.vetbrain.vetnutri_mp.EnLigne.ConteneurWeb
import fr.vetbrain.vetnutri_mp.EnLigne.InstantaneNavigateur
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Localization.RessourcesWeb
import fr.vetbrain.vetnutri_mp.Modules.OutilEnLigne
import fr.vetbrain.vetnutri_mp.Modules.PolicesFigures
import fr.vetbrain.vetnutri_mp.Sync.configurerClientSync
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.corrigerSelectionDesChamps
import fr.vetbrain.vetnutri_mp.Utils.garderLaFrappeRapide
import fr.vetbrain.vetnutri_mp.Utils.langueDuNavigateur
import fr.vetbrain.vetnutri_mp.Utils.masquerAttente
import fr.vetbrain.vetnutri_mp.Utils.noterErreursDejaSignalees
import fr.vetbrain.vetnutri_mp.Utils.origineDuSite
import fr.vetbrain.vetnutri_mp.Utils.ancreDeLaPage
import fr.vetbrain.vetnutri_mp.Utils.effacerAncreDeLaPage
import fr.vetbrain.vetnutri_mp.Utils.retirerCadreImpression
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.View.AppWeb
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import kotlin.js.Promise
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch

private fun lireTexteJs(adresse: String): Promise<JsString?> = js(
        """fetch(adresse, { credentials: 'same-origin' }).then(r => r.ok ? r.text() : null).catch(() => null)"""
)

private fun lireOctetsJs(adresse: String): Promise<JsAny?> = js(
        """fetch(adresse, { credentials: 'same-origin' }).then(r => r.ok ? r.arrayBuffer() : null).then(b => b ? new Int8Array(b) : null).catch(() => null)"""
)

private fun tailleOctets(octets: JsAny): Int = js("octets.length")

private fun octetA(octets: JsAny, indice: Int): Byte = js("octets[indice]")

/** Fichier du site lu en octets ; null s'il est absent ou illisible. */
private suspend fun lireOctets(adresse: String): ByteArray? {
    val octets = lireOctetsJs(adresse).await<JsAny?>() ?: return null
    return ByteArray(tailleOctets(octets)) { octetA(octets, it) }
}

/**
 * Police de secours servie par le site : la police intégrée au moteur de dessin est un extrait de
 * Roboto sans les exposants ni les indices (kg⁰·⁷⁵, 10⁻³, H₂O), affichés en carrés sans elle.
 */
private const val POLICE_DE_SECOURS = "polices/Roboto-Regular.ttf"

private suspend fun lireTexte(adresse: String): String? = lireTexteJs(adresse).await<JsString?>()?.toString()

/**
 * Point d'entrée de la version web : textes de l'interface, puis l'application dans l'élément
 * `vetnutri` de `index.html`. Aucune donnée n'est gardée sur le poste : la session est le cookie
 * du navigateur, les données sont relues sur le serveur à chaque ouverture.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    corrigerSelectionDesChamps()
    garderLaFrappeRapide()
    noterErreursDejaSignalees()
    MainScope().launch {
        val langue = langueDuNavigateur().substringBefore('-').lowercase().takeIf { it in LocalizationManager.LANGUES_PROPOSEES } ?: "fr"
        // Une clé absente de la langue choisie s'affiche en anglais, puis en français
        val langues = if (langue == "fr") setOf("fr") else setOf("fr", "en", langue)
        for (nom in langues.map { "strings_$it.json" }) {
            try {
                lireTexte(nom)?.let { RessourcesWeb.deposer(nom, it) }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("main", "Textes $nom illisibles : ${e.message}")
            }
        }
        LocalizationManager.initialize(langue)
        val police = try {
            lireOctets(POLICE_DE_SECOURS)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("main", "Police de secours illisible : ${e.message}")
            null
        }
        val conteneur = ConteneurWeb(
                http = HttpClient(Js) { configurerClientSync() },
                adresseServeur = origineDuSite(),
                chargerInstantane = { InstantaneNavigateur.charger() }
        )
        conteneur.nettoyagePage = ::retirerCadreImpression
        val ancre = ancreDeLaPage()
        conteneur.inscriptionDemandee = ancre == "#inscription"
        // Retour d'une connexion par Google ou Apple : ticket à usage unique, retiré de l'adresse
        // (historique, rechargement de la page) dès qu'il est lu.
        if (ancre.startsWith("#externe=")) conteneur.ticketConnexionExterne = ancre.removePrefix("#externe=").takeIf { it.isNotBlank() }
        if (ancre.startsWith("#externe-erreur=")) conteneur.erreurConnexionExterne = ancre.removePrefix("#externe-erreur=")
        if (ancre.startsWith("#externe")) effacerAncreDeLaPage()
        // Lien d'un cas ou d'une boîte de dépôt : il vaut accès, il ne reste ni dans l'adresse ni
        // dans l'historique ; l'écran des cas le propose après la connexion.
        if (ancre.startsWith("#cas=") || ancre.startsWith("#depot=")) {
            fr.vetbrain.vetnutri_mp.Cas.LienRecuParLAdresse.retenir(origineDuSite().trimEnd('/') + "/" + ancre)
            effacerAncreDeLaPage()
        }
        // Connexion en vrais champs de la page (gestionnaire de mots de passe du navigateur)
        if (!fr.vetbrain.vetnutri_mp.Essai.galerieDemandee()) {
            fr.vetbrain.vetnutri_mp.Components.ConnexionNavigateur.formulaire = fr.vetbrain.vetnutri_mp.Utils.formulaireConnexionDeLaPage()
        }
        ComposeViewport(viewportContainerId = "vetnutri") {
            // La police de secours s'enregistre avant le premier texte (sinon il faudrait le redessiner).
            val polices = androidx.compose.ui.platform.LocalFontFamilyResolver.current
            var policesPretes by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(police == null) }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                if (police != null) {
                    try {
                        polices.preload(androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.platform.Font("RobotoComplet", police)))
                    } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        AppLog.w("main", "Police de secours refusée : ${e.message}")
                    }
                    policesPretes = true
                }
            }
            if (!policesPretes) return@ComposeViewport
            PolicesFigures.resolveur = polices
            if (fr.vetbrain.vetnutri_mp.Essai.galerieDemandee()) fr.vetbrain.vetnutri_mp.Essai.GalerieGraphique() else AppWeb(conteneur, ::OutilEnLigne)
        }
        masquerAttente()
    }
}
