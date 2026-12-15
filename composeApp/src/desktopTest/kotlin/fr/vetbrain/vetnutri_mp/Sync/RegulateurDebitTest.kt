package fr.vetbrain.vetnutri_mp.Sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.measureTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

/** Débit des requêtes : créneaux de l'application, reprise après un 429 `rate_limited`. */
@OptIn(ExperimentalCoroutinesApi::class)
class RegulateurDebitTest {

    @Test
    fun rafalePuisUneRequeteParIntervalle() = runTest {
        val horloge = TestTimeSource()
        val regulateur = RegulateurDebit(100.milliseconds, rafale = 5, horloge = horloge)
        // Les attentes (delay) font avancer le temps virtuel ; l'horloge du régulateur le suit.
        suspend fun requete() {
            val avant = currentTime
            regulateur.attendre()
            horloge += (currentTime - avant).milliseconds
        }
        repeat(5) { requete() }
        assertEquals(0, currentTime, "la rafale part sans attendre")
        repeat(10) { requete() }
        assertEquals(1000, currentTime, "puis une requête par intervalle")

        // Au repos, l'avance se reconstitue, sans dépasser une rafale.
        horloge += 60.seconds
        val avant = currentTime
        repeat(5) { requete() }
        assertEquals(avant, currentTime)
        requete()
        assertEquals(avant + 100, currentTime)
    }

    @Test
    fun sansLimiteNAttendJamais() = runTest {
        repeat(1000) { RegulateurDebit.SANS_LIMITE.attendre() }
        assertEquals(0, currentTime)
    }

    @Test
    fun requeteRefuseePourDebitRepartApresLeDelaiAnnonce() = runBlocking<Unit> {
        val serveur = FauxServeur()
        val api = SyncApiClient(serveur.client(), "http://127.0.0.1:8080", MemoireSessionStore())
        api.connecter("veto@test.invalid", "secret")
        serveur.debitRefuse = 1
        serveur.refusDebitRestants = 2
        val duree = measureTime { assertEquals(serveur.espace, api.espaces().first().id) }
        assertTrue(duree >= 2.seconds, "deux attentes d'une seconde : $duree")
        assertEquals(0, serveur.refusDebitRestants)

        // Le serveur refuse encore après les reprises : l'erreur remonte, avec son délai.
        serveur.refusDebitRestants = 10
        val erreur = assertFailsWith<ApiException> { api.espaces() }
        assertTrue(erreur.debitDepasse)
        assertEquals(1, erreur.retryAfterSeconds)
        assertEquals(10 - 1 - RegulateurDebit.REPRISES, serveur.refusDebitRestants)

        // Un autre 429 (trop d'essais de connexion) ne se réessaie pas seul.
        assertTrue(!ApiException(429, "too_many_requests", "x", 900).debitDepasse)
    }
}
