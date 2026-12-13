package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.WeightDate
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.BaseDeTest
import fr.vetbrain.vetnutri_mp.Sync.FauxServeur
import fr.vetbrain.vetnutri_mp.Sync.InfosServeur
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import fr.vetbrain.vetnutri_mp.ViewModel.BrouillonPesee
import fr.vetbrain.vetnutri_mp.ViewModel.EtatSessionWeb
import fr.vetbrain.vetnutri_mp.ViewModel.FicheAnimalWebViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SessionWebViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * Dépôts de la version web contre le faux serveur : connexion (double authentification), lecture
 * de l'espace en mémoire, enregistrement immédiat (création, modification sur la bonne version,
 * suppression), conflit, relecture comme après un rechargement de la page, et base partagée lue
 * dans l'instantané.
 */
class DepotsEnLigneTest {

    private val serveur = FauxServeur()

    /** Une « page » du navigateur : nouveau conteneur, rien de gardé d'une page à l'autre. */
    private suspend fun page(): ConteneurWeb {
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        c.api.connecter("veto@test.invalid", "secret")
        c.magasin.charger(serveur.espace)
        return c
    }

    private fun requetesEnvoi() = serveur.requetes.count { it == "POST /workspaces/${serveur.espace}/sync" }

    @Test
    fun connexionAvecDoubleAuthentification() = runBlocking {
        val api = ConteneurWeb(serveur.client(), "http://serveur.test").api
        val sansCode = assertFailsWith<ApiException> { api.connecter("admin@test.invalid", "secret") }
        assertEquals("totp_required", sansCode.code)
        val profil = api.connecter("admin@test.invalid", "secret", "123456")
        assertEquals(serveur.espace, profil.workspaces.single().id)
        // Session reprise (rechargement de la page) : le profil se relit sans nouvelle connexion.
        assertEquals("csrf-1", api.profil().csrfToken)
    }

    private suspend fun attendre(message: String, condition: () -> Boolean) {
        try {
            withTimeout(10_000) { while (!condition()) delay(10) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError(message, e)
        }
    }

    @Test
    fun parcoursDeSession() = runBlocking {
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.demarrer()
        attendre("connexion demandée") { session.etat.value is EtatSessionWeb.Connexion }
        session.connecter("admin@test.invalid", "secret", "")
        attendre("code demandé") { (session.etat.value as? EtatSessionWeb.Connexion)?.totpDemande == true }
        session.connecter("admin@test.invalid", "secret", "000000")
        attendre("code refusé") { (session.etat.value as? EtatSessionWeb.Connexion)?.erreur != null }
        session.connecter("admin@test.invalid", "secret", "123456")
        // Un seul espace : ouvert directement, données lues.
        attendre("espace ouvert") { session.etat.value is EtatSessionWeb.EspaceOuvert }
        assertEquals(serveur.espace, c.magasin.espace)

        // Rechargement de la page : la session du navigateur est reprise sans nouvelle connexion.
        val fiche = FicheAnimalWebViewModel(c.animaux, c.consultations, Dispatchers.Unconfined)
        val animal = AnimalEv(nom = "Rex")
        c.animaux.saveAnimal(animal)
        fiche.charger(animal.uuid)
        attendre("fiche chargée") { fiche.animal.value != null }
        var fini = false
        fiche.enregistrerConsultation(fiche.nouveauBrouillon().copy(motif = "Contrôle", poids = "12,5", nec = "5")) { fini = true }
        attendre("consultation enregistrée") { fini && fiche.consultations.value.size == 1 }
        assertEquals(12.5, fiche.consultations.value.single().weight)
        fiche.enregistrerConsultation(fiche.nouveauBrouillon().copy(nec = "12")) {}
        assertNotNull(fiche.erreurSaisie.value)
        fini = false
        fiche.ajouterPesee(BrouillonPesee(date = "13/12/2026", poids = "12.4")) { fini = true }
        attendre("pesée enregistrée") { fini && fiche.animal.value?.weightHistory?.size == 1 }
        assertEquals(1, serveur.vivantes("WEIGHT").size)
        session.deconnecter()
        attendre("déconnecté") { session.etat.value is EtatSessionWeb.Connexion }
    }

    @Test
    fun animalCreeEstReluParUneNouvellePage() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Rex", specieId = "CHIEN", race = "Labrador", ownerName = "M. Martin",
                birthdate = LocalDate(2020, 5, 1))
        animal.weightHistory += WeightDate(refAnimal = animal.uuid, date = LocalDate(2026, 12, 1), value = 31.5)
        c.animaux.saveAnimal(animal)

        val ligne = serveur.ligne("ANIMALS", """["${animal.uuid}"]""")
        assertNotNull(ligne)
        assertEquals("Rex", ligne.row["nom"]?.jsonPrimitive?.content)
        assertEquals(1, serveur.vivantes("WEIGHT").size)

        val autre = page()
        val relu = autre.animaux.getAnimalById(animal.uuid)
        assertNotNull(relu)
        assertEquals("Rex", relu.nom)
        assertEquals("Labrador", relu.race)
        assertEquals(LocalDate(2020, 5, 1), relu.birthdate)
        assertEquals(31.5, relu.weightHistory.single().value)
        assertEquals(listOf("Labrador"), autre.animaux.getRacesBySpecies("CHIEN"))

        // Modification : envoyée sur la version connue, sans conflit ; rien d'autre ne part.
        val avant = requetesEnvoi()
        autre.animaux.saveAnimal(relu.copy(nom = "Rex II"))
        assertEquals(avant + 1, requetesEnvoi())
        assertEquals(2L, serveur.ligne("ANIMALS", """["${animal.uuid}"]""")!!.rowVersion)
        assertEquals(1L, serveur.ligne("WEIGHT", """["${animal.weightHistory.single().uuid}"]""")!!.rowVersion)

        // Enregistrer sans rien changer n'envoie rien.
        autre.animaux.saveAnimal(autre.animaux.getAnimalById(animal.uuid)!!)
        assertEquals(avant + 1, requetesEnvoi())
    }

    @Test
    fun consultationSimpleCreeeModifieeSupprimee() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Mina", specieId = "CHAT")
        c.animaux.saveAnimal(animal)
        val consultation = ConsultationEv(idAnim = animal.uuid, date = LocalDate(2026, 12, 13), objectConsult = "Bilan",
                weight = 4.2, BCS = 6)
        c.consultations.saveConsultation(consultation)
        assertEquals("Bilan", serveur.vivantes("CONSULTATIONS").single()["objectConsult"]?.jsonPrimitive?.content)

        val relue = page().consultations.getConsultationsForAnimal(animal.uuid).single()
        assertEquals(4.2, relue.weight)
        assertEquals(6, relue.BCS)
        c.consultations.saveConsultation(relue.copy(observation = "Poil terne"))
        assertEquals("Poil terne", serveur.vivantes("CONSULTATIONS").single()["observation"]?.jsonPrimitive?.content)

        // Supprimée sur la version lue (celle d'avant la modification : conflit), puis sur la version relue.
        assertFailsWith<ConflitEnLigneException> { c.consultations.deleteConsultation(relue) }
        c.consultations.deleteConsultation(c.consultations.getConsultationById(relue.uuid)!!)
        assertTrue(serveur.vivantes("CONSULTATIONS").isEmpty())
        assertTrue(c.consultations.getConsultationsForAnimal(animal.uuid).isEmpty())

        // Suppression de l'animal : le serveur supprime en cascade, la page relit l'état.
        c.animaux.deleteAnimal(animal)
        assertNull(c.animaux.getAnimalById(animal.uuid))
        assertTrue(serveur.vivantes("ANIMALS").isEmpty())
    }

    @Test
    fun conflitRelitLaVersionDuServeur() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Rex", specieId = "CHIEN")
        c.animaux.saveAnimal(animal)
        // Modifié ailleurs (autre poste) pendant que la page affichait l'ancienne version.
        serveur.ecrireDirectement("ANIMALS", LignesEnLigne.ligneAnimal(animal.copy(nom = "Rex (cabinet)")))

        val erreur = assertFailsWith<SyncException> { c.animaux.saveAnimal(animal.copy(nom = "Rex (web)")) }
        assertTrue(erreur.message!!.contains("modifiée ailleurs"))
        assertEquals("Rex (cabinet)", c.animaux.getAnimalById(animal.uuid)!!.nom)

        // Refaite sur la version relue, la modification passe.
        c.animaux.saveAnimal(c.animaux.getAnimalById(animal.uuid)!!.copy(nom = "Rex (web)"))
        assertEquals("Rex (web)", serveur.vivantes("ANIMALS").single()["nom"]?.jsonPrimitive?.content)
    }

    @Test
    fun refusDuServeurEstSignale() = runBlocking {
        val c = page()
        serveur.tablesInterdites += "ANIMALS"
        assertFailsWith<SyncException> { c.animaux.saveAnimal(AnimalEv(nom = "Interdit")) }
        assertTrue(c.animaux.getAllAnimals().isEmpty())
    }

    @Test
    fun alimentsLusDansLInstantane() = runBlocking {
        BaseDeTest().use { source ->
            source.aliment("std-1", "Aliment standard", calcium = 1.5)
            val food = source.store.lireLigne("FOOD", """["std-1"]""")!!
            serveur.catalogue = listOf(Triple("FOOD", food, InfosServeur(3, false, null))) +
                    source.store.lireEnfants("NUTRIENT_VALUES", "refAliment", "std-1").map { Triple("NUTRIENT_VALUES", it, null) }
        }
        val c = page()
        val aliments = c.aliments.getAllFoodsLight()
        assertEquals(listOf("Aliment standard"), aliments.map { it.nom })
        val valeurs = c.aliments.valeursNutritionnelles("std-1")
        assertTrue(valeurs.isNotEmpty())
        assertTrue(valeurs.any { it.valeur == 1.5 })
        // Lu une seule fois par page.
        c.aliments.getAllFoods()
        assertEquals(1, serveur.telechargementsInstantane)
        assertFailsWith<IndisponibleEnLigneException> { c.aliments.deleteFood("std-1") }
        Unit
    }

    @Test
    fun decoupageDeLInstantane() = runBlocking {
        val texte = "{\"format\": \"vetnutri-catalog-snapshot\", \"tables\": {\n\"RECETTES\": [],\n\"FOOD\": [\n" +
                "{\"uuid\":\"a\",\"nameDef\":\"A\",\"_server\":{\"version\":1}},\n{\"uuid\":\"b\",\"nameDef\":\"B\"}\n],\n" +
                "\"NUTRIENT_VALUES\": [\n{\"refAliment\":\"a\",\"nutrientLabel\":\"Ca\",\"value\":1.0}\n]\n}}\n"
        val source = InstantaneTexte(texte)
        assertEquals(listOf("a", "b"), source.lignes("FOOD").map { it["uuid"]?.jsonPrimitive?.content })
        assertNull(source.lignes("FOOD").first()["_server"])
        assertTrue(source.lignes("RECETTES").isEmpty())
        assertTrue(source.lignes("EQUATIONS").isEmpty())
        assertEquals(JsonPrimitive("Ca"), source.lignesContenant("NUTRIENT_VALUES", "\"refAliment\":\"a\"").single()["nutrientLabel"])
    }
}
