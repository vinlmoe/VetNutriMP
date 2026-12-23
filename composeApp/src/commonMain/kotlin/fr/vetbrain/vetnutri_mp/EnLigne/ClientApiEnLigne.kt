package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.ChangementEnvoye
import fr.vetbrain.vetnutri_mp.Sync.CorpsEnvoi
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.ProfilApi
import fr.vetbrain.vetnutri_mp.Sync.PropositionApi
import fr.vetbrain.vetnutri_mp.Sync.ReponseDuplication
import fr.vetbrain.vetnutri_mp.Sync.ReponseEspaces
import fr.vetbrain.vetnutri_mp.Sync.ReponseNouvelleVersion
import fr.vetbrain.vetnutri_mp.Sync.ReponseProposition
import fr.vetbrain.vetnutri_mp.Sync.ReponsePropositions
import fr.vetbrain.vetnutri_mp.Sync.ReponseVisible
import fr.vetbrain.vetnutri_mp.Sync.ReponseEnvoi
import fr.vetbrain.vetnutri_mp.Sync.ReponseReception
import fr.vetbrain.vetnutri_mp.Sync.ReseauException
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Sync.VersionCatalogue
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Client de l'API (`/api/v1`) pour la version web, entièrement en ligne.
 *
 * Dans le navigateur, le cookie de session `__Host-vn_session` est posé et renvoyé par le
 * navigateur lui-même (même origine) : l'en-tête `Set-Cookie` n'est pas lisible et rien n'est
 * gardé ici. Hors navigateur (tests), le cookie reçu est renvoyé à la main, gardé en mémoire
 * seulement. Le jeton CSRF (exigé par toute écriture) vient de la connexion ou de `GET /auth/me`,
 * gardé en mémoire le temps de la page.
 *
 * @param adresseServeur origine du site (`https://app.exemple.fr`), sans `/api/v1`.
 */
class ClientApiEnLigne(private val http: HttpClient, adresseServeur: String) : fr.vetbrain.vetnutri_mp.Examens.AppelApi, SourceValeursNutritives {

    private val base = adresseServeur.trimEnd('/')
    private var csrf: String? = null
    private var cookie: String? = null

    private val _sessionPerdue = MutableStateFlow(false)

    /**
     * Vrai quand le serveur a répondu « connexion requise » (401) à une requête autre que la
     * connexion (session expirée, fermée dans un autre onglet) ; repasse à faux à la connexion
     * suivante. Une page dans un espace revient alors à l'écran de connexion.
     */
    val sessionPerdue: StateFlow<Boolean> = _sessionPerdue.asStateFlow()

    /** Connexion ; [codeTotp] si le serveur l'exige (`totp_required`). */
    suspend fun connecter(email: String, motDePasse: String, codeTotp: String? = null): ProfilApi {
        val corps = buildJsonObject {
            put("email", email.trim())
            put("password", motDePasse)
            if (!codeTotp.isNullOrBlank()) put("totp", codeTotp.trim())
        }
        return appel(HttpMethod.Post, "/auth/login", corps.toString(), ProfilApi.serializer(), avecCsrf = false)
                .also { ouverte(it) }
    }

    /** Fournisseurs d'identité proposés par le serveur (Google, Apple) ; aucun s'il est plus ancien. */
    suspend fun fournisseursExternes(): List<String> = try {
        appel(HttpMethod.Get, "/auth/external/providers", null,
                fr.vetbrain.vetnutri_mp.Compte.ReponseFournisseurs.serializer()).providers
    } catch (e: ApiException) {
        if (e.status == 404) emptyList() else throw e
    }

    /**
     * Fin d'une connexion par Google ou Apple (`POST /auth/external/complete`, corps de
     * [fr.vetbrain.vetnutri_mp.Compte.ConnexionExterne.corpsFin]) : ouvre la session comme [connecter].
     */
    suspend fun terminerConnexionExterne(corps: String): ProfilApi =
            appel(HttpMethod.Post, "/auth/external/complete", corps, ProfilApi.serializer(), avecCsrf = false)
                    .also { ouverte(it) }

    /** Origine du site (pages publiées : conditions d'utilisation, confidentialité). */
    val origine: String get() = base

    /**
     * Inscription (`POST /auth/register`, sans session ni jeton CSRF). [acceptation] : case des
     * conditions d'utilisation cochée, pour la version [versionConditions] affichée. Renvoie le
     * message du serveur (même réponse que l'adresse ait déjà un compte ou non).
     */
    suspend fun inscrire(
            email: String,
            motDePasse: String,
            nom: String,
            profession: String,
            numeroOrdre: String?,
            cleInvitation: String?,
            acceptation: Boolean,
            versionConditions: String,
            ecole: String? = null,
            defi: String? = null,
            solution: String? = null
    ): String {
        val corps = buildJsonObject {
            put("email", email.trim())
            put("password", motDePasse)
            put("displayName", nom.trim())
            put("profession", profession)
            numeroOrdre?.trim()?.takeIf { it.isNotEmpty() }?.let { put("ordinalNumber", it) }
            ecole?.trim()?.takeIf { it.isNotEmpty() }?.let { put("school", it) }
            cleInvitation?.trim()?.takeIf { it.isNotEmpty() }?.let { put("invitationKey", it) }
            put("acceptTerms", acceptation)
            put("termsVersion", versionConditions)
            if (defi != null && solution != null) {
                put("challenge", defi)
                put("solution", solution)
            }
        }
        return appel(HttpMethod.Post, "/auth/register", corps.toString(), ReponseInscription.serializer(), avecCsrf = false).message
    }

    /**
     * Défi anti-robot de l'inscription (`POST /auth/register/challenge`), à résoudre par
     * [fr.vetbrain.vetnutri_mp.Utils.PreuveDeTravail] avant [inscrire]. Null quand le serveur n'en
     * demande pas (désactivé, ou serveur plus ancien sans cette route).
     */
    suspend fun defiInscription(): DefiInscription? = try {
        appel(HttpMethod.Post, "/auth/register/challenge", "{}", DefiInscription.serializer(), avecCsrf = false)
                .takeIf { it.required && it.challenge.isNotEmpty() }
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    /** Profil de la session en cours (reprise après un rechargement de la page). */
    suspend fun profil(): ProfilApi =
            appel(HttpMethod.Get, "/auth/me", null, ProfilApi.serializer()).also { ouverte(it) }

    private fun ouverte(profil: ProfilApi) {
        csrf = profil.csrfToken
        _sessionPerdue.value = false
    }

    /**
     * Ferme la session sur le serveur. Vrai si elle est fermée (réponse 2xx, ou 401 : déjà
     * fermée) ; le jeton est alors oublié. Faux sinon (réseau, serveur occupé, jeton CSRF refusé) :
     * le cookie de session, que le code de la page ne peut pas effacer, reste valide dans le
     * navigateur, et la page ne doit pas se présenter comme déconnectée.
     */
    suspend fun deconnecter(): Boolean {
        val fermee = try {
            appel<Unit>(HttpMethod.Post, "/auth/logout", "{}", null)
            true
        } catch (e: ApiException) {
            if (e.status == 403) csrf = null // jeton refusé : relu par /auth/me au prochain essai
            e.authentificationRequise.also { fermee ->
                if (!fermee) AppLog.w("ClientApiEnLigne", "Déconnexion refusée par le serveur : ${e.message}")
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("ClientApiEnLigne", "Déconnexion impossible : ${e.message}")
            false
        }
        if (fermee) {
            csrf = null
            cookie = null
        }
        return fermee
    }

    suspend fun recevoir(espace: String, depuis: Long, limite: Int = 2000): ReponseReception =
            appel(HttpMethod.Get, "/workspaces/${segment(espace)}/sync?since=$depuis&limit=$limite", null,
                    ReponseReception.serializer())

    /** Envoi tout ou rien (`atomic`) : une saisie web n'est jamais enregistrée à moitié. */
    suspend fun envoyer(espace: String, changements: List<ChangementEnvoye>): ReponseEnvoi = appel(
            HttpMethod.Post, "/workspaces/${segment(espace)}/sync",
            json.encodeToString(CorpsEnvoi.serializer(), CorpsEnvoi(changements, atomic = true)), ReponseEnvoi.serializer()
    )

    suspend fun versionCatalogue(): VersionCatalogue? = try {
        appel(HttpMethod.Get, "/catalog/version", null, VersionCatalogue.serializer())
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    suspend fun espaces(): List<EspaceApi> =
            appel(HttpMethod.Get, "/workspaces", null, ReponseEspaces.serializer()).workspaces

    /** Fiches de groupe visibles par l'espace ([empreinte] connue : `unchanged` si rien n'a changé). */
    suspend fun fichesVisibles(espace: String, empreinte: String?): ReponseVisible = appel(
            HttpMethod.Get,
            "/workspaces/${segment(espace)}/catalog/visible" + (empreinte?.let { "?since=" + segment(it) } ?: ""),
            null, ReponseVisible.serializer()
    )

    /** Nouvelle version d'une fiche personnelle citée (`content` au format fiche : `{table, rowId, rows}`). */
    suspend fun nouvelleVersion(espace: String, table: String, rowId: String, contenu: JsonObject): ReponseNouvelleVersion =
            appel(
                    HttpMethod.Post,
                    "/workspaces/${segment(espace)}/catalog/${segment(table)}/${segment(rowId)}/new-version",
                    buildJsonObject { put("content", contenu) }.toString(),
                    ReponseNouvelleVersion.serializer()
            )

    /** Nouvelle proposition (révision d'une fiche partagée ou fiche personnelle à partager). */
    suspend fun proposer(corps: JsonObject): PropositionApi =
            appel(HttpMethod.Post, "/catalog/proposals", corps.toString(), ReponseProposition.serializer()).proposal

    suspend fun mesPropositions(limite: Int = 100): List<PropositionApi> =
            appel(HttpMethod.Get, "/catalog/proposals?mine=1&limit=$limite", null, ReponsePropositions.serializer()).proposals

    /** « Dupliquer dans ma base » : la copie arrive ensuite par la réception. */
    suspend fun dupliquer(espace: String, table: String, rowId: String): ReponseDuplication = appel(
            HttpMethod.Post, "/workspaces/${segment(espace)}/catalog/duplicate",
            buildJsonObject { put("table", table); put("rowId", rowId) }.toString(),
            ReponseDuplication.serializer()
    )

    /**
     * Instantané de la base partagée, en texte (tests ; le navigateur le lit lui-même). [allege] :
     * sans les valeurs nutritionnelles, lues ensuite à la demande ; un serveur qui n'a pas ce
     * fichier (404) fait retomber sur l'instantané complet.
     */
    suspend fun instantaneTexte(allege: Boolean = false): String {
        if (allege) {
            try {
                return appel(HttpMethod.Get, "/catalog/snapshot?light=1", null, null, texteBrut = true)
            } catch (e: ApiException) {
                if (e.status != 404 || e.code != "light_snapshot_unavailable") throw e
            }
        }
        return appel(HttpMethod.Get, "/catalog/snapshot", null, null, texteBrut = true)
    }

    override suspend fun pourAliments(aliments: List<String>): Map<String, List<Pair<String, Double>>> {
        if (aliments.isEmpty()) return emptyMap()
        val corps = buildJsonObject { put("foods", JsonArray(aliments.map { JsonPrimitive(it) })) }.toString()
        val reponse = json.parseToJsonElement(appel<String>(HttpMethod.Post, "/catalog/nutrient-values", corps, null, texteBrut = true)).jsonObject
        val libelles = (reponse["labels"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
        val valeurs = reponse["values"] as? JsonObject ?: return emptyMap()
        return valeurs.mapValues { (_, paires) ->
            (paires as? JsonArray).orEmpty().mapNotNull { paire ->
                val p = paire as? JsonArray ?: return@mapNotNull null
                val libelle = (p.getOrNull(0) as? JsonPrimitive)?.intOrNull?.let { libelles.getOrNull(it) } ?: return@mapNotNull null
                libelle to ((p.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: 0.0)
            }
        }
    }

    override suspend fun pourLibelle(libelle: String): Map<String, Double> {
        val texte = appel<String>(HttpMethod.Get, "/catalog/nutrient-values?label=" + libelle.encodeURLParameter(), null, null, texteBrut = true)
        val valeurs = json.parseToJsonElement(texte).jsonObject["values"] as? JsonObject ?: return emptyMap()
        return valeurs.mapValues { (_, v) -> (v as? JsonPrimitive)?.doubleOrNull ?: 0.0 }
    }

    /** Appel générique (examens en ligne) : corps de la réponse en texte. */
    override suspend fun appelJson(methode: String, chemin: String, corps: String?): String =
            appel(HttpMethod.parse(methode), chemin, corps, null, texteBrut = true)

    // --- Transport ---------------------------------------------------------------------------

    private fun segment(valeur: String) = valeur.encodeURLPathPart()

    /**
     * Appel de l'API. Plafond de requêtes atteint (429 `rate_limited`) : la requête, que le
     * serveur n'a pas traitée, repart après le délai qu'il annonce, deux fois au plus.
     */
    private suspend fun <T> appel(
            methode: HttpMethod,
            chemin: String,
            corps: String?,
            lecteur: KSerializer<T>?,
            avecCsrf: Boolean = methode != HttpMethod.Get,
            texteBrut: Boolean = false
    ): T {
        var reprises = 0
        while (true) {
            try {
                return appelUnique(methode, chemin, corps, lecteur, avecCsrf, texteBrut)
            } catch (e: ApiException) {
                if (!e.debitDepasse || reprises++ >= fr.vetbrain.vetnutri_mp.Sync.RegulateurDebit.REPRISES) throw e
                kotlinx.coroutines.delay(fr.vetbrain.vetnutri_mp.Sync.RegulateurDebit.attenteApresRefus(e))
            }
        }
    }

    private suspend fun <T> appelUnique(
            methode: HttpMethod,
            chemin: String,
            corps: String?,
            lecteur: KSerializer<T>?,
            avecCsrf: Boolean,
            texteBrut: Boolean
    ): T = withContext(AppDispatchers.IO) {
        if (avecCsrf && csrf == null) profil()
        // Transport : dans le navigateur, le moteur Ktor signale l'échec de fetch par un
        // kotlin.Error (« Fail to fetch »), pas par une Exception : tout est attrapé ici.
        val (reponse, texte) = try {
            val r = http.request("$base/api/v1$chemin") {
                method = methode
                header("Accept", "application/json")
                cookie?.let { header("Cookie", "$COOKIE=$it") }
                if (avecCsrf) csrf?.let { header("X-CSRF-Token", it) }
                if (corps != null) setBody(TextContent(corps, ContentType.Application.Json))
            }
            r to r.bodyAsText()
        } catch (e: Throwable) {
            e.rethrowIfCancellation()
            throw ReseauException("Serveur injoignable : vérifiez la connexion.", e)
        }
        lireCookie(reponse)
        if (reponse.status.value !in 200..299) {
            val erreur = erreur(reponse, texte)
            if (erreur.authentificationRequise) {
                // Session expirée ou fermée ailleurs (un 401 de la connexion est un refus des identifiants).
                if (chemin != "/auth/login") _sessionPerdue.value = true
                csrf = null
            }
            throw erreur
        }
        @Suppress("UNCHECKED_CAST")
        when {
            texteBrut -> texte as T
            lecteur == null -> Unit as T
            else -> try {
                json.decodeFromString(lecteur, texte)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                throw SyncException("Réponse inattendue du serveur.", e)
            }
        }
    }

    private fun lireCookie(reponse: HttpResponse) {
        for (entete in reponse.headers.getAll("Set-Cookie").orEmpty()) {
            val premier = entete.substringBefore(';').trim()
            if (!premier.startsWith("$COOKIE=")) continue
            cookie = premier.substringAfter('=').ifEmpty { null }
        }
    }

    private fun erreur(reponse: HttpResponse, texte: String): ApiException {
        val corps = try {
            json.decodeFromString(ErreurServeur.serializer(), texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            ErreurServeur()
        }
        val statut = reponse.status.value
        val message = corps.message.ifBlank {
            when (statut) {
                401 -> "Session expirée : reconnectez-vous."
                403 -> "Action non autorisée."
                404 -> "Ressource introuvable."
                429 -> "Trop de tentatives : réessayez plus tard."
                503 -> "Serveur occupé : réessayez dans quelques instants."
                else -> "Erreur du serveur ($statut)."
            }
        }
        return ApiException(statut, corps.error.ifBlank { "http_$statut" }, message,
                reponse.headers["Retry-After"]?.trim()?.toIntOrNull(), texte)
    }

    /** Défi anti-robot : [difficulty] bits à zéro, à présenter au plus tôt [minDelay] s après sa remise. */
    @Serializable
    data class DefiInscription(
            val required: Boolean = false,
            val challenge: String = "",
            val difficulty: Int = 0,
            val minDelay: Int = 0,
            val expiresIn: Int = 0
    )

    @Serializable
    private data class ReponseInscription(val status: String = "", val message: String = "")

    @Serializable
    private data class ErreurServeur(val error: String = "", val message: String = "")

    companion object {
        const val COOKIE = "__Host-vn_session"
        internal val json = Json { ignoreUnknownKeys = true; explicitNulls = true; encodeDefaults = false }
    }
}
