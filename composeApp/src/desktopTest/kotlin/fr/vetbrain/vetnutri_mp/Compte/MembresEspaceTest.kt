package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.ViewModel.ActionProtegee
import fr.vetbrain.vetnutri_mp.ViewModel.AnnoncesViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.MembresEspaceViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SectionEspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Membres d'un espace partagé : client de l'API et écran de « Mon compte ». */
class MembresEspaceTest {

    /** Faux serveur : une clinique dont le compte est responsable, une école dont il est simple membre. */
    private class FauxServeurMembres(private val monRoleClinique: String = "responsable") : AppelApi {
        val appels = mutableListOf<String>()
        val roles = linkedMapOf("moi" to monRoleClinique, "prof" to "assistant")
        val cles = mutableListOf<Triple<String, String, Boolean>>() // id, rôle, révoquée
        var dernierCorps: String? = null
        var refus: String? = null
        var nomClinique = "Clinique du Parc"
        var ecoleQuittee = false
        /** Faux : serveur d'une version antérieure, sans vue d'ensemble ni journal. */
        var recent = true
        var roleEcole = "veterinaire"
        val etudiants = mutableListOf("e1", "e2")
        var courrielPart = true
        /** Parties reçues d'une promotion : lot et adresses ; [panneApres] : le réseau tombe ensuite. */
        val parties = mutableListOf<Pair<String?, List<String>>>()
        var panneApres = Int.MAX_VALUE
        /** Serveur avec groupes, sécurité et fermeture (migrations 0030 et 0031). */
        var complet = false
        val groupes = linkedMapOf<String, MutableSet<String>>()
        var closingAt: String? = null
        var totpDepuis: String? = null
        private fun texte(v: String?) = v?.let { "\"$it\"" } ?: "null"
        private fun espaceEcole() =
                """{"id":"eco","type":"ecole","name":"École","role":"$roleEcole","closingAt":${texte(closingAt)},"totpRequiredFrom":${texte(totpDepuis)}}"""
        private fun groupe(nom: String) = """{"id":"$nom","name":"$nom","students":${groupes.getValue(nom).size},"exams":0}"""
        private fun identite(corps: String?) {
            val o = Json.parseToJsonElement(corps!!).jsonObject
            if (o["password"]?.jsonPrimitive?.content != "bon") throw ApiException(403, "invalid_password", "Mot de passe incorrect.")
            if (o["totp"]?.jsonPrimitive?.content != "123456") throw ApiException(401, "totp_required", "Code demandé.")
        }

        override suspend fun appelJson(methode: String, chemin: String, corps: String?): String {
            appels += "$methode $chemin"
            if (methode != "GET") {
                dernierCorps = corps
                refus?.let { throw SyncException(it) }
            }
            return when {
                complet && methode == "GET" && chemin == "/workspaces/eco/overview" ->
                    """{"overview":{"membersByRole":{"responsable":1},"activeManagers":1,"classInviteSize":2,"studentGroups":${groupes.size},
                        "withoutTotp":1,"totpGraceDays":7,"closureDelayDays":30}}"""
                complet && methode == "GET" && chemin == "/workspaces/eco/student-groups" -> """{"groups":[${groupes.keys.joinToString(",") { groupe(it) }}]}"""
                methode == "POST" && chemin == "/workspaces/eco/student-groups" -> {
                    val nom = Json.parseToJsonElement(corps!!).jsonObject.getValue("name").jsonPrimitive.content
                    groupes[nom] = linkedSetOf()
                    groupe(nom)
                }
                methode == "POST" && chemin.startsWith("/workspaces/eco/student-groups/") -> {
                    val nom = chemin.removeSuffix("/students").substringAfterLast('/')
                    val o = Json.parseToJsonElement(corps!!).jsonObject
                    groupes.getValue(nom) += o.getValue("add").jsonArray.map { it.jsonPrimitive.content }
                    groupes.getValue(nom) -= o.getValue("remove").jsonArray.map { it.jsonPrimitive.content }.toSet()
                    groupe(nom)
                }
                methode == "DELETE" && chemin.startsWith("/workspaces/eco/student-groups/") -> {
                    groupes.remove(chemin.substringAfterLast('/'))
                    ""
                }
                methode == "POST" && chemin == "/workspaces/eco/students/remove" -> {
                    val ids = Json.parseToJsonElement(corps!!).jsonObject.getValue("userIds").jsonArray.map { it.jsonPrimitive.content }.toSet()
                    etudiants.removeAll(ids)
                    """{"removed":${ids.size}}"""
                }
                methode == "PUT" && chemin == "/workspaces/eco/security" -> {
                    val exiger = Json.parseToJsonElement(corps!!).jsonObject.getValue("requireTotp").jsonPrimitive.content == "true"
                    if (!exiger) identite(corps)
                    totpDepuis = if (exiger) "2026-12-22T08:00:00Z" else null
                    """{"workspace":${espaceEcole()}}"""
                }
                chemin == "/workspaces/eco/closure" -> {
                    if (methode == "POST") identite(corps)
                    closingAt = if (methode == "POST") "2027-01-14T08:00:00Z" else null
                    """{"workspace":${espaceEcole()}}"""
                }
                methode == "POST" && chemin == "/workspaces/eco/export" -> { identite(corps); """{"format":"vetnutri-workspace-export"}""" }
                methode == "POST" && chemin == "/workspaces/eco/transfer" -> {
                    identite(corps)
                    roleEcole = Json.parseToJsonElement(corps!!).jsonObject.getValue("myRole").jsonPrimitive.content
                    if (roleEcole == "leave") { ecoleQuittee = true; """{"workspace":null}""" } else """{"workspace":${espaceEcole()}}"""
                }
                methode == "GET" && chemin == "/workspaces" -> """{"workspaces":[
                    {"id":"perso","type":"personal","name":"Moi","role":"responsable"},
                    {"id":"cli","type":"cabinet","name":"$nomClinique","role":"$monRoleClinique"}
                    ${if (ecoleQuittee) "" else "," + espaceEcole()}]}"""
                methode == "PATCH" && chemin == "/workspaces/cli" -> {
                    nomClinique = Json.parseToJsonElement(corps!!).jsonObject.getValue("name").jsonPrimitive.content
                    """{"id":"cli","type":"cabinet","name":"$nomClinique","role":"$monRoleClinique","coordonnees":null}"""
                }
                methode == "DELETE" && chemin == "/workspaces/eco/members/moi" -> {
                    ecoleQuittee = true
                    ""
                }
                methode == "GET" && chemin == "/workspaces/cli/members" -> """{"members":[""" + roles.entries.joinToString(",") { (id, role) ->
                    """{"userId":"$id","displayName":"Nom $id","profession":"${if (id == "prof") "enseignant" else "veterinaire"}","role":"$role","joinedAt":"2026-12-01T10:00:00Z","inconnu":1}"""
                } + "]}"
                methode == "GET" && chemin == "/workspaces/eco/members" -> """{"members":[{"userId":"moi","displayName":"Nom moi","role":"veterinaire"}]}"""
                methode == "GET" && chemin == "/workspaces/cli/invitations" -> """{"invitations":[""" + cles.joinToString(",") { (id, role, revoquee) ->
                    """{"id":"$id","role":"$role","expiresAt":"2027-01-14T00:00:00Z","maxUses":3,"uses":1,"revokedAt":${if (revoquee) "\"2026-12-15T00:00:00Z\"" else "null"}}"""
                } + "]}"
                methode == "PATCH" && chemin.startsWith("/workspaces/cli/members/") -> {
                    val id = chemin.substringAfterLast('/')
                    val role = Json.parseToJsonElement(corps!!).jsonObject.getValue("role").jsonPrimitive.content
                    roles[id] = role
                    """{"userId":"$id","role":"$role"}"""
                }
                methode == "DELETE" && chemin.startsWith("/workspaces/cli/members/") -> {
                    roles.remove(chemin.substringAfterLast('/'))
                    ""
                }
                methode == "POST" && (chemin == "/workspaces/cli/invitations" || chemin == "/workspaces/eco/invitations") -> {
                    val role = Json.parseToJsonElement(corps!!).jsonObject.getValue("role").jsonPrimitive.content
                    cles += Triple("c${cles.size + 1}", role, false)
                    """{"id":"c${cles.size}","role":"$role","expiresAt":"2027-01-14T00:00:00Z","maxUses":3,"uses":0,"key":"VN-CLE-BRUTE"${if ("\"email\"" in corps) ",\"emailed\":$courrielPart" else ""}}"""
                }
                methode == "DELETE" && chemin.startsWith("/workspaces/cli/invitations/") -> {
                    val id = chemin.substringAfterLast('/')
                    cles.replaceAll { if (it.first == id) it.copy(third = true) else it }
                    ""
                }
                methode == "GET" && (chemin.endsWith("/overview") || "/log" in chemin) && !recent ->
                    throw ApiException(404, "not_found", "Route inconnue")
                methode == "GET" && chemin.endsWith("/overview") ->
                    """{"overview":{"membersByRole":{"responsable":1,"veterinaire":0,"assistant":1,"lecture":0},"activeManagers":1,"students":2,
                        "activeKeys":0,"animals":12,"consultations":30,"consultations30":4,"exams":1,"classInviteSize":2,"lastActivityAt":"2026-12-14T10:00:00Z"}}"""
                methode == "GET" && chemin == "/workspaces/cli/log" -> """{"entries":[""" + (100 downTo 51).joinToString(",") {
                    """{"id":$it,"action":"member_role","actorName":"Nom moi","targetName":"Nom prof","bySite":false,"details":{"from":"lecture","to":"assistant"},"createdAt":"2026-12-10T10:00:00Z"}"""
                } + "]}"
                methode == "GET" && chemin == "/workspaces/cli/log?before=51" ->
                    """{"entries":[{"id":50,"action":"member_remove","actorName":null,"targetName":null,"bySite":true,"details":{},"createdAt":null}]}"""
                methode == "GET" && chemin == "/workspaces/eco/invitations" -> """{"invitations":[]}"""
                methode == "GET" && chemin == "/workspaces/eco/students" -> """{"students":[""" + etudiants.joinToString(",") {
                    """{"userId":"$it","displayName":"Nom $it","email":"$it@test.invalid","studentNumber":"42","enrolledAt":"2026-10-01T10:00:00Z","groupIds":[${groupes.filterValues { g -> it in g }.keys.joinToString(",") { g -> "\"$g\"" }}]}"""
                } + "]}"
                methode == "DELETE" && chemin.startsWith("/workspaces/eco/students/") -> {
                    etudiants.remove(chemin.substringAfterLast('/'))
                    ""
                }
                methode == "POST" && chemin == "/workspaces/eco/invitations/batch" -> {
                    if (parties.size >= panneApres) throw SyncException("Serveur injoignable.")
                    val o = Json.parseToJsonElement(corps!!).jsonObject
                    val emails = o.getValue("emails").jsonArray.map { it.jsonPrimitive.content }
                    parties += o["batchId"]?.jsonPrimitive?.content to emails
                    """{"batchId":"lot-1","results":[${emails.joinToString(",") {
                        """{"email":"$it","status":"${if (it.startsWith("inscrit")) "enrolled" else if (it.startsWith("plafond")) "limited" else "sent"}"}"""
                    }}]}"""
                }
                methode == "POST" && chemin == "/invitations/redeem" -> {
                    val cle = Json.parseToJsonElement(corps!!).jsonObject.getValue("key").jsonPrimitive.content
                    ecoleQuittee = false
                    """{"workspace":{"id":"eco","type":"ecole","name":"École","role":"${if (cle == "ETUDIANT") "etudiant" else "assistant"}","coordonnees":null}}"""
                }
                else -> error("Appel inattendu : $methode $chemin")
            }
        }
    }

    private fun modele(serveur: FauxServeurMembres) = MembresEspaceViewModel(
            { ClientMembres(serveur) }, {}, Dispatchers.Unconfined, { Instant.parse("2026-12-15T08:00:00Z") }
    )

    @Test
    fun responsableDonneLeRoleVeterinaireAUnEnseignantDeLaClinique() = runBlocking {
        val serveur = FauxServeurMembres()
        val vm = modele(serveur)
        vm.charger().join()
        // L'espace personnel ne se partage pas : il n'est pas proposé.
        assertEquals(listOf("cli", "eco"), vm.ecran.value.espaces?.map { it.id })

        vm.ouvrir(vm.ecran.value.espaces!!.first()).join()
        assertTrue(vm.ecran.value.gestion)
        val enseignant = vm.ecran.value.membres.single { it.userId == "prof" }
        assertEquals("enseignant", enseignant.profession)
        assertEquals("assistant", enseignant.role)

        vm.changerRole(enseignant, RoleEspace.VETERINAIRE).join()
        assertEquals("""{"role":"veterinaire"}""", serveur.dernierCorps)
        assertEquals("veterinaire", vm.ecran.value.membres.single { it.userId == "prof" }.role)
        assertNotNull(vm.ecran.value.message)
        assertNull(vm.ecran.value.erreur)

        // Même rôle : rien ne part.
        val avant = serveur.appels.size
        vm.changerRole(vm.ecran.value.membres.single { it.userId == "prof" }, RoleEspace.VETERINAIRE).join()
        assertEquals(avant, serveur.appels.size)
    }

    @Test
    fun retraitDUnMembreEtRefusDuServeurAffiche() = runBlocking {
        val serveur = FauxServeurMembres()
        val vm = modele(serveur)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.first()).join()

        serveur.refus = "Un espace garde au moins un responsable."
        vm.retirer(vm.ecran.value.membres.single { it.userId == "prof" }).join()
        assertEquals("Un espace garde au moins un responsable.", vm.ecran.value.erreur)
        assertEquals(2, vm.ecran.value.membres.size)
        assertFalse(vm.ecran.value.chargement)

        serveur.refus = null
        vm.retirer(vm.ecran.value.membres.single { it.userId == "prof" }).join()
        assertTrue("DELETE /workspaces/cli/members/prof" in serveur.appels)
        assertEquals(listOf("moi"), vm.ecran.value.membres.map { it.userId })
        assertNull(vm.ecran.value.erreur)
    }

    @Test
    fun cleCreeeMontreeUneFoisPuisRevoquee() = runBlocking {
        val serveur = FauxServeurMembres()
        val vm = modele(serveur)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.first()).join()

        // Saisie hors bornes : refusée sur le poste, rien ne part.
        val avant = serveur.appels.size
        vm.creerCle(RoleEspace.VETERINAIRE, 0, 1).join()
        vm.creerCle(RoleEspace.VETERINAIRE, 30, 0).join()
        assertEquals(avant, serveur.appels.size)
        assertNotNull(vm.ecran.value.erreur)

        vm.creerCle(RoleEspace.VETERINAIRE, 30, 3).join()
        val corps = Json.parseToJsonElement(serveur.dernierCorps!!).jsonObject
        assertEquals("veterinaire", corps.getValue("role").jsonPrimitive.content)
        assertEquals("2027-01-14T08:00:00Z", corps.getValue("expiresAt").jsonPrimitive.content)
        assertEquals(3, corps.getValue("maxUses").jsonPrimitive.int)
        assertEquals("VN-CLE-BRUTE", vm.ecran.value.cleCreee?.key)
        // La liste relue ne porte jamais la clé brute.
        assertNull(vm.ecran.value.cles.single().key)

        vm.oublierCleCreee()
        assertNull(vm.ecran.value.cleCreee)

        vm.revoquerCle(vm.ecran.value.cles.single()).join()
        assertTrue(vm.ecran.value.cles.single().revoquee)

        // Fermer le dialogue oublie membres et clés.
        vm.fermer()
        assertNull(vm.ecran.value.espace)
        assertTrue(vm.ecran.value.cles.isEmpty())
    }

    @Test
    fun responsableRenommeLEspace() = runBlocking {
        val serveur = FauxServeurMembres()
        var relectures = 0
        val vm = MembresEspaceViewModel({ ClientMembres(serveur) }, { relectures++ }, Dispatchers.Unconfined)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.first()).join()

        // Nom vide ou inchangé : rien ne part.
        val avant = serveur.appels.size
        vm.renommer("   ").join()
        assertNotNull(vm.ecran.value.erreur)
        vm.renommer(" Clinique du Parc ").join()
        assertEquals(avant, serveur.appels.size)
        assertEquals(0, relectures)

        vm.renommer("  Clinique des Lilas ").join()
        assertEquals("""{"name":"Clinique des Lilas"}""", serveur.dernierCorps)
        assertEquals("Clinique des Lilas", vm.ecran.value.espace?.name)
        assertEquals("Clinique des Lilas", vm.ecran.value.espaces?.first()?.name)
        assertNull(vm.ecran.value.erreur)
        assertEquals(1, relectures)
    }

    @Test
    fun quitterUnEspaceSaufCeluiQuiEstUtilise() = runBlocking {
        val serveur = FauxServeurMembres()
        var relectures = 0
        val vm = MembresEspaceViewModel({ ClientMembres(serveur) }, { relectures++ }, Dispatchers.Unconfined)
        vm.charger().join()
        val ecole = vm.ecran.value.espaces!!.single { it.id == "eco" }

        // L'espace ouvert dans la page (ou associé à l'appareil) ne se quitte pas : rien ne part.
        vm.ouvrir(ecole).join()
        vm.quitter("moi", espaceUtiliseId = "eco").join()
        assertFalse(serveur.ecoleQuittee)
        assertNotNull(vm.ecran.value.erreur)
        assertNotNull(vm.ecran.value.espace)

        vm.quitter("moi", espaceUtiliseId = "cli").join()
        assertTrue(serveur.ecoleQuittee)
        assertNull(vm.ecran.value.espace)
        assertEquals(listOf("cli"), vm.ecran.value.espaces?.map { it.id })
        assertEquals(1, relectures)

        // Refus du serveur (dernier responsable) : l'espace reste, le message est montré.
        vm.ouvrir(vm.ecran.value.espaces!!.single()).join()
        serveur.refus = "Nommez d'abord un autre responsable."
        vm.quitter("moi", espaceUtiliseId = null).join()
        assertEquals("Nommez d'abord un autre responsable.", vm.ecran.value.erreur)
        assertNotNull(vm.ecran.value.espace)
        assertEquals(1, relectures)
    }

    @Test
    fun simpleMembreVoitLaListeSansDemanderLesCles() = runBlocking {
        val serveur = FauxServeurMembres(monRoleClinique = "veterinaire")
        val vm = modele(serveur)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.first()).join()
        assertFalse(vm.ecran.value.gestion)
        assertEquals(2, vm.ecran.value.membres.size)
        assertFalse("GET /workspaces/cli/invitations" in serveur.appels)
        assertNull(vm.ecran.value.erreur)
    }

    @Test
    fun sansSessionRienNEstAffiche() = runBlocking {
        val vm = MembresEspaceViewModel({ null }, dispatcher = Dispatchers.Unconfined)
        vm.charger().join()
        assertNull(vm.ecran.value.espaces)
        assertFalse(vm.ecran.value.chargement)
    }

    @Test
    fun vueDEnsembleDAbordEtJournalParPages() = runBlocking {
        val serveur = FauxServeurMembres()
        val vm = modele(serveur)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.first()).join()
        assertEquals(SectionEspace.APERCU, vm.ecran.value.section)
        assertEquals(2, vm.ecran.value.apercu!!.membres)
        assertTrue(vm.ecran.value.apercu!!.responsableUnique)
        assertFalse(SectionEspace.ETUDIANTS in vm.ecran.value.sections, "une clinique n'a pas d'étudiants")

        assertFalse(serveur.appels.any { "/log" in it }, "le journal n'est lu que s'il est ouvert")
        vm.choisirSection(SectionEspace.JOURNAL).join()
        assertEquals(50, vm.ecran.value.journal!!.size)
        assertEquals("assistant", vm.ecran.value.journal!!.first().role)
        assertTrue(vm.ecran.value.journalASuivre)
        vm.journalSuivant().join()
        assertEquals(51, vm.ecran.value.journal!!.size)
        assertTrue(vm.ecran.value.journal!!.last().bySite)
        assertFalse(vm.ecran.value.journalASuivre)

        // La section choisie reste après une action qui relit l'espace
        vm.choisirSection(SectionEspace.MEMBRES).join()
        vm.changerRole(vm.ecran.value.membres.single { it.userId == "prof" }, RoleEspace.LECTURE).join()
        assertEquals(SectionEspace.MEMBRES, vm.ecran.value.section)
        assertNull(vm.ecran.value.journal, "relu à la prochaine ouverture")
    }

    @Test
    fun simpleMembreOuServeurAnterieurNeVoitQueLesMembres() = runBlocking {
        val simple = FauxServeurMembres()
        val vm = modele(simple)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.last()).join()
        assertEquals(listOf(SectionEspace.MEMBRES), vm.ecran.value.sections)
        assertFalse(simple.appels.any { "/overview" in it || "/invitations" in it })

        val ancien = FauxServeurMembres().apply { recent = false }
        val vm2 = modele(ancien)
        vm2.charger().join()
        vm2.ouvrir(vm2.ecran.value.espaces!!.first()).join()
        assertNull(vm2.ecran.value.erreur)
        assertEquals(SectionEspace.MEMBRES, vm2.ecran.value.section)
        assertEquals(listOf(SectionEspace.MEMBRES, SectionEspace.INVITATIONS, SectionEspace.IDENTITE), vm2.ecran.value.sections)
    }

    @Test
    fun adressesDUneListeColleeOuDUnCsv() {
        val csv = "\uFEFFNom;Prénom;N°;Courriel\r\nO'Neil;Léa;42;\"lea.o'neil@etu.test.invalid\"\r\nPetit;Tom;43;'tom@etu.test.invalid\r\n"
        val colle = "Zoé <zoe+cours@test.invalid>, TOM@etu.test.invalid; mailto:max@test.invalid. ana@test max@@test.invalid"
        val liste = ListeCourriels.lire(csv + colle)
        assertEquals(listOf("lea.o'neil@etu.test.invalid", "tom@etu.test.invalid", "zoe+cours@test.invalid", "max@test.invalid"), liste.valides)
        assertEquals(listOf("ana@test", "max@@test.invalid"), liste.invalides)
        assertEquals(ListeCourriels(emptyList(), emptyList()), ListeCourriels.lire("Nom;Prénom\nPetit;Tom"))
    }

    @Test
    fun inviterUnePromotionParPartiesEtReprendreCeQuiReste() = runBlocking {
        val serveur = FauxServeurMembres().apply { roleEcole = "responsable" }
        val vm = modele(serveur)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.first()).join()
        assertFalse(vm.ecran.value.promotionPossible, "une clinique n'a pas de promotion")
        vm.ouvrir(vm.ecran.value.espaces!!.last()).join()
        assertTrue(vm.ecran.value.promotionPossible)

        vm.inviterPromotion(60).join()
        assertNotNull(vm.ecran.value.erreur)
        assertTrue(serveur.parties.isEmpty(), "rien à inviter : rien ne part")

        vm.lirePromotion { "Nom;Courriel\nA;a@test.invalid\nB;inscrit@test.invalid" }.join()
        vm.lirePromotion { "C;c@test.invalid\nD;plafond@test.invalid\nE;e@test.invalid\nF;f@faux" }.join()
        vm.lirePromotion { null }.join()
        vm.inviterPromotion(60).join()
        assertNull(vm.ecran.value.erreur)
        assertEquals(listOf(null, "lot-1", "lot-1"), serveur.parties.map { it.first }, "un seul envoi, par parties")
        assertEquals(listOf(2, 2, 1), serveur.parties.map { it.second.size })
        val promotion = vm.ecran.value.promotion
        assertEquals(mapOf("sent" to 3, "enrolled" to 1, "limited" to 1), promotion.bilan)
        assertEquals("plafond@test.invalid\nf@faux", promotion.texte, "seulement ce qui reste à faire")
        assertNull(promotion.avancement)

        // Panne après la première partie : le bilan dit ce qui est parti, la suite reste dans la liste.
        serveur.panneApres = serveur.parties.size + 1
        vm.saisirPromotion("g@test.invalid h@test.invalid i@test.invalid")
        vm.inviterPromotion(60).join()
        assertEquals("Serveur injoignable.", vm.ecran.value.erreur)
        assertEquals(mapOf("sent" to 2), vm.ecran.value.promotion.bilan)
        assertEquals("i@test.invalid", vm.ecran.value.promotion.texte)

        // Un serveur antérieur n'a pas cette invitation.
        val ancien = modele(FauxServeurMembres().apply { roleEcole = "responsable"; recent = false })
        ancien.charger().join()
        ancien.ouvrir(ancien.ecran.value.espaces!!.last()).join()
        assertFalse(ancien.ecran.value.promotionPossible)
    }

    @Test
    fun etudiantsDUneEcoleEtDesinscription() = runBlocking {
        val serveur = FauxServeurMembres().apply { roleEcole = "responsable" }
        val vm = modele(serveur)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.last()).join()
        assertTrue(SectionEspace.ETUDIANTS in vm.ecran.value.sections)
        vm.choisirSection(SectionEspace.ETUDIANTS).join()
        assertEquals(listOf("e1", "e2"), vm.ecran.value.etudiants!!.map { it.userId })
        vm.retirerEtudiant(vm.ecran.value.etudiants!!.first()).join()
        assertTrue("DELETE /workspaces/eco/students/e1" in serveur.appels)
        assertEquals(listOf("e2"), vm.ecran.value.etudiants!!.map { it.userId })
        assertEquals(SectionEspace.ETUDIANTS, vm.ecran.value.section)
    }

    @Test
    fun invitationParCourriel() = runBlocking {
        val serveur = FauxServeurMembres()
        val vm = modele(serveur)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.first()).join()
        val avant = serveur.appels.size
        vm.creerCle(RoleEspace.ASSISTANT, 30, 5, "sans arobase").join()
        assertEquals(avant, serveur.appels.size)
        assertNotNull(vm.ecran.value.erreur)

        vm.creerCle(RoleEspace.ASSISTANT, 30, 5, " a@test.invalid ").join()
        val corps = Json.parseToJsonElement(serveur.dernierCorps!!).jsonObject
        assertEquals("a@test.invalid", corps.getValue("email").jsonPrimitive.content)
        assertEquals(1, corps.getValue("maxUses").jsonPrimitive.int)
        assertNotNull(vm.ecran.value.message)
        assertNotNull(vm.ecran.value.cleCreee?.key)

        // Courriel non parti : la clé reste à l'écran, à transmettre autrement
        serveur.courrielPart = false
        vm.creerCle(RoleEspace.ASSISTANT, 30, 5, "a@test.invalid").join()
        assertNotNull(vm.ecran.value.erreur)
        assertNotNull(vm.ecran.value.cleCreee?.key)
        // Sans adresse, le champ ne part pas
        vm.creerCle(RoleEspace.ASSISTANT, 30, 5).join()
        assertFalse("email" in serveur.dernierCorps!!)
    }

    @Test
    fun rejoindreUneOrganisationAvecUneCle() = runBlocking {
        val serveur = FauxServeurMembres().apply { ecoleQuittee = true }
        var relectures = 0
        val vm = MembresEspaceViewModel({ ClientMembres(serveur) }, { relectures++ }, Dispatchers.Unconfined)
        vm.charger().join()
        assertEquals(listOf("cli"), vm.ecran.value.espaces?.map { it.id })
        vm.rejoindre("  ").join()
        assertEquals(0, relectures)
        vm.rejoindre(" MEMBRE ").join()
        assertEquals("""{"key":"MEMBRE"}""", serveur.dernierCorps)
        assertEquals(listOf("cli", "eco"), vm.ecran.value.espaces?.map { it.id })
        assertEquals(1, relectures, "les autres écrans relisent la liste des espaces")
        val membre = assertNotNull(vm.ecran.value.message)
        vm.rejoindre("ETUDIANT").join()
        assertTrue(vm.ecran.value.message != membre, "un étudiant est inscrit, pas membre")
    }

    private fun ecole(serveur: FauxServeurMembres, enregistrer: suspend (String, String) -> Boolean = { _, _ -> true }, apres: () -> Unit = {}) = runBlocking {
        val vm = MembresEspaceViewModel({ ClientMembres(serveur) }, { apres() }, Dispatchers.Unconfined, { Instant.parse("2026-12-15T08:00:00Z") }, enregistrer)
        vm.charger().join()
        vm.ouvrir(vm.ecran.value.espaces!!.first { it.id == "eco" }).join()
        vm
    }

    @Test
    fun groupesDEtudiantsEtPromotionDesinscrite() = runBlocking {
        val serveur = FauxServeurMembres().apply { roleEcole = "responsable"; complet = true; etudiants += "e3" }
        val vm = ecole(serveur)
        assertTrue(vm.ecran.value.groupesPossibles)
        vm.choisirSection(SectionEspace.ETUDIANTS).join()
        vm.creerGroupe(" A3 ").join()
        val a3 = vm.ecran.value.groupes.single()
        assertEquals("A3", a3.name)
        vm.ajouterAuGroupe(a3, listOf("e1", "e2")).join()
        assertEquals(listOf("e1", "e2"), vm.ecran.value.etudiants!!.filter { "A3" in it.groupIds }.map { it.userId })
        assertEquals(2, vm.ecran.value.groupes.single().students)
        vm.retirerDuGroupe(a3, listOf("e2")).join()
        assertEquals(1, vm.ecran.value.groupes.single().students)

        // Une clé d'un autre rôle n'emporte jamais de groupe
        vm.creerCle(RoleEspace.ASSISTANT, 30, 1, groupeId = "A3").join()
        assertFalse("groupId" in serveur.dernierCorps!!)
        vm.creerCle(RoleEspace.ETUDIANT, 30, 1, groupeId = "A3").join()
        assertTrue("\"groupId\":\"A3\"" in serveur.dernierCorps!!)
        vm.saisirPromotion("a@test.invalid")
        vm.inviterPromotion(30, "A3").join()
        assertTrue("\"groupId\":\"A3\"" in serveur.dernierCorps!!)

        vm.choisirSection(SectionEspace.ETUDIANTS).join()
        vm.retirerEtudiants(listOf("e1", "e2")).join()
        assertEquals(listOf("e3"), vm.ecran.value.etudiants!!.map { it.userId })
        vm.supprimerGroupe(a3).join()
        assertEquals(emptyList(), vm.ecran.value.groupes)

        // Serveur antérieur : ni groupes, ni section de sécurité
        val ancien = ecole(FauxServeurMembres().apply { roleEcole = "responsable" })
        assertFalse(ancien.ecran.value.groupesPossibles)
        assertFalse(SectionEspace.SECURITE in ancien.ecran.value.sections)
    }

    @Test
    fun exportFermetureEtDoubleAuthentificationRedemandentLIdentite() = runBlocking {
        val serveur = FauxServeurMembres().apply { roleEcole = "responsable"; complet = true }
        val fichiers = mutableListOf<Pair<String, String>>()
        var relectures = 0
        val vm = ecole(serveur, { contenu, nom -> fichiers += nom to contenu; true }) { relectures++ }
        assertTrue(SectionEspace.SECURITE in vm.ecran.value.sections)

        vm.demanderIdentite(ActionProtegee.EXPORTER)
        vm.confirmerIdentite("faux", "").join()
        assertNotNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.totpDemande)
        vm.confirmerIdentite("bon", "").join()
        assertTrue(vm.ecran.value.totpDemande, "le code n'est demandé que si le serveur le veut")
        assertEquals(ActionProtegee.EXPORTER, vm.ecran.value.actionProtegee)
        vm.confirmerIdentite("bon", " 123456 ").join()
        assertNull(vm.ecran.value.actionProtegee)
        assertEquals("vetnutri-organisation-2026-12-15.json", fichiers.single().first)

        vm.demanderIdentite(ActionProtegee.FERMER)
        assertFalse(vm.ecran.value.totpDemande)
        vm.confirmerIdentite("bon", "").join()
        assertNull(serveur.closingAt)
        vm.confirmerIdentite("bon", "123456").join()
        assertEquals("2027-01-14T08:00:00Z", vm.ecran.value.espace!!.closingAt)
        assertEquals("2027-01-14T08:00:00Z", vm.ecran.value.espaces!!.first { it.id == "eco" }.closingAt)
        assertEquals(1, relectures)

        // Le bandeau l'annonce, et se masque
        val bandeau = AnnoncesViewModel({ null }, { ClientMembres(serveur) }, Dispatchers.Unconfined)
        bandeau.charger().join()
        val fermeture = bandeau.ecran.value.fermeturesVisibles.single()
        bandeau.masquer(fermeture)
        bandeau.charger().join()
        assertEquals(emptyList(), bandeau.ecran.value.fermeturesVisibles)

        vm.annulerFermeture().join()
        assertNull(vm.ecran.value.espace!!.closingAt)

        vm.exigerDoubleAuthentification().join()
        assertNotNull(vm.ecran.value.espace!!.totpRequiredFrom)
        vm.demanderIdentite(ActionProtegee.LEVER_TOTP)
        vm.confirmerIdentite("bon", "").join()
        assertNotNull(vm.ecran.value.espace!!.totpRequiredFrom)
        vm.confirmerIdentite("bon", "123456").join()
        assertNull(vm.ecran.value.espace!!.totpRequiredFrom)
    }

    @Test
    fun organisationTransmiseAUnAutreMembre() = runBlocking<Unit> {
        val prof = MembreEspace("prof", "Nom prof")
        var relectures = 0
        val serveur = FauxServeurMembres().apply { roleEcole = "responsable"; complet = true }
        val vm = ecole(serveur) { relectures++ }

        // Partir de l'espace utilisé : refusé avant tout appel
        vm.demanderTransmission(prof, RoleEspace.DEPART, "eco")
        assertNotNull(vm.ecran.value.erreur)
        assertNull(vm.ecran.value.actionProtegee)

        vm.choisirSection(SectionEspace.SECURITE).join()
        vm.demanderTransmission(prof, RoleEspace.VETERINAIRE, "eco")
        vm.confirmerIdentite("bon", "").join()
        assertEquals("responsable", serveur.roleEcole)
        assertNotNull(vm.ecran.value.transmission, "le choix reste pendant la saisie du code")
        vm.confirmerIdentite("bon", "123456").join()
        assertEquals("veterinaire", vm.ecran.value.espace!!.role)
        assertTrue("\"userId\":\"prof\"" in serveur.dernierCorps!!)
        assertEquals(listOf(SectionEspace.MEMBRES), vm.ecran.value.sections)
        assertEquals(SectionEspace.MEMBRES, vm.ecran.value.section)
        assertNull(vm.ecran.value.transmission)
        assertNotNull(vm.ecran.value.message)
        assertEquals(1, relectures)

        // Transmettre et partir : l'espace disparaît de la liste
        val autre = FauxServeurMembres().apply { roleEcole = "responsable"; complet = true }
        val vm2 = ecole(autre)
        vm2.demanderTransmission(prof, RoleEspace.DEPART, "perso")
        vm2.confirmerIdentite("bon", "").join()
        vm2.confirmerIdentite("bon", "123456").join()
        assertNull(vm2.ecran.value.espace)
        assertTrue(vm2.ecran.value.espaces!!.none { it.id == "eco" })
        assertNotNull(vm2.ecran.value.message)
    }

    @Test
    fun annoncesDuSiteDansLaLangueDeLInterface() = runBlocking {
        var reponse: () -> String = {
            """{"notices":[{"id":"n1","kind":"maintenance","fr":"Ce soir","en":"Tonight","zh":null,"startsAt":null,"endsAt":null}]}"""
        }
        val api = object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String {
                assertEquals("GET /notices", "$methode $chemin")
                return reponse()
            }
        }
        val annonce = ClientAnnonces(api).enCours().single()
        assertEquals(listOf("Ce soir", "Tonight", "Tonight"), listOf("fr", "en", "zh").map { annonce.texte(it) })
        val vm = AnnoncesViewModel({ ClientAnnonces(api) }, dispatcher = Dispatchers.Unconfined)
        vm.charger().join()
        vm.masquer(annonce)
        assertEquals(emptyList(), vm.ecran.value.annoncesVisibles)
        // Panne : ce qui est affiché reste ; serveur antérieur : rien
        reponse = { throw SyncException("Serveur injoignable.") }
        vm.charger().join()
        assertEquals(1, vm.ecran.value.annonces.size)
        reponse = { throw ApiException(404, "not_found", "Route inconnue") }
        assertEquals(emptyList(), ClientAnnonces(api).enCours())
    }

    @Test
    fun roleVeterinaireSAppelleEnseignantDansUneEcole() {
        assertEquals("sync.role.enseignant", RoleEspace.cleLibelle("veterinaire", TypeOrganisation.ENSEIGNEMENT))
        assertEquals("sync.role.veterinaire", RoleEspace.cleLibelle("veterinaire", TypeOrganisation.CLINIQUE))
        assertEquals("sync.role.responsable", RoleEspace.cleLibelle("responsable", TypeOrganisation.ENSEIGNEMENT))
        // La clé « étudiant » n'existe que pour une école.
        assertTrue(RoleEspace.ETUDIANT in RoleEspace.pourCle(TypeOrganisation.ENSEIGNEMENT))
        assertFalse(RoleEspace.ETUDIANT in RoleEspace.pourCle(TypeOrganisation.CLINIQUE))
        assertFalse(CleInvitation(id = "c", maxUses = 3, uses = 1).epuisee)
        assertTrue(CleInvitation(id = "c", maxUses = 3, uses = 3).epuisee)
    }

    @Test
    fun organisationPourLesCliniquesEtExamensPourLEnseignement() {
        val T = fr.vetbrain.vetnutri_mp.View.TypesOrganisation
        val perso = fr.vetbrain.vetnutri_mp.Sync.EspaceApi("p", "personal", "Espace personnel", "responsable")
        val clinique = fr.vetbrain.vetnutri_mp.Sync.EspaceApi("c", "cabinet", "Clinique des Alpes", "responsable")
        val ecole = fr.vetbrain.vetnutri_mp.Sync.EspaceApi("e", "ecole", "École vétérinaire", "veterinaire")
        // Sans clinique : la section reste celle des examens (étudiant compris)
        assertFalse(T.aUneClinique(listOf(perso)))
        assertTrue(T.avecExamens(listOf(perso), etudiant = false))
        // École seule : examens d'abord, gestion de l'établissement en plus
        assertFalse(T.aUneOrganisation(listOf(perso)))
        assertTrue(T.aUneOrganisation(listOf(perso, ecole)))
        assertTrue(T.avecExamens(listOf(perso, ecole), etudiant = false))
        // Clinique seule : section Organisation, sans onglet Examens
        assertTrue(T.aUneClinique(listOf(perso, clinique)))
        assertFalse(T.avecExamens(listOf(perso, clinique), etudiant = false))
        // Clinique et école, ou clinique et étudiant inscrit : les deux onglets
        assertTrue(T.avecExamens(listOf(clinique, ecole), etudiant = false))
        assertTrue(T.avecExamens(listOf(clinique), etudiant = true))
    }
}
