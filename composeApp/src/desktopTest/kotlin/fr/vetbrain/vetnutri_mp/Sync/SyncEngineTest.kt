package fr.vetbrain.vetnutri_mp.Sync

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Moteur de synchronisation contre le faux serveur : deux « appareils » (deux bases Room) qui
 * convergent, conflits, conversion des aliments standard modifiés, nouvelle version d'une fiche
 * citée, pagination et réinitialisation (409), refus bloqués.
 */
class SyncEngineTest {

    private val serveur = FauxServeur()
    private val dossier = Files.createTempDirectory("vetnutri-sync-test").toString()
    private val appareils = mutableListOf<Appareil>()

    inner class Appareil : AutoCloseable {
        val base = BaseDeTest()
        val store get() = base.store
        val api = SyncApiClient(serveur.client(), "http://127.0.0.1:8080", MemoireSessionStore())
        val moteur = SyncEngine(base.store, api, dossier)

        suspend fun associer() {
            api.connecter("veto@test.invalid", "secret")
            store.modifierEtat { it.copy(serverUrl = api.baseUrl, workspaceId = serveur.espace, trackingEnabled = true) }
        }

        suspend fun nom(animal: String) = base.valeur("SELECT nom FROM ANIMALS WHERE uuid = ?", animal)
        suspend fun compter(table: String) = base.valeur("SELECT COUNT(*) FROM `$table`") as Long
        suspend fun calcium(aliment: String) =
                base.valeur("SELECT value FROM NUTRIENT_VALUES WHERE refAliment = ? AND nutrientLabel = 'Calcium'", aliment)

        override fun close() = base.close()
    }

    private fun appareil() = Appareil().also { appareils += it }

    @AfterTest
    fun fermer() {
        appareils.forEach { it.close() }
        java.io.File(dossier).deleteRecursively()
    }

    private suspend fun deuxAppareilsSynchronises(): Pair<Appareil, Appareil> {
        val a = appareil()
        a.base.aliment("perso-1", "Croquettes maison")
        a.base.animalAvecRation("an-1", "co-1", "ra-1", "perso-1")
        a.associer()
        a.moteur.envoiInitial()
        val b = appareil()
        b.associer()
        b.moteur.envoiInitial()
        return a to b
    }

    @Test
    fun deuxAppareilsConvergent() = runBlocking<Unit> {
        val (a, b) = deuxAppareilsSynchronises()
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty(), "tout est envoyé")
        assertEquals(1, serveur.vivantes("ANIMALS").size)
        assertEquals(2, serveur.vivantes("NUTRIENT_VALUES").size)
        assertEquals("Rex", b.nom("an-1"))
        assertEquals(1.0, b.calcium("perso-1"))
        assertEquals("perso-1", b.base.valeur("SELECT refAlimUnif FROM ALIMENTS WHERE refRation = 'ra-1'"))
        assertEquals(1.5, b.base.valeur("SELECT value FROM SUPPLEMENTAL_VARIABLES WHERE idConsult = 'co-1'"))
        assertTrue(b.store.attente(inclureBloquees = true).isEmpty(), "les lignes reçues ne repartent pas")

        // Modification sur B, vue par A.
        b.base.executer("UPDATE ANIMALS SET nom = 'Rex II' WHERE uuid = 'an-1'")
        assertEquals(1, b.moteur.synchroniser().envoyees)
        a.moteur.synchroniser()
        assertEquals("Rex II", a.nom("an-1"))

        // Suppression sur A (cascade locale), vue par B.
        a.base.executer("DELETE FROM RATIONS WHERE uuid = 'ra-1'")
        a.moteur.synchroniser()
        assertTrue(serveur.ligne("RATIONS", """["ra-1"]""")!!.deleted)
        assertTrue(serveur.ligne("ALIMENTS", """["ra-1-l1"]""")!!.deleted)
        b.moteur.synchroniser()
        assertEquals(0L, b.compter("RATIONS"))
        assertEquals(0L, b.compter("ALIMENTS"))
        assertEquals(1L, b.compter("CONSULTATIONS"))

        // Un passage sans modification n'envoie rien.
        val revision = serveur.revision
        val bilan = a.moteur.synchroniser()
        assertEquals(0, bilan.envoyees)
        assertEquals(revision, serveur.revision)
    }

    @Test
    fun modifieDesDeuxCotesLaPlusRecenteGagne() = runBlocking<Unit> {
        val (a, b) = deuxAppareilsSynchronises()

        // Le serveur a une version plus ancienne que la modification de B : B l'emporte.
        serveur.horloge = System.currentTimeMillis() - 3_600_000
        a.base.executer("UPDATE ANIMALS SET nom = 'Nom A' WHERE uuid = 'an-1'")
        a.moteur.synchroniser()
        b.base.executer("UPDATE ANIMALS SET nom = 'Nom B' WHERE uuid = 'an-1'")
        val bilan = b.moteur.synchroniser()
        assertEquals(1, bilan.conflits)
        assertEquals("Nom B", b.nom("an-1"))
        assertEquals("Nom B", serveur.ligne("ANIMALS", """["an-1"]""")!!.row["nom"]!!.let { (it as JsonPrimitive).content })
        val conflit = b.store.conflits().single()
        assertEquals(TypeConflit.MODIFICATION, conflit.type)
        assertEquals("local", conflit.gardee)
        assertTrue(conflit.ligneEcartee!!.contains("Nom A"), "la version écartée est gardée")
        a.moteur.synchroniser()
        assertEquals("Nom B", a.nom("an-1"))

        // Version du serveur plus récente : elle l'emporte, celle de B est gardée dans les conflits.
        serveur.horloge = System.currentTimeMillis() + 3_600_000
        a.base.executer("UPDATE ANIMALS SET nom = 'Nom A2' WHERE uuid = 'an-1'")
        a.moteur.synchroniser()
        b.base.executer("UPDATE ANIMALS SET nom = 'Nom B2' WHERE uuid = 'an-1'")
        b.moteur.synchroniser()
        assertEquals("Nom A2", b.nom("an-1"))
        val dernier = b.store.conflits().maxBy { it.id }
        assertEquals("server", dernier.gardee)
        assertTrue(dernier.ligneEcartee!!.contains("Nom B2"))
        assertTrue(b.store.attente(inclureBloquees = true).isEmpty())
    }

    @Test
    fun modificationGagneContreSuppression() = runBlocking<Unit> {
        val (a, b) = deuxAppareilsSynchronises()
        a.base.inserer("ANIMALS", "uuid" to "an-2", "nom" to "Félix")
        a.base.inserer("ANIMALS", "uuid" to "an-3", "nom" to "Tom")
        a.moteur.synchroniser()
        b.moteur.synchroniser()
        assertEquals("Félix", b.nom("an-2"))

        // Supprimée sur B, modifiée sur le serveur : remise en place sur B.
        a.base.executer("UPDATE ANIMALS SET nom = 'Félix modifié' WHERE uuid = 'an-2'")
        a.moteur.synchroniser()
        b.base.executer("DELETE FROM ANIMALS WHERE uuid = 'an-2'")
        b.moteur.synchroniser()
        assertEquals("Félix modifié", b.nom("an-2"))
        assertFalse(serveur.ligne("ANIMALS", """["an-2"]""")!!.deleted)

        // Supprimée sur le serveur, modifiée sur B : restaurée sur le serveur, puis sur A.
        a.base.executer("DELETE FROM ANIMALS WHERE uuid = 'an-3'")
        a.moteur.synchroniser()
        assertTrue(serveur.ligne("ANIMALS", """["an-3"]""")!!.deleted)
        b.base.executer("UPDATE ANIMALS SET nom = 'Tom modifié' WHERE uuid = 'an-3'")
        b.moteur.synchroniser()
        assertFalse(serveur.ligne("ANIMALS", """["an-3"]""")!!.deleted)
        a.moteur.synchroniser()
        assertEquals("Tom modifié", a.nom("an-3"))
        assertEquals(2, b.store.conflits().count { it.type == TypeConflit.SUPPRESSION })
    }

    @Test
    fun envoiInitialLaVersionDuServeurGagne() = runBlocking<Unit> {
        val a = appareil()
        a.base.inserer("ANIMALS", "uuid" to "commun", "nom" to "Version serveur")
        a.associer()
        a.moteur.envoiInitial()
        val b = appareil()
        b.base.inserer("ANIMALS", "uuid" to "commun", "nom" to "Version appareil")
        b.associer()
        b.moteur.envoiInitial()
        assertEquals("Version serveur", b.nom("commun"))
        val conflit = b.store.conflits().single()
        assertEquals(TypeConflit.ENVOI_INITIAL, conflit.type)
        assertTrue(conflit.ligneEcartee!!.contains("Version appareil"))
    }

    /** Catalogue partagé : un aliment standard (calcium 1) avec ses valeurs, lues d'une base Room. */
    private suspend fun publierCatalogue() {
        BaseDeTest().use { source ->
            source.aliment("std-1", "Aliment standard", calcium = 1.0, date = "2026-01-01")
            val food = source.store.lireLigne("FOOD", """["std-1"]""")!!
            serveur.catalogue = listOf(Triple("FOOD", food, InfosServeur(1, false, null))) +
                    source.store.lireEnfants("NUTRIENT_VALUES", "refAliment", "std-1").map { Triple("NUTRIENT_VALUES", it, null) }
        }
    }

    @Test
    fun alimentStandardModifieConvertiALEnvoiInitial() = runBlocking<Unit> {
        publierCatalogue()
        val a = appareil()
        a.base.aliment("std-1", "Aliment standard", calcium = 2.5, date = "2026-01-01")
        a.base.animalAvecRation("an-1", "co-1", "ra-1", "std-1")
        a.associer()
        val bilan = a.moteur.envoiInitial()
        assertEquals(1, bilan.conversions)
        val copie = a.base.valeur("SELECT refAlimUnif FROM ALIMENTS WHERE uuid = 'ra-1-l1'") as String
        assertNotEquals("std-1", copie)
        assertEquals(2.5, a.calcium(copie), "la copie garde la modification")
        assertEquals(1.0, a.calcium("std-1"), "la fiche standard est remise dans l'état du catalogue")
        assertEquals(TypeConflit.CONVERSION, a.store.conflits().single().type)
        // La copie est une fiche personnelle de l'espace ; la fiche partagée n'est pas envoyée.
        assertNotNull(serveur.ligne("FOOD", CleSync.texte(listOf(copie))))
        assertNull(serveur.ligne("FOOD", """["std-1"]"""))
        assertEquals(copie, (serveur.ligne("ALIMENTS", """["ra-1-l1"]""")!!.row["refAlimUnif"] as JsonPrimitive).content)
        assertEquals(1, a.base.store.metas(TablesSynchronisees.PORTEE_PARTAGEE, "FOOD").size)
        assertEquals(1, serveur.telechargementsInstantane)

        // Catalogue inchangé : pas de nouveau téléchargement.
        a.moteur.synchroniser()
        assertEquals(1, serveur.telechargementsInstantane)

        // Fiche partagée modifiée après l'association : convertie au passage suivant.
        a.base.executer("UPDATE NUTRIENT_VALUES SET value = 9.0 WHERE refAliment = 'std-1' AND nutrientLabel = 'Calcium'")
        val second = a.moteur.synchroniser()
        assertEquals(1, second.conversions)
        assertEquals(1.0, a.calcium("std-1"))
        assertEquals(1L, a.base.valeur("SELECT COUNT(*) FROM NUTRIENT_VALUES WHERE value = 9.0"))
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty())
    }

    @Test
    fun fichePersonnelleCiteeModifieeDevientNouvelleVersion() = runBlocking<Unit> {
        val (a, b) = deuxAppareilsSynchronises()
        a.base.executer("UPDATE NUTRIENT_VALUES SET value = 2.0 WHERE refAliment = 'perso-1' AND nutrientLabel = 'Calcium'")
        val bilan = a.moteur.synchroniser()
        assertEquals(1, bilan.nouvellesVersions)
        assertEquals(1.0, a.calcium("perso-1"), "la fiche citée reste dans son état serveur")
        assertEquals(2.0, a.calcium("nv-1"), "la nouvelle version porte la modification")
        assertEquals(2L, a.base.valeur("SELECT version FROM FOOD WHERE uuid = 'nv-1'"))
        assertEquals("perso-1", a.base.valeur("SELECT refAlimUnif FROM ALIMENTS WHERE uuid = 'ra-1-l1'"))
        val conflit = a.store.conflits().single()
        assertEquals(TypeConflit.NOUVELLE_VERSION, conflit.type)
        assertEquals("nv-1", conflit.detail)
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty())
        b.moteur.synchroniser()
        assertEquals(2.0, b.calcium("nv-1"))
        assertEquals(1.0, b.calcium("perso-1"))
    }

    @Test
    fun receptionPagineeEtReinitialisation() = runBlocking<Unit> {
        val a = appareil()
        a.associer()
        a.moteur.envoiInitial()
        repeat(1200) { i -> serveur.ecrireDirectement("ANIMALS", animal("lot-$i", "Animal $i")) }
        assertEquals(1200, a.moteur.recevoir(serveur.espace))
        assertEquals(1200L, a.compter("ANIMALS"))
        assertEquals(serveur.revision, a.store.lireEtat().lastRevision)
        assertTrue(serveur.requetes.count { it.startsWith("GET /workspaces/ws-1/sync") } >= 3)

        // Serveur restauré d'une sauvegarde : révision inconnue (409), réception complète, et les
        // lignes qu'il a perdues repartent de l'appareil.
        serveur.lignes.remove("ANIMALS" to """["lot-7"]""")
        a.store.modifierEtat { it.copy(lastRevision = serveur.revision + 50) }
        a.moteur.recevoir(serveur.espace)
        assertEquals(serveur.revision, a.store.lireEtat().lastRevision)
        assertEquals(listOf("ANIMALS upsert" to """["lot-7"]"""), a.base.attente())
        a.moteur.synchroniser()
        assertNotNull(serveur.ligne("ANIMALS", """["lot-7"]"""))
    }

    @Test
    fun refusBloqueJusquaNouvelEssai() = runBlocking<Unit> {
        val (a, _) = deuxAppareilsSynchronises()
        serveur.tablesInvalides += "MULTI_RATION_EXPLORATIONS"
        a.base.inserer("MULTI_RATION_EXPLORATIONS", "uuid" to "ex-1", "nom" to "Essai")
        val bilan = a.moteur.synchroniser()
        assertEquals(1, bilan.refusees)
        val refus = a.store.attente(inclureBloquees = true).single()
        assertEquals("validation_error", refus.blockedCode)
        assertTrue(a.store.attente().isEmpty(), "un refus n'est pas renvoyé à chaque passage")
        a.moteur.synchroniser()

        // Donnée acceptée de nouveau : nouvel essai demandé par l'utilisateur.
        serveur.tablesInvalides.clear()
        a.store.debloquerTout()
        a.moteur.synchroniser()
        assertNotNull(serveur.ligne("MULTI_RATION_EXPLORATIONS", """["ex-1"]"""))
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty())
    }

    @Test
    fun ligneRecueRemplaceUneModificationRefusee() = runBlocking<Unit> {
        val (a, b) = deuxAppareilsSynchronises()
        serveur.tablesInvalides += "ANIMALS"
        b.base.executer("UPDATE ANIMALS SET nom = 'Refusé' WHERE uuid = 'an-1'")
        b.moteur.synchroniser()
        assertEquals("validation_error", b.store.attente(inclureBloquees = true).single().blockedCode)
        serveur.tablesInvalides.clear()
        a.base.executer("UPDATE ANIMALS SET nom = 'Accepté' WHERE uuid = 'an-1'")
        a.moteur.synchroniser()
        b.moteur.synchroniser()
        assertEquals("Accepté", b.nom("an-1"))
        assertTrue(b.store.attente(inclureBloquees = true).isEmpty())
        assertTrue(b.store.conflits().single().ligneEcartee!!.contains("Refusé"))
    }

    @Test
    fun ligneRecueNEcrasePasUneModificationEnAttente() = runBlocking<Unit> {
        val (a, b) = deuxAppareilsSynchronises()
        serveur.horloge = System.currentTimeMillis() - 3_600_000
        a.base.executer("UPDATE ANIMALS SET nom = 'Serveur' WHERE uuid = 'an-1'")
        a.moteur.synchroniser()
        b.base.executer("UPDATE ANIMALS SET nom = 'Local' WHERE uuid = 'an-1'")
        b.moteur.recevoir(serveur.espace)
        assertEquals("Local", b.nom("an-1"))
        b.moteur.synchroniser()
        assertEquals("Local", (serveur.ligne("ANIMALS", """["an-1"]""")!!.row["nom"] as JsonPrimitive).content)
    }

    @Test
    fun appareilConnuPresenteALaConnexionSuivante() = runBlocking<Unit> {
        val sessions = MemoireSessionStore()
        val api = SyncApiClient(serveur.client(), "http://127.0.0.1:8080", sessions)
        api.connecter("veto@test.invalid", "secret")
        api.deconnecter()
        assertEquals(null, sessions.lire(), "la session est oubliée")
        // Le jeton d'appareil survit à la déconnexion et à un nouveau client (relance).
        val relance = SyncApiClient(serveur.client(), "http://127.0.0.1:8080", sessions)
        relance.connecter("veto@test.invalid", "secret")
        relance.profil()
        assertEquals(listOf(null, "appareil-1"), serveur.appareilsPresentes)
        // Un autre serveur ne le reçoit pas.
        assertEquals(null, sessions.lireAppareil("https://autre.test"))
    }

    @Test
    fun connexionEtAdresses() = runBlocking<Unit> {
        val api = SyncApiClient(serveur.client(), "http://localhost:8080/api/v1", MemoireSessionStore())
        assertEquals("http://localhost:8080", api.baseUrl)
        assertFailsWith<AdresseServeurException> { SyncApiClient.normaliserAdresseServeur("http://exemple.test") }
        assertEquals("https://exemple.test", SyncApiClient.normaliserAdresseServeur("https://exemple.test/"))
        val refus = assertFailsWith<ApiException> { api.connecter("veto@test.invalid", "mauvais") }
        assertEquals("invalid_credentials", refus.code)
        assertEquals("totp_required", assertFailsWith<ApiException> { api.connecter("admin@test.invalid", "secret") }.code)
        assertEquals("invalid_totp", assertFailsWith<ApiException> { api.connecter("admin@test.invalid", "secret", "000000") }.code)
        assertEquals("Dr Test", api.connecter("admin@test.invalid", "secret", "123456").user.displayName)
        // Code de secours (lettres, tiret) tel que le champ de l'application le transmet.
        assertEquals("Dr Test", api.connecter("admin@test.invalid", "secret",
                fr.vetbrain.vetnutri_mp.ViewModel.SyncViewModel.normaliserCodeDoubleAuthentification(" abcde-fghij ")).user.displayName)
        assertTrue(api.aUneSession())
        assertEquals("ws-1", api.espaces().single().id)
        api.deconnecter()
        assertTrue(!api.aUneSession())
        val expiree = assertFailsWith<ApiException> { api.espaces() }
        assertTrue(expiree.authentificationRequise)
    }

    private fun animal(uuid: String, nom: String): JsonObject = buildJsonObject {
        put("uuid", uuid); put("nom", nom); put("dead", 0); put("sexId", 0); put("exam", 0)
    }

    private fun assertFalse(valeur: Boolean) = kotlin.test.assertFalse(valeur)
}
