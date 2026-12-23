package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.EnLigne.ConteneurWeb
import fr.vetbrain.vetnutri_mp.Sync.BaseDeTest
import fr.vetbrain.vetnutri_mp.Sync.FauxServeur
import fr.vetbrain.vetnutri_mp.Sync.MemoireSessionStore
import fr.vetbrain.vetnutri_mp.Sync.ResultatConnexion
import fr.vetbrain.vetnutri_mp.Sync.SyncManager
import fr.vetbrain.vetnutri_mp.ViewModel.EtatSessionWeb
import fr.vetbrain.vetnutri_mp.ViewModel.MonCompteViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SessionWebViewModel
import java.io.File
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
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive

/**
 * « Mon compte » (droits RGPD) et conditions d'utilisation, pour les deux clients : version web
 * (session de la page, inscription avec la case des conditions) et application installée
 * associée à un compte (session de l'appareil, dissociation après la suppression).
 */
class CompteTest {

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
            withTimeout(10_000) { while (!condition()) delay(10) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError(message, e)
        }
    }

    private fun racineDepot(): File = File(System.getProperty("user.dir")).let { d ->
        if (File(d, "server").isDirectory) d else d.parentFile
    }

    // --- Version des conditions -------------------------------------------------------------

    /** La version du texte suit celle du serveur (Terms::VERSION) et celle des pages publiées. */
    @Test
    fun versionDesConditionsEgaleAuServeurEtAuxPages() {
        val racine = racineDepot()
        val php = File(racine, "server/src/Legal/Terms.php").readText()
        assertEquals(VERSION_CONDITIONS, Regex("VERSION = '([^']+)'").find(php)!!.groupValues[1])
        for (page in listOf("cgu.html", "confidentialite.html", "terms.html", "privacy.html")) {
            val html = File(racine, "server/public/$page").readText()
            assertTrue(VERSION_CONDITIONS in html, page)
        }
        val tex = File(racine, "docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex").readText()
        assertTrue(VERSION_CONDITIONS in tex)
    }

    @Test
    fun adressesDesPagesPubliees() {
        assertEquals("https://site.test/guide-utilisateur.pdf", PagesLegales.guide("https://site.test/", "fr"))
        assertEquals("https://site.test/user-guide.pdf", PagesLegales.guide("https://site.test", "zh"))
        assertEquals("https://site.test/cgu.html", PagesLegales.conditions("https://site.test/", "fr"))
        assertEquals("https://site.test/privacy.html", PagesLegales.confidentialite("https://site.test", "zh"))
        assertEquals(PagesLegales.SITE_PAR_DEFAUT + "/terms.html", PagesLegales.conditions(null, "en"))
        assertEquals(PagesLegales.SITE_PAR_DEFAUT + "/confidentialite.html", PagesLegales.confidentialite("pas une adresse", "fr"))
    }

    // --- Version web --------------------------------------------------------------------------

    @Test
    fun inscriptionWebExigeLaCaseDesConditions() = runBlocking {
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.demarrer()
        attendre("connexion affichée") { session.etat.value is EtatSessionWeb.Connexion }
        session.ouvrirInscription()
        assertTrue(session.etat.value is EtatSessionWeb.Inscription)

        session.inscrire("nouveau@test.invalid", "Un mot de passe 2026", "Dr Nouveau", "veterinaire", "", "", conditionsAcceptees = false)
        assertNotNull((session.etat.value as EtatSessionWeb.Inscription).erreur)
        assertTrue(serveur.inscriptions.isEmpty(), "rien n'est envoyé sans la case")

        session.inscrire("nouveau@test.invalid", "Un mot de passe 2026", "Dr Nouveau", "veterinaire", "12345", "", conditionsAcceptees = true)
        attendre("retour à la connexion") { (session.etat.value as? EtatSessionWeb.Connexion)?.info != null }
        val corps = serveur.inscriptions.single()
        assertTrue(corps["acceptTerms"]!!.jsonPrimitive.boolean)
        assertEquals(VERSION_CONDITIONS, corps["termsVersion"]!!.jsonPrimitive.content)
        assertEquals("12345", corps["ordinalNumber"]!!.jsonPrimitive.content)
        assertNull(corps["invitationKey"], "clé vide : non envoyée")
    }

    @Test
    fun inscriptionWebResoutLeDefiAntiRobot() = runBlocking {
        serveur.difficulteDefi = 10
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.demarrer()
        attendre("connexion affichée") { session.etat.value is EtatSessionWeb.Connexion }
        // Le défi est demandé dès l'ouverture du formulaire, résolu pendant la saisie.
        session.ouvrirInscription()
        attendre("défi demandé") { serveur.defisRemis == 1 }

        session.inscrire("nouveau@test.invalid", "Un mot de passe 2026", "Dr Nouveau", "veterinaire", "", "", conditionsAcceptees = true)
        attendre("retour à la connexion") { (session.etat.value as? EtatSessionWeb.Connexion)?.info != null }
        val corps = serveur.inscriptions.single()
        val defi = corps["challenge"]!!.jsonPrimitive.content
        assertTrue(fr.vetbrain.vetnutri_mp.Utils.PreuveDeTravail.verifie(defi, corps["solution"]!!.jsonPrimitive.content, 10))
        assertEquals(1, serveur.defisRemis, "le défi préparé a servi")

        // Défi préparé devenu invalide (expiré, déjà utilisé) : un nouveau est résolu, l'envoi repart seul.
        session.ouvrirInscription()
        attendre("deuxième défi") { serveur.defisRemis == 2 }
        serveur.defisValides.clear()
        session.inscrire("autre@test.invalid", "Un mot de passe 2026", "Dr Autre", "veterinaire", "", "", conditionsAcceptees = true)
        attendre("retour à la connexion") { (session.etat.value as? EtatSessionWeb.Connexion)?.info != null }
        assertEquals(3, serveur.defisRemis)
        assertEquals(3, serveur.inscriptions.size, "un envoi refusé puis un envoi accepté")
        assertEquals("v1.0.10.defi3", serveur.inscriptions.last()["challenge"]!!.jsonPrimitive.content)

        // Formulaire refusé pour une autre raison : le défi suivant se prépare pendant la correction.
        serveur.versionConditionsServeur = "2099-01-01"
        session.ouvrirInscription()
        session.inscrire("x@test.invalid", "Un mot de passe 2026", "Dr X", "veterinaire", "", "", conditionsAcceptees = true)
        attendre("erreur affichée") { (session.etat.value as? EtatSessionWeb.Inscription)?.erreur != null }
        attendre("défi suivant") { serveur.defisRemis == 5 }
    }

    @Test
    fun inscriptionWebSansDefiSurUnServeurPlusAncien() = runBlocking {
        serveur.defiConnu = false
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.demarrer()
        attendre("connexion affichée") { session.etat.value is EtatSessionWeb.Connexion }
        session.ouvrirInscription()
        session.inscrire("nouveau@test.invalid", "Un mot de passe 2026", "Dr Nouveau", "veterinaire", "", "", conditionsAcceptees = true)
        attendre("retour à la connexion") { (session.etat.value as? EtatSessionWeb.Connexion)?.info != null }
        assertNull(serveur.inscriptions.single()["challenge"])
    }

    @Test
    fun rappelEtAcceptationDesConditionsDansLaVersionWeb() = runBlocking {
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.connecter("veto@test.invalid", "secret", "")
        attendre("espace ouvert") { session.etat.value is EtatSessionWeb.EspaceOuvert }
        assertTrue(session.rappelConditions.value, "compte antérieur : conditions à accepter")
        session.accepterConditions()
        attendre("conditions acceptées") { !session.rappelConditions.value }
        assertEquals(VERSION_CONDITIONS, serveur.conditionsAcceptees)
    }

    @Test
    fun exportEtSuppressionDuCompteDansLaVersionWeb() = runBlocking {
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.connecter("veto@test.invalid", "secret", "")
        attendre("espace ouvert") { session.etat.value is EtatSessionWeb.EspaceOuvert }

        val fichiers = mutableMapOf<String, String>()
        val vm = MonCompteViewModel({ ClientCompte(c.api) }, { contenu, nom -> fichiers[nom] = contenu; true }, Dispatchers.Unconfined)
        vm.charger().join()
        assertEquals(true, vm.ecran.value.disponible)
        assertFalse(vm.ecran.value.conditions!!.upToDate)

        // Conditions : rien sans la case cochée.
        vm.accepterConditions().join()
        assertNull(serveur.conditionsAcceptees)
        vm.cocherConditions(true)
        vm.accepterConditions().join()
        assertTrue(vm.ecran.value.conditions!!.upToDate)

        vm.exporter().join()
        val (nom, contenu) = fichiers.entries.single()
        assertEquals("vetnutri-mes-donnees-2026-12-14.json", nom)
        assertTrue("vetnutri-account-export" in contenu)

        vm.demanderSuppression().join()
        assertTrue(vm.ecran.value.impact!!.canDelete)
        vm.confirmerSuppression("faux", "").join()
        assertFalse(vm.ecran.value.supprime)
        assertNotNull(vm.ecran.value.erreur, "mot de passe refusé : message")
        assertFalse(serveur.compteSupprime)

        vm.confirmerSuppression("secret", "").join()
        assertTrue(vm.ecran.value.supprime)
        assertTrue(serveur.compteSupprime)
        session.compteSupprime()
        attendre("retour à la connexion") { (session.etat.value as? EtatSessionWeb.Connexion)?.info != null }
        assertNull(c.magasin.espace, "données de l'espace oubliées")
    }

    @Test
    fun adresseDeConnexionChangeeApresConfirmation() = runBlocking {
        var attente: String? = null
        var recent = true
        val envois = mutableListOf<String>()
        val api = object : fr.vetbrain.vetnutri_mp.Examens.AppelApi {
            override suspend fun appelJson(methode: String, chemin: String, corps: String?): String = when {
                chemin == "/account/profile" -> {
                    val change = if (!recent) "" else ", \"emailChange\": " + (attente?.let { "{\"email\": \"$it\", \"expiresAt\": \"2026-12-23T10:00:00Z\"}" } ?: "null")
                    "{\"user\": {\"id\": \"u\", \"email\": \"a@test.invalid\", \"displayName\": \"A\", \"profession\": \"veterinaire\"}$change}"
                }
                chemin == "/account/email" && methode == "DELETE" -> { attente = null; "" }
                chemin == "/account/email" -> {
                    envois += corps!!
                    if ("\"totp\"" !in corps) throw fr.vetbrain.vetnutri_mp.Sync.ApiException(401, "totp_required", "Code demandé.")
                    attente = "b@test.invalid"
                    "{\"status\": \"accepted\"}"
                }
                chemin == "/workspace-requests" -> "{\"requests\": []}"
                else -> "{}"
            }
        }
        val vm = MonCompteViewModel({ ClientCompte(api) }, { _, _ -> true }, Dispatchers.Unconfined)
        vm.charger().join()
        assertTrue(vm.ecran.value.profil!!.emailModifiable)
        assertNull(vm.ecran.value.profil!!.emailChange)

        vm.ouvrirFormulaireAdresse()
        vm.changerAdresse("sans arobase", "secret", "").join()
        assertNotNull(vm.ecran.value.erreur)
        assertEquals(emptyList(), envois)
        vm.changerAdresse(" b@test.invalid ", "secret", "").join()
        assertTrue(vm.ecran.value.totpDemande && vm.ecran.value.formulaireAdresse)
        vm.changerAdresse(" b@test.invalid ", "secret", "123456").join()
        assertFalse(vm.ecran.value.formulaireAdresse)
        assertEquals("b@test.invalid", vm.ecran.value.profil!!.emailChange!!.email)
        assertEquals("a@test.invalid", vm.ecran.value.profil!!.email, "l'adresse actuelle sert jusqu'à la confirmation")

        // Le profil enregistré ne fait pas disparaître la demande
        vm.enregistrerProfil("A", "", "", "veterinaire").join()
        assertNotNull(vm.ecran.value.profil!!.emailChange)
        vm.annulerChangementAdresse().join()
        assertNull(vm.ecran.value.profil!!.emailChange)

        recent = false
        vm.charger().join()
        assertFalse(vm.ecran.value.profil!!.emailModifiable, "serveur antérieur : pas de bouton")
    }

    @Test
    fun groupeDePartageSansAutreResponsableBloqueLaSuppression() = runBlocking {
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        val session = SessionWebViewModel(c.api, c.magasin, Dispatchers.Unconfined)
        session.connecter("veto@test.invalid", "secret", "")
        attendre("espace ouvert") { session.etat.value is EtatSessionWeb.EspaceOuvert }
        val vm = MonCompteViewModel({ ClientCompte(c.api) }, { _, _ -> true }, Dispatchers.Unconfined)
        vm.charger().join()

        // Conséquences annoncées : groupe supprimé, groupe quitté avec ses partages.
        serveur.groupeSansAutreResponsable = true
        vm.demanderSuppression().join()
        val impact = vm.ecran.value.impact!!
        assertTrue(impact.canDelete)
        assertEquals(listOf("Solo"), impact.groupsDeleted.map { it.name })
        assertEquals(2, impact.groupsLeft.single().sharesRemoved)

        // Refus du serveur : conséquences relues, l'obstacle est montré et la suppression n'a pas lieu.
        vm.confirmerSuppression("secret", "").join()
        assertFalse(vm.ecran.value.supprime)
        assertFalse(serveur.compteSupprime)
        val relu = vm.ecran.value.impact!!
        assertFalse(relu.canDelete)
        assertEquals("Club", relu.groupBlockers.single().name)
        assertEquals(1, relu.groupBlockers.single().otherMembers)
    }

    @Test
    fun sansCompteLaFonctionEstExpliquee() = runBlocking {
        val vm = MonCompteViewModel({ null }, { _, _ -> true }, Dispatchers.Unconfined)
        vm.charger().join()
        assertEquals(false, vm.ecran.value.disponible)
        vm.demanderSuppression().join()
        assertNull(vm.ecran.value.impact)
    }

    @Test
    fun texteDesConditionsPlusAncienQueLeServeur() = runBlocking {
        serveur.versionConditionsServeur = "2027-06-01"
        val c = ConteneurWeb(serveur.client(), "http://serveur.test")
        c.api.connecter("veto@test.invalid", "secret")
        val vm = MonCompteViewModel({ ClientCompte(c.api) }, { _, _ -> true }, Dispatchers.Unconfined)
        vm.charger().join()
        assertFalse(vm.ecran.value.texteAJour)
        vm.cocherConditions(true)
        vm.accepterConditions().join()
        assertNull(serveur.conditionsAcceptees, "aucune acceptation d'un texte non affiché")
    }

    // --- Application installée ----------------------------------------------------------------

    @Test
    fun applicationAssocieeExporteEtSupprimeLeCompte() = runBlocking {
        val base = BaseDeTest()
        val dossier = Files.createTempDirectory("vetnutri-compte").toString()
        val manager = SyncManager(base.store, MemoireSessionStore(), serveur::client, scope, antiRebondMs = 60_000, dossierTemporaire = dossier)
        fermetures += { manager.arreter(); base.fermerApres(scope); File(dossier).deleteRecursively() }

        assertNull(manager.compte(), "sans compte : fonction masquée")
        assertNull(manager.definirServeur("http://127.0.0.1:8080"))
        assertTrue(manager.connecter("veto@test.invalid", "secret", null) is ResultatConnexion.Connecte)
        assertNull(manager.choisirEspace(serveur.espace))

        val service = assertNotNull(manager.compte())
        assertTrue("vetnutri-account-export" in service.exporter())
        assertEquals(VERSION_CONDITIONS, service.accepterConditions().acceptedVersion)

        val vm = MonCompteViewModel({ manager.compte() }, { _, _ -> true }, Dispatchers.Unconfined)
        vm.demanderSuppression().join()
        vm.confirmerSuppression("secret", "").join()
        assertTrue(vm.ecran.value.supprime, vm.ecran.value.erreur)
        manager.dissocier()
        assertNull(manager.etat.value.espace, "appareil dissocié")
        assertFalse(manager.etat.value.sessionOuverte)
        assertNull(manager.compte())
    }
}
