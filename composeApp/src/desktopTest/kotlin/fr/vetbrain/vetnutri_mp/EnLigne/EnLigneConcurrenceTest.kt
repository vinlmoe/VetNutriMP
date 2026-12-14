package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.PreferencesApplication
import fr.vetbrain.vetnutri_mp.Data.WeightDate
import fr.vetbrain.vetnutri_mp.DataBase.Mappers.toEntity
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.FauxServeur
import fr.vetbrain.vetnutri_mp.Sync.ReseauException
import fr.vetbrain.vetnutri_mp.Sync.configurerClientSync
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.ViewModel.EtatSessionWeb
import fr.vetbrain.vetnutri_mp.ViewModel.SessionWebViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.http.HttpMethod
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * Version web face aux écritures faites ailleurs et aux pannes : chaque enregistrement part sur la
 * version où la saisie a été faite (jamais sur celle relue depuis), la modification de l'identité
 * ne renvoie pas les consultations, une réponse perdue ne crée pas de doublon, une coupure du
 * navigateur (kotlin.Error) devient une erreur réseau, la session perdue ramène à la connexion et
 * la déconnexion n'est affichée que si le serveur l'a faite.
 */
class EnLigneConcurrenceTest {

    private val serveur = FauxServeur()

    /** Panne à simuler sur la requête suivante qui correspond. */
    private enum class Panne { AUCUNE, AVANT_ENVOI, REPONSE_PERDUE }

    private var panne = Panne.AUCUNE
    private var panneSur: (String) -> Boolean = { true }

    /** Client du faux serveur, avec les pannes du navigateur (fetch échoue par un kotlin.Error). */
    private fun client(): HttpClient {
        val traiter = serveur.engine.config.requestHandlers.single()
        return HttpClient(MockEngine { requete ->
            val chemin = "${requete.method.value} ${requete.url.encodedPath.removePrefix("/api/v1")}"
            val p = panne.takeIf { panneSur(chemin) } ?: Panne.AUCUNE
            if (p == Panne.AVANT_ENVOI) {
                panne = Panne.AUCUNE
                throw Error("Fail to fetch")
            }
            val reponse = traiter(this, requete)
            if (p == Panne.REPONSE_PERDUE) {
                panne = Panne.AUCUNE
                throw Error("Fail to fetch")
            }
            reponse
        }) { configurerClientSync() }
    }

    private suspend fun page(): ConteneurWeb {
        val c = ConteneurWeb(client(), "http://serveur.test")
        c.api.connecter("veto@test.invalid", "secret")
        c.magasin.charger(serveur.espace)
        return c
    }

    private suspend fun attendre(message: String, condition: () -> Boolean) {
        try {
            withTimeout(10_000) { while (!condition()) delay(10) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError(message, e)
        }
    }

    private fun texte(table: String, uuid: String, colonne: String) =
            serveur.ligne(table, """["$uuid"]""")?.row?.get(colonne)?.jsonPrimitive?.content

    @BeforeTest
    @AfterTest
    fun nettoyer() = UserErrors.dismiss()

    @Test
    fun saisieSurUneVersionDepasseeEstEnConflitMemeApresActualiser() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Rex Relu", ownerName = "Mme Martin")
        c.animaux.saveAnimal(animal)
        val ouverte = c.animaux.getAnimalById(animal.uuid)!!
        assertEquals(1L, ouverte.versionEnLigne)

        // Un autre poste change le propriétaire (v2) ; la page actualise, le formulaire reste ouvert.
        val autre = page()
        autre.animaux.saveAnimal(autre.animaux.getAnimalById(animal.uuid)!!.copy(ownerName = "Proprio Autre Poste"))
        c.magasin.rafraichir()
        assertEquals(2L, c.magasin.ligne("ANIMALS", MagasinEnLigne.cleSimple(animal.uuid))?.rowVersion)

        val saisie = ouverte.copy(race = "Beagle")
        assertFailsWith<ConflitEnLigneException> { c.animaux.saveAnimal(saisie) }
        // Second essai du même formulaire : toujours en conflit, rien n'est écrasé.
        assertFailsWith<ConflitEnLigneException> { c.animaux.saveAnimal(saisie) }
        assertEquals("Proprio Autre Poste", texte("ANIMALS", animal.uuid, "ownerName"))
        assertEquals("", texte("ANIMALS", animal.uuid, "race"))

        // Refaite sur la version relue, la modification passe et garde le propriétaire.
        c.animaux.saveAnimal(c.animaux.getAnimalById(animal.uuid)!!.copy(race = "Beagle"))
        assertEquals("Beagle", texte("ANIMALS", animal.uuid, "race"))
        assertEquals("Proprio Autre Poste", texte("ANIMALS", animal.uuid, "ownerName"))
    }

    @Test
    fun ficheGardeeALEcranSeModifieDeuxFoisSansFauxConflit() = runBlocking {
        // Fiche animal : « Sauvegarder » garde l'animal à l'écran avec la version lue à l'ouverture.
        val c = page()
        val animal = AnimalEv(nom = "Rex Deux Fois", ownerName = "Mme Martin")
        c.animaux.saveAnimal(animal)
        val ouverte = c.animaux.getAnimalById(animal.uuid)!!
        assertEquals(1L, ouverte.versionEnLigne)
        c.animaux.updateAnimal(ouverte.copy(ownerName = "Mme Dupré"))
        // Deuxième modification sur la même fiche (version 1, dépassée par ce poste seulement).
        c.animaux.updateAnimal(ouverte.copy(ownerName = "Mme Dupré-Lefèvre", summary = "Résumé"))
        assertEquals("Mme Dupré-Lefèvre", texte("ANIMALS", animal.uuid, "ownerName"))
        assertEquals("Résumé", texte("ANIMALS", animal.uuid, "summary"))

        // Une écriture faite ailleurs entre-temps reste un conflit.
        val autre = page()
        autre.animaux.saveAnimal(autre.animaux.getAnimalById(animal.uuid)!!.copy(race = "Beagle"))
        c.magasin.rafraichir()
        assertFailsWith<ConflitEnLigneException> { c.animaux.updateAnimal(ouverte.copy(ownerName = "Écrasé")) }
        assertEquals("Mme Dupré-Lefèvre", texte("ANIMALS", animal.uuid, "ownerName"))
        assertEquals("Beagle", texte("ANIMALS", animal.uuid, "race"))
    }

    @Test
    fun modifierLIdentiteNeRenvoiePasLesConsultations() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Minou Cabinet", specieId = "CHAT")
        c.animaux.saveAnimal(animal)
        val consultation = ConsultationEv(idAnim = animal.uuid, date = LocalDate(2026, 12, 1), observation = "Observation v1")
        c.consultations.saveConsultation(consultation)
        val fiche = c.animaux.getAnimalById(animal.uuid)!!
        assertEquals(1, fiche.consultations.size)

        val veto = page()
        veto.consultations.saveConsultation(
                veto.consultations.getConsultationById(consultation.uuid)!!.copy(observation = "Observation v2 du vétérinaire")
        )
        c.magasin.rafraichir()

        c.animaux.saveAnimal(fiche.copy(id = "C-7"))
        assertEquals("C-7", texte("ANIMALS", animal.uuid, "id"))
        assertEquals("Observation v2 du vétérinaire", texte("CONSULTATIONS", consultation.uuid, "observation"))
        assertEquals(2L, serveur.ligne("CONSULTATIONS", """["${consultation.uuid}"]""")!!.rowVersion)
    }

    @Test
    fun peseeSupprimeeAilleursNEstPasRecreee() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Rex")
        animal.weightHistory += fr.vetbrain.vetnutri_mp.Data.WeightDate(refAnimal = animal.uuid, date = LocalDate(2026, 1, 1), value = 30.0)
        c.animaux.saveAnimal(animal)
        val fiche = c.animaux.getAnimalById(animal.uuid)!!
        serveur.ecrireDirectement("WEIGHT", CodecsEnLigne.WEIGHT.ligne(animal.weightHistory.single().toEntity()), deleted = true)
        c.magasin.rafraichir()
        c.animaux.saveAnimal(fiche.copy(nom = "Rex II"))
        assertTrue(serveur.vivantes("WEIGHT").isEmpty())
    }

    @Test
    fun consultationOuverteAvantUneEcritureAilleursEstEnConflit() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Mina")
        c.animaux.saveAnimal(animal)
        val consultation = ConsultationEv(idAnim = animal.uuid, date = LocalDate(2026, 12, 1), objectConsult = "Bilan", observation = "v1")
        c.consultations.saveConsultation(consultation)
        val ouverte = c.consultations.getConsultationById(consultation.uuid)!!
        assertEquals(1L, ouverte.versionEnLigne)

        // Écrit ailleurs pendant que le formulaire est ouvert ; « Actualiser » relit l'espace.
        val autre = page()
        autre.consultations.saveConsultation(autre.consultations.getConsultationById(consultation.uuid)!!.copy(observation = "v2 ailleurs"))
        c.magasin.rafraichir()
        assertEquals("v2 ailleurs", c.consultations.getConsultationById(consultation.uuid)!!.observation)

        val saisie = ouverte.copy(objectConsult = "Contrôle web").also { it.versionEnLigne = ouverte.versionEnLigne }
        assertFailsWith<ConflitEnLigneException> { c.consultations.saveConsultation(saisie) }
        assertEquals("v2 ailleurs", texte("CONSULTATIONS", consultation.uuid, "observation"))
        assertEquals("Bilan", texte("CONSULTATIONS", consultation.uuid, "objectConsult"))
        UserErrors.dismiss()

        // Reprise sur la version du serveur : enregistrée, l'écriture d'ailleurs est gardée.
        val reprise = c.consultations.getConsultationById(consultation.uuid)!!
        assertEquals(2L, reprise.versionEnLigne)
        c.consultations.saveConsultation(reprise.copy(objectConsult = "Contrôle web").also { it.versionEnLigne = reprise.versionEnLigne })
        assertEquals("Contrôle web", texte("CONSULTATIONS", consultation.uuid, "objectConsult"))
        assertEquals("v2 ailleurs", texte("CONSULTATIONS", consultation.uuid, "observation"))
    }

    @Test
    fun colonnesInchangeesGardentLaValeurDuServeur() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Rex")
        c.animaux.saveAnimal(animal)
        // Ligne écrite par une autre application : listes de prescription vides en "" (pas "[]").
        val consultation = ConsultationEv(idAnim = animal.uuid, date = LocalDate(2026, 12, 1))
        val ligne = CodecsEnLigne.CONSULTATIONS.ligne(consultation.toEntity(includeRelations = false)).toMutableMap()
        ligne["prescriptionSelectedConseilIdsJson"] = JsonPrimitive("")
        serveur.ecrireDirectement("CONSULTATIONS", kotlinx.serialization.json.JsonObject(ligne))
        c.magasin.rafraichir()

        c.consultations.saveConsultation(c.consultations.getConsultationById(consultation.uuid)!!.copy(observation = "Vu"))
        assertEquals("Vu", texte("CONSULTATIONS", consultation.uuid, "observation"))
        assertEquals("", texte("CONSULTATIONS", consultation.uuid, "prescriptionSelectedConseilIdsJson"))
    }

    @Test
    fun reponsePerdueNeCreePasDeDoublon() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Rex")
        c.animaux.saveAnimal(animal)
        val fiche = c.animaux.getAnimalById(animal.uuid)!!

        // Pesée : le serveur l'applique, la réponse est perdue ; l'utilisateur réessaie.
        fiche.weightHistory += WeightDate(refAnimal = animal.uuid, date = LocalDate(2026, 12, 13), value = 31.0)
        panneSur = { it == "POST /workspaces/${serveur.espace}/sync" }
        panne = Panne.REPONSE_PERDUE
        assertFailsWith<ReseauException> { c.animaux.saveAnimal(fiche) }
        assertTrue(UserErrors.current.value!!.contains("injoignable"))
        assertEquals(1, serveur.vivantes("WEIGHT").size)
        UserErrors.dismiss()
        c.animaux.saveAnimal(fiche)
        assertEquals(1, serveur.vivantes("WEIGHT").size)
        assertEquals(1, c.animaux.getAnimalById(animal.uuid)!!.weightHistory.size)

        // Nouvelle consultation : même chose.
        val consultation = ConsultationEv(idAnim = animal.uuid, objectConsult = "Contrôle")
        panne = Panne.REPONSE_PERDUE
        assertFailsWith<ReseauException> { c.consultations.saveConsultation(consultation) }
        UserErrors.dismiss()
        c.consultations.saveConsultation(consultation)
        assertEquals(1, serveur.vivantes("CONSULTATIONS").size)
    }

    @Test
    fun coupureDuNavigateurDevientUneErreurReseau() = runBlocking {
        val c = ConteneurWeb(client(), "http://serveur.test")
        panne = Panne.AVANT_ENVOI
        assertFailsWith<ReseauException> { c.api.connecter("veto@test.invalid", "secret") }

        // Connexion coupée : le bouton redevient actif avec un message, et l'essai suivant passe.
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        panne = Panne.AVANT_ENVOI
        session.demarrer()
        attendre("connexion affichée") { session.etat.value is EtatSessionWeb.Connexion }
        assertNotNull((session.etat.value as EtatSessionWeb.Connexion).erreur)
        panne = Panne.AVANT_ENVOI
        session.connecter("veto@test.invalid", "secret", "")
        attendre("erreur affichée") { (session.etat.value as? EtatSessionWeb.Connexion)?.let { !it.enCours && it.erreur != null } == true }
        session.connecter("veto@test.invalid", "secret", "")
        attendre("espace ouvert") { session.etat.value is EtatSessionWeb.EspaceOuvert }
    }

    @Test
    fun sessionPerdueRameneALaConnexion() = runBlocking {
        val c = ConteneurWeb(client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.connecter("veto@test.invalid", "secret", "")
        attendre("espace ouvert") { session.etat.value is EtatSessionWeb.EspaceOuvert }
        val animal = AnimalEv(nom = "Rex")
        c.animaux.saveAnimal(animal)
        val fiche = c.animaux.getAnimalById(animal.uuid)!!

        serveur.expirerSessions()
        fiche.weightHistory += WeightDate(refAnimal = animal.uuid, date = LocalDate(2026, 12, 13), value = 30.0)
        assertFailsWith<ApiException> { c.animaux.saveAnimal(fiche) }
        attendre("retour à la connexion") { session.etat.value is EtatSessionWeb.Connexion }
        assertNotNull((session.etat.value as EtatSessionWeb.Connexion).erreur)
        assertNull(c.magasin.espace)
        assertTrue(c.magasin.lignes("ANIMALS").isEmpty())
        // Pas de dialogue « Connexion requise » en plus de l'écran de connexion.
        assertNull(UserErrors.current.value)
    }

    @Test
    fun deconnexionAfficheeSeulementSiLeServeurLAFaite() = runBlocking {
        val c = ConteneurWeb(client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.connecter("veto@test.invalid", "secret", "")
        attendre("espace ouvert") { session.etat.value is EtatSessionWeb.EspaceOuvert }
        c.animaux.saveAnimal(AnimalEv(nom = "Rex"))

        // Réseau coupé : la session reste ouverte sur le serveur, la page le dit et reste dans l'espace.
        panneSur = { it == "POST /auth/logout" }
        panne = Panne.AVANT_ENVOI
        session.deconnecter()
        attendre("échec signalé") { UserErrors.current.value != null }
        assertTrue(session.etat.value is EtatSessionWeb.EspaceOuvert)
        assertEquals(1, c.magasin.lignes("ANIMALS").size)
        assertEquals("csrf-1", c.api.profil().csrfToken) // la session du serveur est toujours valide

        // Réseau revenu : fermée sur le serveur, données oubliées.
        UserErrors.dismiss()
        session.deconnecter()
        attendre("déconnecté") { session.etat.value is EtatSessionWeb.Connexion }
        assertTrue(c.magasin.lignes("ANIMALS").isEmpty())
        val erreur = assertFailsWith<ApiException> { c.api.profil() }
        assertTrue(erreur.authentificationRequise)
        assertTrue(serveur.requetes.any { it == "${HttpMethod.Post.value} /auth/logout" })
    }

    // --- Version de base : jamais celle d'une relecture -------------------------------------

    @Test
    fun alimentOuvertAvantUneEcritureAilleursResteEnConflitApresRelecture() = runBlocking {
        val c = page()
        c.aliments.insertFood(AlimentEv(uuid = "p2", nom = "Pâtée", brand = "B0"))
        val ouvert = c.aliments.getFoodById("p2")!!

        val autre = page()
        autre.aliments.updateFood(autre.aliments.getFoodById("p2")!!.copy(brand = "Marque ailleurs"))
        // L'écran relit (rafraîchissement, liste, fiche) pendant que le formulaire reste ouvert.
        c.magasin.rafraichir()
        c.aliments.forceRefresh()
        c.aliments.getAllFoods()
        c.aliments.getFoodById("p2")

        assertFailsWith<ConflitEnLigneException> { c.aliments.updateFood(ouvert.copy(nom = "Pâtée renommée")) }
        assertEquals("Marque ailleurs", texte("FOOD", "p2", "brand"))
        assertEquals("Pâtée", texte("FOOD", "p2", "name"))
        UserErrors.dismiss()

        // Refaite sur la version du serveur (relue et affichée après le conflit) : enregistrée.
        c.aliments.updateFood(c.aliments.getFoodById("p2")!!.copy(nom = "Pâtée renommée"))
        assertEquals("Pâtée renommée", texte("FOOD", "p2", "name"))
        assertEquals("Marque ailleurs", texte("FOOD", "p2", "brand"))
    }

    @Test
    fun referentielOuvertPuisListeRelueResteEnConflit() = runBlocking {
        val c = page()
        val id = c.referentiels.saveReferenceEv(ReferenceEv(nom = "Adulte", description = "v1"))
        val ouvert = c.referentiels.getReferenceEvById(id)!!

        val autre = page()
        autre.referentiels.updateReferenceEv(autre.referentiels.getReferenceEvById(id)!!.copy(description = "v2 ailleurs"))
        c.magasin.rafraichir()
        c.referentiels.getAllReferenceEv()

        assertFailsWith<ConflitEnLigneException> { c.referentiels.updateReferenceEv(ouvert.copy(nom = "Adulte web")) }
        assertEquals("v2 ailleurs", texte("REFERENCE_EV", id, "description"))
        assertEquals("Adulte", texte("REFERENCE_EV", id, "nom"))
    }

    private suspend fun consultationAvecLigne(c: ConteneurWeb): Pair<AnimalEv, ConsultationEv> {
        for (id in listOf("x", "y", "z")) c.aliments.insertFood(AlimentEv(uuid = id, nom = "Aliment $id"))
        val animal = AnimalEv(nom = "Rex Ration")
        c.animaux.saveAnimal(animal)
        val consultation = ConsultationEv(idAnim = animal.uuid, date = LocalDate(2026, 12, 1), observation = "v1")
        val ration = Ration(idConsult = consultation.uuid, name = "Ration A")
        ration.alimentMutableList += AlimentRation(uuidUnif = "x", refAlimUnif = "x", quantite = 100.0, refRation = ration.uuid)
        consultation.rations += ration
        c.consultations.saveConsultation(consultation)
        return animal to consultation
    }

    private fun quantites(): Map<String?, Double?> = serveur.vivantes("ALIMENTS").associate {
        it["refAlimUnif"]?.jsonPrimitive?.content to it["quantity"]?.jsonPrimitive?.content?.toDouble()
    }

    private fun ConsultationEv.avecQuantite(id: String, quantite: Double): ConsultationEv = also { c ->
        val lignes = c.rations.single().alimentMutableList
        val i = lignes.indexOfFirst { it.refAlimUnif == id }
        lignes[i] = lignes[i].copy(quantite = quantite)
    }

    @Test
    fun lignesDeRationModifieesAilleursNeSontPasEcrasees() = runBlocking {
        val c = page()
        val (animal, consultation) = consultationAvecLigne(c)
        val ouverte = c.consultations.getConsultationById(consultation.uuid)!!

        // Ailleurs : x passe à 999, y est ajoutée.
        val autre = page()
        val chezAutre = autre.consultations.getConsultationById(consultation.uuid)!!.avecQuantite("x", 999.0)
        chezAutre.rations.single().let { r ->
            r.alimentMutableList += AlimentRation(uuidUnif = "y", refAlimUnif = "y", quantite = 50.0, refRation = r.uuid)
        }
        autre.consultations.saveConsultation(chezAutre)
        assertEquals(mapOf<String?, Double?>("x" to 999.0, "y" to 50.0), quantites())

        // Ici, l'écran relit la liste des consultations ; le formulaire ouvert avant enregistre x = 120.
        c.magasin.rafraichir()
        c.consultations.getConsultationsForAnimal(animal.uuid)
        assertFailsWith<ConflitEnLigneException> { c.consultations.saveConsultation(ouverte.avecQuantite("x", 120.0)) }
        assertEquals(mapOf<String?, Double?>("x" to 999.0, "y" to 50.0), quantites())
        UserErrors.dismiss()

        // Reprise sur la version relue ; entre-temps, z est ajoutée ailleurs : elle est gardée.
        val reprise = c.consultations.getConsultationById(consultation.uuid)!!
        val encore = autre.consultations.getConsultationById(consultation.uuid)!!
        encore.rations.single().let { r ->
            r.alimentMutableList += AlimentRation(uuidUnif = "z", refAlimUnif = "z", quantite = 7.0, refRation = r.uuid)
        }
        autre.consultations.saveConsultation(encore)
        c.magasin.rafraichir()
        c.consultations.getConsultationsForAnimal(animal.uuid)
        c.consultations.saveConsultation(reprise.avecQuantite("x", 120.0))
        assertEquals(mapOf<String?, Double?>("x" to 120.0, "y" to 50.0, "z" to 7.0), quantites())
    }

    @Test
    fun conflitNEnregistreRienDuLot() = runBlocking {
        val c = page()
        val (_, consultation) = consultationAvecLigne(c)
        val ouverte = c.consultations.getConsultationById(consultation.uuid)!!
        val autre = page()
        autre.consultations.saveConsultation(autre.consultations.getConsultationById(consultation.uuid)!!.copy(observation = "v2 ailleurs"))
        c.magasin.rafraichir()

        val saisie = ouverte.copy(observation = "v3 web")
        val nouvelle = Ration(idConsult = consultation.uuid, name = "Nouvelle ration web")
        nouvelle.alimentMutableList += AlimentRation(uuidUnif = "y", refAlimUnif = "y", quantite = 10.0, refRation = nouvelle.uuid)
        saisie.rations += nouvelle
        val avant = serveur.envoisAtomiques
        val e = assertFailsWith<ConflitEnLigneException> { c.consultations.saveConsultation(saisie) }
        assertEquals(fr.vetbrain.vetnutri_mp.Localization.translate("web.enregistrement.conflit"), e.message)
        assertTrue(serveur.envoisAtomiques > avant)
        assertEquals("v2 ailleurs", texte("CONSULTATIONS", consultation.uuid, "observation"))
        assertEquals(1, serveur.vivantes("RATIONS").size, "la nouvelle ration n'est pas créée")
        assertEquals(mapOf<String?, Double?>("x" to 100.0), quantites())
    }

    @Test
    fun preferencesDuPraticienOublieesALaDeconnexion() = runBlocking {
        val home = System.getProperty("user.home")
        val dossier = kotlin.io.path.createTempDirectory("prefs-web").toFile()
        System.setProperty("user.home", dossier.path)
        try {
            val c = ConteneurWeb(client(), "http://serveur.test")
            val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined, finDeSession = c::oublierPreferences)
            session.connecter("veto@test.invalid", "secret", "")
            attendre("espace ouvert") { session.etat.value is EtatSessionWeb.EspaceOuvert }
            val ouvert = session.etat.value as EtatSessionWeb.EspaceOuvert
            val app = c.application(ouvert.profil, ouvert.espace, kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined))
            app.preferencesRepository.savePreferences(PreferencesApplication(nomUtilisateur = "Dr A", numeroOrdre = "12345"))
            assertEquals("Dr A", app.preferencesRepository.getLoadedPreferences().nomUtilisateur)

            session.deconnecter()
            attendre("déconnecté") { session.etat.value is EtatSessionWeb.Connexion }
            val apres = app.preferencesRepository.getLoadedPreferences()
            assertEquals("", apres.nomUtilisateur)
            assertEquals("", apres.numeroOrdre)
            assertEquals("", c.application(ouvert.profil, ouvert.espace, kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined))
                    .preferencesRepository.also { it.loadPreferences() }.getLoadedPreferences().nomUtilisateur)
        } finally {
            System.setProperty("user.home", home)
            dossier.deleteRecursively()
        }
    }
}
