package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.FauxServeur
import fr.vetbrain.vetnutri_mp.Sync.ReseauException
import fr.vetbrain.vetnutri_mp.Sync.configurerClientSync
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.ViewModel.BrouillonConsultation
import fr.vetbrain.vetnutri_mp.ViewModel.BrouillonPesee
import fr.vetbrain.vetnutri_mp.ViewModel.EtatSessionWeb
import fr.vetbrain.vetnutri_mp.ViewModel.FicheAnimalWebViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SessionWebViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.http.HttpMethod
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
        serveur.ecrireDirectement("WEIGHT", LignesEnLigne.lignePoids(animal.weightHistory.single()), deleted = true)
        c.magasin.rafraichir()
        c.animaux.saveAnimal(fiche.copy(nom = "Rex II"))
        assertTrue(serveur.vivantes("WEIGHT").isEmpty())
    }

    @Test
    fun ficheRelueApresActualiserEtFormulaireReprisApresConflit() = runBlocking {
        val c = page()
        val animal = AnimalEv(nom = "Mina")
        c.animaux.saveAnimal(animal)
        val consultation = ConsultationEv(idAnim = animal.uuid, date = LocalDate(2026, 12, 1), objectConsult = "Bilan", observation = "v1")
        c.consultations.saveConsultation(consultation)

        val fiche = FicheAnimalWebViewModel(c.animaux, c.consultations, Dispatchers.Unconfined, c.magasin.version)
        fiche.charger(animal.uuid)
        attendre("fiche chargée") { fiche.consultations.value.size == 1 }
        val brouillon = fiche.brouillon(fiche.consultations.value.single()).copy(motif = "Contrôle web")

        // Écrit ailleurs pendant que le formulaire est ouvert ; « Actualiser » relit la fiche.
        val autre = page()
        autre.consultations.saveConsultation(autre.consultations.getConsultationById(consultation.uuid)!!.copy(observation = "v2 ailleurs"))
        c.magasin.rafraichir()
        attendre("fiche relue") { fiche.consultations.value.single().observation == "v2 ailleurs" }

        var repris: BrouillonConsultation? = null
        var conflit = false
        fiche.enregistrerConsultation(brouillon, surConflit = { conflit = true; repris = it }) {}
        attendre("conflit signalé") { conflit }
        assertEquals("v2 ailleurs", texte("CONSULTATIONS", consultation.uuid, "observation"))
        assertEquals("Bilan", texte("CONSULTATIONS", consultation.uuid, "objectConsult"))
        val formulaire = assertNotNull(repris)
        assertEquals("v2 ailleurs", formulaire.observation)
        assertEquals(2L, formulaire.versionEnLigne)

        // Le formulaire repris s'enregistre.
        var fini = false
        fiche.enregistrerConsultation(formulaire.copy(motif = "Contrôle web")) { fini = true }
        attendre("enregistrée") { fini }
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
        val ligne = LignesEnLigne.ligneConsultation(consultation).toMutableMap()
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
        val fiche = FicheAnimalWebViewModel(c.animaux, c.consultations, Dispatchers.Unconfined, c.magasin.version)
        fiche.charger(animal.uuid)
        attendre("fiche chargée") { fiche.animal.value != null }

        // Pesée : le serveur l'applique, la réponse est perdue ; l'utilisateur réessaie.
        val pesee = BrouillonPesee(date = "13/12/2026", poids = "31")
        panneSur = { it == "POST /workspaces/${serveur.espace}/sync" }
        panne = Panne.REPONSE_PERDUE
        var fini = false
        fiche.ajouterPesee(pesee) { fini = true }
        attendre("échec signalé") { !fiche.enregistrement.value }
        assertFalse(fini)
        assertTrue(UserErrors.current.value!!.contains("injoignable"))
        assertEquals(1, serveur.vivantes("WEIGHT").size)
        fiche.ajouterPesee(pesee) { fini = true }
        attendre("pesée enregistrée") { fini }
        assertEquals(1, serveur.vivantes("WEIGHT").size)
        assertEquals(1, fiche.animal.value!!.weightHistory.size)

        // Nouvelle consultation : même chose.
        val brouillon = fiche.nouveauBrouillon().copy(motif = "Contrôle")
        panne = Panne.REPONSE_PERDUE
        fini = false
        fiche.enregistrerConsultation(brouillon) { fini = true }
        attendre("échec signalé") { !fiche.enregistrement.value }
        assertFalse(fini)
        fiche.enregistrerConsultation(brouillon) { fini = true }
        attendre("consultation enregistrée") { fini }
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
        val fiche = FicheAnimalWebViewModel(c.animaux, c.consultations, Dispatchers.Unconfined, c.magasin.version)
        fiche.charger(animal.uuid)
        attendre("fiche chargée") { fiche.animal.value != null }

        serveur.expirerSessions()
        fiche.ajouterPesee(BrouillonPesee(date = "13/12/2026", poids = "30")) {}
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
}
