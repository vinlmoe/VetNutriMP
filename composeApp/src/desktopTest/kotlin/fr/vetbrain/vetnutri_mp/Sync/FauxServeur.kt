package fr.vetbrain.vetnutri_mp.Sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Faux serveur (Ktor MockEngine) qui reproduit la sémantique de l'API décrite dans
 * server/README.md pour un espace : session et CSRF, révisions, réception paginée par révision
 * (409 `sync_reset_required`), envoi par lots (création, mise à jour sur la bonne version, conflit
 * avec `serverRow`, suppression logique en cascade, restauration, `row_missing`, `parent_missing`,
 * `read_only` des lignes partagées, `versioned_row_in_use`), instantané du catalogue (ETag, 304),
 * fiches de groupe (empreinte) et nouvelle version d'une fiche personnelle.
 */
class FauxServeur(val espace: String = "ws-1") {

    class LigneServeur(
            var row: JsonObject,
            var rowVersion: Long,
            var deleted: Boolean,
            var revision: Long,
            var updatedAt: Long,
            var server: InfosServeur? = null
    )

    val lignes = LinkedHashMap<Pair<String, String>, LigneServeur>()

    /** Jeton d'appareil présenté à chaque connexion réussie (null : aucun). */
    val appareilsPresentes = mutableListOf<String?>()
    var revision = 0L
        private set

    /** Horloge du serveur (ms) : chaque écriture prend cette date, puis elle avance d'une seconde. */
    var horloge: Long = System.currentTimeMillis()

    /** Catalogue partagé : (table, ligne, infos serveur). */
    var catalogue: List<Triple<String, JsonObject, InfosServeur?>> = emptyList()
    var versionCatalogue = 1
    var shaCatalogue = "sha-1"

    /** Fiches de groupe visibles et leur empreinte. */
    var fichesDeGroupe: List<ChangementRecu> = emptyList()
    var empreinteGroupe = "fp-0"

    /** Ferme toutes les sessions (expiration). */
    fun expirerSessions() = jetons.clear()

    /** Tables dont toute écriture est refusée (`forbidden`, rôle sans droit d'écriture). */
    val tablesInterdites = mutableSetOf<String>()

    /** Tables dont toute écriture est refusée pour une donnée invalide (`rejected`, `validation_error`). */
    val tablesInvalides = mutableSetOf<String>()

    /** Identifiants déjà pris par un autre espace (`id_unavailable`). */
    val identifiantsPris = mutableSetOf<String>()

    /** Index uniques du serveur (mêmes que les index uniques Room), vérifiés sur les lignes vivantes. */
    private val indexUniques = mapOf(
            "ALIMENTS" to listOf("refAlimUnif", "refRation"),
            "ALIMENTS_RECETTES" to listOf("refAlimUnif", "refRecipe"),
            "CONSULTATION_KEYWORDS" to listOf("label")
    )

    /** Code de secours accepté pour le compte administrateur (format du serveur). */
    val codeDeSecours = "ABCDE-FGHIJ"

    /** État complet (lignes et révision), pour simuler une restauration d'une sauvegarde. */
    class Sauvegarde(val lignes: Map<Pair<String, String>, LigneServeur>, val revision: Long)

    fun sauvegarder() = Sauvegarde(
            lignes.mapValues { (_, l) -> LigneServeur(l.row, l.rowVersion, l.deleted, l.revision, l.updatedAt, l.server) },
            revision
    )

    fun restaurer(s: Sauvegarde) {
        lignes.clear()
        s.lignes.forEach { (k, l) -> lignes[k] = LigneServeur(l.row, l.rowVersion, l.deleted, l.revision, l.updatedAt, l.server) }
        revision = s.revision
    }

    /** Propositions reçues (corps des requêtes) et autres espaces du compte. */
    val propositionsRecues = mutableListOf<JsonObject>()
    var autresEspaces: List<String> = emptyList()
    private var compteurCopies = 0

    // Lue par les tests pendant que des lectures de fond écrivent encore : liste sûre entre threads
    val requetes: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()

    /** Défi anti-robot de l'inscription : bits exigés ; null = pas de défi ([defiConnu] faux : route absente, 404). */
    var difficulteDefi: Int? = null
    var defiConnu = true
    var defisRemis = 0
    val defisValides = mutableSetOf<String>()

    /** Plafond de requêtes : les [refusDebitRestants] prochaines requêtes reçoivent 429 `rate_limited`, `Retry-After` = cette valeur. */
    var debitRefuse: Int? = null
    var refusDebitRestants = 0

    /** Corps des inscriptions reçues (`POST /auth/register`). */
    val inscriptions = mutableListOf<JsonObject>()

    /** Version des conditions acceptée par le compte de test (null : compte antérieur à la 3.4.0). */
    var conditionsAcceptees: String? = null

    /** Version des conditions publiée par le serveur. */
    var versionConditionsServeur = fr.vetbrain.vetnutri_mp.Compte.VERSION_CONDITIONS

    /** Compte supprimé par `POST /account/delete` : plus aucune connexion. */
    var compteSupprime = false

    /** Connexion par Google ou Apple : le navigateur a fini (sinon external_login_pending). */
    var externePret = true

    /** Un compte utilise déjà l'adresse du fournisseur (sinon registration_required). */
    var externeCompteConnu = false

    /** Corps reçus par POST /auth/external/complete. */
    val connexionsExternes = mutableListOf<JsonObject>()
    /** Groupe de partage dont l'espace est le seul responsable : apparaît après l'ouverture des conséquences. */
    var groupeSansAutreResponsable = false
    private var consequencesLues = false

    /** Envois reçus en mode tout ou rien (`atomic`). */
    var envoisAtomiques = 0
    var telechargementsInstantane = 0
    var telechargementsInstantaneAllege = 0
    /** Faux : serveur dont la version publiée n'a pas d'instantané allégé (404 dédié). */
    var instantaneAllegeDisponible = true
    var appelsValeursNutritives = 0
    var appelsColonneNutritive = 0
    val alimentsDemandes = mutableListOf<String>()

    private val motDePasse = "secret"
    private val jetons = mutableSetOf<String>()
    private val csrf = "csrf-1"
    private var compteurVersions = 0
    private val json = Json { ignoreUnknownKeys = true }

    val engine = MockEngine { requete -> traiter(this, requete) }

    fun client(): HttpClient = HttpClient(engine) { configurerClientSync() }

    // --- Outils pour les tests ---------------------------------------------------------------

    fun ligne(table: String, cle: String): LigneServeur? = lignes[table to cle]

    fun vivantes(table: String): List<JsonObject> =
            lignes.filter { it.key.first == table && !it.value.deleted }.map { it.value.row }

    /** Écriture faite ailleurs (site, autre appareil) dans une nouvelle révision. */
    fun ecrireDirectement(table: String, row: JsonObject, deleted: Boolean = false) {
        revision++
        ecrire(table, row, deleted)
    }

    fun ecrireSansRevision(table: String, row: JsonObject, deleted: Boolean = false) = ecrire(table, row, deleted)

    /** Clés (table, clé) des lignes partagées. */
    private fun clesPartagees(): Set<Pair<String, String>> =
            catalogue.map { (t, r, _) -> t to SyncEngine.cleDeLigne(TablesSynchronisees.requise(t), r) }.toSet()

    private fun racinePartagee(table: String, row: JsonObject): Boolean {
        val def = TablesSynchronisees.requise(table)
        val racine = TablesSynchronisees.racineCatalogue(table) ?: return false
        val id = CatalogueSync.idRacine(def, row) ?: return false
        return (racine.nom to CleSync.texte(listOf(id))) in clesPartagees()
    }

    private fun ecrire(table: String, row: JsonObject, deleted: Boolean, server: InfosServeur? = null): LigneServeur {
        val cle = SyncEngine.cleDeLigne(TablesSynchronisees.requise(table), row)
        val existante = lignes[table to cle]
        val l = if (existante == null) {
            LigneServeur(normaliser(table, row), 1, deleted, revision, horloge, server).also { lignes[table to cle] = it }
        } else {
            existante.apply {
                if (!deleted || !this.deleted) this.row = if (deleted) this.row else normaliser(table, row)
                rowVersion++
                this.deleted = deleted
                this.revision = this@FauxServeur.revision
                updatedAt = horloge
                if (server != null) this.server = server
            }
        }
        horloge += 1000
        return l
    }

    /** ESPECES_ALIMENTS.id toujours échangé à null. */
    private fun normaliser(table: String, row: JsonObject): JsonObject =
            if (table == "ESPECES_ALIMENTS") JsonObject(row + ("id" to JsonNull)) else row

    // --- Routage -----------------------------------------------------------------------------

    private suspend fun traiter(scope: MockRequestHandleScope, r: HttpRequestData): HttpResponseData {
        val chemin = r.url.encodedPath.removePrefix("/api/v1")
        requetes += "${r.method.value} $chemin"
        val corps = (r.body as? TextContent)?.text
        fun repondre(statut: Int, contenu: String, entetes: Map<String, List<String>> = emptyMap()) = scope.respond(
                contenu, HttpStatusCode.fromValue(statut),
                headersOf(*(entetes + ("Content-Type" to listOf("application/json"))).toList().toTypedArray())
        )
        fun erreur(statut: Int, code: String, message: String = code) =
                repondre(statut, buildJsonObject { put("error", code); put("message", message) }.toString())

        debitRefuse?.let { attente ->
            if (refusDebitRestants > 0) {
                refusDebitRestants--
                return repondre(429, """{"error": "rate_limited", "message": "Trop de requêtes."}""", mapOf("Retry-After" to listOf(attente.toString())))
            }
        }
        if (chemin == "/auth/register/challenge" && r.method == HttpMethod.Post) {
            val bits = difficulteDefi ?: return if (defiConnu) repondre(200, """{"required": false}""") else erreur(404, "not_found")
            val defi = "v1.0.$bits.defi${++defisRemis}"
            defisValides += defi
            return repondre(200, """{"required": true, "challenge": "$defi", "difficulty": $bits, "minDelay": 0, "expiresIn": 1800}""")
        }
        if (chemin == "/auth/register" && r.method == HttpMethod.Post) {
            val o = json.parseToJsonElement(corps!!).jsonObject
            inscriptions += o
            difficulteDefi?.let { bits ->
                val defi = o["challenge"]?.jsonPrimitive?.contentOrNull
                val solution = o["solution"]?.jsonPrimitive?.contentOrNull
                if (defi == null || solution == null) return erreur(422, "challenge_required", "Vérification anti-robot manquante.")
                // Usage unique, comme le serveur.
                if (!defisValides.remove(defi) || !fr.vetbrain.vetnutri_mp.Utils.PreuveDeTravail.verifie(defi, solution, bits)) {
                    return erreur(422, "challenge_invalid", "Vérification anti-robot invalide.")
                }
            }
            if (o["acceptTerms"]?.jsonPrimitive?.booleanOrNull != true) return erreur(422, "terms_not_accepted", "Acceptez les conditions.")
            if (o["termsVersion"]?.jsonPrimitive?.contentOrNull.let { it != null && it != versionConditionsServeur }) {
                return erreur(409, "terms_outdated", "Conditions changées.")
            }
            return repondre(201, """{"status": "pending_email", "message": "Courriel de confirmation envoyé."}""")
        }
        // Connexion par Google ou Apple (ExternalLoginController du serveur, simplifié)
        if (chemin == "/auth/external/providers") return repondre(200, """{"providers": ["google", "apple"], "appLink": true}""")
        if (chemin == "/auth/external/complete" && r.method == HttpMethod.Post) {
            val o = json.parseToJsonElement(corps!!).jsonObject
            connexionsExternes += o
            if (!externePret) return erreur(409, "external_login_pending", "Terminez la connexion dans le navigateur.")
            if (!externeCompteConnu) {
                if (o["register"]?.jsonPrimitive?.booleanOrNull != true) {
                    return repondre(409, """{"error": "registration_required", "message": "Complétez votre inscription.",
                        "provider": "google", "email": "veto@test.invalid", "displayName": "Camille Martin"}""")
                }
                if (o["acceptTerms"]?.jsonPrimitive?.booleanOrNull != true) return erreur(422, "terms_not_accepted", "Acceptez les conditions.")
                externeCompteConnu = true
            }
            val jeton = "jeton-${System.nanoTime()}"
            jetons += jeton
            return repondre(200, profil(), mapOf("Set-Cookie" to listOf("${SyncApiClient.COOKIE}=$jeton; Path=/; Secure; HttpOnly; SameSite=Strict")))
        }
        if (chemin == "/auth/login" && r.method == HttpMethod.Post) {
            val o = json.parseToJsonElement(corps!!).jsonObject
            if (compteSupprime || o["password"]?.jsonPrimitive?.content != motDePasse) return erreur(401, "invalid_credentials", "Adresse ou mot de passe incorrect.")
            if (o["email"]?.jsonPrimitive?.content?.startsWith("admin") == true) {
                val code = o["totp"]?.jsonPrimitive?.contentOrNull
                if (code == null) return erreur(401, "totp_required", "Code de double authentification requis.")
                val normalise = code.uppercase().replace(Regex("[\\s-]"), "")
                if (code != "123456" && normalise != codeDeSecours.replace("-", "")) return erreur(401, "invalid_totp", "Code incorrect.")
            }
            val jeton = "jeton-${System.nanoTime()}"
            jetons += jeton
            appareilsPresentes += r.headers["Cookie"]?.takeIf { it.startsWith("${SyncApiClient.COOKIE_APPAREIL}=") }?.substringAfter('=')
            return repondre(200, profil(), mapOf("Set-Cookie" to listOf(
                    "${SyncApiClient.COOKIE}=$jeton; Path=/; Secure; HttpOnly; SameSite=Strict",
                    "${SyncApiClient.COOKIE_APPAREIL}=appareil-${appareilsPresentes.size}; Path=/; Secure; HttpOnly; SameSite=Strict")))
        }
        val cookie = r.headers["Cookie"].orEmpty()
        val jeton = cookie.removePrefix("${SyncApiClient.COOKIE}=")
        if (!cookie.startsWith("${SyncApiClient.COOKIE}=") || jeton !in jetons) return erreur(401, "unauthenticated", "Connexion requise.")
        if (r.method != HttpMethod.Get && r.headers["X-CSRF-Token"] != csrf) return erreur(403, "csrf_invalid")
        val ws = "/workspaces/$espace"
        return when {
            chemin == "/auth/me" -> repondre(200, profil())
            chemin == "/account/export" -> repondre(200, """{"format": "vetnutri-account-export", "exportedAt": "2026-12-14T10:00:00Z",
                "profile": {"email": "veto@test.invalid"}, "workspaces": [{"id": "$espace", "rows": {}}]}""")
            chemin == "/account/deletion" -> {
                val obstacle = groupeSansAutreResponsable && consequencesLues
                consequencesLues = true
                repondre(200, """{"canDelete": ${!obstacle}, "blockers": [], "lastAdmin": false,
                "groupBlockers": ${if (obstacle) """[{"id": "g1", "name": "Club", "otherMembers": 1}]""" else "[]"},
                "groupsDeleted": [{"id": "g2", "name": "Solo"}],
                "groupsLeft": [{"id": "g3", "name": "Réseau", "sharesRemoved": 2}],
                "workspacesDeleted": [${espaceJson()}], "workspacesLeft": [], "examSubmissionsDeleted": 0, "totpRequired": false}""")
            }
            chemin == "/account/delete" -> {
                val o = json.parseToJsonElement(corps!!).jsonObject
                if (o["password"]?.jsonPrimitive?.content != motDePasse) return erreur(403, "invalid_password", "Mot de passe incorrect.")
                if (groupeSansAutreResponsable) return erreur(409, "sole_group_responsible", "Seul responsable d'un groupe de partage.")
                compteSupprime = true
                jetons.clear()
                repondre(200, """{"deleted": true, "workspacesDeleted": 1, "workspacesLeft": 0}""",
                        mapOf("Set-Cookie" to listOf("${SyncApiClient.COOKIE}=; Path=/; Max-Age=0")))
            }
            chemin == "/account/terms" -> {
                val version = json.parseToJsonElement(corps!!).jsonObject["termsVersion"]?.jsonPrimitive?.contentOrNull
                if (version != versionConditionsServeur) return erreur(409, "terms_outdated", "Conditions changées.")
                conditionsAcceptees = version
                repondre(200, conditionsJson())
            }
            chemin == "/auth/logout" -> {
                jetons -= jeton
                repondre(204, "", mapOf("Set-Cookie" to listOf("${SyncApiClient.COOKIE}=; Path=/; Max-Age=0")))
            }
            chemin == "/workspaces" -> repondre(200, """{"workspaces": [${espacesJson()}]}""")
            chemin == "/catalog/version" ->
                if (catalogue.isEmpty()) erreur(404, "catalog_not_published")
                else repondre(200, """{"version": $versionCatalogue, "publishedAt": "2026-12-13T12:00:00Z", "sha256": "$shaCatalogue"}""")
            chemin == "/catalog/snapshot" -> {
                val allege = r.url.parameters["light"] == "1"
                val etag = "W/\"$versionCatalogue-$shaCatalogue${if (allege) "-light" else ""}\""
                if (allege && !instantaneAllegeDisponible) erreur(404, "light_snapshot_unavailable")
                else if (r.headers["If-None-Match"] == etag) scope.respond("", HttpStatusCode.NotModified)
                else {
                    telechargementsInstantane++
                    if (allege) telechargementsInstantaneAllege++
                    repondre(200, instantane(allege), mapOf("ETag" to listOf(etag)))
                }
            }
            chemin == "/catalog/nutrient-values" && r.method == HttpMethod.Post -> {
                appelsValeursNutritives++
                val demandes = (json.parseToJsonElement(corps.orEmpty()).jsonObject["foods"] as JsonArray).map { (it as JsonPrimitive).content }
                alimentsDemandes += demandes
                val libelles = LinkedHashMap<String, Int>()
                val valeurs = LinkedHashMap<String, MutableList<JsonArray>>()
                for ((table, row, _) in catalogue) {
                    if (table != "NUTRIENT_VALUES") continue
                    val aliment = (row["refAliment"] as JsonPrimitive).content
                    if (aliment !in demandes) continue
                    val indice = libelles.getOrPut((row["nutrientLabel"] as JsonPrimitive).content) { libelles.size }
                    valeurs.getOrPut(aliment) { mutableListOf() } += JsonArray(listOf(JsonPrimitive(indice), row["value"]!!))
                }
                repondre(200, buildJsonObject {
                    put("labels", JsonArray(libelles.keys.map { JsonPrimitive(it) }))
                    put("values", JsonObject(valeurs.mapValues { JsonArray(it.value) }))
                }.toString())
            }
            chemin == "/catalog/nutrient-values" -> {
                appelsColonneNutritive++
                val libelle = r.url.parameters["label"]
                repondre(200, buildJsonObject {
                    put("label", libelle)
                    put("values", JsonObject(catalogue.filter { it.first == "NUTRIENT_VALUES" && (it.second["nutrientLabel"] as JsonPrimitive).content == libelle }
                            .associate { (it.second["refAliment"] as JsonPrimitive).content to it.second["value"]!! }))
                }.toString())
            }
            chemin == "$ws/catalog/visible" -> {
                if (r.url.parameters["since"] == empreinteGroupe) repondre(200, """{"unchanged": true, "fingerprint": "$empreinteGroupe"}""")
                else repondre(200, json.encodeToString(ReponseVisible.serializer(),
                        ReponseVisible(false, empreinteGroupe, emptyList(), fichesDeGroupe)))
            }
            chemin == "$ws/sync" && r.method == HttpMethod.Get -> {
                val depuis = r.url.parameters["since"]!!.toLong()
                val limite = r.url.parameters["limit"]?.toInt() ?: 500
                if (depuis > revision) erreur(409, "sync_reset_required", "Révision inconnue.")
                else repondre(200, reception(depuis, limite))
            }
            chemin == "$ws/sync" && r.method == HttpMethod.Post -> {
                val o = json.parseToJsonElement(corps!!).jsonObject
                val changes = o["changes"]!!.jsonArray
                val atomique = o["atomic"]?.jsonPrimitive?.booleanOrNull == true
                if (atomique) envoisAtomiques++
                if (changes.size > 500) erreur(413, "too_many_changes") else repondre(200, envoi(changes, atomique))
            }
            chemin.startsWith("$ws/catalog/") && chemin.endsWith("/new-version") -> {
                val morceaux = chemin.removePrefix("$ws/catalog/").removeSuffix("/new-version").split("/")
                repondre(201, nouvelleVersion(morceaux[0], morceaux[1], json.parseToJsonElement(corps!!).jsonObject["content"]!!.jsonObject))
            }
            chemin == "/catalog/proposals" && r.method == HttpMethod.Post -> {
                val o = json.parseToJsonElement(corps!!).jsonObject
                if (o["justification"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) erreur(422, "validation_error", "Justification obligatoire.")
                else {
                    propositionsRecues += o
                    repondre(201, buildJsonObject { put("proposal", proposition(propositionsRecues.size, o)) }.toString())
                }
            }
            chemin == "/catalog/proposals" && r.method == HttpMethod.Get -> repondre(200, buildJsonObject {
                put("proposals", JsonArray(propositionsRecues.mapIndexed { i, o -> proposition(i + 1, o) }.reversed()))
            }.toString())
            chemin == "$ws/catalog/duplicate" && r.method == HttpMethod.Post -> {
                val o = json.parseToJsonElement(corps!!).jsonObject
                val table = o["table"]!!.jsonPrimitive.content
                val rowId = o["rowId"]!!.jsonPrimitive.content
                dupliquer(table, rowId)?.let { repondre(201, it) } ?: erreur(404, "fiche_not_found")
            }
            else -> erreur(404, "not_found")
        }
    }

    private fun proposition(numero: Int, o: JsonObject): JsonObject = buildJsonObject {
        put("id", "prop-$numero")
        put("kind", o["kind"]!!.jsonPrimitive.content)
        put("status", "pending")
        put("workspaceId", o["workspaceId"]?.jsonPrimitive?.contentOrNull)
        put("targetTable", o["targetTable"]!!.jsonPrimitive.content)
        put("targetId", o["targetId"]?.jsonPrimitive?.contentOrNull)
        put("label", "Fiche $numero")
        put("justification", o["justification"]!!.jsonPrimitive.content)
        put("published", false)
        put("createdAt", "2026-12-13T12:00:00Z")
        put("updatedAt", "2026-12-13T12:00:00Z")
        put("rowVersion", 1)
    }

    /** Copie personnelle d'une fiche du catalogue partagé, dans une révision de l'espace. */
    private fun dupliquer(table: String, rowId: String): String? {
        val def = TablesSynchronisees.requise(table)
        val racine = catalogue.firstOrNull { (t, r, _) -> t == table && CatalogueSync.idRacine(def, r) == rowId } ?: return null
        revision++
        val nouvelId = "dup-${++compteurCopies}"
        ecrire(table, JsonObject(racine.second + (def.cle.single() to JsonPrimitive(nouvelId))), false, InfosServeur(1, false, null))
        for (enfant in TablesSynchronisees.enfants(table)) {
            for ((t, r, _) in catalogue) {
                if (t != enfant.nom || r[enfant.parent!!.colonne]?.jsonPrimitive?.contentOrNull != rowId) continue
                var copie: Map<String, JsonElement> = r + (enfant.parent.colonne to JsonPrimitive(nouvelId))
                if (enfant.cle == listOf("uuid")) copie = copie + ("uuid" to JsonPrimitive("u-${System.nanoTime()}"))
                ecrire(t, JsonObject(copie), false)
            }
        }
        return buildJsonObject { put("id", nouvelId); put("table", table); put("source", rowId); put("revision", revision) }.toString()
    }

    private fun espacesJson() = (listOf(espaceJson()) + autresEspaces).joinToString(", ")

    private fun espaceJson() = """{"id": "$espace", "type": "personal", "name": "Espace de test", "role": "responsable"}"""

    private fun profil() = """{"user": {"id": "u-1", "email": "veto@test.invalid", "displayName": "Dr Test", "status": "active"},
        "status": "active", "workspaces": [${espacesJson()}], "csrfToken": "$csrf", "terms": ${conditionsJson()}}"""

    private fun conditionsJson() = buildJsonObject {
        put("acceptedVersion", conditionsAcceptees)
        put("acceptedAt", conditionsAcceptees?.let { "2026-12-14T10:00:00Z" })
        put("currentVersion", versionConditionsServeur)
        put("upToDate", conditionsAcceptees == versionConditionsServeur)
    }.toString()

    private fun instantane(allege: Boolean = false): String = buildString {
        append("{\"format\": \"vetnutri-catalog-snapshot\", \"version\": $versionCatalogue, ")
        append("\"publishedAt\": \"2026-12-13T12:00:00Z\", \"roomVersion\": 43, \"tables\": {")
        var premiereTable = true
        for (t in TablesSynchronisees.tables.filter { it.catalogue }) {
            if (allege && t.nom == "NUTRIENT_VALUES") continue
            append(if (premiereTable) "\n" else ",\n"); premiereTable = false
            append("\"${t.nom}\": [")
            val lignesTable = catalogue.filter { it.first == t.nom }
            lignesTable.forEachIndexed { i, (_, row, server) ->
                append(if (i == 0) "\n" else ",\n")
                val complete = if (server != null) JsonObject(row + ("_server" to buildJsonObject {
                    put("version", server.version); put("deprecated", server.deprecated); put("remplacePar", server.remplacePar)
                })) else row
                append(complete.toString())
            }
            append(if (lignesTable.isEmpty()) "]" else "\n]")
        }
        if (allege) {
            val libelles = catalogue.filter { it.first == "NUTRIENT_VALUES" }
                    .map { (it.second["nutrientLabel"] as JsonPrimitive).content }.distinct().sorted()
            append("\n}, \"nutrientLabels\": ${JsonArray(libelles.map { JsonPrimitive(it) })}}\n")
        } else append("\n}}\n")
    }

    private fun changement(table: String, l: LigneServeur): JsonObject = buildJsonObject {
        put("table", table)
        put("row", l.row)
        put("deleted", l.deleted)
        put("rowVersion", l.rowVersion)
        put("revision", l.revision)
        put("updatedAt", Instant.ofEpochMilli(l.updatedAt).toString())
        if (TablesSynchronisees.requise(table).versionnee) put("server", buildJsonObject {
            put("version", l.server?.version ?: 1); put("deprecated", l.server?.deprecated ?: false); put("remplacePar", l.server?.remplacePar)
        })
    }

    private fun reception(depuis: Long, limite: Int): String {
        val ordre = TablesSynchronisees.tables.associate { it.nom to it.rang }
        val nouvelles = lignes.entries.filter { it.value.revision > depuis }
                .sortedWith(compareBy({ it.value.revision }, { ordre[it.key.first] }, { it.key.second }))
        val parRevision = nouvelles.groupBy { it.value.revision }
        val page = mutableListOf<Map.Entry<Pair<String, String>, LigneServeur>>()
        var derniere = depuis
        var encore = false
        for ((rev, groupe) in parRevision) {
            if (page.isNotEmpty() && page.size + groupe.size > limite) { encore = true; break }
            page += groupe
            derniere = rev
        }
        return buildJsonObject {
            put("revision", revision)
            put("changes", JsonArray(page.map { changement(it.key.first, it.value) }))
            put("hasMore", encore)
            put("nextSince", if (encore) derniere else revision)
        }.toString()
    }

    private fun egales(table: String, a: JsonObject, b: JsonObject) =
            ComparaisonLignes.egales(table, normaliser(table, a), normaliser(table, b))

    private fun envoi(changes: JsonArray, atomique: Boolean = false): String {
        val avant = if (atomique) sauvegarder() else null
        val horlogeAvant = horloge
        val resultats = arrayOfNulls<JsonObject>(changes.size)
        val revisionLot = revision + 1
        var ecrit = false
        val ordre = TablesSynchronisees.tables.associate { it.nom to it.rang }
        val indices = changes.indices.sortedWith(compareBy({
            val c = changes[it].jsonObject
            val supp = c["deleted"]?.jsonPrimitive?.booleanOrNull == true
            val rang = ordre[c["table"]!!.jsonPrimitive.content] ?: 0
            if (supp) 1000 - rang else rang
        }, { it }))
        val citees = lignes.filter { it.key.first == "ALIMENTS" && !it.value.deleted }
                .mapNotNull { it.value.row["refAlimUnif"]?.jsonPrimitive?.contentOrNull }.toSet()
        for (i in indices) {
            val c = changes[i].jsonObject
            val table = c["table"]!!.jsonPrimitive.content
            val row = c["row"]!!.jsonObject
            val base = c["baseRowVersion"]?.jsonPrimitive?.longOrNull
            val supprimer = c["deleted"]?.jsonPrimitive?.booleanOrNull == true
            val def = TablesSynchronisees.requise(table)
            val cle = SyncEngine.cleDeLigne(def, row)
            fun resultat(statut: String, code: String? = null, extra: JsonObject.() -> JsonObject = { this }) {
                resultats[i] = buildJsonObject {
                    put("index", i); put("status", statut)
                    if (code != null) put("error", buildJsonObject { put("code", code); put("message", "Refus : $code") })
                }.extra()
            }
            if (table in tablesInterdites) { resultat("forbidden", "insufficient_role"); continue }
            if (table in tablesInvalides) { resultat("rejected", "validation_error"); continue }
            if ((table to cle) in clesPartagees() || racinePartagee(table, row)) { resultat("read_only", "shared_row"); continue }
            val existante = lignes[table to cle]
            if (existante == null) {
                when {
                    supprimer -> resultat("applied") { JsonObject(this + ("unchanged" to JsonPrimitive(true))) }
                    base != null -> resultat("rejected", "row_missing")
                    def.cle.any { (row[it] as? JsonPrimitive)?.contentOrNull in identifiantsPris } -> resultat("rejected", "id_unavailable")
                    !parentVivant(def, row) -> resultat("rejected", "parent_missing")
                    violeUnicite(table, cle, row) -> resultat("rejected", "unique_violation")
                    else -> {
                        revision = revisionLot; ecrit = true
                        val l = ecrire(table, row, false)
                        resultat("applied") { JsonObject(this + ("rowVersion" to JsonPrimitive(l.rowVersion))) }
                    }
                }
                continue
            }
            if (supprimer && existante.deleted) { resultat("applied") { JsonObject(this + ("unchanged" to JsonPrimitive(true))) }; continue }
            if (!supprimer && !existante.deleted && egales(table, existante.row, row)) {
                resultat("applied") { JsonObject(this + mapOf("unchanged" to JsonPrimitive(true), "rowVersion" to JsonPrimitive(existante.rowVersion))) }
                continue
            }
            if (base != existante.rowVersion) {
                resultat("conflict", "row_version_mismatch") {
                    JsonObject(this + mapOf("rowVersion" to JsonPrimitive(existante.rowVersion), "serverRow" to changement(table, existante)))
                }
                continue
            }
            if (!supprimer && !parentVivant(def, row)) { resultat("rejected", "parent_missing"); continue }
            if (!supprimer && violeUnicite(table, cle, row)) { resultat("rejected", "unique_violation"); continue }
            val racine = TablesSynchronisees.racineCatalogue(table)
            if (!supprimer && racine?.nom == "FOOD" && CatalogueSync.idRacine(def, row) in citees) {
                resultat("rejected", "versioned_row_in_use"); continue
            }
            revision = revisionLot; ecrit = true
            val l = ecrire(table, row, supprimer)
            if (supprimer) cascade(table, row)
            resultat("applied") { JsonObject(this + ("rowVersion" to JsonPrimitive(l.rowVersion))) }
        }
        if (!ecrit) revision = revisionLot - 1
        if (avant != null && resultats.any { it!!["status"]!!.jsonPrimitive.content != "applied" }) {
            // Tout ou rien (comme SyncService::push) : le lot est annulé.
            restaurer(avant)
            horloge = horlogeAvant
            for (i in resultats.indices) {
                if (resultats[i]!!["status"]!!.jsonPrimitive.content == "applied") {
                    resultats[i] = buildJsonObject {
                        put("index", i); put("status", "not_applied")
                        put("error", buildJsonObject { put("code", "batch_rolled_back"); put("message", "Lot annulé.") })
                    }
                }
            }
        }
        return buildJsonObject { put("revision", revision); put("results", JsonArray(resultats.map { it!! })) }.toString()
    }

    private fun violeUnicite(table: String, cle: String, row: JsonObject): Boolean {
        val colonnes = indexUniques[table] ?: return false
        val valeurs = colonnes.map { row[it]?.jsonPrimitive?.contentOrNull ?: return false }
        return lignes.any { (k, l) ->
            k.first == table && k.second != cle && !l.deleted &&
                    colonnes.map { l.row[it]?.jsonPrimitive?.contentOrNull } == valeurs
        }
    }

    private fun parentVivant(def: TableSync, row: JsonObject): Boolean {
        val parent = def.parent ?: return true
        val id = row[parent.colonne]?.jsonPrimitive?.contentOrNull ?: return false
        val cle = CleSync.texte(listOf(id))
        return lignes[parent.table to cle]?.deleted == false || (parent.table to cle) in clesPartagees()
    }

    private fun cascade(table: String, row: JsonObject) {
        val def = TablesSynchronisees.requise(table)
        val id = (row[def.cle.singleOrNull() ?: return] as? JsonPrimitive)?.contentOrNull ?: return
        for (enfant in TablesSynchronisees.enfants(table)) {
            for ((cle, l) in lignes.entries.toList()) {
                if (cle.first != enfant.nom || l.deleted) continue
                if (l.row[enfant.parent!!.colonne]?.jsonPrimitive?.contentOrNull != id) continue
                ecrire(enfant.nom, l.row, true)
                cascade(enfant.nom, l.row)
            }
        }
    }

    private fun nouvelleVersion(table: String, rowId: String, contenu: JsonObject): String {
        revision++
        val nouvelId = "nv-${++compteurVersions}"
        val rows = contenu["rows"]!!.jsonObject
        val ancienne = lignes[table to CleSync.texte(listOf(rowId))]!!
        val version = (ancienne.server?.version ?: 1) + 1
        for ((t, liste) in rows) {
            val def = TablesSynchronisees.requise(t)
            for (e in liste.jsonArray) {
                var copie: Map<String, JsonElement> = e.jsonObject
                copie = if (def.parent == null) copie + (def.cle.single() to JsonPrimitive(nouvelId)) + ("version" to JsonPrimitive(version))
                else copie + (def.parent.colonne to JsonPrimitive(nouvelId))
                if (def.parent != null && def.cle == listOf("uuid")) copie = copie + ("uuid" to JsonPrimitive("u-${System.nanoTime()}"))
                ecrire(t, JsonObject(copie), false, if (def.parent == null) InfosServeur(version, false, null) else null)
            }
        }
        val dep = if (table == "FOOD") JsonObject(ancienne.row + ("deprecated" to JsonPrimitive(1))) else ancienne.row
        ecrire(table, dep, false, InfosServeur(ancienne.server?.version ?: 1, true, nouvelId))
        return buildJsonObject { put("id", nouvelId); put("replaces", rowId); put("version", version); put("revision", revision) }.toString()
    }
}
