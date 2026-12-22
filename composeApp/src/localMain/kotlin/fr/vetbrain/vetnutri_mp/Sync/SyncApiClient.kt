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
import okio.FileSystem
import okio.SYSTEM
import okio.Path
import okio.buffer
import okio.use

/** Résultat du téléchargement de l'instantané du catalogue. */
sealed class TelechargementInstantane {
    data object Inchange : TelechargementInstantane()
    data class Telecharge(val fichier: Path, val etag: String?) : TelechargementInstantane()
}

/** Client HTTP de la plateforme (OkHttp, Android, Darwin). */
expect fun creerClientHttpSync(): HttpClient

/**
 * Client de l'API du serveur VetNutri (`/api/v1`).
 *
 * Session : cookie `__Host-vn_session` lu dans `Set-Cookie` et renvoyé à la main (en-tête Cookie)
 * plutôt que par le module de cookies de Ktor, pour le conserver dans [SessionStore] et parce que
 * ce cookie `Secure` ne partirait pas vers le serveur de développement en http. Jeton CSRF (exigé
 * par toute écriture) : réponse de la connexion ou `GET /auth/me`.
 *
 * Débit : chaque requête prend un créneau du [RegulateurDebit] ; si le serveur répond quand même
 * 429 `rate_limited` (autre appareil du même compte), la requête repart après le délai annoncé.
 */
class SyncApiClient(
        private val http: HttpClient,
        adresseServeur: String,
        private val sessions: SessionStore,
        /** Créneaux des requêtes : l'application ne dépasse pas le plafond du serveur. */
        private val regulateur: RegulateurDebit = RegulateurDebit()
) : fr.vetbrain.vetnutri_mp.Examens.AppelApi {
    val baseUrl: String = normaliserAdresseServeur(adresseServeur)

    private var session: SessionSync? = null
    private var sessionChargee = false

    private suspend fun sessionCourante(): SessionSync? {
        if (!sessionChargee) {
            session = sessions.lire()?.takeIf { it.serverUrl == baseUrl }
            sessionChargee = true
        }
        return session
    }

    /** Une session est-elle ouverte (peut-être expirée côté serveur) ? */
    suspend fun aUneSession(): Boolean = sessionCourante() != null

    // --- Compte ------------------------------------------------------------------------------

    /** Connexion ; [codeTotp] si le serveur l'exige (`totp_required`). */
    suspend fun connecter(email: String, motDePasse: String, codeTotp: String? = null): ProfilApi {
        oublierSession()
        val corps = buildJsonObject {
            put("email", email.trim())
            put("password", motDePasse)
            if (!codeTotp.isNullOrBlank()) put("totp", codeTotp.trim())
            // Application installée : session durable (30 jours sans usage, 90 au plus), pour ne
            // pas redemander le mot de passe à chaque lancement ; « Se déconnecter » la ferme.
            put("remember", true)
        }
        // Appareil déjà connu de ce serveur : le titulaire entre encore quand son compte subit
        // des essais de mot de passe venus d'ailleurs.
        val appareil = sessions.lireAppareil(baseUrl)
        val profil = appel(HttpMethod.Post, "/auth/login", corps.toString(), ProfilApi.serializer(), csrf = false, appareil = appareil)
        val ouverte = session ?: throw SyncException("Le serveur n'a pas ouvert de session.")
        enregistrer(ouverte.copy(csrfToken = profil.csrfToken))
        return profil
    }

    /** Connexions par le navigateur proposées par le serveur (compte VetNutri, Google, Apple) ; aucun s'il est plus ancien. */
    suspend fun fournisseursExternes(): List<String> = try {
        appel(HttpMethod.Get, "/auth/external/providers", null, fr.vetbrain.vetnutri_mp.Compte.ReponseFournisseurs.serializer(), csrf = false)
                .pourApplication()
    } catch (e: ApiException) {
        if (e.status == 404) emptyList() else throw e
    }

    /**
     * Fin d'une connexion par Google ou Apple commencée dans le navigateur
     * (`POST /auth/external/complete` avec le secret de l'application) : ouvre une session durable
     * comme [connecter]. Tant que le navigateur n'a pas fini : ApiException `external_login_pending`.
     */
    suspend fun terminerConnexionExterne(corps: String): ProfilApi {
        val appareil = sessions.lireAppareil(baseUrl)
        // Pas de session envoyée : celle d'un autre compte resterait ouverte si la connexion échoue.
        val avant = sessionCourante()
        session = null
        val profil = try {
            appel(HttpMethod.Post, "/auth/external/complete", corps, ProfilApi.serializer(), csrf = false, appareil = appareil)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            // Session d'avant gardée tant que la connexion n'aboutit pas (attente, annulation).
            if (session == null && !(e is ApiException && e.authentificationRequise)) session = avant
            throw e
        }
        val ouverte = session ?: throw SyncException("Le serveur n'a pas ouvert de session.")
        enregistrer(ouverte.copy(csrfToken = profil.csrfToken))
        return profil
    }

    suspend fun profil(): ProfilApi {
        val profil = appel(HttpMethod.Get, "/auth/me", null, ProfilApi.serializer())
        session?.let { enregistrer(it.copy(csrfToken = profil.csrfToken)) }
        return profil
    }

    /** Ferme la session sur le serveur (si possible) et l'oublie ici dans tous les cas. */
    suspend fun deconnecter() {
        try {
            if (sessionCourante() != null) appel<Unit>(HttpMethod.Post, "/auth/logout", "{}", null)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            fr.vetbrain.vetnutri_mp.Utils.AppLog.d("SyncApi", "Déconnexion serveur impossible : ${e.message}")
        } finally {
            oublierSession()
        }
    }

    suspend fun espaces(): List<EspaceApi> =
            appel(HttpMethod.Get, "/workspaces", null, ReponseEspaces.serializer()).workspaces

    // --- Synchronisation ---------------------------------------------------------------------

    suspend fun recevoir(espace: String, depuis: Long, limite: Int = 500): ReponseReception =
            appel(HttpMethod.Get, "/workspaces/${segment(espace)}/sync?since=$depuis&limit=$limite", null, ReponseReception.serializer())

    suspend fun envoyer(espace: String, changements: List<ChangementEnvoye>): ReponseEnvoi = appel(
            HttpMethod.Post, "/workspaces/${segment(espace)}/sync",
            json.encodeToString(CorpsEnvoi.serializer(), CorpsEnvoi(changements)), ReponseEnvoi.serializer()
    )

    suspend fun versionCatalogue(): VersionCatalogue? = try {
        appel(HttpMethod.Get, "/catalog/version", null, VersionCatalogue.serializer())
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    /**
     * Télécharge l'instantané du catalogue dans [destination] (décompressé : les moteurs HTTP
     * gèrent `Content-Encoding: gzip`). [etag] connu : 304 → [TelechargementInstantane.Inchange].
     */
    suspend fun telechargerInstantane(destination: Path, etag: String?): TelechargementInstantane =
            withContext(AppDispatchers.IO) {
                val entetes = enTetes(csrf = false)
                executer {
                    http.prepareRequest(url("/catalog/snapshot")) {
                        method = HttpMethod.Get
                        poser(entetes)
                        if (etag != null) header("If-None-Match", etag)
                        timeout { requestTimeoutMillis = 15 * 60_000 }
                    }.execute { reponse ->
                        lireSession(reponse)
                        when (reponse.status.value) {
                            304 -> TelechargementInstantane.Inchange
                            in 200..299 -> {
                                val canal = reponse.bodyAsChannel()
                                val tampon = ByteArray(64 * 1024)
                                FileSystem.SYSTEM.sink(destination).buffer().use { sortie ->
                                    while (true) {
                                        val lus = canal.readAvailable(tampon, 0, tampon.size)
                                        if (lus < 0) break
                                        if (lus > 0) sortie.write(tampon, 0, lus)
                                    }
                                }
                                TelechargementInstantane.Telecharge(destination, reponse.headers["ETag"])
                            }
                            else -> throw erreur(reponse, reponse.bodyAsText())
                        }
                    }
                }
            }

    suspend fun fichesVisibles(espace: String, empreinte: String?): ReponseVisible = appel(
            HttpMethod.Get,
            "/workspaces/${segment(espace)}/catalog/visible" + (empreinte?.let { "?since=" + segment(it) } ?: ""),
            null, ReponseVisible.serializer()
    )

    /** Nouvelle version d'une fiche personnelle (`content` au format fiche : `{table, rowId, rows}`). */
    suspend fun nouvelleVersion(espace: String, table: String, rowId: String, contenu: JsonObject): ReponseNouvelleVersion =
            appel(
                    HttpMethod.Post,
                    "/workspaces/${segment(espace)}/catalog/${segment(table)}/${segment(rowId)}/new-version",
                    buildJsonObject { put("content", contenu) }.toString(),
                    ReponseNouvelleVersion.serializer()
            )

    // --- Base partagée : propositions et copies ------------------------------------------

    /** Nouvelle proposition (révision d'une fiche partagée ou fiche personnelle à partager). */
    suspend fun proposer(corps: JsonObject): PropositionApi =
            appel(HttpMethod.Post, "/catalog/proposals", corps.toString(), ReponseProposition.serializer()).proposal

    /** Propositions du compte, les plus récentes d'abord. */
    suspend fun mesPropositions(limite: Int = 100): List<PropositionApi> =
            appel(HttpMethod.Get, "/catalog/proposals?mine=1&limit=$limite", null, ReponsePropositions.serializer()).proposals

    /** « Dupliquer dans ma base » : la copie arrive ensuite par la réception. */
    suspend fun dupliquer(espace: String, table: String, rowId: String): ReponseDuplication = appel(
            HttpMethod.Post, "/workspaces/${segment(espace)}/catalog/duplicate",
            buildJsonObject { put("table", table); put("rowId", rowId) }.toString(),
            ReponseDuplication.serializer()
    )

    // --- Appel générique (examens en ligne) ------------------------------------------------

    override suspend fun appelJson(methode: String, chemin: String, corps: String?): String =
            appel(HttpMethod.parse(methode), chemin, corps, null, texteBrut = true)

    // --- Transport ---------------------------------------------------------------------------

    private fun url(chemin: String) = "$baseUrl/api/v1$chemin"

    private fun segment(valeur: String) = valeur.encodeURLPathPart()

    private suspend fun enTetes(csrf: Boolean): List<Pair<String, String>> {
        val liste = mutableListOf("Accept" to "application/json", "User-Agent" to "VetNutriMP")
        val courante = sessionCourante()
        if (courante != null) {
            liste += "Cookie" to "$COOKIE=${courante.token}"
            if (csrf) liste += "X-CSRF-Token" to (courante.csrfToken ?: profil().csrfToken)
        }
        return liste
    }

    private fun HttpRequestBuilder.poser(entetes: List<Pair<String, String>>) {
        entetes.forEach { (nom, valeur) -> header(nom, valeur) }
    }

    private suspend fun <T> appel(
            methode: HttpMethod,
            chemin: String,
            corps: String?,
            lecteur: KSerializer<T>?,
            csrf: Boolean = methode != HttpMethod.Get,
            texteBrut: Boolean = false,
            appareil: String? = null
    ): T {
        var reprises = 0
        while (true) {
            try {
                return appelUnique(methode, chemin, corps, lecteur, csrf, texteBrut, appareil)
            } catch (e: ApiException) {
                // Plafond de requêtes : le serveur n'a rien fait de celle-ci, elle repart telle quelle.
                if (!e.debitDepasse || reprises++ >= RegulateurDebit.REPRISES) throw e
                kotlinx.coroutines.delay(RegulateurDebit.attenteApresRefus(e))
            }
        }
    }

    private suspend fun <T> appelUnique(
            methode: HttpMethod,
            chemin: String,
            corps: String?,
            lecteur: KSerializer<T>?,
            csrf: Boolean,
            texteBrut: Boolean,
            appareil: String?
    ): T {
        val entetes = enTetes(csrf).let { liste ->
            // Connexion seulement (aucune session ouverte : pas d'autre en-tête Cookie).
            if (appareil == null) liste else liste + ("Cookie" to "$COOKIE_APPAREIL=$appareil")
        }
        val reponse = executer {
            http.request(url(chemin)) {
                method = methode
                poser(entetes)
                if (corps != null) setBody(TextContent(corps, ContentType.Application.Json))
            }
        }
        lireSession(reponse)
        val texte = reponse.bodyAsText()
        if (reponse.status.value !in 200..299) {
            val erreur = erreur(reponse, texte)
            if (erreur.authentificationRequise) oublierSession()
            throw erreur
        }
        @Suppress("UNCHECKED_CAST")
        if (texteBrut) return texte as T
        @Suppress("UNCHECKED_CAST")
        if (lecteur == null) return Unit as T
        return try {
            json.decodeFromString(lecteur, texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException("Réponse inattendue du serveur.", e)
        }
    }

    private suspend fun <T> executer(bloc: suspend () -> T): T = try {
        regulateur.attendre()
        bloc()
    } catch (e: SyncException) {
        throw e
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        throw ReseauException("Serveur injoignable : vérifiez la connexion et l'adresse du serveur.", e)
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
                429 -> "Trop de demandes : réessayez plus tard."
                503 -> "Serveur occupé : réessayez dans quelques instants."
                else -> "Erreur du serveur ($statut)."
            }
        }
        return ApiException(statut, corps.error.ifBlank { "http_$statut" }, message, reponse.headers["Retry-After"]?.trim()?.toIntOrNull(), texte)
    }

    /** Cookie de session reçu : enregistré (ouvert ou renouvelé) ou oublié (effacé par le serveur). */
    private suspend fun lireSession(reponse: HttpResponse) {
        for (entete in reponse.headers.getAll("Set-Cookie").orEmpty()) {
            val premier = entete.substringBefore(';').trim()
            val valeur = premier.substringAfter('=')
            if (premier.startsWith("$COOKIE_APPAREIL=")) {
                if (valeur.isNotEmpty()) sessions.ecrireAppareil(baseUrl, valeur)
                continue
            }
            if (!premier.startsWith("$COOKIE=")) continue
            if (valeur.isEmpty()) oublierSession()
            else enregistrer(SessionSync(baseUrl, valeur, session?.takeIf { it.token == valeur }?.csrfToken))
        }
    }

    private suspend fun enregistrer(nouvelle: SessionSync) {
        session = nouvelle
        sessionChargee = true
        sessions.ecrire(nouvelle)
    }

    private suspend fun oublierSession() {
        session = null
        sessionChargee = true
        sessions.effacer()
    }

    @Serializable
    private data class ErreurServeur(val error: String = "", val message: String = "")

    companion object {
        const val COOKIE = "__Host-vn_session"
        const val COOKIE_APPAREIL = "__Host-vn_device"

        internal val json = Json { ignoreUnknownKeys = true; explicitNulls = true; encodeDefaults = false }

        private val HOTES_LOCAUX = setOf("127.0.0.1", "localhost", "[::1]", "::1")

        /**
         * Adresse du serveur sans « / » final ni chemin `/api/v1`. HTTPS obligatoire (le cookie
         * `__Host-` l'exige), sauf `http://127.0.0.1`, `http://localhost` pour le développement.
         */
        fun normaliserAdresseServeur(adresse: String): String {
            var texte = adresse.trim().trimEnd('/')
            if (texte.endsWith("/api/v1")) texte = texte.removeSuffix("/api/v1")
            if (texte.isEmpty()) throw AdresseServeurException("Indiquez l'adresse du serveur.")
            val url = try {
                URLBuilder(texte).build()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                throw AdresseServeurException("Adresse du serveur invalide.")
            }
            val schema = url.protocol.name.lowercase()
            if (!texte.lowercase().startsWith("$schema://") || url.host.isBlank()) {
                throw AdresseServeurException("Adresse du serveur invalide : elle doit commencer par https://")
            }
            when (schema) {
                "https" -> Unit
                "http" -> if (url.host !in HOTES_LOCAUX) {
                    throw AdresseServeurException("Adresse refusée : le serveur doit être en https:// (http seulement pour 127.0.0.1 ou localhost).")
                }
                else -> throw AdresseServeurException("Adresse du serveur invalide : elle doit commencer par https://")
            }
            if (url.parameters.names().isNotEmpty() || url.fragment.isNotEmpty() || url.user != null) {
                throw AdresseServeurException("Adresse du serveur invalide.")
            }
            return texte
        }
    }
}
