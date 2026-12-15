package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.ViewModel.MembresEspaceViewModel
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

        override suspend fun appelJson(methode: String, chemin: String, corps: String?): String {
            appels += "$methode $chemin"
            if (methode != "GET") {
                dernierCorps = corps
                refus?.let { throw SyncException(it) }
            }
            return when {
                methode == "GET" && chemin == "/workspaces" -> """{"workspaces":[
                    {"id":"perso","type":"personal","name":"Moi","role":"responsable"},
                    {"id":"cli","type":"cabinet","name":"$nomClinique","role":"$monRoleClinique"}
                    ${if (ecoleQuittee) "" else """,{"id":"eco","type":"ecole","name":"École","role":"veterinaire"}"""}]}"""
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
                methode == "POST" && chemin == "/workspaces/cli/invitations" -> {
                    val role = Json.parseToJsonElement(corps!!).jsonObject.getValue("role").jsonPrimitive.content
                    cles += Triple("c${cles.size + 1}", role, false)
                    """{"id":"c${cles.size}","role":"$role","expiresAt":"2027-01-14T00:00:00Z","maxUses":3,"uses":0,"key":"VN-CLE-BRUTE"}"""
                }
                methode == "DELETE" && chemin.startsWith("/workspaces/cli/invitations/") -> {
                    val id = chemin.substringAfterLast('/')
                    cles.replaceAll { if (it.first == id) it.copy(third = true) else it }
                    ""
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
        // Clinique seule : section Organisation, sans onglet Examens
        assertTrue(T.aUneClinique(listOf(perso, clinique)))
        assertFalse(T.avecExamens(listOf(perso, clinique), etudiant = false))
        // Clinique et école, ou clinique et étudiant inscrit : les deux onglets
        assertTrue(T.avecExamens(listOf(clinique, ecole), etudiant = false))
        assertTrue(T.avecExamens(listOf(clinique), etudiant = true))
    }
}
