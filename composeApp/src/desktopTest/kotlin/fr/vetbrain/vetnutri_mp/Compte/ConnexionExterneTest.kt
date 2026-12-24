package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.EnLigne.ConteneurWeb
import fr.vetbrain.vetnutri_mp.Sync.BaseDeTest
import fr.vetbrain.vetnutri_mp.Sync.FauxServeur
import fr.vetbrain.vetnutri_mp.Sync.MemoireSessionStore
import fr.vetbrain.vetnutri_mp.Sync.SyncManager
import fr.vetbrain.vetnutri_mp.ViewModel.EtatSessionWeb
import fr.vetbrain.vetnutri_mp.ViewModel.SessionWebViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SyncViewModel
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive

/**
 * Connexion par Google ou Apple : version web (ticket rendu dans l'ancre de la page, inscription)
 * et application installée (navigateur du système, code de contrôle, attente, inscription).
 */
class ConnexionExterneTest {

    private val serveur = FauxServeur()
    private val scope = CoroutineScope(SupervisorJob())
    private val fermetures = mutableListOf<() -> Unit>()

    @AfterTest
    fun fermer() {
        fermetures.forEach { it() }
        scope.cancel()
    }

    private suspend fun attendre(message: String, condition: suspend () -> Boolean) {
        try {
            withTimeout(15_000) { while (!condition()) delay(10) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError(message, e)
        }
    }

    @Test
    fun codeDeControleCalculeCommeLeServeur() {
        // Valeurs de VetNutri\Auth\External\ExternalLogins::codeDeControle (PHP)
        val empreinte = ConnexionExterne.empreinte("secret-de-test")
        assertEquals("99c1a39298ff690e8e12a5a160d678aa948e4c053fe9c92d12a7beb9ea6cbaec", empreinte)
        assertEquals("6B51-5887", ConnexionExterne.codeDeControle(empreinte))
        val secret = ConnexionExterne.nouveauSecret()
        assertEquals(64, secret.length)
        assertTrue(secret != ConnexionExterne.nouveauSecret())
        assertEquals(
                "https://vetnutri.fr/api/v1/auth/external/apple/start?mode=app&handoff=$empreinte",
                FournisseursIdentite.adresseDebut("https://vetnutri.fr/", "apple", empreinte)
        )
    }

    @Test
    fun retourDeConnexionWebAvecInscription() = runBlocking {
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.demarrer(ticketExterne = "ticket-1")
        attendre("formulaire d'inscription") { (session.etat.value as? EtatSessionWeb.ConnexionExterne)?.inscription != null }
        val inscription = assertNotNull((session.etat.value as EtatSessionWeb.ConnexionExterne).inscription)
        assertEquals("veto@test.invalid", inscription.email)
        assertEquals("Camille Martin", inscription.nomPropose)
        session.chargerFournisseurs()
        attendre("fournisseurs") { session.fournisseurs.value == listOf("google", "apple") }

        // Case des conditions non cochée : rien ne part
        session.terminerConnexionExterne(inscription = InscriptionExterne("Dr Camille Martin", "veterinaire", conditionsAcceptees = false))
        assertNotNull((session.etat.value as EtatSessionWeb.ConnexionExterne).erreur)
        assertEquals(1, serveur.connexionsExternes.size)

        session.terminerConnexionExterne(inscription = InscriptionExterne("Dr Camille Martin", "veterinaire", conditionsAcceptees = true))
        attendre("espace ouvert") { session.etat.value is EtatSessionWeb.EspaceOuvert }
        val corps = serveur.connexionsExternes.last()
        assertEquals("ticket-1", corps["ticket"]!!.jsonPrimitive.content)
        assertTrue(corps["register"]!!.jsonPrimitive.boolean)
        assertEquals("Dr Camille Martin", corps["displayName"]!!.jsonPrimitive.content)
        assertEquals(VERSION_CONDITIONS, corps["termsVersion"]!!.jsonPrimitive.content)
        assertNull(corps["remember"], "une page web n'a pas de session durable")
    }

    @Test
    fun connexionParLeNavigateurProposeeAuxApplicationsSeulement() {
        assertEquals(listOf("vetnutri", "google"), ReponseFournisseurs(listOf("google"), appLink = true).pourApplication())
        assertEquals(listOf("google"), ReponseFournisseurs(listOf("google")).pourApplication(), "serveur antérieur")
        assertEquals("https://vetnutri.fr/telecharger", PagesLegales.telechargement(null))
    }

    @Test
    fun retourEnErreurAfficheSurLaConnexion() = runBlocking {
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.demarrer(erreurExterne = "external_login_cancelled")
        attendre("connexion") { session.etat.value is EtatSessionWeb.Connexion }
        assertNotNull((session.etat.value as EtatSessionWeb.Connexion).erreur)
        assertTrue(serveur.connexionsExternes.isEmpty())
    }

    @Test
    fun applicationAttendLeNavigateurPuisInscrit() = runBlocking {
        val base = BaseDeTest()
        val dossier = Files.createTempDirectory("vetnutri-externe").toString()
        val manager = SyncManager(base.store, MemoireSessionStore(), serveur::client, scope, antiRebondMs = 60_000, dossierTemporaire = dossier)
        fermetures += { manager.arreter(); base.fermerApres(scope); File(dossier).deleteRecursively() }
        assertNull(manager.definirServeur("http://127.0.0.1:8080"))
        val vm = SyncViewModel(manager, Dispatchers.Unconfined)
        fermetures += { vm.annulerConnexionExterne() }

        vm.chargerFournisseurs()
        attendre("fournisseurs") { vm.fournisseurs.value == listOf(FournisseursIdentite.NAVIGATEUR, "google", "apple") }

        serveur.externePret = false
        val ouvertes = mutableListOf<String>()
        vm.commencerConnexionExterne("google") { ouvertes += it }
        attendre("navigateur ouvert") { ouvertes.isNotEmpty() }
        val demande = assertNotNull(vm.connexionExterne.value).demande
        assertEquals("http://127.0.0.1:8080/api/v1/auth/external/google/start?mode=app&handoff=${demande.empreinte}", ouvertes.single())
        attendre("première attente") { serveur.connexionsExternes.isNotEmpty() }
        assertEquals(demande.secret, serveur.connexionsExternes.first()["handoff"]!!.jsonPrimitive.content)
        assertTrue(serveur.connexionsExternes.first()["remember"]!!.jsonPrimitive.boolean, "session durable de l'application")

        // Confirmé dans le navigateur : l'inscription est demandée
        serveur.externePret = true
        attendre("formulaire d'inscription") { vm.connexionExterne.value?.inscription != null }
        vm.inscrireExterne(InscriptionExterne("Dr Camille Martin", "enseignant", ecole = "", conditionsAcceptees = true))
        assertNotNull(vm.connexionExterne.value?.erreur, "établissement requis pour un enseignant")
        vm.inscrireExterne(InscriptionExterne("Dr Camille Martin", "enseignant", ecole = "École vétérinaire", conditionsAcceptees = true))
        attendre("connecté") { manager.etat.value.sessionOuverte }
        // L'écran se ferme juste après l'ouverture de la session, sur un autre fil
        attendre("écran refermé") { vm.connexionExterne.value == null }
        assertEquals("École vétérinaire", serveur.connexionsExternes.last()["school"]!!.jsonPrimitive.content)
    }
}
