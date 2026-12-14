package fr.vetbrain.vetnutri_mp.Sync

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Cas limites du moteur de synchronisation : lignes reçues dans un ordre qui casse les clés
 * étrangères (gardées dans SYNC_INBOX), serveur restauré d'une sauvegarde, suppression reçue alors
 * que des lignes rattachées sont modifiées ici, doublons d'index unique, conversion interrompue,
 * changement d'espace, rôle sans droit d'écriture, droits du fichier de session.
 */
class SyncEngineRobustesseTest {

    private val serveur = FauxServeur()
    private val dossier = Files.createTempDirectory("vetnutri-sync-robustesse").toString()
    private val appareils = mutableListOf<Appareil>()

    inner class Appareil : AutoCloseable {
        val base = BaseDeTest()
        val store get() = base.store
        var serveurCourant = serveur
        var api = SyncApiClient(serveur.client(), "http://127.0.0.1:8080", MemoireSessionStore())
        var moteur = SyncEngine(base.store, api, dossier)

        /** Branche l'appareil sur un autre serveur (un autre espace). */
        fun brancher(autre: FauxServeur, store: SyncLocalStore = base.store) {
            serveurCourant = autre
            api = SyncApiClient(autre.client(), "http://127.0.0.1:8080", MemoireSessionStore())
            moteur = SyncEngine(store, api, dossier)
        }

        suspend fun associer() {
            api.connecter("veto@test.invalid", "secret")
            store.modifierEtat {
                it.copy(serverUrl = api.baseUrl, workspaceId = serveurCourant.espace, trackingEnabled = true)
            }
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

    private fun texte(ligne: JsonObject?, colonne: String) = (ligne?.get(colonne) as? JsonPrimitive)?.content

    /** Lignes (animal, consultation) au format de l'API, lues d'une base Room. */
    private suspend fun animalEtConsultation(animal: String, consultation: String): Pair<JsonObject, JsonObject> =
            BaseDeTest().use { source ->
                source.inserer("ANIMALS", "uuid" to animal, "nom" to "Médor")
                source.inserer("CONSULTATIONS", "uuid" to consultation, "idAnim" to animal, "weight" to 8.0,
                        "referenceGeneraleId" to "ref-1")
                source.store.lireLigne("ANIMALS", CleSync.texte(listOf(animal)))!! to
                        source.store.lireLigne("CONSULTATIONS", CleSync.texte(listOf(consultation)))!!
            }

    // --- R1 : lignes reçues avant leur parent -------------------------------------------------

    @Test
    fun ligneRecueAvantSonParentEstGardeePuisAppliquee() = runBlocking<Unit> {
        val a = appareil()
        a.associer()
        a.moteur.envoiInitial()
        val (animal, consultation) = animalEtConsultation("an-x", "co-x")

        // Consultation reçue sans son animal (écrit plus tard sur le serveur) : gardée, la
        // réception continue et la révision avance.
        serveur.ecrireDirectement("CONSULTATIONS", consultation)
        a.moteur.recevoir(serveur.espace)
        assertEquals(1, a.store.compterRecuesEnInstance())
        assertEquals(0L, a.compter("CONSULTATIONS"))
        assertEquals(serveur.revision, a.store.lireEtat().lastRevision)

        // Le parent arrive à un passage suivant : la ligne gardée est appliquée.
        serveur.ecrireDirectement("ANIMALS", animal)
        a.moteur.recevoir(serveur.espace)
        assertEquals(0, a.store.compterRecuesEnInstance())
        assertEquals(1L, a.compter("CONSULTATIONS"))
        assertEquals(1L, a.store.meta("CONSULTATIONS", """["co-x"]""")!!.rowVersion)
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty(), "les lignes reçues ne repartent pas")
    }

    @Test
    fun parentModifieApresSesEnfantsArriveDansLeBonOrdre() = runBlocking<Unit> {
        val a = appareil()
        a.associer()
        a.moteur.envoiInitial()
        a.base.inserer("ANIMALS", "uuid" to "an-y", "nom" to "Avant")
        a.base.inserer("CONSULTATIONS", "uuid" to "co-y", "idAnim" to "an-y", "weight" to 4.0, "referenceGeneraleId" to "ref-1")
        a.moteur.synchroniser()
        // L'animal, modifié ensuite, a une révision plus récente que sa consultation.
        a.base.executer("UPDATE ANIMALS SET nom = 'Après' WHERE uuid = 'an-y'")
        a.moteur.synchroniser()
        assertTrue(serveur.ligne("ANIMALS", """["an-y"]""")!!.revision > serveur.ligne("CONSULTATIONS", """["co-y"]""")!!.revision)

        val b = appareil()
        b.associer()
        b.moteur.envoiInitial()
        assertEquals("Après", b.nom("an-y"))
        assertEquals(1L, b.compter("CONSULTATIONS"))
        assertEquals(0, b.store.compterRecuesEnInstance())
        assertTrue(b.store.attente(inclureBloquees = true).isEmpty())
    }

    // --- R2 : serveur restauré d'une sauvegarde -----------------------------------------------

    @Test
    fun serveurRestaureLaVersionPlusRecenteDeLAppareilEstRenvoyee() = runBlocking<Unit> {
        val (a, _) = deuxAppareilsSynchronises()
        val sauvegarde = serveur.sauvegarder()
        a.base.executer("UPDATE ANIMALS SET nom = 'Après la sauvegarde' WHERE uuid = 'an-1'")
        a.moteur.synchroniser()
        assertEquals(2L, a.store.meta("ANIMALS", """["an-1"]""")!!.rowVersion)

        // Le serveur revient à la sauvegarde : il ne connaît plus que la version 1 (« Rex »).
        serveur.restaurer(sauvegarde)
        a.moteur.synchroniser()
        assertEquals("Après la sauvegarde", a.nom("an-1"), "la version plus récente de l'appareil n'est pas écrasée")
        assertEquals("Après la sauvegarde", texte(serveur.ligne("ANIMALS", """["an-1"]""")!!.row, "nom"))
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty())
        assertTrue(a.store.conflits().any { it.type == TypeConflit.MODIFICATION && it.gardee == "local" })
        // Passage suivant : l'écho de la version renvoyée ne change rien.
        a.moteur.synchroniser()
        assertEquals("Après la sauvegarde", a.nom("an-1"))
        assertEquals(serveur.revision, a.store.lireEtat().lastRevision)
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty())
    }

    // --- R3 : suppression reçue alors que des lignes rattachées sont modifiées ici -------------

    @Test
    fun suppressionRecueNEffacePasDesLignesRattacheesModifiees() = runBlocking<Unit> {
        val (a, b) = deuxAppareilsSynchronises()
        b.base.executer("UPDATE CONSULTATIONS SET weight = 13.5 WHERE uuid = 'co-1'")
        a.base.executer("DELETE FROM ANIMALS WHERE uuid = 'an-1'")
        a.moteur.synchroniser()
        assertTrue(serveur.ligne("CONSULTATIONS", """["co-1"]""")!!.deleted)

        // Réception seule (avant tout envoi) : l'animal et sa consultation modifiée restent.
        b.moteur.recevoir(serveur.espace)
        assertEquals("Rex", b.nom("an-1"))
        assertEquals(13.5, b.base.valeur("SELECT weight FROM CONSULTATIONS WHERE uuid = 'co-1'"))
        assertTrue(b.store.conflits().any { it.type == TypeConflit.SUPPRESSION && it.table == "ANIMALS" })
        assertTrue(b.base.attente().contains("ANIMALS upsert" to """["an-1"]"""))

        // Envoi : le serveur les restaure, puis l'autre appareil les reçoit.
        b.moteur.synchroniser()
        assertFalse(serveur.ligne("ANIMALS", """["an-1"]""")!!.deleted)
        assertFalse(serveur.ligne("CONSULTATIONS", """["co-1"]""")!!.deleted)
        assertTrue(b.store.attente(inclureBloquees = true).isEmpty())
        a.moteur.synchroniser()
        assertEquals("Rex", a.nom("an-1"))
        assertEquals(13.5, a.base.valeur("SELECT weight FROM CONSULTATIONS WHERE uuid = 'co-1'"))
    }

    // --- R4 : doublon d'un index unique ---------------------------------------------------------

    @Test
    fun doublonDIndexUniqueLaLigneDuServeurEstGardee() = runBlocking<Unit> {
        val (a, b) = deuxAppareilsSynchronises()
        a.base.aliment("perso-2", "Pâtée maison")
        a.moteur.synchroniser()
        b.moteur.synchroniser()
        // Les deux appareils ajoutent le même aliment à la même ration (index unique
        // refAlimUnif + refRation).
        a.base.inserer("ALIMENTS", "uuid" to "a-l2", "refAlimUnif" to "perso-2", "refRation" to "ra-1", "quantity" to 50.0)
        b.base.inserer("ALIMENTS", "uuid" to "b-l2", "refAlimUnif" to "perso-2", "refRation" to "ra-1", "quantity" to 70.0)
        a.moteur.synchroniser()
        b.moteur.synchroniser()

        assertEquals(listOf("a-l2"), b.base.lignes("SELECT uuid FROM ALIMENTS WHERE refAlimUnif = 'perso-2'").map { it["uuid"] })
        assertEquals(0, b.store.compterRecuesEnInstance())
        assertTrue(b.store.attente(inclureBloquees = true).isEmpty())
        val doublon = b.store.conflits().single { it.type == TypeConflit.DOUBLON }
        assertTrue(doublon.ligneEcartee!!.contains("b-l2"), "la ligne locale écartée est gardée")
        assertNull(serveur.ligne("ALIMENTS", """["b-l2"]"""))
    }

    // --- R5 : conversion interrompue ------------------------------------------------------------

    /** Store qui tombe en panne à la première transaction qui suit une conversion. */
    private class StoreInterrompu(private val interne: SyncLocalStore) : SyncLocalStore by interne {
        private var arme = false
        var panne = false

        override suspend fun <R> appliquer(bloc: suspend EcritureLocale.() -> R): R {
            if (arme && !panne) {
                panne = true
                throw IllegalStateException("Panne simulée pendant l'application de l'instantané")
            }
            val r = interne.appliquer(bloc)
            if (!panne && interne.conflits().any { it.type == TypeConflit.CONVERSION }) arme = true
            return r
        }
    }

    @Test
    fun conversionInterrompueNestPasRefaite() = runBlocking<Unit> {
        BaseDeTest().use { source ->
            source.aliment("std-1", "Aliment standard", calcium = 1.0, date = "2026-01-01")
            val food = source.store.lireLigne("FOOD", """["std-1"]""")!!
            serveur.catalogue = listOf(Triple("FOOD", food, InfosServeur(1, false, null))) +
                    source.store.lireEnfants("NUTRIENT_VALUES", "refAliment", "std-1").map { Triple("NUTRIENT_VALUES", it, null) }
        }
        val a = appareil()
        a.base.aliment("std-1", "Aliment standard", calcium = 2.5, date = "2026-01-01")
        a.base.animalAvecRation("an-1", "co-1", "ra-1", "std-1")
        a.associer()
        val interrompu = StoreInterrompu(a.base.store)
        a.brancher(serveur, interrompu)
        a.api.connecter("veto@test.invalid", "secret")
        assertFailsWith<IllegalStateException> { a.moteur.envoiInitial() }
        assertTrue(interrompu.panne)
        assertEquals(1.0, a.calcium("std-1"), "l'original est remis à sa version partagée avec la conversion")

        // Nouvel essai : la fiche n'est pas convertie une seconde fois.
        a.brancher(serveur)
        a.api.connecter("veto@test.invalid", "secret")
        a.moteur.envoiInitial()
        assertEquals(2L, a.compter("FOOD"))
        assertEquals(1, a.store.conflits().count { it.type == TypeConflit.CONVERSION })
        val copie = a.base.valeur("SELECT refAlimUnif FROM ALIMENTS WHERE uuid = 'ra-1-l1'") as String
        assertEquals(2.5, a.calcium(copie))
        assertEquals(1.0, a.calcium("std-1"))
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty())
    }

    // --- S1 : changement d'espace ----------------------------------------------------------------

    @Test
    fun changementDEspaceNEnvoiePasLesDonneesDeLAncien() = runBlocking<Unit> {
        val a = appareil()
        a.base.inserer("ANIMALS", "uuid" to "an-1", "nom" to "Synchronisé")
        a.associer()
        a.moteur.envoiInitial()
        a.base.inserer("ANIMALS", "uuid" to "an-p", "nom" to "Pas encore envoyé")
        assertEquals(1, a.store.attente().size)

        // L'appareil quitte ws-1 pour ws-2.
        a.store.reinitialiser(garderServeur = true)
        a.base.inserer("ANIMALS", "uuid" to "an-n", "nom" to "Créé hors espace")
        val ws2 = FauxServeur("ws-2")
        a.brancher(ws2)
        a.associer()
        a.moteur.envoiInitial()
        assertEquals(listOf("an-n"), ws2.vivantes("ANIMALS").map { texte(it, "uuid") })
        assertEquals(TablesSynchronisees.PORTEE_ANCIEN_ESPACE, a.store.meta("ANIMALS", """["an-1"]""")!!.portee)
        assertEquals(TablesSynchronisees.PORTEE_ANCIEN_ESPACE, a.store.meta("ANIMALS", """["an-p"]""")!!.portee)
        assertEquals(2, a.store.compterDonneesAnciensEspaces())
        // Une modification d'une ligne de l'ancien espace ne part pas vers le nouveau.
        a.base.executer("UPDATE ANIMALS SET nom = 'Modifié dans ws-2' WHERE uuid = 'an-1'")
        a.moteur.synchroniser()
        assertNull(ws2.ligne("ANIMALS", """["an-1"]"""))
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty())

        // Retour dans ws-1 : ses lignes redeviennent les siennes et la ligne en attente part.
        a.store.reinitialiser(garderServeur = true)
        a.brancher(serveur)
        a.associer()
        a.moteur.envoiInitial()
        assertNotNull(serveur.ligne("ANIMALS", """["an-p"]"""))
        assertEquals("Modifié dans ws-2", texte(serveur.ligne("ANIMALS", """["an-1"]""")!!.row, "nom"))
        assertNull(serveur.ligne("ANIMALS", """["an-n"]"""), "la ligne de ws-2 ne part pas vers ws-1")
        assertEquals(TablesSynchronisees.PORTEE_ESPACE, a.store.meta("ANIMALS", """["an-1"]""")!!.portee)
        assertEquals(1, a.store.compterDonneesAnciensEspaces())

        // Retrait des données des anciens espaces.
        assertEquals(1, a.store.supprimerDonneesAnciensEspaces())
        assertNull(a.nom("an-n"))
        assertEquals("Modifié dans ws-2", a.nom("an-1"))
        assertEquals(0, a.store.compterDonneesAnciensEspaces())
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty())
    }

    // --- S6 : rôle sans droit d'écriture ---------------------------------------------------------

    @Test
    fun roleSansDroitDEcritureLesModificationsSontEcartees() = runBlocking<Unit> {
        val (a, _) = deuxAppareilsSynchronises()
        serveur.tablesInterdites += "ANIMALS"
        a.base.executer("UPDATE ANIMALS SET nom = 'Refusé' WHERE uuid = 'an-1'")
        a.base.inserer("ANIMALS", "uuid" to "an-z", "nom" to "Nouveau")
        val bilan = a.moteur.synchroniser()
        assertEquals(0, bilan.refusees, "pas de refus bloqué qui reviendrait à chaque passage")
        assertEquals("Rex", a.nom("an-1"), "remis dans son état serveur")
        assertNull(a.nom("an-z"), "jamais sur le serveur : retiré de l'appareil")
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty())
        val ecartees = a.store.conflits().filter { it.type == TypeConflit.LECTURE_SEULE }
        assertEquals(2, ecartees.size)
        assertTrue(ecartees.any { it.ligneEcartee!!.contains("Refusé") })
        assertTrue(ecartees.any { it.ligneEcartee!!.contains("Nouveau") })
    }

    // --- Ligne orpheline : parent absent de l'appareil ------------------------------------------

    @Test
    fun ligneOrphelineEnAttenteEstRetireeAuLieuDEtreRefuseeAChaquePassage() = runBlocking<Unit> {
        val (a, _) = deuxAppareilsSynchronises()
        // Variable de ration dont la ration n'existe pas (reste d'une suppression sans cascade).
        a.base.executer("PRAGMA foreign_keys = OFF")
        a.base.inserer("RATION_SUPPLEMENTAL_VARIABLES", "idRation" to "ra-disparue", "variableKind" to 0, "value" to 50.0)
        a.base.executer("PRAGMA foreign_keys = ON")
        assertEquals(1, a.store.attente().count { it.table == "RATION_SUPPLEMENTAL_VARIABLES" })

        val bilan = a.moteur.synchroniser()
        assertEquals(0, bilan.refusees)
        assertEquals(0L, a.compter("RATION_SUPPLEMENTAL_VARIABLES"), "ligne orpheline retirée de l'appareil")
        assertTrue(a.store.attente(inclureBloquees = true).isEmpty(), "plus rien à envoyer ni de refus")
        assertEquals(1L, a.compter("RATIONS"), "les lignes rattachées à un parent présent restent")
    }

    // --- S8 : fichier de session -----------------------------------------------------------------

    @Test
    fun fichierDeSessionLisibleParLeSeulProprietaire() = runBlocking<Unit> {
        val chemin = java.io.File(dossier, "session/sync_session.json")
        val sessions = FichierSessionStore(chemin.absolutePath)
        sessions.ecrire(SessionSync("https://exemple.test", "jeton-secret", "csrf"))
        sessions.ecrire(SessionSync("https://exemple.test", "jeton-2", "csrf"))
        assertEquals("jeton-2", sessions.lire()!!.token)
        if (java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(chemin.toPath())))
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(chemin.parentFile.toPath())))
        }
        assertFalse(java.io.File(chemin.absolutePath + ".tmp").exists())
        sessions.effacer()
        assertNull(sessions.lire())
    }
}
