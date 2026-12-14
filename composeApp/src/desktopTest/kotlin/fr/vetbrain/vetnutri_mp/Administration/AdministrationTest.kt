package fr.vetbrain.vetnutri_mp.Administration

import fr.vetbrain.vetnutri_mp.Compte.ClientCompte
import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.View.cleLisible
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
                    "role": "${roles[id] ?: "user"}", "totpEnabled": false, "createdAt": "2026-12-01T10:00:00Z", "invitedOnly": false}"""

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
                else -> throw ApiException(404, "not_found", "Route inconnue : $methode $chemin")
            }
        }
    }

    private val api = FauxApi()
    private fun viewModel() = AdministrationSiteViewModel({ ClientAdministration(api) }, Dispatchers.Unconfined)

    @BeforeTest
    fun francais() = LocalizationManager.initialize("fr")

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
