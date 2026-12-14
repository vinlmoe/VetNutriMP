package fr.vetbrain.vetnutri_mp.Recherche

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.ViewModel.AccordRechercheViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ExclusionRechercheViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Recherche sur données anonymisées côté application : chemins de l'API appelés par
 * [ClientRecherche] (communs à la version web et aux applications installées), accord jamais
 * envoyé sans la case cochée, retrait, opposition par animal, fonction indisponible sans compte.
 */
class RechercheTest {

    /**
     * Faux serveur des routes /workspaces/{id}/research/… (règle [regle], 2026-12 par défaut ;
     * [lecture] : rôle lecture, opposition non modifiable).
     */
    private class FauxApi(
            private val responsable: Boolean = true,
            private val regle: String = "2026-12",
            private val lecture: Boolean = false
    ) : AppelApi {
        val appels = mutableListOf<String>()
        var accord = false
        val exclus = mutableSetOf<String>()

        override suspend fun appelJson(methode: String, chemin: String, corps: String?): String {
            appels += "$methode $chemin"
            val prefixe = "/workspaces/ws%201/research"
            require(chemin.startsWith(prefixe)) { "chemin inattendu : $chemin" }
            val reste = chemin.removePrefix(prefixe)
            return when {
                reste == "/consent" && methode == "PUT" -> {
                    val c = Json.parseToJsonElement(corps!!).jsonObject
                    val granted = c["granted"]!!.jsonPrimitive.boolean
                    if (granted && c["policyVersion"]?.jsonPrimitive?.content != regle) {
                        throw fr.vetbrain.vetnutri_mp.Sync.SyncException("409 policy_outdated")
                    }
                    accord = granted
                    etat()
                }
                reste == "/consent" -> etat()
                reste.startsWith("/opt-outs/") -> {
                    val animal = reste.removePrefix("/opt-outs/")
                    if (methode != "GET" && lecture) throw fr.vetbrain.vetnutri_mp.Sync.SyncException("403 insufficient_role")
                    when (methode) {
                        "PUT" -> exclus += animal
                        "DELETE" -> exclus -= animal
                    }
                    """{"animalId":"$animal","optedOut":${animal in exclus},"decidedAt":null,"canChange":${!lecture}}"""
                }
                else -> error("route inconnue $methode $chemin")
            }
        }

        private fun etat() = """{"workspaceId":"ws 1","eligible":true,"canDecide":$responsable,"granted":$accord,
            "policyVersion":${if (accord) "\"$regle\"" else "null"},"currentPolicyVersion":"$regle","outdated":false,
            "decidedAt":null,"decidedByMe":true,"history":[],"champFutur":1}"""
    }

    @Test
    fun accordSeulementApresLaCaseCochee() = runBlocking {
        val api = FauxApi()
        val vm = AccordRechercheViewModel({ ClientRecherche(api, "ws 1") }, Dispatchers.Unconfined)
        vm.charger().join()
        assertEquals(true, vm.ecran.value.disponible)
        assertFalse(vm.ecran.value.accord!!.granted, "non coché par défaut")
        assertFalse(vm.ecran.value.caseCochee)

        vm.donnerAccord().join()
        assertFalse(api.accord, "aucun envoi sans la case cochée")
        assertEquals(listOf("GET /workspaces/ws%201/research/consent"), api.appels)

        vm.cocher(true)
        vm.donnerAccord().join()
        assertTrue(api.accord)
        assertTrue(vm.ecran.value.accord!!.granted)
        assertFalse(vm.ecran.value.caseCochee)
        assertNotNull(vm.ecran.value.message)

        vm.demanderRetrait()
        assertTrue(vm.ecran.value.retraitDemande)
        vm.confirmerRetrait().join()
        assertFalse(api.accord)
        assertFalse(vm.ecran.value.retraitDemande)
        assertNull(vm.ecran.value.erreur)
    }

    @Test
    fun accordReserveAuResponsable() = runBlocking {
        val api = FauxApi(responsable = false)
        val vm = AccordRechercheViewModel({ ClientRecherche(api, "ws 1") }, Dispatchers.Unconfined)
        vm.charger().join()
        vm.cocher(true)
        vm.donnerAccord().join()
        assertFalse(api.accord, "un rôle non responsable ne fait que lire")
    }

    /**
     * Relecture J7 : l'accord part avec la version du texte livré avec l'application, jamais avec
     * celle que le serveur vient de renvoyer ; règle plus récente : pas d'accord, message.
     */
    @Test
    fun accordPourLaVersionDuTexteAffiche() = runBlocking {
        val api = FauxApi(regle = "2027-06")
        val vm = AccordRechercheViewModel({ ClientRecherche(api, "ws 1") }, Dispatchers.Unconfined)
        vm.charger().join()
        assertFalse(vm.ecran.value.texteAJour, "texte de l'application (2026-12) plus ancien que la règle du serveur")
        vm.cocher(true)
        vm.donnerAccord().join()
        assertFalse(api.accord, "aucun accord pour un texte non affiché")
        assertEquals(listOf("GET /workspaces/ws%201/research/consent"), api.appels)
        assertNotNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.caseCochee)

        // Règle changée entre la lecture et l'envoi : la version du texte part, le serveur refuse.
        val serveur = FauxApi(regle = "2026-12")
        val course = AccordRechercheViewModel({ ClientRecherche(serveur, "ws 1") }, Dispatchers.Unconfined, versionTexte = "2025-01")
        course.charger().join()
        assertFalse(course.ecran.value.texteAJour)
        val envoi = ClientRecherche(serveur, "ws 1")
        assertTrue(runCatching { envoi.definirAccord(true, "2025-01") }.isFailure)
        assertFalse(serveur.accord)
    }

    /** La version du texte embarqué suit celle du serveur (ResearchConsents::POLICY_VERSION). */
    @Test
    fun versionDuTexteEgaleALaRegleDuServeur() {
        val racine = java.io.File(System.getProperty("user.dir")).let { d ->
            if (java.io.File(d, "server").isDirectory) d else d.parentFile
        }
        val php = java.io.File(racine, "server/src/Research/ResearchConsents.php").readText()
        assertEquals(VERSION_TEXTE_RECHERCHE, Regex("POLICY_VERSION = '([^']+)'").find(php)!!.groupValues[1])
    }

    /** Relecture J7 : rôle lecture, case désactivée et aucune écriture envoyée. */
    @Test
    fun oppositionEnLectureSeulePourLeRoleLecture() = runBlocking {
        val api = FauxApi(lecture = true)
        val vm = ExclusionRechercheViewModel({ ClientRecherche(api, "ws 1") }, "a1", Dispatchers.Unconfined)
        vm.charger().join()
        assertFalse(vm.ecran.value.modifiable)
        vm.definir(true).join()
        assertEquals(listOf("GET"), api.appels.map { it.substringBefore(' ') }, "pas de PUT refusé par le serveur")
        assertNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.exclu)
    }

    /**
     * Relecture J7 : fiche d'un espace quitté, son opposition est tenue par cet espace ; rien n'est
     * lu ni écrit dans l'espace associé.
     */
    @Test
    fun oppositionMasqueePourUneFicheDUnAncienEspace() = runBlocking {
        val api = FauxApi()
        val vm = ExclusionRechercheViewModel({ ClientRecherche(api, "ws 1") }, "a1", Dispatchers.Unconfined, ficheDUnAncienEspace = { true })
        vm.charger().join()
        assertTrue(vm.ecran.value.ancienEspace)
        vm.definir(true).join()
        assertEquals(emptyList(), api.appels)
        assertTrue(api.exclus.isEmpty())
    }

    @Test
    fun indisponibleSansCompte() = runBlocking {
        val vm = AccordRechercheViewModel({ null }, Dispatchers.Unconfined)
        vm.charger().join()
        assertEquals(false, vm.ecran.value.disponible)
        val exclusion = ExclusionRechercheViewModel({ null }, "a1", Dispatchers.Unconfined)
        exclusion.charger().join()
        assertEquals(false, exclusion.ecran.value.disponible)
    }

    @Test
    fun oppositionParAnimal() = runBlocking {
        val api = FauxApi()
        val vm = ExclusionRechercheViewModel({ ClientRecherche(api, "ws 1") }, "animal/1", Dispatchers.Unconfined)
        vm.charger().join()
        assertFalse(vm.ecran.value.exclu)
        vm.definir(true).join()
        assertTrue(vm.ecran.value.exclu)
        assertEquals(setOf("animal%2F1"), api.exclus, "identifiant encodé dans le chemin")
        vm.definir(false).join()
        assertFalse(vm.ecran.value.exclu)
        assertEquals(
                listOf("GET", "PUT", "DELETE"),
                api.appels.map { it.substringBefore(' ') }
        )
    }

    @Test
    fun erreurMontreeSansPlanter() = runBlocking {
        val api = object : AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String =
                    throw fr.vetbrain.vetnutri_mp.Sync.SyncException("Serveur injoignable.")
        }
        val vm = ExclusionRechercheViewModel({ ClientRecherche(api, "ws") }, "a1", Dispatchers.Unconfined)
        vm.definir(true).join()
        assertFalse(vm.ecran.value.exclu)
        assertNotNull(vm.ecran.value.erreur)
        assertFalse(vm.ecran.value.chargement)
    }
}
