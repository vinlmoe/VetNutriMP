package fr.vetbrain.vetnutri_mp.Administration

import fr.vetbrain.vetnutri_mp.Compte.ClientCompte
import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.View.cleLisible
import fr.vetbrain.vetnutri_mp.View.libellePilotage
import fr.vetbrain.vetnutri_mp.View.moisCourt
import fr.vetbrain.vetnutri_mp.View.valeurLisible
import fr.vetbrain.vetnutri_mp.ViewModel.AdministrationSiteViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.MonCompteViewModel
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import fr.vetbrain.vetnutri_mp.View.criteresLisibles
import kotlinx.serialization.json.JsonPrimitive
import fr.vetbrain.vetnutri_mp.Data.NatureCellule
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Administration du site (comptes, propositions, publication, journal) et activation de la
 * double authentification, contre un faux serveur qui répond comme `server/src/Routes/admin.php`,
 * `admin_catalog.php` et `auth.php`.
 */
class AdministrationTest {

    /** Faux serveur : comptes, une proposition, changements en attente ; note chaque appel. */
    private class FauxApi : AppelApi {
        val appels = mutableListOf<Triple<String, String, String?>>()
        var interdit = false
        var administrateur = true
        var totpActif = false
        var sessionValidee = false
        /** Pré-tri de l'inscription rendu par le serveur (JSON), par compte ; absent : serveur plus ancien. */
        val preTris = mutableMapOf<String, String>()
        val statuts = mutableMapOf("u-1" to "pending_admin", "u-2" to "pending_admin", "u-3" to "active")
        val roles = mutableMapOf("u-3" to "user")
        var versionProposition = 3
        /** Faux : le serveur ne rend pas le contenu de la proposition (comparaison seule). */
        var contenuLisible = true
        var statutProposition = "pending"
        var changements = 0
        var versionCatalogue = 7
        /** Demandes d'organisation : identifiant → statut. */
        val demandes = mutableMapOf("d-1" to "pending")
        var motifRefus: String? = null
        /** Faux : serveur d'une version antérieure, sans `/admin/stats`. */
        var pilotageDisponible = true
        /** Recherche : null = serveur sans la route ; sinon la voie web est ouverte ou non. */
        var voieWebRecherche: Boolean? = true
        /** Seul code de double authentification accepté, consommé à chaque action (anti-rejeu). */
        var codeRecherche = "111111"
        val extractions = mutableListOf("e-1")
        val transmissions = mutableListOf<String>()

        /** Vrai : serveur avec l'état du serveur, les organisations existantes et la fiche d'un compte. */
        var serveurRecent = true
        val migrations = mutableListOf("0027_administration")
        var courrielPart = true
        var resume: String? = "daily"
        var cleRevoquee = false
        val annonces = mutableListOf<String>()
        /** Essai de restauration noté ; null : jamais. */
        var essaiRestauration: String? = null
        /** Fiche partagée f-1 : un changement attend la publication. */
        var ficheEnAttente = false
        private fun essai() = """{"lastAt": ${essaiRestauration?.let { "\"$it\"" } ?: "null"}, "days": ${if (essaiRestauration == null) "null" else "0"},
            "due": ${essaiRestauration == null}, "everyDays": 180}"""
        /** Membres de la clinique w-1 : compte → rôle. */
        val membres = linkedMapOf("u-9" to "veterinaire")

        private fun organisation() =
                """{"id": "w-1", "type": "cabinet", "name": "Clinique des Alpes", "createdAt": "2026-11-01T10:00:00Z", "members": ${membres.size},
                    "activeManagers": ${membres.count { it.value == "responsable" }}, "students": 0, "activeKeys": 1, "lastLoginAt": null}"""

        private fun routeRecente(methode: String, route: String, o: JsonObject?): String = when {
            route == "/admin/server" ->
                """{"generatedAt": "2026-12-15T10:00:00Z", "environment": "production", "phpVersion": "8.3.6", "databaseVersion": "8.0.36",
                    "databaseBytes": 3450000000, "diskFreeBytes": null,
                    "migrations": {"applied": 26, "last": "0026_connexion_externe", "pending": [${migrations.joinToString(",") { "\"$it\"" }}]},
                    "purge": {"at": "2026-12-15T09:00:00Z", "origin": "cron", "result": {"sessions": 3, "tokens": 0}, "lastCronAt": "2026-12-15T09:00:00Z"},
                    "mail": {"transport": "mail", "from": "no-reply@test.invalid"}, "accountValidation": true, "workspaceValidation": true,
                    "restoreTest": ${essai()},
                    "digest": ${if (resume == null) "null" else """{"mail": "$resume", "lastSentAt": null}"""},
                    "alerts": [{"code": "single_admin", "count": null}${if (migrations.isEmpty()) "" else """, {"code": "migrations_pending", "count": 1}"""}]}"""
            route == "/admin/server/restore-test" -> { essaiRestauration = "2026-12-22T10:00:00Z"; """{"restoreTest": ${essai()}}""" }
            route == "/admin/notices" && methode == "GET" -> """{"notices": [${annonces.joinToString()}]}"""
            route == "/admin/notices" -> {
                val a = """{"id": "n-${annonces.size}", "kind": "${o!!.getValue("kind").jsonPrimitive.content}", "fr": "${o!!.getValue("fr").jsonPrimitive.content}", "startsAt": "2026-12-22T08:00:00Z", "endsAt": "${o!!.getValue("endsAt").jsonPrimitive.content}"}"""
                annonces += a
                a
            }
            route.startsWith("/admin/notices/") -> { annonces.clear(); "" }
            route == "/admin/server/purge" -> """{"result": {"sessions": 2, "tokens": 5}}"""
            route == "/admin/server/digest" -> {
                resume = o!!["mail"]!!.jsonPrimitive.content
                """{"digest": {"mail": "$resume", "lastSentAt": null}}"""
            }
            route == "/admin/server/mail-test" -> """{"sent": $courrielPart}"""
            route == "/admin/server/migrate" -> {
                if (o!!["code"]!!.jsonPrimitive.content != "123456") throw ApiException(403, "totp_invalid", "Code invalide.")
                """{"applied": [${migrations.joinToString(",") { "\"$it\"" }}]}""".also { migrations.clear() }
            }
            route == "/admin/workspaces" -> """{"workspaces": [${organisation()}]}"""
            route.startsWith("/admin/workspaces/w-1") -> {
                val id = route.substringAfterLast('/')
                when (methode) {
                    "POST" -> {
                        if (o!!["email"]!!.jsonPrimitive.content != "u-3@test.invalid") throw ApiException(404, "user_not_found", "Aucun compte n'a cette adresse.")
                        membres["u-3"] = o["role"]!!.jsonPrimitive.content
                    }
                    "PATCH" -> membres[id] = o!!["role"]!!.jsonPrimitive.content
                    "DELETE" -> membres.remove(id)
                }
                """{"workspace": ${organisation()}, "members": [${membres.entries.joinToString(",") { (u, role) ->
                    """{"userId": "$u", "displayName": "Dr $u", "email": "$u@test.invalid", "status": "active", "role": "$role", "joinedAt": null, "lastLoginAt": null}"""
                }}]}"""
            }
            route.endsWith("/sessions/close") -> """{"closed": 2}"""
            route.endsWith("/revoke") -> """{"revoked": true}""".also { cleRevoquee = true }
            else -> """{"account": ${compte(route.substringAfterLast('/'))},
                "workspaces": [{"id": "w-1", "type": "cabinet", "name": "Clinique des Alpes", "role": "veterinaire"}],
                "schools": [{"id": "e-1", "name": "École test", "enrolledAt": "2026-10-01T10:00:00Z"}],
                "sessions": [{"createdAt": "2026-12-10T10:00:00Z", "lastSeenAt": "2026-12-14T10:00:00Z", "persistent": true}],
                "log": [{"id": 9, "adminId": "u-0", "action": "account_validate", "targetType": "user", "targetId": "u-1", "details": [],
                    "createdAt": "2026-12-03T10:00:00Z", "adminName": "Dr Moi", "targetName": "Dr u-1", "workspaceName": null}]}"""
        }

        private fun codeRechercheBon(o: JsonObject?) {
            if (voieWebRecherche != true) throw ApiException(403, "research_web_disabled", "Ligne de commande seulement.")
            if (o?.get("code")?.jsonPrimitive?.content != codeRecherche) throw ApiException(403, "totp_invalid", "Code invalide ou déjà utilisé.")
            codeRecherche = (codeRecherche.toInt() + 111111).toString()
        }

        private fun extraction(id: String) =
                """{"id": "$id", "createdBy": "u-0", "createdAt": "2026-12-10T09:00:00Z", "purpose": "Rationnement des chiens adultes en surpoids",
                    "criteria": {"species": ["CAT", "DOG"], "yearFrom": 2024, "yearTo": null, "minConsultations": 2},
                    "policyVersion": "2026-12-13", "k": 5, "animals": 42, "excluded": 9,
                    "excludedByReason": ${if (id == "e-1") "[]" else "{\"espace_ecole\": 4, \"opposition\": 0, \"k_anonymat\": 5}"},
                    "sha256": "abc123", "file": "research-$id.json",
                    "transmissions": [${if (id == "e-1") transmissions.joinToString(",") { "{\"id\": \"t-1\", \"recipient\": null, \"commitmentRef\": \"$it\", \"commitmentSignedOn\": \"2026-12-10\", \"transmittedBy\": \"u-0\", \"transmittedAt\": \"2026-12-12T09:00:00Z\"}" } else ""}]}"""

        /** Profil du compte connecté et changement de type demandé. */
        var nomProfil = "Dr Moi"
        var ecoleProfil: String? = null
        var typeProfil = "veterinaire"
        var typeDemande: String? = null

        private fun profil() =
                """{"id": "u-0", "email": "moi@test.invalid", "displayName": "$nomProfil", "profession": "$typeProfil",
                    "school": ${ecoleProfil?.let { "\"$it\"" } ?: "null"},
                    "professionRequest": ${typeDemande?.let { "{\"profession\": \"$it\", \"school\": null, \"requestedAt\": \"2026-12-14T10:00:00Z\"}" } ?: "null"}}"""

        private fun demande(id: String) =
                """{"id": "$id", "userId": "u-3", "type": "ecole", "name": "École de Lyon", "message": "Service de nutrition",
                    "status": "${demandes[id]}", "reason": ${motifRefus?.let { "\"$it\"" } ?: "null"},
                    "workspaceId": ${if (demandes[id] == "accepted") "\"w-9\"" else "null"}, "createdAt": "2026-12-04T10:00:00Z",
                    "requester": {"id": "u-3", "email": "u-3@test.invalid", "displayName": "Dr u-3", "profession": "enseignant"}}"""

        private fun compte(id: String) =
                """{"id": "$id", "email": "$id@test.invalid", "displayName": "Dr $id", "status": "${statuts[id]}",
                    "role": "${roles[id] ?: "user"}", "totpEnabled": false, "createdAt": "2026-12-01T10:00:00Z", "invitedOnly": false${preTris[id]?.let { """, "screening": $it""" }.orEmpty()}}"""

        private fun proposition() =
                """{"id": "p-1", "kind": "revision", "status": "$statutProposition", "targetTable": "FOOD", "targetId": "f-1",
                    "label": "Croquettes test", "justification": "Nouvelle analyse", "rowVersion": $versionProposition,
                    "author": {"id": "u-3", "displayName": "Dr u-3"}, "createdAt": "2026-12-02T10:00:00Z"}"""

        override suspend fun appelJson(methode: String, chemin: String, corps: String?): String {
            appels += Triple(methode, chemin, corps)
            if (chemin.startsWith("/admin") && interdit) throw ApiException(403, "admin_required", "Réservé aux administrateurs.")
            val route = chemin.substringBefore('?')
            val parametres = chemin.substringAfter('?', "")
            val o = corps?.takeIf { it.isNotEmpty() }?.let { Json.parseToJsonElement(it).jsonObject }
            return when {
                route == "/auth/me" ->
                    """{"user": {"id": "u-0", "email": "moi@test.invalid", "role": "${if (administrateur) "admin" else "user"}",
                        "totpEnabled": $totpActif}, "role": "${if (administrateur) "admin" else "user"}",
                        "session": {"totpVerified": $sessionValidee}, "csrfToken": "c"}"""
                route == "/auth/totp/setup" -> {
                    if (o?.get("password")?.jsonPrimitive?.content != "secret") throw ApiException(403, "invalid_password", "Mot de passe incorrect.")
                    """{"secret": "JBSWY3DPEHPK3PXP", "uri": "otpauth://totp/x", "enabled": false}"""
                }
                route == "/auth/totp/confirm" -> {
                    if (o?.get("code")?.jsonPrimitive?.content != "123456") throw ApiException(422, "validation_error", "Code incorrect.")
                    totpActif = true
                    sessionValidee = true
                    """{"enabled": true, "recoveryCodes": ["AAAA-BBBB", "CCCC-DDDD"]}"""
                }
                route == "/account/profile" -> {
                    if (methode == "POST") {
                        o!!["displayName"]?.jsonPrimitive?.content?.let { nomProfil = it }
                        o["school"]?.jsonPrimitive?.content?.let { ecoleProfil = it.ifEmpty { null } }
                        o["profession"]?.jsonPrimitive?.content?.let { typeDemande = it.takeIf { t -> t != typeProfil } }
                    }
                    """{"user": ${profil()}}"""
                }
                route == "/admin/profession-requests" ->
                    """{"accounts": [${if (typeDemande != null) profil() else ""}]}"""
                route == "/admin/accounts/u-0/profession" -> {
                    if (o!!["accept"]!!.jsonPrimitive.content == "true") typeProfil = typeDemande!!
                    typeDemande = null
                    """{"account": ${profil()}}"""
                }
                route == "/admin/workspace-requests" -> {
                    val statut = parametres.substringAfter("status=").substringBefore('&')
                    """{"status": "$statut", "requests": [${demandes.filterValues { it == statut }.keys.joinToString(",") { demande(it) }}]}"""
                }
                route.startsWith("/admin/workspace-requests/") -> {
                    val id = route.split('/')[3]
                    if (demandes[id] != "pending") throw ApiException(409, "workspace_request_decided", "Cette demande n'est plus en attente.")
                    if (route.endsWith("/accept")) demandes[id] = "accepted" else {
                        demandes[id] = "refused"
                        motifRefus = o!!["reason"]!!.jsonPrimitive.content
                    }
                    """{"request": ${demande(id)}}"""
                }
                route == "/workspace-requests" && methode == "GET" ->
                    """{"requests": [${demandes.keys.joinToString(",") { demande(it) }}]}"""
                route == "/workspace-requests" -> {
                    demandes["d-2"] = "pending"
                    demande("d-2")
                }
                route.startsWith("/workspace-requests/") -> {
                    demandes[route.substringAfterLast('/')] = "cancelled"
                    ""
                }
                route == "/admin/accounts" -> {
                    val statut = parametres.substringAfter("status=").substringBefore('&')
                    """{"status": "$statut", "accounts": [${statuts.filterValues { it == statut }.keys.joinToString(",") { compte(it) }}]}"""
                }
                route.endsWith("/validate") -> {
                    val id = route.split('/')[3]
                    // Adresse non confirmée : seulement à la demande expresse (withoutEmail).
                    if (statuts[id] == "pending_email" && o?.get("withoutEmail")?.jsonPrimitive?.content != "true") {
                        throw ApiException(409, "invalid_status_transition", "Adresse non confirmée.")
                    }
                    statuts[id] = "active"
                    """{"account": ${compte(id)}}"""
                }
                route.endsWith("/refuse") && route.startsWith("/admin/accounts") -> {
                    val id = route.split('/')[3]
                    statuts[id] = "refused"
                    """{"account": ${compte(id)}}"""
                }
                route.endsWith("/role") -> {
                    val id = route.split('/')[3]
                    if (statuts[id] != "active") throw ApiException(403, "totp_required_for_admin", "Double authentification obligatoire.")
                    roles[id] = o!!["role"]!!.jsonPrimitive.content
                    """{"user": ${compte(id)}}"""
                }
                route.endsWith("/disable") -> {
                    val id = route.split('/')[3]
                    statuts[id] = "disabled"
                    """{"user": ${compte(id)}}"""
                }
                route == "/admin/catalog/proposals" ->
                    """{"proposals": [${if (parametres.contains("status=$statutProposition")) proposition() else ""}], "total": 1}"""
                route == "/admin/catalog/proposals/p-1/diff" ->
                    """{"proposal": ${proposition()}, "base": "shared", "tables": [{"table": "NUTRIENT_VALUES", "unchanged": 40, "rows": [
                        {"key": {"nutrientLabel": "Calcium"}, "status": "changed", "columns": [{"column": "value", "before": 1.0, "after": 1.2, "deltaPercent": 20}]},
                        {"key": {"nutrientLabel": "Zinc"}, "status": "added", "row": {"refAliment": "f-1", "nutrientLabel": "Zinc", "value": 12}}]}],
                        "summary": {"added": 1, "removed": 0, "changed": 1, "unchanged": 40}}"""
                route == "/catalog/proposals/p-1" -> {
                    if (!contenuLisible) throw ApiException(404, "not_found", "Proposition introuvable.")
                    """{"proposal": {"id": "p-1", "content": {"table": "FOOD", "rowId": "f-1", "rows": {
                        "FOOD": [{"uuid": "f-1", "nameDef": "Croquettes test", "brand": "Marque"}],
                        "NUTRIENT_VALUES": [{"refAliment": "f-1", "nutrientLabel": "Calcium", "value": 1.2},
                            {"refAliment": "f-1", "nutrientLabel": "Phosphore", "value": 0.8},
                            {"refAliment": "f-1", "nutrientLabel": "Zinc", "value": 12}],
                        "ESPECES_ALIMENTS": []}}}}"""
                }
                route.startsWith("/admin/catalog/proposals/p-1/") -> {
                    if (o!!["rowVersion"]!!.jsonPrimitive.int != versionProposition) {
                        throw ApiException(409, "row_version_mismatch", "Proposition modifiée.")
                    }
                    statutProposition = when (route.substringAfterLast('/')) {
                        "accept" -> "accepted".also { changements++ }
                        "refuse" -> "refused"
                        else -> "needs_info"
                    }
                    "{}"
                }
                route.startsWith("/admin/catalog/fiches") && !serveurRecent -> throw ApiException(404, "not_found", "Route inconnue")
                route == "/admin/catalog/fiches" ->
                    """{"fiches": [{"table": "FOOD", "rowId": "f-1", "label": "Croquettes test", "detail": "Marque", "version": 3, "pending": $ficheEnAttente}], "more": true}"""
                route == "/admin/catalog/fiches/FOOD/f-1" ->
                    """{"content": {"table": "FOOD", "rowId": "f-1", "rows": {
                        "FOOD": [{"uuid": "f-1", "nameDef": "Croquettes test", "brand": null, "version": 3}],
                        "NUTRIENT_VALUES": [{"refAliment": "f-1", "nutrientLabel": "Calcium", "value": 1.2}],
                        "ESPECES_ALIMENTS": [{"refAliment": "f-1", "espece": "CHIEN", "id": null}]}}, "version": 3, "pending": $ficheEnAttente}"""
                route == "/admin/catalog/fiches/FOOD/f-1/new-version" || route == "/admin/catalog/fiches/FOOD/f-1/deprecate" -> {
                    if (ficheEnAttente) throw ApiException(409, "pending_change_exists", "Un changement attend déjà.")
                    ficheEnAttente = true
                    changements++
                    """{"pendingChange": {"id": $changements}}"""
                }
                route == "/admin/catalog/pending" ->
                    """{"changes": [${(1..changements).joinToString(",") { """{"id": $it, "action": "new_version", "table": "FOOD", "targetId": "f-1", "label": "Croquettes test"}""" }}]}"""
                route.startsWith("/admin/catalog/pending/") -> {
                    changements--
                    statutProposition = "pending"
                    ""
                }
                route == "/admin/catalog/publish" -> {
                    val publies = changements
                    changements = 0
                    """{"version": ${++versionCatalogue}, "publishedAt": "2026-12-14T10:00:00Z", "sha256": null, "changes": $publies, "proposals": ["p-1"]}"""
                }
                route == "/admin/log" ->
                    """{"entries": [{"id": 5, "adminId": null, "action": "user_role", "targetType": "user", "targetId": "u-3",
                        "details": {"from": "user", "to": "admin"}, "createdAt": "2026-12-03T10:00:00Z"},
                        {"id": 4, "adminId": "u-0", "action": "catalog_publish", "details": [], "createdAt": "2026-12-02T10:00:00Z"}]}"""
                route == "/admin/invitations" ->
                    """{"invitations": [{"id": "k-1", "workspaceId": "w-1", "role": "etudiant", "expiresAt": "2027-01-01T00:00:00Z",
                        "maxUses": 30, "uses": 2, "revokedAt": null, "valid": true,
                        "usedBy": [{"userId": "u-3", "usedAt": "2026-12-03T10:00:00Z"}],
                        "workspace": {"id": "w-1", "type": "school", "name": "École test"}}]}"""
                route == "/admin/research/exports" && methode == "GET" -> {
                    if (voieWebRecherche == null) throw ApiException(404, "not_found", "Route inconnue")
                    """{"exports": [${extractions.reversed().joinToString(",") { extraction(it) }}], "webExport": $voieWebRecherche}"""
                }
                route == "/admin/research/exports" && methode == "POST" -> {
                    codeRechercheBon(o)
                    extractions += "e-${extractions.size + 1}"
                    """{"export": {"id": "${extractions.last()}", "file": "research-${extractions.last()}.json", "sha256": "def456",
                        "report": {"k": 5, "workspacesWithConsent": 3, "animals": 42, "consultations": 120, "generalizedBreeds": 2,
                            "generalizedYears": 1, "generalizedNeutered": 0,
                            "excluded": {"espace_ecole": 4, "opposition": 0, "k_anonymat": 5}, "excludedTotal": 9}}}"""
                }
                route.startsWith("/admin/research/exports/") && route.endsWith("/transmissions") -> {
                    codeRechercheBon(o)
                    transmissions += o!!["commitmentRef"]!!.jsonPrimitive.content
                    """{"transmission": {"id": "t-1", "exportId": "e-1", "sha256": "abc123"}}"""
                }
                route.startsWith("/admin/research/exports/") && route.endsWith("/download") -> {
                    codeRechercheBon(o)
                    """{"format": "vetnutri-research-dataset", "formatVersion": 3, "animals": []}"""
                }
                route == "/admin/stats" -> {
                    if (!pilotageDisponible) throw ApiException(404, "not_found", "Route inconnue")
                    val mois = parametres.substringAfter("months=").substringBefore('&').toInt()
                    val enAttente = statuts.count { it.value == "pending_admin" }
                    """{"generatedAt": "2026-12-15T10:00:00Z", "months": $mois,
                        "pending": {"accounts": {"count": $enAttente, "oldestAt": ${if (enAttente > 0) "\"2026-12-01T10:00:00Z\"" else "null"}},
                            "professionRequests": {"count": 0, "oldestAt": null},
                            "workspaceRequests": {"count": ${demandes.count { it.value == "pending" }}, "oldestAt": "2026-12-04T10:00:00Z"},
                            "proposals": {"count": ${if (statutProposition == "pending") 1 else 0}, "oldestAt": "2026-12-02T10:00:00Z"},
                            "proposalsNeedingInfo": {"count": 2, "oldestAt": "2026-10-01T10:00:00Z"},
                            "catalogChanges": {"count": $changements, "oldestAt": "2026-12-15T09:00:00Z"}},
                        "accounts": {"total": 9, "byStatus": {"pending_email": 1, "pending_admin": $enAttente, "active": 5, "refused": 1, "disabled": 0},
                            "byProfession": {"veterinaire": 3, "etudiant": 1, "enseignant": 1, "autre": 0},
                            "admins": 1, "totp": 2, "invitedOnly": 1, "neverLoggedIn": 1, "active7": 2, "active30": 4, "active90": 5,
                            "validationDelayHours": 5.5},
                        "workspaces": {"byType": {"personal": 5, "cabinet": 1, "ecole": 1}, "organisationMembers": 4, "students": 12, "active30": 3},
                        "data": {"animals": 40, "herds": 2, "consultations": 75, "rations": 120, "personalFoods": 8, "personalReferences": 1},
                        "catalog": {"version": $versionCatalogue, "publishedAt": "2026-12-10T10:00:00Z", "foods": 5000, "references": 30,
                            "equations": 60, "biblio": 200, "proposalsByStatus": {"pending": 1, "needs_info": 2, "accepted": 4, "refused": 1, "withdrawn": 0},
                            "groups": 2},
                        "teaching": {"examsByStatus": {"brouillon": 1, "publie": 2, "clos": 3}, "submissions": 25, "gradedSubmissions": 20,
                            "cases": 7, "liveCases": 2, "openCases": 6, "caseComments": 15, "dropboxes": 1},
                        "research": {"consentingWorkspaces": 2, "optOuts": 3, "exports": 1},
                        "sessions": {"open": 6, "persistent": 4},
                        "futurIndicateur": {"inconnu": 1},
                        "series": [${(0 until mois).joinToString(",") { """{"month": "2026-${(it % 12 + 1).toString().padStart(2, '0')}", "signups": $it, "animals": 2, "consultations": 3, "proposals": 0, "cases": 1, "submissions": 0}""" }}]}"""
                }
                route.startsWith("/admin/server") || route.startsWith("/admin/notices") || route.startsWith("/admin/workspaces") || route.endsWith("/sessions/close")
                        || route.startsWith("/admin/invitations/") || route.startsWith("/admin/accounts/") -> {
                    if (!serveurRecent) throw ApiException(404, "not_found", "Route inconnue")
                    routeRecente(methode, route, o)
                }
                else -> throw ApiException(404, "not_found", "Route inconnue : $methode $chemin")
            }
        }
    }

    private val api = FauxApi()
    private fun viewModel() = AdministrationSiteViewModel({ ClientAdministration(api) }, Dispatchers.Unconfined)

    @BeforeTest
    fun francais() = LocalizationManager.initialize("fr")

    private fun racineDepot(): java.io.File = java.io.File(System.getProperty("user.dir")).let { d ->
        if (java.io.File(d, "server").isDirectory) d else d.parentFile
    }

    @Test
    fun lEtatDuServeurAlerteEtLesMigrationsDemandentUnCode() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        val etat = assertNotNull(vm.ecran.value.serveur)
        assertEquals(listOf("single_admin", "migrations_pending"), etat.alerts.map { it.code })
        assertEquals(listOf(false, true), etat.alerts.map { it.urgente })
        assertEquals(true to "3,4", tailleArrondie(etat.databaseBytes))
        assertEquals(false to "12", tailleArrondie(12_345_678))

        // Sans code, rien ne part ; un code faux n'applique rien.
        val avant = api.appels.size
        vm.appliquerMigrations(" ").join()
        assertEquals(avant, api.appels.size)
        vm.appliquerMigrations("000000").join()
        assertNotNull(vm.ecran.value.erreur)
        assertEquals(1, api.migrations.size)
        vm.appliquerMigrations(" 123456 ").join()
        assertNull(vm.ecran.value.erreur)
        assertEquals(emptyList(), vm.ecran.value.serveur!!.migrations.pending)

        vm.purger().join()
        assertTrue("7" in assertNotNull(vm.ecran.value.message))
        vm.essayerCourriel().join()
        assertNotNull(vm.ecran.value.message)
        api.courrielPart = false
        vm.essayerCourriel().join()
        assertNotNull(vm.ecran.value.erreur, "un envoi en échec ne passe pas pour une réussite")
        assertNull(vm.ecran.value.message)
    }

    @Test
    fun uneAnnonceSePublieEtSeRetire() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        vm.chargerServeur().join()
        assertEquals(emptyList(), vm.ecran.value.annonces)
        vm.publierAnnonce("info", " ", "", "", "", "2026-12-23 10:00").join()
        vm.publierAnnonce("info", "Bonjour", "", "", "demain", "2026-12-23 10:00").join()
        vm.publierAnnonce("info", "Bonjour", "", "", "", "").join()
        assertNotNull(vm.ecran.value.erreur)
        assertEquals(emptyList(), api.annonces, "une saisie fausse ne part pas")
        vm.publierAnnonce("maintenance", " Ce soir ", "", "", "", "2026-12-23 10:00").join()
        assertNull(vm.ecran.value.erreur)
        val annonce = vm.ecran.value.annonces!!.single()
        assertEquals("maintenance" to "Ce soir", annonce.kind to annonce.fr)
        vm.retirerAnnonce(annonce).join()
        assertEquals(emptyList(), vm.ecran.value.annonces)
    }

    @Test
    fun leResumeQuotidienSeCoupePourSoi() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        assertTrue(assertNotNull(vm.ecran.value.serveur!!.digest).actif)
        vm.reglerResume(false).join()
        assertEquals("none", api.resume)
        assertEquals(false, vm.ecran.value.serveur!!.digest!!.actif)

        // Migration pas encore appliquée, ou serveur antérieur : pas de réglage.
        api.resume = null
        vm.chargerServeur().join()
        assertNull(vm.ecran.value.serveur!!.digest)
    }

    @Test
    fun lesCodesDuServeurOntLeurLibelleDansLesTroisLangues() {
        val sources = { chemin: String -> java.io.File(racineDepot(), "server/src/$chemin").readText() }
        val alertes = Regex("ajouter\\('([a-z_]+)'").findAll(sources("Admin/ServerStatus.php")).map { it.groupValues[1] }.toList()
        assertEquals(AlerteServeur.CODES.toSet(), alertes.toSet())
        val purge = Regex("'([a-zA-Z]+)' => \\$").findAll(
                sources("Maintenance/Purger.php").substringAfter("return [").substringBefore("];")
        ).map { it.groupValues[1] }.toList()
        assertTrue(purge.size >= 10)
        val site = listOf("Admin/Organisations.php", "Routes/admin_server.php", "Routes/admin.php", "Routes/account.php", "Auth/AuthController.php", "Admin/SiteNotices.php", "Workspace/WorkspaceClosure.php").flatMap { f ->
            Regex("record\\([^,]+(?:->id)?, '([a-z_]+)'").findAll(sources(f)).map { it.groupValues[1] }
        }
        assertTrue("notice_create" in site && "user_email_change" in site && "user_email_change_request" in site && "server_restore_test" in site && "workspace_erased" in site && "workspace_member_add" in site && "server_migrate" in site && "invitation_revoke" in site)
        val espace = java.io.File(racineDepot(), "server/src").walkTopDown().filter { it.extension == "php" }.flatMap { f ->
            Regex("(?:log|workspaceLog\\(\\))->record\\(([^;]*);").findAll(f.readText())
                    .filter { f.name != "WorkspaceRequests.php" }
                    .flatMap { m -> Regex("'((?:member|key|class|student|workspace|logo)_[a-z_]+)'").findAll(m.groupValues[1]).map { it.groupValues[1] } }
        }.toSet() - "workspace_id"
        assertTrue(espace.containsAll(setOf("member_join", "class_invite", "class_revoke", "member_leave", "key_create", "student_remove", "logo_set", "workspace_update", "student_unenroll", "workspace_totp_on", "workspace_closing", "workspace_export", "workspace_transfer")), "$espace")
        val cles = alertes.map { "admin.serveur.alerte.$it" } + purge.map { "admin.serveur.purge.nature.$it" } +
                site.map { "admin.journal.action.$it" } + espace.filterNot { it.startsWith("workspace_member") }.map { "membres.journal.action.$it" } +
                StatutCompte.TOUS.map { "admin.comptes.etat.$it" } + "admin.comptes.statut.all"
        for (langue in listOf("fr", "en", "zh")) {
            val textes = java.io.File(racineDepot(), "composeApp/src/commonMain/resources/strings_$langue.json").readText()
            assertEquals(emptyList(), cles.filterNot { "\"$it\"" in textes }, langue)
        }
    }

    @Test
    fun uneOrganisationSansResponsableSeRetablit() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        vm.chargerOrganisations().join()
        val clinique = vm.ecran.value.organisations!!.single()
        assertTrue(clinique.sansResponsable)
        vm.ouvrirOrganisation(clinique).join()
        assertEquals(listOf("u-9"), vm.ecran.value.organisation!!.members.map { it.userId })

        val avant = api.appels.size
        vm.ajouterMembre("pas une adresse", "responsable").join()
        assertEquals(avant, api.appels.size)
        vm.ajouterMembre("inconnu@test.invalid", "responsable").join()
        assertNotNull(vm.ecran.value.erreur)
        vm.ajouterMembre(" u-3@test.invalid ", "responsable").join()
        assertNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.organisation!!.workspace.sansResponsable)
        assertFalse(vm.ecran.value.organisations!!.single().sansResponsable, "la liste est relue")

        val u9 = vm.ecran.value.organisation!!.members.first { it.userId == "u-9" }
        vm.changerRoleMembre(u9, "lecture").join()
        assertEquals("lecture", api.membres["u-9"])
        vm.retirerMembre(u9).join()
        assertEquals(listOf("u-3"), vm.ecran.value.organisation!!.members.map { it.userId })
        vm.fermerOrganisation()
        assertNull(vm.ecran.value.organisation)
    }

    @Test
    fun ficheDUnCompteSessionsEtCleRevoquee() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        vm.ouvrirCompte("u-1").join()
        val fiche = assertNotNull(vm.ecran.value.ficheCompte)
        assertEquals("u-1", fiche.account.id)
        assertEquals("Clinique des Alpes", fiche.workspaces.single().name)
        assertEquals("École test", fiche.schools.single().name)
        assertEquals("Dr Moi", fiche.log.single().adminName)
        vm.fermerSessions(fiche.account).join()
        assertTrue(api.appels.any { it.second == "/admin/users/u-1/sessions/close" })
        assertTrue("2" in assertNotNull(vm.ecran.value.message))

        vm.chargerInvitations().join()
        vm.revoquerInvitation(vm.ecran.value.invitations.single()).join()
        assertTrue(api.cleRevoquee)

        vm.choisirStatutComptes(StatutCompte.SANS_FILTRE).join()
        assertTrue(api.appels.any { it.second.startsWith("/admin/accounts?status=all&") })
        assertFalse(vm.ecran.value.comptesASuivre)
    }

    @Test
    fun unServeurAnterieurGardeLAdministrationSansEtatNiOrganisations() = runBlocking {
        api.serveurRecent = false
        val vm = viewModel()
        vm.charger().join()
        vm.chercherFiches("FOOD", "").join()
        assertNull(vm.ecran.value.fichesPartagees)
        assertNull(vm.ecran.value.erreur)
        vm.chargerOrganisations().join()
        assertNull(vm.ecran.value.erreur)
        assertNull(vm.ecran.value.serveur)
        assertTrue(vm.ecran.value.serveurIndisponible)
        assertNull(vm.ecran.value.organisations)
        assertEquals(listOf("u-1", "u-2"), vm.ecran.value.comptes.map { it.id })
    }

    @Test
    fun lePreTriDesInscriptionsEstLuAvecLaFile() = runBlocking {
        api.preTris["u-1"] = """{"level": "suspect", "score": 80, "flags": ["hors_navigateur", "courriel_jetable", "signal_futur"]}"""
        val vm = viewModel()
        vm.charger().join()
        val (suspect, ancien) = vm.ecran.value.comptes
        val preTri = assertNotNull(suspect.screening)
        assertTrue(preTri.suspect)
        assertEquals(80, preTri.score)
        assertEquals(listOf("hors_navigateur", "courriel_jetable", "signal_futur"), preTri.flags, "un signal inconnu de cette version est gardé")
        assertNull(ancien.screening, "compte antérieur au pré-tri, ou serveur plus ancien")
        // Chaque signal du serveur a son libellé dans les trois langues.
        val codes = Regex("'([a-z_]+)' => \\d+,").findAll(
                java.io.File(racineDepot(), "server/src/Auth/SignupScreening.php").readText().substringAfter("POIDS = [").substringBefore("];")
        ).map { it.groupValues[1] }.toList()
        assertTrue(codes.size >= 10, codes.toString())
        for (langue in listOf("fr", "en", "zh")) {
            val textes = java.io.File(racineDepot(), "composeApp/src/commonMain/resources/strings_$langue.json").readText()
            for (code in codes) assertTrue("\"admin.pretri.signal.$code\"" in textes, "$langue : $code")
            for (niveau in listOf("ok", "check", "suspect")) assertTrue("\"admin.pretri.niveau.$niveau\"" in textes, "$langue : $niveau")
        }
    }

    @Test
    fun unCompteSansAdresseConfirmeeSeValideALaDemande() = runBlocking {
        api.statuts["u-9"] = "pending_email"
        val vm = viewModel()
        vm.charger().join()
        vm.choisirStatutComptes(StatutCompte.ADRESSE_A_CONFIRMER).join()
        val compte = vm.ecran.value.comptes.single()
        assertEquals("u-9", compte.id)

        // La validation ordinaire ne passe pas : le serveur exige la demande expresse.
        vm.valider(compte).join()
        assertEquals("pending_email", api.statuts["u-9"])
        assertNotNull(vm.ecran.value.erreur)

        vm.valider(compte, sansCourriel = true).join()
        assertEquals("active", api.statuts["u-9"])
        assertTrue(api.appels.last { it.second.endsWith("/validate") }.third!!.contains("\"withoutEmail\": true"))
        assertTrue(vm.ecran.value.comptes.isEmpty(), "la liste est relue")
    }

    @Test
    fun lesInscriptionsEnAttenteSeValidentEtSeRefusent() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        assertEquals(listOf("u-1", "u-2"), vm.ecran.value.comptes.map { it.id })

        vm.valider(vm.ecran.value.comptes.first()).join()
        assertEquals("active", api.statuts["u-1"])
        assertEquals(listOf("u-2"), vm.ecran.value.comptes.map { it.id }, "la file est relue après la validation")
        assertNotNull(vm.ecran.value.message)

        // Sans motif, rien ne part
        val avant = api.appels.size
        vm.refuser(vm.ecran.value.comptes.first(), "  ").join()
        assertEquals("pending_admin", api.statuts["u-2"])
        assertTrue(api.appels.drop(avant).none { it.second.endsWith("/refuse") })

        vm.refuser(vm.ecran.value.comptes.first(), "Profession non vérifiable").join()
        assertEquals("refused", api.statuts["u-2"])
        assertTrue(api.appels.last { it.second.endsWith("/refuse") }.third!!.contains("Profession non vérifiable"))
        assertTrue(vm.ecran.value.comptes.isEmpty())
    }

    @Test
    fun lExtractionDeRechercheDemandeUnCodeFraisAChaqueAction() = runBlocking {
        val vm = viewModel()
        vm.chargerRecherche().join()
        val journal = assertNotNull(vm.ecran.value.journalRecherche)
        assertTrue(journal.webExport)
        assertEquals(listOf("e-1"), journal.exports.map { it.id })
        assertEquals(listOf("CAT", "DOG"), journal.exports[0].criteria.species)
        assertTrue(journal.exports[0].exclusions().isEmpty(), "ancienne extraction sans rapport : liste vide tolérée")
        assertTrue(criteresLisibles(journal.exports[0]).contains("2024"), criteresLisibles(journal.exports[0]))

        // Saisie en erreur : rien ne part, aucun code n'est consommé.
        val formulaire = FormulaireExtraction(finalite = "Rationnement des chiens adultes en surpoids", especes = setOf("DOG", "CAT"), anneeDebut = "2024", consultationsMin = "2")
        val avant = api.appels.size
        vm.lancerExtraction(formulaire.copy(finalite = "trop court"), "111111").join()
        vm.lancerExtraction(formulaire.copy(especes = emptySet()), "111111").join()
        vm.lancerExtraction(formulaire.copy(anneeDebut = "2026", anneeFin = "2024"), "111111").join()
        vm.lancerExtraction(formulaire.copy(k = "4"), "111111").join()
        vm.lancerExtraction(formulaire, "  ").join()
        assertEquals(avant, api.appels.size)
        assertNotNull(vm.ecran.value.erreur)

        // Code faux : refus montré, l'écran reste ouvert.
        vm.lancerExtraction(formulaire, "000000").join()
        assertNotNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.accesRefuse)
        assertNull(vm.ecran.value.derniereExtraction)

        vm.lancerExtraction(formulaire, " 111111 ").join()
        assertNull(vm.ecran.value.erreur)
        val envoi = api.appels.last { it.first == "POST" && it.second == "/admin/research/exports" }.third!!
        val corps = Json.parseToJsonElement(envoi).jsonObject
        assertEquals("111111", corps["code"]!!.jsonPrimitive.content)
        assertEquals("[\"DOG\",\"CAT\"]", corps["species"].toString())
        assertEquals("2024", corps["yearFrom"].toString())
        assertEquals("2", corps["minConsultations"].toString())
        assertEquals("5", corps["k"].toString())
        val resultat = assertNotNull(vm.ecran.value.derniereExtraction)
        assertEquals(42, resultat.report.animals)
        assertEquals(listOf("espace_ecole" to 4, "opposition" to 0, "k_anonymat" to 5), resultat.report.exclusions())
        assertEquals(listOf("e-2", "e-1"), vm.ecran.value.journalRecherche!!.exports.map { it.id }, "journal relu après l'extraction")

        // Le code qui vient de servir ne télécharge rien ; le suivant, si.
        val extraction = vm.ecran.value.journalRecherche!!.exports.last()
        vm.telechargerJeu(extraction, "111111").join()
        assertNotNull(vm.ecran.value.erreur)
        assertNull(vm.ecran.value.jeuAEnregistrer)
        vm.telechargerJeu(extraction, "222222").join()
        val jeu = assertNotNull(vm.ecran.value.jeuAEnregistrer)
        assertEquals("research-e-1.json", jeu.nom)
        assertTrue(jeu.contenu.contains("vetnutri-research-dataset"))
        vm.jeuEnregistre(true, jeu.nom)
        assertNull(vm.ecran.value.jeuAEnregistrer, "le jeu n'est pas gardé en mémoire")
        assertNotNull(vm.ecran.value.message)

        // Transmission : saisie contrôlée avant l'envoi, puis notée et relue.
        val appels = api.appels.size
        vm.noterTransmission(extraction, "Dr", "ENG-1", "2026-12-10", "333333").join()
        vm.noterTransmission(extraction, "Dr Chercheur, INRAE", " ", "2026-12-10", "333333").join()
        vm.noterTransmission(extraction, "Dr Chercheur, INRAE", "ENG-1", "10/12/2026", "333333").join()
        assertEquals(appels, api.appels.size)
        vm.noterTransmission(extraction, "Dr Chercheur, INRAE", "ENG-2026-001", "2026-12-10", "333333").join()
        assertNull(vm.ecran.value.erreur)
        assertEquals("ENG-2026-001", vm.ecran.value.journalRecherche!!.exports.last().transmissions.single().commitmentRef)
        assertFalse(vm.ecran.value.toString().contains("333333"), "aucun code gardé dans l'état de l'écran")
    }

    @Test
    fun laRechercheResteLisibleQuandLeServeurNAcceptePasLaVoieWeb() = runBlocking {
        api.voieWebRecherche = false
        val vm = viewModel()
        vm.chargerRecherche().join()
        assertFalse(assertNotNull(vm.ecran.value.journalRecherche).webExport)
        assertEquals(1, vm.ecran.value.journalRecherche!!.exports.size)

        // Serveur d'une version antérieure : l'onglet l'explique, le reste de l'administration marche.
        api.voieWebRecherche = null
        vm.chargerRecherche().join()
        assertNull(vm.ecran.value.journalRecherche)
        assertTrue(vm.ecran.value.rechercheIndisponible)
        assertNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.accesRefuse)
    }

    @Test
    fun laSaisieDUneExtractionEstControleeAvantLeCode() {
        val bon = FormulaireExtraction(finalite = "Rationnement des chiens adultes en surpoids", especes = setOf("CAT"))
        assertNull(bon.erreur())
        assertEquals("admin.extraction.erreur.finalite", bon.copy(finalite = "x".repeat(2001)).erreur())
        assertEquals("admin.extraction.erreur.especes", bon.copy(especes = setOf("DRAGON")).erreur())
        assertEquals("admin.extraction.erreur.annees", bon.copy(anneeFin = "1500").erreur())
        assertEquals("admin.extraction.erreur.consultations", bon.copy(consultationsMin = "0").erreur())
        assertEquals("admin.extraction.erreur.k", bon.copy(k = "").erreur())
        assertNull(bon.demande(""))
        val demande = assertNotNull(bon.copy(especes = setOf("CAT", "DOG", "DRAGON"), anneeFin = "2026").demande("123456"))
        assertEquals(listOf("DOG", "CAT"), demande.species, "espèces connues seulement, dans l'ordre proposé")
        assertNull(demande.yearFrom)
        assertEquals(2026, demande.yearTo)
        assertTrue(dateIsoPlausible("2026-12-10"))
        assertFalse(dateIsoPlausible("2026-13-10"))
        assertFalse(dateIsoPlausible("10/12/2026"))
    }

    @Test
    fun lePilotageListeCeQuiAttendUneDecisionLePlusAncienDAbord() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        val releve = assertNotNull(vm.ecran.value.statistiques)
        assertFalse(vm.ecran.value.statistiquesIndisponibles)
        assertEquals(12, releve.series.size)
        assertEquals(5, releve.accounts.actifs)
        assertEquals(6, releve.teaching.examens)

        // Les files vides n'apparaissent pas ; celles qui demandent une décision d'abord, la plus
        // ancienne en tête ; les compléments attendus des auteurs viennent après, même plus anciens.
        val files = releve.aTraiter()
        assertEquals(
                listOf(FilePilotage.INSCRIPTIONS, FilePilotage.PROPOSITIONS, FilePilotage.ORGANISATIONS, FilePilotage.COMPLEMENTS),
                files.map { it.file }
        )
        assertEquals(listOf(14, 13, 11, 75), files.map { it.jours }, "ancienneté comptée jusqu'à la date du relevé")
        assertEquals(2 + 1 + 1, releve.decisionsEnAttente(), "les compléments attendus ne sont pas des décisions")

        // Une décision prise dans un autre onglet se retrouve au prochain relevé
        vm.valider(vm.ecran.value.comptes.first()).join()
        vm.chargerStatistiques().join()
        assertEquals(1, vm.ecran.value.statistiques!!.pending.accounts.count)

        // Période de l'évolution : seules les périodes proposées partent au serveur
        vm.choisirPeriodeStatistiques(24).join()
        assertEquals("/admin/stats?months=24", api.appels.last().second)
        assertEquals(24, vm.ecran.value.statistiques!!.series.size)
        val avant = api.appels.size
        vm.choisirPeriodeStatistiques(500).join()
        assertEquals(avant, api.appels.size)
        assertEquals(24, vm.ecran.value.periodeStatistiques)
    }

    @Test
    fun unServeurSansPilotageNeBloquePasLAdministration() = runBlocking {
        api.pilotageDisponible = false
        val vm = viewModel()
        vm.charger().join()
        assertNull(vm.ecran.value.erreur)
        assertNull(vm.ecran.value.statistiques)
        assertTrue(vm.ecran.value.statistiquesIndisponibles)
        assertEquals(listOf("u-1", "u-2"), vm.ecran.value.comptes.map { it.id })

        // Un refus d'accès, lui, ferme l'écran comme pour les autres onglets
        api.interdit = true
        vm.chargerStatistiques().join()
        assertTrue(vm.ecran.value.accesRefuse)
    }

    @Test
    fun leReleveSExporteEnCsvSansFormule() {
        val releve = runBlocking { ClientAdministration(api).statistiques(6) }
        val csv = releve.csv { cle -> if (cle == "comptes.admins") "=Administrateurs" else libellePilotage(cle) }
        val lignes = csv.lines()
        assertEquals("Rubrique;Indicateur;Valeur", lignes.first())
        assertTrue("En attente;Inscriptions à valider;2" in lignes, csv)
        assertTrue("Comptes;Actifs;5" in lignes, "répartition par état, libellés des autres onglets")
        assertTrue("Comptes;Vétérinaire;3" in lignes)
        assertTrue("Comptes;'=Administrateurs;1" in lignes, "un libellé qui commence par « = » est neutralisé")
        assertTrue("Comptes;Délai moyen de validation d'une inscription (90 jours);5.5" in lignes)
        assertTrue("Espaces et activité;Clinique;1" in lignes)
        assertTrue("Enseignement et cas envoyés;Clos;3" in lignes)
        // Évolution : une colonne par série, une ligne par mois
        val entete = lignes.indexOf("Mois;Inscriptions;Animaux;Consultations;Propositions;Cas envoyés;Copies d'examen")
        assertTrue(entete > 0, csv)
        assertEquals("2026-01;0;2;3;0;1;0", lignes[entete + 1])
        assertEquals(6, lignes.size - entete - 1)
        assertEquals("12/26", moisCourt("2026-12"))
        assertEquals("?", moisCourt("?"))
    }

    @Test
    fun lAncienneteDUneFileSeCompteEnJoursEntiers() {
        assertEquals(0, joursEntre("2026-12-15T09:00:00Z", "2026-12-15T10:00:00Z"))
        assertEquals(1, joursEntre("2026-12-14T09:00:00Z", "2026-12-15T10:00:00Z"))
        assertEquals(0, joursEntre("2026-12-16T09:00:00Z", "2026-12-15T10:00:00Z"), "horloges décalées : jamais négatif")
        assertNull(joursEntre(null, "2026-12-15T10:00:00Z"))
        assertNull(joursEntre("hier", "2026-12-15T10:00:00Z"))
    }

    @Test
    fun uneDemandeDOrganisationSAccepteOuSeRefuseAvecUnMotif() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        val demande = vm.ecran.value.demandes.single()
        assertEquals("École de Lyon", demande.name)
        assertEquals("u-3@test.invalid", demande.requester?.email)
        assertTrue(demande.enAttente)

        // Sans motif, le refus ne part pas
        val avant = api.appels.size
        vm.refuserOrganisation(demande, " ").join()
        assertEquals("pending", api.demandes["d-1"])
        assertTrue(api.appels.drop(avant).none { it.second.endsWith("/refuse") })

        vm.accepterOrganisation(demande).join()
        assertEquals("accepted", api.demandes["d-1"])
        assertTrue(vm.ecran.value.demandes.isEmpty(), "la file des demandes en attente est relue")
        assertNotNull(vm.ecran.value.message)

        vm.choisirStatutDemandes(fr.vetbrain.vetnutri_mp.Compte.StatutDemande.ACCEPTEE).join()
        assertEquals("w-9", vm.ecran.value.demandes.single().workspaceId)

        // Une demande déjà décidée : l'erreur du serveur est montrée, l'écran reste ouvert
        vm.refuserOrganisation(demande, "Trop tard").join()
        assertNotNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.accesRefuse)
    }

    @Test
    fun domainesValidesAutomatiquement() = runBlocking {
        val domaines = sortedMapOf<String, String?>()
        val rattachements = mutableMapOf<String, String>()
        val appels = mutableListOf<String>()
        val serveur = object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String {
                appels += "$methode $chemin"
                when {
                    methode == "POST" -> {
                        val o = Json.parseToJsonElement(corps!!).jsonObject
                        val d = o["domain"]!!.jsonPrimitive.content.lowercase()
                        domaines[d] = o["note"]?.jsonPrimitive?.content
                        o["workspaceId"]?.jsonPrimitive?.content?.let { rattachements[d] = it + "/" + o["memberRole"]?.jsonPrimitive?.content }
                    }
                    methode == "DELETE" -> domaines.remove(chemin.substringAfterLast('/'))
                }
                return """{"domains": [${domaines.entries.joinToString { (d, n) -> """{"domain": "$d", "note": ${n?.let { "\"$it\"" } ?: "null"}}""" }}],
                    "organisations": [{"id": "w-1", "type": "ecole", "name": "VetAgro Sup"}]}"""
            }
        }
        val vm = AdministrationSiteViewModel({ ClientAdministration(serveur) }, Dispatchers.Unconfined)
        vm.chargerDomainesValides().join()
        assertEquals(emptyList(), vm.ecran.value.domainesValides)
        vm.ajouterDomaineValide(" vetagro-sup.fr ", "  ").join()
        vm.ajouterDomaineValide("vet-alfort.fr", "École d'Alfort", "w-1", "veterinaire").join()
        assertEquals("w-1/veterinaire", rattachements["vet-alfort.fr"])
        assertEquals(listOf("VetAgro Sup"), vm.ecran.value.organisationsDomaines.map { it.name })
        assertEquals(listOf("vet-alfort.fr", "vetagro-sup.fr"), vm.ecran.value.domainesValides?.map { it.domain })
        assertNull(vm.ecran.value.domainesValides?.last()?.note, "note vide non envoyée")
        vm.retirerDomaineValide("vetagro-sup.fr").join()
        assertEquals(listOf("vet-alfort.fr"), vm.ecran.value.domainesValides?.map { it.domain })
        assertEquals(listOf("DELETE /admin/auto-domains/vetagro-sup.fr", "GET /admin/auto-domains"), appels.takeLast(2), "liste relue après le retrait")

        // Serveur sans la liste : carte masquée (null), pas d'erreur
        val ancien = AdministrationSiteViewModel({ ClientAdministration(object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String = throw ApiException(404, "not_found", "Route inconnue")
        }) }, Dispatchers.Unconfined)
        ancien.chargerDomainesValides().join()
        assertNull(ancien.ecran.value.domainesValides)
        assertNull(ancien.ecran.value.erreur)
    }

    @Test
    fun unServeurSansDemandesDOrganisationNeBloquePasLEcran() = runBlocking {
        val ancien = object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String =
                    if (chemin.contains("workspace-requests")) throw ApiException(404, "not_found", "Route inconnue") else api.appelJson(methode, chemin, corps)
        }
        val vm = AdministrationSiteViewModel({ ClientAdministration(ancien) }, Dispatchers.Unconfined)
        vm.charger().join()
        assertNull(vm.ecran.value.erreur)
        assertTrue(vm.ecran.value.demandes.isEmpty())
        assertEquals(listOf("u-1", "u-2"), vm.ecran.value.comptes.map { it.id })
        assertEquals(1, vm.ecran.value.propositions.size)
    }

    @Test
    fun monCompteDeposeEtRetireUneDemandeDOrganisation() = runBlocking {
        val vm = fr.vetbrain.vetnutri_mp.ViewModel.MonCompteViewModel(
                { fr.vetbrain.vetnutri_mp.Compte.ClientCompte(api) }, { _, _ -> true }, Dispatchers.Unconfined
        )
        vm.charger().join()
        assertEquals(listOf("d-1"), vm.ecran.value.demandes.map { it.id })

        vm.ouvrirFormulaireOrganisation()
        vm.demanderOrganisation(fr.vetbrain.vetnutri_mp.Compte.TypeOrganisation.CLINIQUE, "  ", "").join()
        assertTrue(vm.ecran.value.formulaireOrganisation, "sans nom, rien ne part")
        vm.demanderOrganisation(fr.vetbrain.vetnutri_mp.Compte.TypeOrganisation.CLINIQUE, " Clinique des Lilas ", "").join()
        val envoi = api.appels.last { it.first == "POST" && it.second == "/workspace-requests" }.third!!
        assertTrue(envoi.contains("\"cabinet\"") && envoi.contains("\"Clinique des Lilas\""), envoi)
        assertFalse(vm.ecran.value.formulaireOrganisation)
        assertEquals(listOf("d-1", "d-2"), vm.ecran.value.demandes.map { it.id })
        assertNotNull(vm.ecran.value.message)

        vm.retirerDemandeOrganisation("d-2").join()
        assertEquals("cancelled", api.demandes["d-2"])
        assertEquals("cancelled", vm.ecran.value.demandes.first { it.id == "d-2" }.status)
    }

    @Test
    fun leProfilSeModifieEtLeChangementDeTypeAttendUnAdministrateur() = runBlocking {
        val compte = fr.vetbrain.vetnutri_mp.ViewModel.MonCompteViewModel(
                { fr.vetbrain.vetnutri_mp.Compte.ClientCompte(api) }, { _, _ -> true }, Dispatchers.Unconfined
        )
        compte.charger().join()
        assertEquals("Dr Moi", compte.ecran.value.profil?.displayName)

        // Enseignant sans école : refusé sur le poste, rien ne part
        compte.ouvrirFormulaireProfil()
        val avant = api.appels.size
        compte.enregistrerProfil("Dr Moi", "", " ", "enseignant").join()
        assertNotNull(compte.ecran.value.erreur)
        assertTrue(api.appels.drop(avant).none { it.first == "POST" })

        // Nom seul : le type n'est pas envoyé
        compte.enregistrerProfil("Dr Moi-Même", "", "", "veterinaire").join()
        assertFalse(api.appels.last { it.first == "POST" && it.second == "/account/profile" }.third!!.contains("profession"))
        assertEquals("Dr Moi-Même", compte.ecran.value.profil?.displayName)
        assertNull(compte.ecran.value.profil?.professionRequest)

        compte.enregistrerProfil("Dr Moi-Même", "", "ENVA", "enseignant").join()
        assertEquals("veterinaire", compte.ecran.value.profil?.profession, "le type attend la décision")
        assertEquals("enseignant", compte.ecran.value.profil?.professionRequest?.profession)

        val admin = viewModel()
        admin.charger().join()
        val demande = admin.ecran.value.demandesType.single()
        admin.deciderTypeCompte(demande, true).join()
        assertEquals("enseignant", api.typeProfil)
        assertNotNull(admin.ecran.value.message)
        assertTrue(admin.ecran.value.demandesType.isEmpty())
    }

    @Test
    fun roleEtDesactivationDUnCompteActif() = runBlocking {
        val vm = viewModel()
        vm.choisirStatutComptes(StatutCompte.ACTIF).join()
        val compte = vm.ecran.value.comptes.single()
        assertFalse(compte.administrateur)

        vm.changerRole(compte, true).join()
        assertEquals("admin", api.roles["u-3"])
        assertTrue(vm.ecran.value.comptes.single().administrateur)

        vm.desactiver(compte).join()
        assertEquals("disabled", api.statuts["u-3"])
        assertTrue(vm.ecran.value.comptes.isEmpty(), "le compte désactivé quitte la liste des actifs")
    }

    @Test
    fun unCompteNonAdministrateurVoitLAccesRefuse() = runBlocking {
        api.interdit = true
        val vm = viewModel()
        vm.charger().join()
        assertTrue(vm.ecran.value.accesRefuse)
        assertNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.chargement)
    }

    @Test
    fun unAutreRefusNeFermePasLEcran() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        vm.changerRole(vm.ecran.value.comptes.first(), true).join()
        assertNotNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.accesRefuse)
    }

    @Test
    fun sansSessionLAdministrationEstIndisponible() = runBlocking {
        val vm = AdministrationSiteViewModel({ null }, Dispatchers.Unconfined)
        vm.charger().join()
        assertEquals(false, vm.ecran.value.disponible)
    }

    @Test
    fun propositionCompareeAccepteePuisPubliee() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        val proposition = vm.ecran.value.propositions.single()
        vm.ouvrirProposition(proposition).join()
        val comparaison = assertNotNull(vm.ecran.value.comparaison)
        assertEquals(1, comparaison.summary.changed)
        assertEquals("changed", comparaison.tables.single().rows.first().status)
        assertEquals(20.0, comparaison.tables.single().rows.first().columns.single().deltaPercent)

        vm.accepter("Merci").join()
        assertNull(vm.ecran.value.comparaison)
        val envoi = Json.parseToJsonElement(api.appels.last { it.second.endsWith("/accept") }.third!!).jsonObject
        assertEquals(3, envoi["rowVersion"]!!.jsonPrimitive.int, "la décision porte la version relue")
        assertEquals("Merci", envoi["response"]!!.jsonPrimitive.content)
        assertEquals(1, vm.ecran.value.changements.size)
        assertTrue(vm.ecran.value.propositions.isEmpty(), "la proposition acceptée quitte la file en attente")

        // Sans notes, pas de publication
        vm.publier(" ").join()
        assertEquals(1, vm.ecran.value.changements.size)
        vm.publier("Mise à jour de décembre").join()
        assertTrue(vm.ecran.value.changements.isEmpty())
        assertTrue(vm.ecran.value.message!!.contains("8"), vm.ecran.value.message)
    }

    @Test
    fun propositionRevueCaseParCaseAccepteeAvecRetouche() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        vm.ouvrirProposition(vm.ecran.value.propositions.single()).join()
        val revue = assertNotNull(vm.ecran.value.revue, "la fiche proposée est lue en entier")
        assertEquals(2, revue.changees.size)
        assertTrue(revue.cellules.any { it.table == "FOOD" && it.colonne == "brand" && !it.changee }, "colonnes inchangées montrées")
        val calcium = revue.changees.single { it.nature == NatureCellule.MODIFIEE }
        assertEquals(1.0, calcium.avant!!.jsonPrimitive.double)
        assertEquals(1.2, calcium.apres!!.jsonPrimitive.double)
        val zinc = revue.changees.single { it.nature == NatureCellule.AJOUTEE }

        // Tout écarté : rien à accepter, rien ne part
        vm.retenirTout(false)
        vm.accepter("").join()
        assertNotNull(vm.ecran.value.erreur)
        assertNotNull(vm.ecran.value.comparaison, "la revue reste ouverte")
        assertTrue(api.appels.none { it.second.endsWith("/accept") })

        // Calcium retenu et retouché, zinc écarté : la fiche décidée part avec l'acceptation
        vm.retenirTout(true)
        vm.retenir(zinc, false)
        vm.retoucher(calcium, JsonPrimitive(1.15))
        vm.accepter("Zinc non retenu").join()
        assertNull(vm.ecran.value.comparaison)
        assertNull(vm.ecran.value.revue)
        val envoi = Json.parseToJsonElement(api.appels.last { it.second.endsWith("/accept") }.third!!).jsonObject
        val contenu = envoi["content"]!!.jsonObject
        assertEquals("f-1", contenu["rowId"]!!.jsonPrimitive.content)
        val valeurs = contenu["rows"]!!.jsonObject["NUTRIENT_VALUES"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Calcium", "Phosphore"), valeurs.map { it["nutrientLabel"]!!.jsonPrimitive.content })
        assertEquals(1.15, valeurs.first()["value"]!!.jsonPrimitive.double)
        assertEquals("Croquettes test", contenu["rows"]!!.jsonObject["FOOD"]!!.jsonArray.single().jsonObject["nameDef"]!!.jsonPrimitive.content)
    }

    @Test
    fun uneFichePartageeSeCorrigeSansProposition() = runBlocking<Unit> {
        val vm = viewModel()
        vm.charger().join()
        vm.chercherFiches("FOOD", " croquettes ").join()
        assertTrue(api.appels.last().second.contains("q=croquettes&"))
        val trouvee = vm.ecran.value.fichesPartagees!!.fiches.single()
        assertTrue(vm.ecran.value.fichesPartagees!!.more)

        vm.ouvrirFiche(trouvee).join()
        val fiche = assertNotNull(vm.ecran.value.ficheOuverte)
        assertFalse(fiche.modifiee)
        val calcium = fiche.revue.cellules.single { it.table == "NUTRIENT_VALUES" }
        val marque = fiche.revue.cellules.single { it.colonne == "brand" }
        assertFalse(fiche.revue.cellules.single { it.table == "ESPECES_ALIMENTS" }.retouchable, "une ligne sans valeur ne se corrige pas")

        assertFalse(fiche.revue.cellules.single { it.colonne == "version" }.retouchable, "la version est posée par le serveur")

        // Rien de corrigé : rien ne part. La valeur d'origine annule une correction.
        vm.enregistrerFiche().join()
        assertNotNull(vm.ecran.value.erreur)
        vm.corrigerFiche(calcium, JsonPrimitive(2.0))
        vm.corrigerFiche(calcium, JsonPrimitive(1.2))
        assertFalse(vm.ecran.value.ficheOuverte!!.modifiee)
        assertEquals(0, api.changements)

        vm.corrigerFiche(calcium, JsonPrimitive(1.35))
        vm.corrigerFiche(marque, JsonPrimitive("Marque"))
        assertEquals(2, fiche.revue.retouchees(vm.ecran.value.ficheOuverte!!.decisions))
        vm.enregistrerFiche().join()
        assertNull(vm.ecran.value.erreur)
        assertNull(vm.ecran.value.ficheOuverte)
        val lignes = Json.parseToJsonElement(api.appels.last { it.second.endsWith("/new-version") }.third!!).jsonObject["content"]!!.jsonObject["rows"]!!.jsonObject
        assertEquals(1.35, lignes["NUTRIENT_VALUES"]!!.jsonArray.single().jsonObject["value"]!!.jsonPrimitive.double)
        assertEquals("Marque", lignes["FOOD"]!!.jsonArray.single().jsonObject["brand"]!!.jsonPrimitive.content)
        assertEquals("CHIEN", lignes["ESPECES_ALIMENTS"]!!.jsonArray.single().jsonObject["espece"]!!.jsonPrimitive.content)
        assertEquals(1, vm.ecran.value.changements.size)
        assertTrue(vm.ecran.value.fichesPartagees!!.fiches.single().pending)

        // Déjà en attente : la fiche se lit, sans correction ni retrait
        vm.ouvrirFiche(vm.ecran.value.fichesPartagees!!.fiches.single()).join()
        vm.corrigerFiche(calcium, JsonPrimitive(9.0))
        assertFalse(vm.ecran.value.ficheOuverte!!.modifiee)
        vm.retirerFiche("").join()
        assertTrue(api.appels.none { it.second.endsWith("/deprecate") })

        api.ficheEnAttente = false
        vm.ouvrirFiche(trouvee).join()
        vm.retirerFiche(" Plus vendue ").join()
        assertTrue("\"reason\":\"Plus vendue\"" in api.appels.last { it.second.endsWith("/deprecate") }.third!!)
    }

    @Test
    fun valeurSaisieAuTypeDeLaColonne() {
        val valeurs = fr.vetbrain.vetnutri_mp.EnLigne.CodecsEnLigne.NUTRIENT_VALUES
        assertEquals(1.5, valeurs.saisie("value", " 1,5 ")!!.jsonPrimitive.double)
        assertNull(valeurs.saisie("value", "beaucoup"))
        assertNull(valeurs.saisie("value", ""), "une valeur obligatoire ne se vide pas")
        val aliment = fr.vetbrain.vetnutri_mp.EnLigne.CodecsEnLigne.FOOD
        assertTrue(aliment.saisie("brand", "12")!!.jsonPrimitive.isString, "un texte reste un texte")
        assertNull(aliment.saisie("inconnue", "x"))
    }

    @Test
    fun unEssaiDeRestaurationSeNote() = runBlocking<Unit> {
        val vm = viewModel()
        vm.charger().join()
        assertTrue(vm.ecran.value.serveur!!.restoreTest!!.due)
        vm.noterEssaiRestauration().join()
        assertFalse(vm.ecran.value.serveur!!.restoreTest!!.due)
        assertNotNull(vm.ecran.value.message)
    }

    @Test
    fun propositionAccepteeTelleQuellePartSansContenu() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        vm.ouvrirProposition(vm.ecran.value.propositions.single()).join()
        assertNotNull(vm.ecran.value.revue)
        vm.accepter("Merci").join()
        val envoi = Json.parseToJsonElement(api.appels.last { it.second.endsWith("/accept") }.third!!).jsonObject
        assertNull(envoi["content"], "aucune retouche : la proposition est acceptée telle quelle")

        // Contenu illisible : la proposition se décide d'un bloc sur la comparaison
        api.statutProposition = "pending"
        api.contenuLisible = false
        vm.charger().join()
        vm.ouvrirProposition(vm.ecran.value.propositions.single()).join()
        assertNotNull(vm.ecran.value.comparaison)
        assertNull(vm.ecran.value.revue)
        vm.accepter("").join()
        assertNull(vm.ecran.value.comparaison)
        assertEquals("accepted", api.statutProposition)
    }

    @Test
    fun propositionModifieeParLAuteurEstRelueSansDecision() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        vm.ouvrirProposition(vm.ecran.value.propositions.single()).join()
        api.versionProposition = 4 // l'auteur modifie sa proposition entre-temps

        vm.refuserProposition("Valeurs incohérentes").join()
        assertEquals("pending", api.statutProposition, "rien n'est décidé")
        assertEquals(4, vm.ecran.value.comparaison?.proposal?.rowVersion, "la proposition est relue")
        assertNotNull(vm.ecran.value.erreur)

        vm.refuserProposition("Valeurs incohérentes").join()
        assertEquals("refused", api.statutProposition)
        assertNull(vm.ecran.value.comparaison)
    }

    @Test
    fun refusEtComplementExigentUneReponse() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        vm.ouvrirProposition(vm.ecran.value.propositions.single()).join()
        vm.refuserProposition("").join()
        vm.demanderComplement("  ").join()
        assertEquals("pending", api.statutProposition)
        vm.demanderComplement("Quelle est la source ?").join()
        assertEquals("needs_info", api.statutProposition)
    }

    @Test
    fun changementEnAttenteAnnuleRemetLaPropositionEnAttente() = runBlocking {
        val vm = viewModel()
        vm.charger().join()
        vm.ouvrirProposition(vm.ecran.value.propositions.single()).join()
        vm.accepter("").join()
        assertNull(Json.parseToJsonElement(api.appels.last { it.second.endsWith("/accept") }.third!!).jsonObject["response"])

        vm.annulerChangement(vm.ecran.value.changements.single()).join()
        assertEquals("DELETE", api.appels.last { it.second.startsWith("/admin/catalog/pending/") }.first)
        assertTrue(vm.ecran.value.changements.isEmpty())
        assertEquals(1, vm.ecran.value.propositions.size)
    }

    @Test
    fun journalEtClesDInvitation() = runBlocking {
        val vm = viewModel()
        vm.chargerJournal().join()
        vm.chargerInvitations().join()
        val ecran = vm.ecran.value
        assertEquals(listOf(5L, 4L), ecran.journal.map { it.id })
        assertNull(ecran.journal.first().adminId, "entrée de la ligne de commande")
        assertFalse(ecran.journalASuivre, "page incomplète : pas de suite")
        val cle = ecran.invitations.single()
        assertEquals("École test", cle.workspace?.name)
        assertEquals(1, cle.usedBy.size)
        assertTrue(cle.valid)
    }

    @Test
    fun valeursDUneComparaisonLisibles() {
        assertEquals("—", valeurLisible(null))
        assertEquals("—", valeurLisible(JsonNull))
        assertEquals("Croquettes", valeurLisible(JsonPrimitive("Croquettes")))
        assertEquals("1.2", valeurLisible(JsonPrimitive(1.2)))
        assertEquals("nutrientId = CA", cleLisible(Json.parseToJsonElement("""{"nutrientId": "CA"}""")))
    }

    // --- Double authentification (Mon compte) ---------------------------------------------------

    @Test
    fun activationDeLaDoubleAuthentification() = runBlocking {
        val vm = MonCompteViewModel({ ClientCompte(api) }, { _, _ -> true }, Dispatchers.Unconfined)
        vm.charger().join()
        val securite = assertNotNull(vm.ecran.value.securite)
        assertTrue(securite.administrateur)
        assertFalse(securite.totpActif)
        assertFalse(securite.peutAdministrer, "administrateur sans session validée : pas d'administration")

        vm.ouvrirActivationTotp()
        vm.preparerTotp("faux").join()
        assertNull(vm.ecran.value.preparationTotp)
        assertNotNull(vm.ecran.value.erreur)

        vm.preparerTotp("secret").join()
        assertEquals("JBSWY3DPEHPK3PXP", vm.ecran.value.preparationTotp?.secret)

        vm.confirmerTotp("000000").join()
        assertTrue(vm.ecran.value.codesSecours.isEmpty())
        assertNotNull(vm.ecran.value.preparationTotp, "code faux : le secret reste affiché")

        vm.confirmerTotp("123 456").join()
        assertEquals(listOf("AAAA-BBBB", "CCCC-DDDD"), vm.ecran.value.codesSecours)
        assertTrue(vm.ecran.value.securite!!.peutAdministrer)

        vm.fermerActivationTotp()
        assertTrue(vm.ecran.value.codesSecours.isEmpty(), "les codes de secours ne sont montrés qu'une fois")
        assertFalse(vm.ecran.value.activationTotp)
    }
}
