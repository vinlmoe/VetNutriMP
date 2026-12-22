package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLPathPart
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// --- Modèles de l'API (server/README.md), communs aux applications installées et à la version web ---

@Serializable
data class CompteApi(
        val id: String,
        val email: String,
        val displayName: String? = null,
        val status: String? = null,
        val role: String? = null,
        val totpEnabled: Boolean = false
)

/** Espace (personnel, cabinet, école) et rôle du compte dans cet espace. */
@Serializable
data class EspaceApi(
        val id: String,
        val type: String,
        val name: String,
        val role: String? = null,
        /** Clinique ou école fermée par un responsable : tout est effacé à cette date. */
        val closingAt: String? = null,
        /** Double authentification exigée des membres à partir de cette date ; null : non. */
        val totpRequiredFrom: String? = null
)

@Serializable
data class ProfilApi(
        val user: CompteApi,
        val status: String? = null,
        val role: String? = null,
        val workspaces: List<EspaceApi> = emptyList(),
        val csrfToken: String,
        /** Conditions d'utilisation acceptées par le compte (serveur 3.4.0 et suivants). */
        val terms: fr.vetbrain.vetnutri_mp.Compte.EtatConditions? = null
)

@Serializable
data class InfosServeur(val version: Int? = null, val deprecated: Boolean? = null, val remplacePar: String? = null)

/** Ligne reçue (réception, conflit, fiches de groupe). */
@Serializable
data class ChangementRecu(
        val table: String,
        val row: JsonObject,
        val deleted: Boolean = false,
        val rowVersion: Long? = null,
        val revision: Long? = null,
        val updatedAt: String? = null,
        val server: InfosServeur? = null,
        val movedToShared: Int? = null,
        val access: String? = null
)

@Serializable
data class ReponseReception(
        val revision: Long,
        val changes: List<ChangementRecu> = emptyList(),
        val hasMore: Boolean = false,
        val nextSince: Long
)

/** Modification envoyée : [baseRowVersion] null pour une création (toujours écrit, même null). */
@Serializable
data class ChangementEnvoye(val table: String, val row: JsonObject, val baseRowVersion: Long?, val deleted: Boolean = false)

@Serializable
data class ErreurApi(val code: String = "", val message: String = "")

@Serializable
data class ResultatEnvoi(
        val index: Int,
        val status: String,
        val rowVersion: Long? = null,
        val unchanged: Boolean = false,
        val deleted: Boolean = false,
        val error: ErreurApi? = null,
        val serverRow: ChangementRecu? = null
)

@Serializable
data class ReponseEnvoi(val revision: Long, val results: List<ResultatEnvoi> = emptyList())

@Serializable
data class VersionCatalogue(val version: Int, val publishedAt: String? = null, val sha256: String)

@Serializable
data class FicheVisible(
        val table: String,
        val rowId: String,
        val ownerWorkspaceId: String? = null,
        val access: String? = null,
        val listed: Boolean = false
)

@Serializable
data class ReponseVisible(
        val unchanged: Boolean = false,
        val fingerprint: String,
        val fiches: List<FicheVisible> = emptyList(),
        val changes: List<ChangementRecu> = emptyList()
)

@Serializable
data class ReponseNouvelleVersion(val id: String, val replaces: String? = null, val version: Int? = null, val revision: Long? = null)

/** Proposition pour la base partagée (`GET /catalog/proposals?mine=1`), sans le contenu. */
@Serializable
data class PropositionApi(
        val id: String,
        val kind: String,
        val status: String,
        val workspaceId: String? = null,
        val targetTable: String,
        val targetId: String? = null,
        val resultId: String? = null,
        val label: String? = null,
        val justification: String? = null,
        val source: String? = null,
        val response: String? = null,
        val decidedAt: String? = null,
        val catalogVersion: Int? = null,
        val published: Boolean = false,
        val createdAt: String? = null,
        val updatedAt: String? = null,
        val rowVersion: Long = 0
)

/** Copie personnelle d'une fiche partagée ou de groupe (`…/catalog/duplicate`). */
@Serializable
data class ReponseDuplication(val id: String, val table: String? = null, val source: String? = null, val revision: Long? = null)

@Serializable
internal data class ReponseProposition(val proposal: PropositionApi)

@Serializable
internal data class ReponsePropositions(val proposals: List<PropositionApi> = emptyList())

@Serializable
internal data class ReponseEspaces(val workspaces: List<EspaceApi> = emptyList())

@Serializable
internal data class CorpsEnvoi(
        val changes: List<ChangementEnvoye>,
        /**
         * Tout ou rien (version web) : si une modification n'est pas appliquée, le serveur annule
         * tout le lot (les autres reviennent `not_applied`). Les applications installées envoient
         * ligne à ligne (faux : non transmis).
         */
        val atomic: Boolean = false
)

// --- Erreurs ---------------------------------------------------------------------------------

/** Erreur de synchronisation, message en français destiné à l'utilisateur. */
open class SyncException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Réponse d'erreur de l'API (`{"error", "message"}`). */
class ApiException(
        val status: Int,
        val code: String,
        message: String,
        val retryAfterSeconds: Int? = null,
        /** Corps JSON de la réponse d'erreur (champs propres à l'erreur : `registration_required`…). */
        val corps: String? = null
) : SyncException(message) {
    /** Session absente ou expirée : il faut se reconnecter. */
    val authentificationRequise: Boolean
        get() = status == 401 && code !in setOf("invalid_credentials", "totp_required", "invalid_totp")

    /**
     * Plafond du nombre de requêtes atteint (`rate_limited`) : la requête n'a rien fait, elle se
     * renvoie telle quelle après [retryAfterSeconds]. À ne pas confondre avec les autres 429
     * (trop d'essais de connexion ou d'inscription), qui ne se réessaient pas seuls.
     */
    val debitDepasse: Boolean
        get() = status == 429 && code == "rate_limited"
}

/** Serveur injoignable (pas de réseau, délai dépassé, adresse fausse). */
class ReseauException(message: String, cause: Throwable? = null) : SyncException(message, cause)

/** Adresse du serveur refusée. */
class AdresseServeurException(message: String) : SyncException(message)

/** Configuration commune du client HTTP de synchronisation (appelée par chaque plateforme). */
fun HttpClientConfig<*>.configurerClientSync() {
    // Les en-têtes Cookie et X-CSRF-Token sont posés à la main : une redirection les enverrait
    // ailleurs.
    followRedirects = false
    expectSuccess = false
    install(HttpTimeout) {
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 60_000
        requestTimeoutMillis = 120_000
    }
}
