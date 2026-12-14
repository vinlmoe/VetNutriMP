package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Utils.AppLog
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

/**
 * Essai de bout en bout contre un vrai serveur (facultatif, ignoré sans `VETNUTRI_E2E_URL`) :
 * deux bases Room associées au même espace, catalogue partagé complet, envoi initial, puis une
 * modification dans chaque sens.
 *
 * Variables : `VETNUTRI_E2E_URL` (ex. http://127.0.0.1:8080), `VETNUTRI_E2E_EMAIL`,
 * `VETNUTRI_E2E_PASSWORD` d'un compte validé sans double authentification (serveur de test,
 * voir server/README.md). Chaque exécution crée des fiches neuves dans l'espace personnel.
 */
class SyncServeurReelTest {

    @Test
    fun deuxAppareilsContreLeServeur() = runBlocking<Unit> {
        val url = System.getenv("VETNUTRI_E2E_URL")
        assumeTrue("VETNUTRI_E2E_URL non défini : essai ignoré", !url.isNullOrBlank())
        val email = System.getenv("VETNUTRI_E2E_EMAIL") ?: error("VETNUTRI_E2E_EMAIL manquant")
        val motDePasse = System.getenv("VETNUTRI_E2E_PASSWORD") ?: error("VETNUTRI_E2E_PASSWORD manquant")
        val dossier = Files.createTempDirectory("vetnutri-sync-e2e").toString()
        val suffixe = UUID.randomUUID().toString().take(8)
        val animal = "e2e-an-$suffixe"
        val aliment = "e2e-food-$suffixe"

        BaseDeTest().use { a ->
            BaseDeTest().use { b ->
                val apiA = SyncApiClient(creerClientHttpSync(), url!!, MemoireSessionStore())
                val apiB = SyncApiClient(creerClientHttpSync(), url, MemoireSessionStore())
                val espace = apiA.connecter(email, motDePasse).workspaces.first { it.type == "personal" }.id
                apiB.connecter(email, motDePasse)
                for ((base, api) in listOf(a to apiA, b to apiB)) {
                    base.store.modifierEtat { it.copy(serverUrl = api.baseUrl, workspaceId = espace, trackingEnabled = true) }
                }
                a.aliment(aliment, "Ration ménagère E2E $suffixe", calcium = 1.2)
                a.animalAvecRation(animal, "e2e-co-$suffixe", "e2e-ra-$suffixe", aliment)

                var debut = System.currentTimeMillis()
                val bilanA = SyncEngine(a.store, apiA, dossier).envoiInitial()
                AppLog.w("SyncE2E", "Envoi initial A : $bilanA en ${System.currentTimeMillis() - debut} ms")
                assertTrue(a.store.attente(inclureBloquees = true).isEmpty(), "A : tout est envoyé")
                val aliments = a.valeur("SELECT COUNT(*) FROM FOOD") as Long
                AppLog.w("SyncE2E", "Catalogue partagé : $aliments aliments, version ${bilanA.catalogueVersion}")

                debut = System.currentTimeMillis()
                val bilanB = SyncEngine(b.store, apiB, dossier).envoiInitial()
                AppLog.w("SyncE2E", "Envoi initial B : $bilanB en ${System.currentTimeMillis() - debut} ms")
                assertEquals("Rex", b.valeur("SELECT nom FROM ANIMALS WHERE uuid = ?", animal))
                assertEquals(1.2, b.valeur("SELECT value FROM NUTRIENT_VALUES WHERE refAliment = ? AND nutrientLabel = 'Calcium'", aliment))
                assertEquals(aliment, b.valeur("SELECT refAlimUnif FROM ALIMENTS WHERE refRation = ?", "e2e-ra-$suffixe"))

                b.executer("UPDATE ANIMALS SET nom = 'Rex E2E' WHERE uuid = ?", listOf(animal))
                assertEquals(1, SyncEngine(b.store, apiB, dossier).synchroniser().envoyees)
                debut = System.currentTimeMillis()
                SyncEngine(a.store, apiA, dossier).synchroniser()
                AppLog.w("SyncE2E", "Passage A sans changement de catalogue : ${System.currentTimeMillis() - debut} ms")
                assertEquals("Rex E2E", a.valeur("SELECT nom FROM ANIMALS WHERE uuid = ?", animal))

                // Fiche personnelle citée modifiée : nouvelle version créée par le serveur.
                a.executer("UPDATE NUTRIENT_VALUES SET value = 1.4 WHERE refAliment = ? AND nutrientLabel = 'Calcium'", listOf(aliment))
                val bilan = SyncEngine(a.store, apiA, dossier).synchroniser()
                AppLog.w("SyncE2E", "Fiche citée modifiée : $bilan")
                assertEquals(1, bilan.nouvellesVersions)
                assertEquals(1.2, a.valeur("SELECT value FROM NUTRIENT_VALUES WHERE refAliment = ? AND nutrientLabel = 'Calcium'", aliment))

                // Suppression de l'animal (cascade) vue par B.
                a.executer("DELETE FROM ANIMALS WHERE uuid = ?", listOf(animal))
                SyncEngine(a.store, apiA, dossier).synchroniser()
                SyncEngine(b.store, apiB, dossier).synchroniser()
                assertEquals(0L, b.valeur("SELECT COUNT(*) FROM RATIONS WHERE uuid = ?", "e2e-ra-$suffixe"))
                assertEquals(0L, b.valeur("SELECT COUNT(*) FROM ANIMALS WHERE uuid = ?", animal))
                apiA.deconnecter()
                apiB.deconnecter()
            }
        }
        java.io.File(dossier).deleteRecursively()
    }
}
