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
    fun resumesDesConsultationsEtEnfantsParFiche() = runBlocking {
        val c = page()
        val animaux = (1..5).map { AnimalEv(nom = "Animal $it") }
        animaux.forEach { c.animaux.saveAnimal(it) }
        // Deux consultations pour le premier, une pour le deuxième, aucune pour les autres.
        c.consultations.saveConsultation(ConsultationEv(idAnim = animaux[0].uuid, date = LocalDate(2026, 3, 1),
                keywordIds = mutableListOf("mc-1")))
        c.consultations.saveConsultation(ConsultationEv(idAnim = animaux[0].uuid, date = LocalDate(2026, 11, 2),
                keywordIds = mutableListOf("mc-2", "mc-1")))
        c.consultations.saveConsultation(ConsultationEv(idAnim = animaux[1].uuid, date = LocalDate(2026, 5, 4)))
        val fiche = c.animaux.getAnimalById(animaux[1].uuid)!!
        fiche.weightHistory += WeightDate(refAnimal = fiche.uuid, date = LocalDate(2026, 5, 4), value = 8.0)
        c.animaux.saveAnimal(fiche)

        // Page neuve (liste des animaux) : une lecture, sans rations ni aliments.
        val p = page()
        val resumes = p.consultations.getConsultationSummaries()
        assertEquals(setOf(animaux[0].uuid, animaux[1].uuid), resumes.keys)
        assertEquals(setOf("mc-1", "mc-2"), resumes.getValue(animaux[0].uuid).keywordIds)
        assertEquals(LocalDate(2026, 11, 2), resumes.getValue(animaux[0].uuid).derniereDate)
        assertEquals(LocalDate(2026, 5, 4), resumes.getValue(animaux[1].uuid).derniereDate)
        // Enfants par fiche (index par parent) : chacun les siens, à jour après une écriture.
        val liste = p.animaux.getAllAnimals().associateBy { it.uuid }
        assertEquals(listOf(8.0), liste.getValue(animaux[1].uuid).weightHistory.map { it.value })
        assertTrue(liste.getValue(animaux[0].uuid).weightHistory.isEmpty())
        assertEquals(2, p.consultations.getConsultationsForAnimal(animaux[0].uuid).size)
        assertEquals(1, p.consultations.getConsultationsForAnimal(animaux[1].uuid).size)
        assertTrue(p.consultations.getConsultationsForAnimal(animaux[2].uuid).isEmpty())
        p.consultations.saveConsultation(ConsultationEv(idAnim = animaux[2].uuid, date = LocalDate(2026, 12, 1)))
        assertEquals(1, p.consultations.getConsultationsForAnimal(animaux[2].uuid).size)
        assertEquals(LocalDate(2026, 12, 1), p.consultations.getConsultationSummaries().getValue(animaux[2].uuid).derniereDate)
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
        // Le refus nomme la fiche (utile dans le journal d'un import de plusieurs aliments).
        val refus = assertFailsWith<SyncException> { c.aliments.updateFood(complet.copy(nom = "Modifié")) }
        assertTrue("Aliment standard" in refus.message.orEmpty(), refus.message)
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

    /** Base partagée de [n] aliments `std-1`… (calcium = numéro de l'aliment). */
    private suspend fun cataloguePartage(n: Int) {
        BaseDeTest().use { source ->
            val lignes = ArrayList<Triple<String, kotlinx.serialization.json.JsonObject, InfosServeur?>>()
            for (i in 1..n) {
                source.aliment("std-$i", "Aliment $i", calcium = i.toDouble())
                lignes += Triple("FOOD", source.store.lireLigne("FOOD", "[\"std-$i\"]")!!, InfosServeur(1, false, null))
                // Libellé enregistré par l'application (celui de l'énumération), comme dans la base réelle.
                source.store.lireEnfants("NUTRIENT_VALUES", "refAliment", "std-$i").forEach { ligne ->
                    val libelle = (ligne["nutrientLabel"] as kotlinx.serialization.json.JsonPrimitive).content
                    val enregistre = NutrientResolver.AllNutrientResolver(libelle)?.label ?: libelle
                    lignes += Triple("NUTRIENT_VALUES", kotlinx.serialization.json.JsonObject(ligne + ("nutrientLabel" to kotlinx.serialization.json.JsonPrimitive(enregistre))), null)
                }
            }
            serveur.catalogue = lignes
        }
    }

    @Test
    fun valeursNutritionnellesLuesALaDemande() = runBlocking {
        cataloguePartage(60)
        val calcium = assertNotNull(NutrientResolver.AllNutrientResolver("Calcium"))
        val c = page()
        // Ouverture et liste : instantané allégé, aucune valeur nutritionnelle lue.
        assertEquals(60, c.aliments.getAllFoodsLight().size)
        assertEquals(1, serveur.telechargementsInstantaneAllege)
        assertEquals(1, serveur.telechargementsInstantane)
        assertEquals(0, serveur.appelsValeursNutritives)
        assertTrue(c.daos.nutrientValueDao().getDistinctNutrientLabels().contains(calcium.label))
        assertEquals(0, serveur.appelsValeursNutritives)
        // Fiche d'un aliment : ses valeurs seulement, gardées pour la page.
        assertEquals(7.0, c.aliments.getFoodById("std-7")!!.valMap[calcium]?.value)
        assertEquals(listOf("std-7"), serveur.alimentsDemandes)
        c.aliments.getFoodById("std-7")
        assertEquals(1, serveur.appelsValeursNutritives)
        // Aliments d'une ration : un seul appel pour ceux qui manquent.
        val ration = c.aliments.getFoodsByUuids(listOf("std-7", "std-8", "std-9"))
        assertEquals(listOf(7.0, 8.0, 9.0), listOf("std-7", "std-8", "std-9").map { ration.getValue(it).valMap[calcium]?.value })
        assertEquals(2, serveur.appelsValeursNutritives)
        assertEquals(listOf("std-7", "std-8", "std-9"), serveur.alimentsDemandes)
        // Tri ou filtre d'une longue liste par un nutriment : la colonne, en un appel, relue du cache ensuite.
        val tous = (1..60).map { "std-$it" }
        val colonne = c.aliments.loadNutrientsForFoods(tous, listOf(calcium))
        assertEquals(60, colonne.size)
        assertEquals(42.0, colonne.getValue("std-42")[calcium])
        c.aliments.loadNutrientsForFoods(tous, listOf(calcium))
        assertEquals(1, serveur.appelsColonneNutritive)
        assertEquals(2, serveur.appelsValeursNutritives)
        // Courte liste : les valeurs des aliments (déjà connues pour trois d'entre eux).
        assertEquals(8.0, c.aliments.loadNutrientsForFoods(listOf("std-7", "std-8"), listOf(calcium)).getValue("std-8")[calcium])
        assertEquals(1, serveur.appelsColonneNutritive)
        assertEquals(2, serveur.appelsValeursNutritives)
        // Un aliment personnel n'interroge jamais la base partagée.
        c.aliments.insertFood(fr.vetbrain.vetnutri_mp.Data.AlimentEv(uuid = "perso-1", nom = "Pâtée maison"))
        val avant = serveur.appelsValeursNutritives
        assertNotNull(c.aliments.getFoodById("perso-1"))
        assertEquals(avant, serveur.appelsValeursNutritives)
    }

    @Test
    fun serveurSansInstantaneAllegeLitLInstantaneComplet() = runBlocking {
        cataloguePartage(3)
        serveur.instantaneAllegeDisponible = false
        val calcium = assertNotNull(NutrientResolver.AllNutrientResolver("Calcium"))
        val c = page()
        assertEquals(2.0, c.aliments.getFoodById("std-2")!!.valMap[calcium]?.value)
        assertEquals(1, serveur.telechargementsInstantane)
        assertEquals(0, serveur.telechargementsInstantaneAllege)
        assertEquals(0, serveur.appelsValeursNutritives)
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

    @Test
    fun nouvelleVersionPublieeRelueSansRechargerLaPage() = runBlocking {
        fun instantane(vararg noms: String) = "{\"format\": \"vetnutri-catalog-snapshot\", \"tables\": {\n\"FOOD\": [\n" +
                noms.mapIndexed { i, n -> "{\"uuid\":\"f$i\",\"nameDef\":\"$n\"}" }.joinToString(",\n") + "\n]\n}}\n"
        var version: Int? = 1
        var texte = instantane("k/d v1")
        var lectures = 0
        val catalogue = CatalogueEnLigne(versionPubliee = { version }) { lectures++; InstantaneTexte(texte) }
        fun noms(c: CatalogueEnLigne.Contenu) = c.table(CodecsEnLigne.FOOD)!!.parCle.values.map { it.nameDef }

        // Avant le premier chargement, puis sans nouvelle version : rien à relire.
        assertEquals(false, catalogue.actualiser())
        assertEquals(listOf("k/d v1"), noms(catalogue.contenu()))
        assertEquals(false, catalogue.actualiser())
        assertEquals(1, lectures)

        // Une révision est publiée : la page la voit à l'actualisation suivante.
        version = 2
        texte = instantane("k/d v1", "k/d v2")
        assertEquals(true, catalogue.actualiser())
        assertEquals(listOf("k/d v1", "k/d v2"), noms(catalogue.contenu()))
        assertEquals(false, catalogue.actualiser())
        assertEquals(2, lectures)

        // Version illisible (réseau) : le contenu connu reste.
        version = null
        assertEquals(false, catalogue.actualiser())
        assertEquals(listOf("k/d v1", "k/d v2"), noms(catalogue.contenu()))
    }

    /** Fichier exporté d'un autre compte du site : ses identifiants y sont pris, l'import les renouvelle. */
    @Test
    fun ficheDUnAutreCompteImporteeSousDeNouveauxIdentifiants() = runBlocking<Unit> {
        val animal = "11111111-aaaa-4aaa-8aaa-000000000001"
        val consultation = "22222222-aaaa-4aaa-8aaa-000000000002"
        val ration = "33333333-aaaa-4aaa-8aaa-000000000003"
        val aliment = "44444444-aaaa-4aaa-8aaa-000000000004"
        val pesee = "55555555-aaaa-4aaa-8aaa-000000000005"
        serveur.identifiantsPris += listOf(animal, consultation, ration, aliment, pesee)
        val c = page()
        c.aliments.insertFood(fr.vetbrain.vetnutri_mp.Data.AlimentEv(uuid = "66666666-aaaa-4aaa-8aaa-000000000006", nom = "À moi"))
        val export = kotlinx.serialization.json.Json { encodeDefaults = true; explicitNulls = false }.encodeToString(
                fr.vetbrain.vetnutri_mp.Data.ApiEnvelope.serializer(),
                fr.vetbrain.vetnutri_mp.Data.ApiEnvelope(
                        version = "3", generatedAtEpochMs = 0,
                        animals = listOf(fr.vetbrain.vetnutri_mp.Data.AnimalApi(
                                uuid = animal, name = "Rex", isDead = false, sexId = 1, specieId = "CHIEN",
                                ownerName = "", breed = "", summary = "",
                                weights = listOf(fr.vetbrain.vetnutri_mp.Data.WeightEntryApi(pesee, LocalDate(2026, 12, 1), 12.5)),
                                consultations = listOf(fr.vetbrain.vetnutri_mp.Data.ConsultationApi(
                                        uuid = consultation, date = LocalDate(2026, 12, 1), prescriptionSelectedRationIds = listOf(ration),
                                        rations = listOf(fr.vetbrain.vetnutri_mp.Data.RationApi(
                                                uuid = ration, consultationId = consultation, name = "Ration", coef = 1.0, isCurrent = true,
                                                number = 1, specie = "CHIEN", isRecipe = false, description = "",
                                                items = listOf(
                                                        fr.vetbrain.vetnutri_mp.Data.RationItemApi("77777777-aaaa-4aaa-8aaa-000000000007", aliment, 50.0, 1.0),
                                                        fr.vetbrain.vetnutri_mp.Data.RationItemApi("88888888-aaaa-4aaa-8aaa-000000000008", "66666666-aaaa-4aaa-8aaa-000000000006", 20.0, 1.0)
                                                )
                                        ))
                                ))
                        )),
                        foods = listOf(
                                fr.vetbrain.vetnutri_mp.Data.FoodApi(uuid = aliment, name = "Aliment du confrère"),
                                fr.vetbrain.vetnutri_mp.Data.FoodApi(uuid = "66666666-aaaa-4aaa-8aaa-000000000006", name = "Autre nom")
                        )
                ))
        // Deux imports du même fichier : une seule fiche, aucun message d'échec
        fr.vetbrain.vetnutri_mp.Utils.UserErrors.dismiss()
        repeat(2) {
            val nombres = c.exportImport.importerFichier(export, sansReecrire = true)
            assertEquals(0, nombres.errorCount)
            assertEquals(1, nombres.animals)
        }
        assertEquals(null, fr.vetbrain.vetnutri_mp.Utils.UserErrors.current.value)
        val prefixe = "import-${serveur.espace}-"
        val fiche = page().animaux.getAllAnimals().single().let { assertNotNull(page().animaux.getAnimalById(it.uuid)) }
        assertEquals(prefixe + animal, fiche.uuid)
        assertEquals(12.5, fiche.weightHistory.single().value)
        val importee = assertNotNull(page().consultations.getConsultationById(prefixe + consultation))
        assertEquals(listOf(prefixe + ration), importee.prescriptionSelectedRationIds.toList())
        assertEquals(setOf(prefixe + aliment, "66666666-aaaa-4aaa-8aaa-000000000006"),
                importee.rations.single().alimentMutableList.mapNotNull { it.aliment?.uuid }.toSet())
        assertEquals("À moi", page().aliments.getFoodById("66666666-aaaa-4aaa-8aaa-000000000006")?.nom, "aliment déjà connu : cité, pas réécrit")

        // « Importer des animaux » reconnaît cet export, comme l'ancien fichier d'animaux
        assertTrue(fr.vetbrain.vetnutri_mp.Data.estExportDeLApplication(export))
        assertEquals(false, fr.vetbrain.vetnutri_mp.Data.estExportDeLApplication("""[{"nom":"Rex"}]"""))
        assertEquals(false, fr.vetbrain.vetnutri_mp.Data.estExportDeLApplication("pas du JSON"))
    }

    @Test
    fun actualiserLEspaceRelitLaBasePartageePubliee() = runBlocking {
        cataloguePartage(2)
        val c = page()
        assertNotNull(c.aliments.getFoodById("std-1"))
        val avant = serveur.telechargementsInstantaneAllege
        c.magasin.rafraichir()
        assertEquals(avant, serveur.telechargementsInstantaneAllege, "même version : pas de relecture")
        cataloguePartage(3)
        serveur.versionCatalogue++
        c.magasin.rafraichir()
        assertEquals(avant + 1, serveur.telechargementsInstantaneAllege)
        assertEquals("Aliment 3", c.aliments.getFoodById("std-3")?.nom)
    }

    @Test
    fun ficheDeLectureDUnCasEnUnSeulEnvoi() = runBlocking<Unit> {
        val c = page()
        val export = kotlinx.serialization.json.Json { encodeDefaults = true; explicitNulls = false }.encodeToString(
                fr.vetbrain.vetnutri_mp.Data.ApiEnvelope.serializer(),
                fr.vetbrain.vetnutri_mp.Data.ApiEnvelope(
                        version = "3", generatedAtEpochMs = 0,
                        animals = listOf(fr.vetbrain.vetnutri_mp.Data.AnimalApi(
                                uuid = "cas-animal", name = "Rex", isDead = false, sexId = 1, specieId = "CHIEN",
                                ownerName = "", breed = "", summary = "",
                                weights = listOf(fr.vetbrain.vetnutri_mp.Data.WeightEntryApi("cas-pesee", kotlinx.datetime.LocalDate(2026, 12, 1), 12.5)),
                                consultations = (1..3).map { n ->
                                    fr.vetbrain.vetnutri_mp.Data.ConsultationApi(uuid = "cas-consult-$n", date = kotlinx.datetime.LocalDate(2026, 12, n), rations = listOf(
                                            fr.vetbrain.vetnutri_mp.Data.RationApi(uuid = "cas-ration-$n", consultationId = "cas-consult-$n", name = "Ration $n", coef = 1.0,
                                                    isCurrent = true, number = 1, specie = "CHIEN", isRecipe = false, description = "",
                                                    items = (1..6).map { fr.vetbrain.vetnutri_mp.Data.RationItemApi("cas-ligne-$n-$it", "cas-aliment-$it", 50.0, 1.0) })
                                    ))
                                }
                        )),
                        foods = (1..6).map { fr.vetbrain.vetnutri_mp.Data.FoodApi(uuid = "cas-aliment-$it", name = "Aliment du cas $it") }
                ))
        // Fiche de lecture d'un cas : un seul envoi pour l'import, un seul pour le retrait (au lieu
        // d'un aller-retour par aliment, par consultation…).
        var envois = requetesEnvoi()
        c.exportImport.groupe.grouper { c.exportImport.importAll(export) }
        assertEquals(1, requetesEnvoi() - envois)
        assertEquals(3, assertNotNull(c.animaux.getAnimalById("cas-animal")).consultations.size)
        assertEquals("Aliment du cas 6", c.aliments.getFoodById("cas-aliment-6")?.nom)
        // Choisir une consultation de la fiche : relue par son identifiant, avec sa ration
        (1..3).forEach { n ->
            val relue = assertNotNull(c.consultations.getConsultationById("cas-consult-$n"), "consultation $n")
            assertEquals("Ration $n", relue.rations.single().name)
            assertEquals(6, relue.rations.single().alimentMutableList.size)
        }

        // Ouverture réelle d'un cas reçu par l'application : import par le modèle de notation, puis relecture
        val notation = fr.vetbrain.vetnutri_mp.ViewModel.ExamGradingViewModel(c.notation, c.exportImport,
                fr.vetbrain.vetnutri_mp.Service.FileService(), c.aliments, c.referentiels, c.animaux)
        repeat(2) { fois ->
            val fini = kotlinx.coroutines.CompletableDeferred<Pair<String?, String?>>()
            notation.importerCasRecu("0f8fad5b-d9cb-469f-a165-70867728950e", export, lecture = true) { id, erreur -> fini.complete(id to erreur) }
            val (idLecture, erreur) = kotlinx.coroutines.withTimeout(30_000) { fini.await() }
            assertEquals(null, erreur)
            val fiche = assertNotNull(c.animaux.getAnimalById(assertNotNull(idLecture)), "fiche de lecture relue (ouverture ${fois + 1})")
            assertEquals(3, fiche.consultations.size)
            // Retour de la fiche : elle est retirée ; l'ouverture suivante la réimporte
            val retiree = kotlinx.coroutines.CompletableDeferred<Unit>()
            notation.retirerFichesDeLecture { retiree.complete(Unit) }
            kotlinx.coroutines.withTimeout(30_000) { retiree.await() }
            assertEquals(null, c.animaux.getAnimalById(idLecture), "fiche de lecture retirée au retour")
        }

        // Cas rouvert : l'ancienne fiche de lecture retirée et la nouvelle importée dans le même envoi
        c.exportImport.groupe.grouper {
            c.animaux.deleteAnimal(assertNotNull(c.animaux.getAnimalById("cas-animal")))
            c.exportImport.importAll(export)
        }
        assertEquals(3, assertNotNull(c.animaux.getAnimalById("cas-animal"), "fiche réimportée sur la même page").consultations.size)
        assertEquals(3, assertNotNull(page().animaux.getAnimalById("cas-animal"), "fiche réimportée au serveur").consultations.size)

        envois = requetesEnvoi()
        c.exportImport.groupe.grouper {
            c.animaux.deleteAnimal(assertNotNull(c.animaux.getAnimalById("cas-animal")))
            (1..6).forEach { c.aliments.deleteFood("cas-aliment-$it") }
        }
        assertEquals(1, requetesEnvoi() - envois)
        assertEquals(null, c.animaux.getAnimalById("cas-animal"))
        assertEquals(null, c.aliments.getFoodById("cas-aliment-1"))
        // Une nouvelle page ne retrouve rien : le retrait est bien parti au serveur
        val nouvellePage = page()
        assertEquals(null, nouvellePage.animaux.getAnimalById("cas-animal"))

        // Cas rouvert après un rechargement du site : la fiche retirée par la page précédente revient entière
        nouvellePage.exportImport.groupe.grouper { nouvellePage.exportImport.importAll(export) }
        val rouverte = assertNotNull(nouvellePage.animaux.getAnimalById("cas-animal"), "fiche rouverte sur une nouvelle page")
        assertEquals(3, rouverte.consultations.size)
        (1..3).forEach { n ->
            val relue = assertNotNull(nouvellePage.consultations.getConsultationById("cas-consult-$n"), "consultation $n rouverte")
            assertEquals(6, relue.rations.single().alimentMutableList.size)
        }
        assertEquals("Aliment du cas 6", nouvellePage.aliments.getFoodById("cas-aliment-6")?.nom)
        assertNotNull(page().animaux.getAnimalById("cas-animal"), "fiche rouverte au serveur")
    }

    /** « Importer des animaux » rend un animal supprimé lors d'une visite précédente. */
    @Test
    fun animalSupprimePuisReimporteALaVisiteSuivante() = runBlocking<Unit> {
        val premiere = page()
        val animal = fr.vetbrain.vetnutri_mp.Data.AnimalEv(nom = "Rex")
        premiere.animaux.saveAnimal(animal)
        val export = premiere.exportImport.exportWithSelection(
                fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository.ExportSelectionOptions(animalIds = setOf(animal.uuid))
        )
        premiere.animaux.deleteAnimal(assertNotNull(premiere.animaux.getAnimalById(animal.uuid)))

        val suivante = page()
        assertEquals(null, suivante.animaux.getAnimalById(animal.uuid))
        // Un simple enregistrement ne recrée pas une fiche supprimée ailleurs ; un import, si
        suivante.animaux.saveAnimal(animal)
        assertEquals(null, suivante.animaux.getAnimalById(animal.uuid))
        suivante.exportImport.importerFichier(export, sansReecrire = true)
        assertEquals("Rex", suivante.animaux.getAnimalById(animal.uuid)?.nom)
        assertEquals("Rex", page().animaux.getAnimalById(animal.uuid)?.nom)
    }
}
