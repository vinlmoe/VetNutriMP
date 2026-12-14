package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.ViewModel.FicheSyncViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SyncViewModel
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * Ce que l'interface utilise de la synchronisation : statut des fiches (lecture seule), copies,
 * propositions, nouvelles versions dans les rations, changement d'espace, et le parcours de
 * l'écran Paramètres (SyncViewModel : premier envoi confirmé ou refusé).
 */
class SyncInterfaceTest {

    private val serveur = FauxServeur()
    private val base = BaseDeTest()
    private val scope = CoroutineScope(SupervisorJob())
    private val dossier = Files.createTempDirectory("vetnutri-sync-interface").toString()
    private val manager = SyncManager(base.store, MemoireSessionStore(), serveur::client, scope, antiRebondMs = 60_000, dossierTemporaire = dossier)

    @AfterTest
    fun fermer() {
        manager.arreter()
        scope.cancel()
        base.close()
        java.io.File(dossier).deleteRecursively()
    }

    private suspend fun attendre(message: String, condition: suspend () -> Boolean) {
        try {
            withTimeout(10_000) { while (!condition()) delay(20) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError(message, e)
        }
    }

    /** Catalogue partagé : « std-1 » (calcium 1), identique sur l'appareil. */
    private suspend fun publierCatalogue() {
        BaseDeTest().use { source ->
            source.aliment("std-1", "Aliment standard", calcium = 1.0)
            val food = source.store.lireLigne("FOOD", """["std-1"]""")!!
            serveur.catalogue = listOf(Triple("FOOD", food, InfosServeur(3, false, null))) +
                    source.store.lireEnfants("NUTRIENT_VALUES", "refAliment", "std-1").map { Triple("NUTRIENT_VALUES", it, null) }
        }
    }

    private suspend fun associer() {
        assertNull(manager.definirServeur("http://127.0.0.1:8080"))
        assertTrue(manager.connecter("veto@test.invalid", "secret", null) is ResultatConnexion.Connecte)
        assertNull(manager.choisirEspace(serveur.espace))
        manager.envoyerDonneesLocales().join()
        assertNull(manager.etat.value.derniereErreur, manager.etat.value.derniereErreur)
    }

    @Test
    fun statutDesFichesEtActionsSurLaBasePartagee() = runBlocking<Unit> {
        publierCatalogue()
        base.aliment("std-1", "Aliment standard", calcium = 1.0)
        base.aliment("perso-1", "Croquettes maison")
        base.animalAvecRation("an-1", "co-1", "ra-1", "perso-1")
        assertNull(manager.statutFiche("FOOD", "std-1"), "sans espace : aucune restriction")
        assertFalse(manager.catalogueGereParLeServeur())

        val apercu = manager.apercuEnvoiInitial()
        assertEquals(1, apercu.lignesParTable["ANIMALS"])
        assertEquals(2, apercu.lignesParTable["FOOD"])
        assertNull(apercu.lignesParTable["RECETTES"], "tables vides absentes")

        associer()
        assertTrue(manager.catalogueGereParLeServeur())
        val partagee = manager.statutFiche("FOOD", "std-1")!!
        assertEquals(PorteeFiche.PARTAGEE, partagee.portee)
        assertTrue(partagee.lectureSeule)
        assertEquals(3, partagee.version)
        val perso = manager.statutFiche("FOOD", "perso-1")!!
        assertEquals(PorteeFiche.PERSONNELLE, perso.portee)
        assertFalse(perso.lectureSeule)
        assertEquals(PorteeFiche.LOCALE, manager.statutFiche("FOOD", "pas-encore-envoye")!!.portee)

        // Dupliquer dans ma base : la copie arrive par la réception, en fiche personnelle.
        val copie = manager.dupliquer("FOOD", "std-1")
        assertTrue(copie.ok, copie.message)
        val idCopie = copie.identifiant!!
        attendre("copie reçue") { base.store.lireLigne("FOOD", CleSync.texte(listOf(idCopie))) != null && !manager.etat.value.enCours }
        assertEquals(PorteeFiche.PERSONNELLE, manager.statutFiche("FOOD", idCopie)!!.portee)
        assertEquals(1.0, base.valeur("SELECT value FROM NUTRIENT_VALUES WHERE refAliment = ? AND nutrientLabel = 'Calcium'", idCopie))
        assertFalse(manager.dupliquer("FOOD", "inconnu").ok)

        // Demande de révision : justification obligatoire, contenu actuel de la fiche joint.
        assertFalse(manager.proposer("FOOD", "std-1", revision = true, justification = " ", source = null).ok)
        assertTrue(manager.proposer("FOOD", "std-1", revision = true, justification = "Calcium faux", source = "Fabricant").ok)
        val revision = serveur.propositionsRecues.single()
        assertEquals("revision", revision["kind"]!!.jsonPrimitive.content)
        val contenu = revision["content"]!!.jsonObject
        assertEquals("std-1", contenu["rowId"]!!.jsonPrimitive.content)
        assertEquals(2, contenu["rows"]!!.jsonObject["NUTRIENT_VALUES"]!!.jsonArray.size)
        assertEquals(0, contenu["rows"]!!.jsonObject["ESPECES_ALIMENTS"]!!.jsonArray.size, "tables de la famille toutes présentes")
        assertEquals("Fabricant", revision["source"]!!.jsonPrimitive.content)

        // Corrections saisies dans l'écran de l'aliment : elles partent avec la demande, résumées avant l'envoi.
        val enregistree = manager.lireFiche("FOOD", "std-1")!!
        val ouverte = mapOf("FOOD" to enregistree["FOOD"]!!, "NUTRIENT_VALUES" to enregistree["NUTRIENT_VALUES"]!!)
        val saisie = ouverte + ("NUTRIENT_VALUES" to ouverte["NUTRIENT_VALUES"]!!.map { ligne ->
            if (ligne["nutrientLabel"]!!.jsonPrimitive.content == "Calcium") JsonObject(ligne + ("value" to JsonPrimitive(1.4))) else ligne
        })
        val fiche = fr.vetbrain.vetnutri_mp.ViewModel.FicheSyncViewModel(manager, "FOOD", "std-1", kotlinx.coroutines.Dispatchers.Unconfined)
        attendre("statut de la fiche") { fiche.statut.value?.portee == PorteeFiche.PARTAGEE }
        fiche.preparerRevision(ouverte, saisie).join()
        val preparee = fiche.revision.value!!
        assertEquals("value", preparee.changements.single().colonne, "le résumé ne montre que la correction saisie")
        fiche.proposer("Calcium mesuré à 1,4", null)
        attendre("demande envoyée") { serveur.propositionsRecues.size == 2 && !fiche.enCours.value }
        assertNull(fiche.revision.value)
        val corrigee = serveur.propositionsRecues.last()["content"]!!.jsonObject["rows"]!!.jsonObject
        val calcium = corrigee["NUTRIENT_VALUES"]!!.jsonArray.map { it.jsonObject }.single { it["nutrientLabel"]!!.jsonPrimitive.content == "Calcium" }
        assertEquals(1.4, calcium["value"]!!.jsonPrimitive.content.toDouble(), "la valeur saisie remonte")
        assertEquals(2, corrigee["NUTRIENT_VALUES"]!!.jsonArray.size)
        assertEquals(0, corrigee["ESPECES_ALIMENTS"]!!.jsonArray.size, "le reste de la fiche enregistrée est joint")
        serveur.propositionsRecues.removeAt(serveur.propositionsRecues.lastIndex)

        // Fiche personnelle : proposition de partage (contenu lu sur le serveur).
        assertTrue(manager.proposer("FOOD", "perso-1", revision = false, justification = "Utile à tous", source = null).ok)
        val creation = serveur.propositionsRecues.last()
        assertEquals("creation", creation["kind"]!!.jsonPrimitive.content)
        assertEquals(serveur.espace, creation["workspaceId"]!!.jsonPrimitive.content)
        assertNull(creation["content"])
        // Modification pas encore envoyée : refusée tant qu'elle n'est pas synchronisée.
        base.executer("UPDATE FOOD SET nameDef = 'Croquettes maison 2' WHERE uuid = 'perso-1'")
        assertFalse(manager.proposer("FOOD", "perso-1", revision = false, justification = "Utile", source = null).ok)

        val mes = manager.mesPropositions()
        assertNull(mes.erreur)
        assertEquals(listOf("creation", "revision"), mes.propositions.map { it.kind })
    }

    @Test
    fun nouvelleVersionProposeeDansLesRations() = runBlocking<Unit> {
        base.aliment("perso-1", "Croquettes maison")
        base.animalAvecRation("an-1", "co-1", "ra-1", "perso-1")
        associer()
        assertTrue(manager.remplacements("FOOD", listOf("perso-1")).isEmpty())
        // Fiche citée modifiée : nouvelle version sur le serveur, l'ancienne est remplacée.
        base.executer("UPDATE NUTRIENT_VALUES SET value = 2.0 WHERE refAliment = 'perso-1' AND nutrientLabel = 'Calcium'")
        manager.synchroniserMaintenant().join()
        assertEquals(mapOf("perso-1" to "nv-1"), manager.remplacements("FOOD", listOf("perso-1", "nv-1")))
        val statut = manager.statutFiche("FOOD", "perso-1")!!
        assertTrue(statut.depreciee)
        assertEquals("nv-1", statut.remplacePar)
        assertEquals("Croquettes maison", manager.conflitsAffiches().single().libelle)
    }

    @Test
    fun changerDEspaceGardeLeCompteEtReprendLePremierEnvoi() = runBlocking<Unit> {
        serveur.autresEspaces = listOf("""{"id": "ws-2", "type": "cabinet", "name": "Cabinet", "role": "veterinaire"}""")
        base.inserer("ANIMALS", "uuid" to "an-1", "nom" to "Rex")
        associer()
        assertNotNull(manager.choisirEspace("ws-2"), "choisirEspace refuse un autre espace")
        base.executer("UPDATE ANIMALS SET nom = 'Rex II' WHERE uuid = 'an-1'")
        assertEquals(1, base.store.compterAttente().first)
        assertNull(manager.changerEspace("ws-2"))
        val etat = manager.etat.value
        assertEquals("ws-2", etat.espace?.id)
        assertFalse(etat.envoiInitialFait)
        assertEquals("u-1", etat.compte?.id, "compte gardé")
        assertEquals(0, base.store.compterAttente().first, "file de l'ancien espace effacée")
    }

    @Test
    fun ecranParametresPremierEnvoiConfirmeOuRefuse() = runBlocking<Unit> {
        base.inserer("ANIMALS", "uuid" to "an-1", "nom" to "Rex")
        val vm = SyncViewModel(manager, Dispatchers.Default)
        try {
            vm.enregistrerServeur("http://127.0.0.1:8080").join()
            vm.connecter("veto@test.invalid", "secret", null).join()
            assertTrue(vm.etat.value.sessionOuverte, vm.ecran.value.erreur)

            // Ne pas envoyer : rien ne change, l'appareil reste local.
            vm.demanderEspace(serveur.espace).join()
            val demande = vm.ecran.value.envoiDemande!!
            assertEquals(1, demande.apercu.lignesParTable["ANIMALS"])
            assertFalse(demande.changementEspace)
            vm.annulerEnvoi()
            assertNull(vm.ecran.value.envoiDemande)
            assertFalse(vm.etat.value.associe)

            // Envoyer : association et premier envoi.
            vm.demanderEspace(serveur.espace).join()
            vm.confirmerEnvoi().join()
            attendre("premier envoi fait") { vm.etat.value.envoiInitialFait && !vm.etat.value.enCours }
            assertEquals(1, serveur.vivantes("ANIMALS").size)

            // Un autre espace demande une confirmation explicite.
            serveur.autresEspaces = listOf("""{"id": "ws-2", "type": "ecole", "name": "École", "role": "etudiant"}""")
            vm.rechargerEspaces().join()
            vm.demanderEspace("ws-2").join()
            assertEquals("ws-2", vm.ecran.value.changementDemande?.id)
            vm.annulerChangement()
            assertNull(vm.ecran.value.changementDemande)
            assertEquals(serveur.espace, vm.etat.value.espace?.id)
        } finally {
            vm.viewModelStoreClear()
        }
    }

    @Test
    fun ficheEnLectureSeuleVueParSonViewModel() = runBlocking<Unit> {
        publierCatalogue()
        base.aliment("std-1", "Aliment standard", calcium = 1.0)
        associer()
        val fiche = FicheSyncViewModel(manager, "FOOD", "std-1", Dispatchers.Default)
        try {
            attendre("statut lu") { fiche.statut.value != null }
            assertTrue(fiche.lectureSeule)
            fiche.dupliquer()
            attendre("copie demandée") { fiche.message.value != null }
            assertTrue(fiche.message.value!!.startsWith("Copie créée"), fiche.message.value)
        } finally {
            fiche.viewModelStoreClear()
        }
    }

    @Test
    fun libellesDesLignes() {
        assertEquals("Rex", LibellesSync.libelleJson("ANIMALS", """{"uuid": "a", "nom": "Rex"}"""))
        assertEquals("Croquettes", LibellesSync.libelleJson("FOOD", """{"nameDef": "Croquettes", "name": "x"}"""))
        assertNull(LibellesSync.libelleJson("FOOD", "pas du json"))
        assertNull(LibellesSync.libelle("ALIMENTS", null))
    }
}

/** Détruit un ViewModel hors composition (comme son ViewModelStore : onCleared). */
private fun androidx.lifecycle.ViewModel.viewModelStoreClear() {
    val store = androidx.lifecycle.ViewModelStore()
    store.put("vm", this)
    store.clear()
}
