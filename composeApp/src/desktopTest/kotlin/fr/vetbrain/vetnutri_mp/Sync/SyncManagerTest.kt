package fr.vetbrain.vetnutri_mp.Sync

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Parcours de l'interface (serveur, connexion, espace, envoi initial), anti-rebond, passage unique. */
class SyncManagerTest {

    private val serveur = FauxServeur()
    private val base = BaseDeTest()
    private val scope = CoroutineScope(SupervisorJob())
    private val dossier = Files.createTempDirectory("vetnutri-sync-manager").toString()
    private val manager = SyncManager(base.store, MemoireSessionStore(), serveur::client, scope, antiRebondMs = 300, dossierTemporaire = dossier)

    @AfterTest
    fun fermer() {
        manager.arreter()
        scope.cancel()
        base.close()
        java.io.File(dossier).deleteRecursively()
    }

    private suspend fun attendre(message: String, condition: suspend () -> Boolean) {
        withTimeout(10_000) {
            while (!condition()) delay(50)
        }
        assertTrue(condition(), message)
    }

    @Test
    fun parcoursCompletEtAntiRebond() = runBlocking<Unit> {
        base.inserer("ANIMALS", "uuid" to "an-1", "nom" to "Rex")
        assertNotNull(manager.definirServeur("http://exemple.test"), "http refusé hors de cet ordinateur")
        assertNull(manager.definirServeur("http://127.0.0.1:8080"))
        assertTrue(manager.connecter("admin@test.invalid", "secret") is ResultatConnexion.CodeRequis)
        assertTrue(manager.connecter("veto@test.invalid", "mauvais") is ResultatConnexion.Erreur)
        val connexion = manager.connecter("veto@test.invalid", "secret")
        assertTrue(connexion is ResultatConnexion.Connecte)
        assertEquals("ws-1", manager.etat.value.espacesDisponibles.single().id)
        assertNotNull(manager.choisirEspace("inconnu"))
        assertNull(manager.choisirEspace("ws-1"))
        assertTrue(manager.etat.value.associe)

        manager.envoyerDonneesLocales().join()
        val etat = manager.etat.value
        assertNull(etat.derniereErreur, etat.derniereErreur)
        assertTrue(etat.envoiInitialFait)
        assertEquals(1, serveur.vivantes("ANIMALS").size)
        assertEquals(0, etat.modificationsEnAttente)

        // Un passage à la fois : un second appel retourne le passage en cours.
        val premier = manager.synchroniserMaintenant()
        assertSame(premier, manager.synchroniserMaintenant())
        premier.join()

        // Modification locale : synchronisée après l'anti-rebond, sans action de l'utilisateur.
        manager.demarrer()
        base.executer("UPDATE ANIMALS SET nom = 'Rex II' WHERE uuid = 'an-1'")
        attendre("modification envoyée après l'anti-rebond") {
            serveur.vivantes("ANIMALS").single()["nom"].toString() == "\"Rex II\""
        }
        attendre("état relu") { !manager.etat.value.enCours && manager.etat.value.modificationsEnAttente == 0 }

        // Session expirée : reconnexion demandée, les modifications restent en attente.
        serveur.expirerSessions()
        base.executer("UPDATE ANIMALS SET nom = 'Rex III' WHERE uuid = 'an-1'")
        manager.synchroniserMaintenant().join()
        assertTrue(manager.etat.value.reconnexionRequise)
        assertEquals(1, manager.etat.value.modificationsEnAttente)
        assertTrue(manager.connecter("veto@test.invalid", "secret") is ResultatConnexion.Connecte)
        attendre("synchronisé après reconnexion") { serveur.vivantes("ANIMALS").single()["nom"].toString() == "\"Rex III\"" }

        // Dissociation : plus de suivi.
        manager.dissocier()
        base.executer("UPDATE ANIMALS SET nom = 'Hors ligne' WHERE uuid = 'an-1'")
        assertTrue(base.attente().isEmpty())
        assertTrue(!manager.etat.value.associe)
    }

    @Test
    fun annulerGardeLesModificationsEnAttente() = runBlocking<Unit> {
        repeat(50) { base.inserer("ANIMALS", "uuid" to "an-$it", "nom" to "Animal $it") }
        manager.definirServeur("http://localhost:8080")
        manager.connecter("veto@test.invalid", "secret")
        manager.choisirEspace("ws-1")
        val job = manager.envoyerDonneesLocales()
        manager.annuler()
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(!manager.etat.value.enCours)
        // Reprise : rien n'est perdu.
        manager.envoyerDonneesLocales().join()
        assertEquals(50, serveur.vivantes("ANIMALS").size)
        assertTrue(base.attente().isEmpty())
    }

    @Test
    fun passagesDeNaturesDifferentesEtAntiRebondApresDissociation() = runBlocking<Unit> {
        base.inserer("ANIMALS", "uuid" to "an-1", "nom" to "Rex")
        manager.definirServeur("http://localhost:8080")
        manager.connecter("veto@test.invalid", "secret")
        manager.choisirEspace("ws-1")
        manager.envoyerDonneesLocales().join()
        manager.demarrer()

        // Modification puis dissociation avant la fin de l'anti-rebond : le passage prévu ne
        // s'exécute pas sur un appareil qui n'est plus associé.
        base.executer("UPDATE ANIMALS SET nom = 'Rex II' WHERE uuid = 'an-1'")
        manager.dissocier()
        delay(600)
        assertNull(manager.etat.value.derniereErreur, manager.etat.value.derniereErreur)

        // Nouvelle association : un envoi initial demandé pendant un passage ordinaire n'est pas
        // confondu avec lui ; il attend sa fin puis s'exécute.
        assertTrue(manager.connecter("veto@test.invalid", "secret") is ResultatConnexion.Connecte)
        assertNull(manager.choisirEspace("ws-1"))
        val envoi = manager.envoyerDonneesLocales()
        val passage = manager.synchroniserMaintenant()
        assertNotSame(envoi, passage)
        envoi.join()
        passage.join()
        delay(600)
        assertNull(manager.etat.value.derniereErreur, manager.etat.value.derniereErreur)
        assertTrue(manager.etat.value.envoiInitialFait)
        attendre("modification envoyée") { serveur.vivantes("ANIMALS").single()["nom"].toString() == "\"Rex II\"" }
    }
}
