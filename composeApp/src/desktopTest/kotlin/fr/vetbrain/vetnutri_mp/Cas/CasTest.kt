package fr.vetbrain.vetnutri_mp.Cas

import fr.vetbrain.vetnutri_mp.Data.AnimalApi
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.ConsultationApi
import fr.vetbrain.vetnutri_mp.Data.FoodApi
import fr.vetbrain.vetnutri_mp.Data.RationApi
import fr.vetbrain.vetnutri_mp.Data.RationItemApi
import fr.vetbrain.vetnutri_mp.Data.preparerCasAEnvoyer
import fr.vetbrain.vetnutri_mp.Data.preparerCasRecu
import fr.vetbrain.vetnutri_mp.Data.resumeCas
import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.LocalizationManager
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.ViewModel.CasViewModel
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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Cas envoyés pour avis ou correction : préparation de la copie figée, lecture sans import,
 * duplication, et parcours envoi → lien → commentaires contre un faux serveur.
 */
class CasTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private fun ration(id: String, consultation: String, numero: Int) = RationApi(
            uuid = id, consultationId = consultation, name = "Ration $numero", coef = 1.0, isCurrent = numero == 1, number = numero,
            specie = null, isRecipe = false, description = "",
            items = listOf(RationItemApi(uuid = "l-$id", foodId = "f-1", quantity = 120.0, proportion = 1.0))
    )

    private fun export(): String = json.encodeToString(ApiEnvelope.serializer(), ApiEnvelope(
            version = "1", generatedAtEpochMs = 0,
            animals = listOf(AnimalApi(
                    uuid = "a-1", name = "Rex", isDead = false, externalId = "250268", sexId = 1, specieId = "1",
                    ownerName = "Mme Durand", breed = "Beagle", summary = "", exam = true, examStudentNumber = "EX1",
                    consultations = listOf(
                            ConsultationApi(uuid = "c-1", objective = "Surpoids", weightKg = 14.0, rations = listOf(ration("r-1", "c-1", 1), ration("r-2", "c-1", 2))),
                            ConsultationApi(uuid = "c-2", objective = "Contrôle")
                    )
            )),
            foods = listOf(FoodApi(uuid = "f-1", name = "Croquettes test"))
    ))

    @BeforeTest
    fun francais() = LocalizationManager.initialize("fr")

    @Test
    fun leCasEstReduitALaConsultationEtAnonymise() {
        val cas = preparerCasAEnvoyer(export(), "c-1", anonymiser = true)
        val animal = json.decodeFromString(ApiEnvelope.serializer(), cas).animals.single()
        assertEquals(listOf("c-1"), animal.consultations.map { it.uuid })
        assertEquals("anonyme", animal.ownerName)
        assertEquals("anonyme", animal.externalId)
        assertFalse(animal.exam, "un cas n'est pas une copie d'examen")
        assertNull(animal.examStudentNumber)

        val nominatif = json.decodeFromString(ApiEnvelope.serializer(), preparerCasAEnvoyer(export(), "c-1", anonymiser = false)).animals.single()
        assertEquals("Mme Durand", nominatif.ownerName)
    }

    @Test
    fun leResumeMontreRationsEtAlimentsSansImport() {
        val resume = assertNotNull(resumeCas(preparerCasAEnvoyer(export(), "c-1", true)))
        assertEquals("Rex", resume.animal)
        val consultation = resume.consultations.single()
        assertEquals("Surpoids", consultation.objet)
        assertEquals(listOf("Ration 1", "Ration 2"), consultation.rations.map { it.nom })
        assertEquals("Croquettes test", consultation.rations.first().lignes.single().aliment)
        assertEquals(120.0, consultation.rations.first().lignes.single().quantite)
        assertNull(resumeCas("pas du json"))
        assertNull(resumeCas(null))
    }

    @Test
    fun leDuplicataADesIdentifiantsPropresEtNEstPasUnExamen() {
        val prete = preparerCasRecu("cas-9", preparerCasAEnvoyer(export(), "c-1", true), alimentsConnus = setOf("f-1"), referencesConnues = emptySet())
        assertNull(prete.erreur)
        val importe = json.decodeFromString(ApiEnvelope.serializer(), assertNotNull(prete.json))
        val animal = importe.animals.single()
        assertEquals(prete.animalId, animal.uuid)
        assertTrue(animal.uuid != "a-1" && animal.uuid.contains("cas-9"), "identifiant propre au cas : ${animal.uuid}")
        assertFalse(animal.exam)
        assertNull(animal.examStudentId)
        assertTrue(importe.foods.isEmpty(), "un aliment connu du destinataire est cité, pas réécrit")
        assertEquals("f-1", animal.consultations.single().rations.first().items.single().foodId)
    }

    /** Faux serveur : un cas, son jeton, ses commentaires. */
    private class FauxApi : AppelApi {
        var contenu: String? = null
        var jeton = "JETON"
        val commentaires = mutableListOf<Triple<String, String, Boolean>>() // id, corps JSON, traité
        var retire = false

        private fun cas(mien: Boolean, avecContenu: Boolean = false) = buildJsonObject {
            put("id", JsonPrimitive("k-1")); put("title", JsonPrimitive("Rex")); put("mine", JsonPrimitive(mien))
            put("open", JsonPrimitive(!retire)); put("revoked", JsonPrimitive(retire)); put("comments", JsonPrimitive(commentaires.size))
            if (avecContenu) put("content", JsonPrimitive(contenu))
        }.toString()

        private fun commentaire(c: Triple<String, String, Boolean>): String {
            val o = Json.parseToJsonElement(c.second).jsonObject
            return buildJsonObject {
                put("id", JsonPrimitive(c.first)); put("resolved", JsonPrimitive(c.third)); put("mine", JsonPrimitive(true))
                listOf("anchorType", "anchorId", "kind", "body", "parentId").forEach { cle -> o[cle]?.let { put(cle, it) } }
            }.toString()
        }

        override suspend fun appelJson(methode: String, chemin: String, corps: String?): String = when {
            chemin == "/cases" && methode == "GET" -> """{"sent": [${if (contenu != null) cas(true) else ""}], "received": []}"""
            chemin == "/cases" -> {
                contenu = Json.parseToJsonElement(corps!!).jsonObject["content"]!!.jsonPrimitive.content
                """{"case": ${cas(true)}, "token": "$jeton"}"""
            }
            chemin == "/cases/open" -> {
                if (!corps!!.contains(jeton) || retire) throw ApiException(404, "shared_case_not_found", "Ce lien n'est pas valable.")
                """{"case": ${cas(false)}}"""
            }
            chemin == "/cases/k-1" && methode == "GET" -> """{"case": ${cas(false, avecContenu = true)}}"""
            chemin == "/cases/k-1/revoke" -> "".also { retire = true }
            chemin == "/cases/k-1/comments" && methode == "GET" -> """{"comments": [${commentaires.joinToString(",") { commentaire(it) }}]}"""
            chemin == "/cases/k-1/comments" -> Triple("m-${commentaires.size + 1}", corps!!, false).also { commentaires += it }.let { commentaire(it) }
            chemin.endsWith("/resolve") -> {
                val i = commentaires.indexOfFirst { chemin.contains("/${it.first}/") }
                commentaires[i] = commentaires[i].copy(third = corps!!.contains("true"))
                commentaire(commentaires[i])
            }
            methode == "DELETE" && chemin.startsWith("/cases/k-1/comments/") -> "".also { commentaires.removeAll { c -> chemin.endsWith(c.first) } }
            else -> throw ApiException(404, "not_found", "Route inconnue : $methode $chemin")
        }
    }

    @Test
    fun envoiLienPuisCommentairesAccroches() = runBlocking {
        val api = FauxApi()
        val vm = CasViewModel({ ClientCas(api) }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)

        // Sans consultation choisie, rien ne part
        vm.envoyer("Rex", "", null, anonymiser = true, joursValidite = 30) { export() }.join()
        assertNull(api.contenu)
        assertNotNull(vm.ecran.value.erreur)

        vm.envoyer("Rex", "Votre avis ?", "c-1", anonymiser = true, joursValidite = 30) { export() }.join()
        assertEquals("https://vetnutri.fr/#cas=JETON", vm.ecran.value.lienCree)
        assertFalse(assertNotNull(api.contenu).contains("Mme Durand"), "le propriétaire ne part pas")
        assertEquals(listOf("k-1"), vm.ecran.value.envoyes.map { it.id })

        // Le destinataire colle le lien : le cas s'affiche, lu sans import
        vm.ouvrirLien("mauvais lien").join()
        assertNotNull(vm.ecran.value.erreur)
        assertNull(vm.ecran.value.ouvert)
        vm.ouvrirLien(vm.ecran.value.lienCree!!).join()
        assertEquals("k-1", vm.ecran.value.ouvert?.id)
        val ligne = assertNotNull(vm.ecran.value.resume).consultations.single().rations.first().lignes.single()

        vm.commenter(AncreCas.LIGNE, ligne.id, NatureCommentaire.ERREUR, "  ").join()
        assertTrue(vm.ecran.value.commentaires.isEmpty(), "un commentaire vide ne part pas")
        vm.commenter(AncreCas.LIGNE, ligne.id, NatureCommentaire.ERREUR, "Quantité trop élevée").join()
        val commentaire = vm.ecran.value.commentaires.single()
        assertEquals(ligne.id, commentaire.anchorId)
        assertEquals(NatureCommentaire.ERREUR, commentaire.kind)

        vm.commenter(AncreCas.LIGNE, ligne.id, NatureCommentaire.REMARQUE, "Corrigé", parentId = commentaire.id).join()
        assertEquals(commentaire.id, vm.ecran.value.commentaires.last().parentId)

        vm.traiter(commentaire, true).join()
        assertTrue(vm.ecran.value.commentaires.first().resolved)

        // Le commentaire supprimé emporte sa réponse
        vm.supprimerCommentaire(commentaire).join()
        assertTrue(vm.ecran.value.commentaires.isEmpty())

        vm.fermer().join()
        assertNull(vm.ecran.value.ouvert)
        vm.retirerLien(vm.ecran.value.envoyes.single()).join()
        assertTrue(api.retire)
        assertTrue(vm.ecran.value.envoyes.single().revoked)
    }

    @Test
    fun sansCompteLEcranLExplique() = runBlocking {
        val vm = CasViewModel({ null }, { "https://vetnutri.fr" }, Dispatchers.Unconfined)
        vm.charger().join()
        assertFalse(vm.ecran.value.disponible)
        assertNull(vm.ecran.value.erreur)
    }
}
