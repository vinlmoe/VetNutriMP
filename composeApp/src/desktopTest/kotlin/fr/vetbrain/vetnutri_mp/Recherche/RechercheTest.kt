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

    /** Faux serveur des routes /workspaces/{id}/research/… (règle 2026-12). */
    private class FauxApi(private val responsable: Boolean = true) : AppelApi {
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
                    require(c["policyVersion"]?.jsonPrimitive?.content == "2026-12")
                    accord = c["granted"]!!.jsonPrimitive.boolean
                    etat()
                }
                reste == "/consent" -> etat()
                reste.startsWith("/opt-outs/") -> {
                    val animal = reste.removePrefix("/opt-outs/")
                    when (methode) {
                        "PUT" -> exclus += animal
                        "DELETE" -> exclus -= animal
                    }
                    """{"animalId":"$animal","optedOut":${animal in exclus},"decidedAt":null}"""
                }
                else -> error("route inconnue $methode $chemin")
            }
        }

        private fun etat() = """{"workspaceId":"ws 1","eligible":true,"canDecide":$responsable,"granted":$accord,
            "policyVersion":${if (accord) "\"2026-12\"" else "null"},"currentPolicyVersion":"2026-12","outdated":false,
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
