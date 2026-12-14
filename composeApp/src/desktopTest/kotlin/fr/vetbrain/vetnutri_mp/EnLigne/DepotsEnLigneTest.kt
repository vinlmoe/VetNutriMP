package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Enumer.NutrientResolver
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.WeightDate
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.BaseDeTest
import fr.vetbrain.vetnutri_mp.Sync.FauxServeur
import fr.vetbrain.vetnutri_mp.Sync.InfosServeur
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.DataBase.Mappers.toEntity
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import fr.vetbrain.vetnutri_mp.ViewModel.EtatSessionWeb
import fr.vetbrain.vetnutri_mp.ViewModel.SessionWebViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.jsonPrimitive

/**
 * Dépôts de la version web contre le faux serveur : connexion (double authentification), lecture
 * de l'espace en mémoire, enregistrement immédiat (création, modification sur la bonne version,
 * suppression), conflit, relecture comme après un rechargement de la page, et base partagée lue
 * dans l'instantané.
 */
class DepotsEnLigneTest {

    private val serveur = FauxServeur()

    @BeforeTest
    @AfterTest
    fun nettoyer() = UserErrors.dismiss()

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

        // L'espace ouvert sert les dépôts de l'application : un animal, une consultation, une pesée.
        val animal = AnimalEv(nom = "Rex")
        c.animaux.saveAnimal(animal)
        c.consultations.saveConsultation(ConsultationEv(idAnim = animal.uuid, objectConsult = "Contrôle", weight = 12.5, BCS = 5))
        assertEquals(12.5, c.consultations.getConsultationsForAnimal(animal.uuid).single().weight)
        val fiche = c.animaux.getAnimalById(animal.uuid)!!
        fiche.weightHistory += WeightDate(refAnimal = animal.uuid, date = LocalDate(2026, 12, 13), value = 12.4)
        c.animaux.saveAnimal(fiche)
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

        // Modifiée ensuite sur un autre poste : la suppression sur la version lue ici est en
        // conflit (la modification faite par ce poste ne suffit pas à la rendre à jour), puis passe
        // sur la version relue.
        val autre = page()
        autre.consultations.saveConsultation(autre.consultations.getConsultationById(relue.uuid)!!.copy(cRendu = "Ailleurs"))
        c.magasin.rafraichir()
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
        serveur.ecrireDirectement("ANIMALS", CodecsEnLigne.ANIMALS.ligne(animal.copy(nom = "Rex (cabinet)").toEntity()))

        val erreur = assertFailsWith<SyncException> { c.animaux.saveAnimal(animal.copy(nom = "Rex (web)")) }
        assertTrue(erreur is ConflitEnLigneException, erreur.message)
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
        val complet = assertNotNull(c.aliments.getFoodById("std-1"))
        assertEquals(1.5, complet.valMap[NutrientResolver.AllNutrientResolver("Calcium")]?.value)
        // Lu une seule fois par page.
        c.aliments.getAllFoods()
        assertEquals(1, serveur.telechargementsInstantane)
        // Base partagée : lecture seule, rien ne part.
        val avant = requetesEnvoi()
        assertFailsWith<SyncException> { c.aliments.deleteFood("std-1") }
        assertFailsWith<SyncException> { c.aliments.updateFood(complet.copy(nom = "Modifié")) }
        assertEquals(avant, requetesEnvoi())
        assertEquals("Aliment standard", c.aliments.getFoodById("std-1")!!.nom)
        UserErrors.dismiss()
        // Valeurs nutritionnelles partagées réécrites à l'identique (import d'une copie qui cite
        // l'aliment) : rien ne part ; une valeur différente reste refusée sur le poste.
        val dao = c.daos.nutrientValueDao()
        val valeurs = dao.getNutrientValues("std-1")
        assertTrue(valeurs.isNotEmpty())
        dao.insertNutrientValues(valeurs)
        assertEquals(avant, requetesEnvoi())
        assertFailsWith<SyncException> { dao.insertNutrientValues(listOf(valeurs.first().copy(value = 99.0))) }
        assertEquals(avant, requetesEnvoi())
        UserErrors.dismiss()
    }

    @Test
    fun decoupageDeLInstantane() = runBlocking {
        val texte = "{\"format\": \"vetnutri-catalog-snapshot\", \"tables\": {\n\"RECETTES\": [],\n\"FOOD\": [\n" +
                "{\"uuid\":\"a\",\"nameDef\":\"A\",\"_server\":{\"version\":1}},\n{\"uuid\":\"b\",\"nameDef\":\"B\"}\n],\n" +
                "\"NUTRIENT_VALUES\": [\n{\"refAliment\":\"a\",\"nutrientLabel\":\"Ca\",\"value\":1.0}\n]\n}}\n"
        val source = InstantaneTexte(texte)
        fun lignes(table: String): List<String> = buildList { runBlocking { source.parcourir(table) { add(it) } } }
        assertEquals(2, lignes("FOOD").size)
        assertTrue(lignes("FOOD").first().contains("\"uuid\":\"a\""))
        assertTrue(lignes("RECETTES").isEmpty())
        assertTrue(lignes("EQUATIONS").isEmpty())
        assertTrue(lignes("NUTRIENT_VALUES").single().contains("\"nutrientLabel\":\"Ca\""))

        // Catalogue décodé : clés, valeurs nutritives compactes, colonnes serveur gardées à part.
        val contenu = CatalogueEnLigne { InstantaneTexte(texte) }.contenu()
        assertEquals(setOf("a", "b"), contenu.table(CodecsEnLigne.FOOD)!!.parCle.values.map { it.uuid }.toSet())
        assertEquals(1.0, contenu.valeurs.pour("a").single().value)
        assertEquals(1L, contenu.serveur["FOOD"]?.get("a")?.version?.toLong())
    }
}
