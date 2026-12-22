package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import okio.FileSystem

/**
 * Point d'entrée de l'interface pour la synchronisation (compte FACULTATIF : sans compte, rien ne
 * change). Une seule instance par application (à créer avec la base, à côté d'`AppContainer`).
 *
 * Parcours : [definirServeur] → [connecter] → [choisirEspace] → [envoyerDonneesLocales] (première
 * fois), puis synchronisation au démarrage ([demarrer]), sur demande ([synchroniserMaintenant]) et
 * [ANTI_REBOND_MS] après chaque modification locale. Un seul passage à la fois ([Mutex]) ; tout se
 * fait sur [AppDispatchers.IO] ; [annuler] interrompt le passage en cours (rien n'est perdu : les
 * modifications non confirmées restent en attente).
 *
 * Le passage en cours et l'anti-rebond sont des références atomiques (lues et remplacées depuis
 * plusieurs coroutines) ; une demande d'une autre nature que le passage en cours (envoi initial
 * pendant une synchronisation) attend sa fin puis s'exécute. Dissociation et changement d'espace
 * annulent d'abord l'anti-rebond et le passage, puis effacent le suivi sous le même verrou que les
 * passages.
 */
@OptIn(ExperimentalAtomicApi::class)
class SyncManager(
        private val store: SyncLocalStore,
        private val sessions: SessionStore = FichierSessionStore(),
        private val creerClient: () -> HttpClient = ::creerClientHttpSync,
        private val scope: CoroutineScope,
        private val antiRebondMs: Long = ANTI_REBOND_MS,
        private val dossierTemporaire: String = FileSystem.SYSTEM_TEMPORARY_DIRECTORY.toString(),
        /**
         * Une base locale par espace ([BasesParEspace]) : changer d'espace ouvre la base de l'autre
         * espace (l'application est reconstruite sur elle) au lieu de mettre celui-ci de côté.
         * null : une seule base (tests, outils).
         */
        private val basculer: (suspend (espace: EspaceApi, source: EtatSyncLocal) -> String?)? = null
) : SynchronisationService {
    override val basesParEspace: Boolean get() = basculer != null

    private val _etat = MutableStateFlow(EtatSynchronisation())
    override val etat: StateFlow<EtatSynchronisation> = _etat.asStateFlow()

    private val verrou = Mutex()

    private enum class ActionSync { SYNCHRONISER, ENVOI_INITIAL }

    /** Passage demandé ([precedent] : passage d'une autre nature qu'il attend). */
    private class Passage(val action: ActionSync, val job: Job, val precedent: Job?)

    private val passage = AtomicReference<Passage?>(null)
    private val antiRebond = AtomicReference<Job?>(null)
    private var surveillance: Job? = null
    private var http: HttpClient? = null
    private var api: SyncApiClient? = null

    /** À appeler une fois au démarrage : relit l'état et synchronise si l'appareil est associé. */
    override suspend fun demarrer() {
        rafraichir()
        val local = store.lireEtat()
        local.serverUrl?.let { client(it) }
        val session = api?.aUneSession() == true
        _etat.update { it.copy(sessionOuverte = session, reconnexionRequise = local.workspaceId != null && !session) }
        if (surveillance == null) {
            surveillance = scope.launch(AppDispatchers.IO) {
                store.changementsAttente().collect { modificationLocale() }
            }
        }
        if (session && local.workspaceId != null) rechargerEspaces()
        if (session && local.workspaceId != null && local.initialUploadDone) synchroniserMaintenant()
        // Base neuve d'un espace (ouverte par un changement d'espace) : rien à envoyer, le premier
        // passage télécharge la base partagée et les fiches de l'espace
        else if (session && local.workspaceId != null && apercuEnvoiInitial().total == 0) envoyerDonneesLocales()
    }

    /** Arrête la surveillance et le passage en cours (fermeture de l'application). */
    override fun arreter() {
        surveillance?.cancel(); surveillance = null
        antiRebond.exchange(null)?.cancel()
        annulerPassages()
        http?.close(); http = null; api = null
    }

    // --- Compte et espace --------------------------------------------------------------------

    /** Enregistre l'adresse du serveur. Retourne un message d'erreur, ou null si elle est acceptée. */
    override suspend fun definirServeur(adresse: String): String? {
        val normalisee = try {
            SyncApiClient.normaliserAdresseServeur(adresse)
        } catch (e: AdresseServeurException) {
            return e.message
        }
        val local = store.lireEtat()
        if (local.workspaceId != null && local.serverUrl != normalisee) {
            return "Cet appareil est associé à un espace d'un autre serveur : dissociez-le d'abord."
        }
        store.modifierEtat { it.copy(serverUrl = normalisee) }
        client(normalisee)
        rafraichir()
        return null
    }

    /**
     * Connexion. Sans adresse de serveur enregistrée, celle du site ([PagesLegales.SITE_PAR_DEFAUT])
     * est retenue : se connecter ne demande que l'adresse électronique et le mot de passe.
     * [codeTotp] : si [ResultatConnexion.CodeRequis].
     */
    override suspend fun connecter(email: String, motDePasse: String, codeTotp: String?): ResultatConnexion {
        if (api == null && store.lireEtat().serverUrl == null) {
            definirServeur(fr.vetbrain.vetnutri_mp.Compte.PagesLegales.SITE_PAR_DEFAUT)?.let { return ResultatConnexion.Erreur(it) }
        }
        val client = api ?: store.lireEtat().serverUrl?.let { client(it) }
                ?: return ResultatConnexion.Erreur("Indiquez d'abord l'adresse du serveur.")
        return try {
            apresConnexion(client, client.connecter(email, motDePasse, codeTotp))
        } catch (e: ApiException) {
            if (e.code == "totp_required") ResultatConnexion.CodeRequis(e.message ?: "Code requis.")
            else ResultatConnexion.Erreur(messageErreur(e))
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            ResultatConnexion.Erreur(messageErreur(e))
        }
    }

    /**
     * Client du serveur pour se connecter. Sans adresse enregistrée, celle du site
     * ([PagesLegales.SITE_PAR_DEFAUT]) est retenue.
     */
    private suspend fun clientDeConnexion(): SyncApiClient? {
        if (api == null && store.lireEtat().serverUrl == null) {
            if (definirServeur(fr.vetbrain.vetnutri_mp.Compte.PagesLegales.SITE_PAR_DEFAUT) != null) return null
        }
        return api ?: store.lireEtat().serverUrl?.let { client(it) }
    }

    /** Session ouverte (mot de passe, Google ou Apple) : compte noté, espaces relus. */
    private suspend fun apresConnexion(client: SyncApiClient, profil: ProfilApi): ResultatConnexion {
        val local = store.lireEtat()
        if (local.workspaceId != null && local.accountId != null && local.accountId != profil.user.id) {
            client.deconnecter()
            return ResultatConnexion.Erreur("Cet appareil est associé à un autre compte : dissociez-le d'abord.")
        }
        store.modifierEtat {
            it.copy(accountId = profil.user.id, accountEmail = profil.user.email, accountName = profil.user.displayName)
        }
        _etat.update { it.copy(espacesDisponibles = profil.workspaces, statutCompte = profil.status ?: profil.user.status, sessionOuverte = true, reconnexionRequise = false, derniereErreur = null) }
        noterRole(profil.workspaces)
        rafraichir()
        if (local.workspaceId != null && local.initialUploadDone) synchroniserMaintenant()
        return ResultatConnexion.Connecte(profil.workspaces)
    }

    override suspend fun fournisseursExternes(): List<String> = try {
        clientDeConnexion()?.fournisseursExternes().orEmpty()
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        fr.vetbrain.vetnutri_mp.Utils.AppLog.d("SyncManager", "Fournisseurs d'identité inconnus : ${e.message}")
        emptyList()
    }

    override suspend fun commencerConnexionExterne(fournisseur: String): fr.vetbrain.vetnutri_mp.Compte.DemandeConnexionExterne? {
        val client = clientDeConnexion() ?: return null
        val secret = fr.vetbrain.vetnutri_mp.Compte.ConnexionExterne.nouveauSecret()
        val empreinte = fr.vetbrain.vetnutri_mp.Compte.ConnexionExterne.empreinte(secret)
        return fr.vetbrain.vetnutri_mp.Compte.DemandeConnexionExterne(
                fournisseur, secret, fr.vetbrain.vetnutri_mp.Compte.FournisseursIdentite.adresseDebut(client.baseUrl, fournisseur, empreinte))
    }

    override suspend fun terminerConnexionExterne(
            demande: fr.vetbrain.vetnutri_mp.Compte.DemandeConnexionExterne,
            codeTotp: String?,
            inscription: fr.vetbrain.vetnutri_mp.Compte.InscriptionExterne?
    ): fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne {
        val client = clientDeConnexion()
                ?: return fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.Erreur("Indiquez d'abord l'adresse du serveur.", definitive = true)
        val corps = fr.vetbrain.vetnutri_mp.Compte.ConnexionExterne.corpsFin(
                secret = demande.secret, codeTotp = codeTotp, inscription = inscription, garderSession = true)
        return try {
            val profil = client.terminerConnexionExterne(corps)
            when (val r = apresConnexion(client, profil)) {
                is ResultatConnexion.Erreur -> fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.Erreur(r.message, definitive = true)
                else -> fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.Connecte(profil)
            }
        } catch (e: ApiException) {
            fr.vetbrain.vetnutri_mp.Compte.ConnexionExterne.resultat(e)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            // Réseau coupé pendant l'attente : la connexion peut encore aboutir.
            fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.Erreur(messageErreur(e), definitive = false)
        }
    }

    /** Recharge la liste des espaces du compte. */
    override suspend fun rechargerEspaces(): List<EspaceApi> {
        val client = api ?: return emptyList()
        return try {
            client.espaces().also { espaces ->
                _etat.update { it.copy(espacesDisponibles = espaces) }
                noterRole(espaces)
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            signalerErreur(e)
            emptyList()
        }
    }

    /**
     * Choisit l'espace synchronisé avec cet appareil (personnel ou cabinet). Le suivi des
     * modifications commence ; les données de l'appareil partent avec [envoyerDonneesLocales].
     * Retourne un message d'erreur ou null.
     */
    override suspend fun choisirEspace(espaceId: String): String? {
        val espace = _etat.value.espacesDisponibles.firstOrNull { it.id == espaceId }
                ?: return "Espace introuvable : rechargez la liste."
        val local = store.lireEtat()
        if (local.workspaceId != null && local.workspaceId != espaceId) {
            return "Cet appareil est déjà associé à un autre espace : dissociez-le d'abord."
        }
        store.modifierEtat {
            it.copy(workspaceId = espace.id, workspaceName = espace.name, workspaceType = espace.type,
                    workspaceRole = espace.role, trackingEnabled = true,
                    initialUploadDone = if (local.workspaceId == espaceId) local.initialUploadDone else false,
                    lastRevision = if (local.workspaceId == espaceId) local.lastRevision else 0)
        }
        rafraichir()
        return null
    }

    /**
     * Envoi initial (première connexion) : les aliments et référentiels standard modifiés
     * deviennent des fiches personnelles, la base partagée est mise à jour, toutes les données de
     * l'appareil partent vers l'espace choisi.
     */
    override fun envoyerDonneesLocales(): Job = lancer(ActionSync.ENVOI_INITIAL)

    /** Lance un passage (ou retourne celui en cours). */
    override fun synchroniserMaintenant(): Job = lancer(ActionSync.SYNCHRONISER)

    /** Interrompt le passage en cours. */
    override fun annuler() {
        annulerPassages()
    }

    private fun annulerPassages(): List<Job> {
        val courant = passage.load() ?: return emptyList()
        courant.job.cancel()
        courant.precedent?.cancel()
        return listOfNotNull(courant.job, courant.precedent)
    }

    /** Anti-rebond annulé, passage annulé et attendu : plus rien ne tourne sur l'espace actuel. */
    private suspend fun arreterPassages() {
        antiRebond.exchange(null)?.cancel()
        annulerPassages().forEach { it.join() }
    }

    /** Ferme la session ; l'appareil reste associé à l'espace (les modifications restent suivies). */
    override suspend fun deconnecter() {
        annulerPassages()
        api?.deconnecter()
        _etat.update { it.copy(sessionOuverte = false, reconnexionRequise = it.espace != null) }
    }

    /**
     * Dissocie l'appareil de l'espace : fin de session, suivi arrêté, file d'attente effacée. Les
     * données locales restent ; celles de l'espace (et les modifications pas encore envoyées) lui
     * restent rattachées : elles ne partiront que vers ce même espace, si l'appareil y est de
     * nouveau associé ([supprimerDonneesAnciensEspaces] les retire de l'appareil). Une nouvelle
     * association refera un envoi initial.
     */
    override suspend fun dissocier() {
        arreterPassages()
        api?.deconnecter()
        verrou.withLock { store.reinitialiser(garderServeur = true) }
        _etat.update { it.copy(sessionOuverte = false, reconnexionRequise = false, espacesDisponibles = emptyList(), statutCompte = null) }
        rafraichir()
    }

    // --- Conflits et refus -------------------------------------------------------------------

    /** Versions écartées (conflits, fiches en lecture seule, conversions). */
    suspend fun conflits(): List<ConflitSync> = store.conflits()

    override suspend fun marquerConflitsVus() {
        store.marquerConflitsVus()
        rafraichir()
    }

    /** Modifications refusées par le serveur (code et message dans chaque élément). */
    suspend fun refus(): List<ModificationLocale> = store.attente(inclureBloquees = true).filter { it.blockedCode != null }

    /** Remet les modifications refusées dans la file et relance un passage. */
    override suspend fun reessayerRefus(): Job {
        store.debloquerTout()
        rafraichir()
        return synchroniserMaintenant()
    }

    override suspend fun conflitsAffiches(): List<ConflitAffiche> = conflits().map { c ->
        val libelle = LibellesSync.libelleJson(c.table, c.ligneEcartee)
                ?: LibellesSync.libelle(c.table, store.lireLigne(c.table, c.cle))
        ConflitAffiche(c, libelle ?: c.cle)
    }

    override suspend fun refusAffiches(): List<RefusAffiche> = refus().map { m ->
        RefusAffiche(m, LibellesSync.libelle(m.table, store.lireLigne(m.table, m.cle)) ?: m.cle)
    }

    // --- Espace : aperçu et changement -------------------------------------------------------

    override suspend fun catalogueGereParLeServeur(): Boolean = store.lireEtat().workspaceId != null

    override suspend fun supprimerDonneesAnciensEspaces(): Int {
        val n = verrou.withLock { store.supprimerDonneesAnciensEspaces() }
        rafraichir()
        return n
    }

    override suspend fun apercuEnvoiInitial(): ApercuEnvoiInitial {
        val comptes = LinkedHashMap<String, Int>()
        for (table in TABLES_APERCU) {
            val n = store.compterLignes(table)
            if (n > 0) comptes[table] = n
        }
        return ApercuEnvoiInitial(comptes)
    }

    override suspend fun changerEspace(espaceId: String): String? {
        val espace = _etat.value.espacesDisponibles.firstOrNull { it.id == espaceId } ?: return "Espace introuvable : rechargez la liste."
        if (store.lireEtat().workspaceId == espaceId) return null
        arreterPassages()
        basculer?.let { return it(espace, store.lireEtat()) }
        verrou.withLock {
            val local = store.lireEtat()
            store.reinitialiser(garderServeur = true)
            store.modifierEtat {
                it.copy(accountId = local.accountId, accountEmail = local.accountEmail, accountName = local.accountName)
            }
        }
        _etat.update { it.copy(derniereErreur = null, dernierBilan = null) }
        return choisirEspace(espaceId)
    }

    // --- Fiches du catalogue -----------------------------------------------------------------

    override suspend fun statutFiche(table: String, id: String): StatutFicheSync? {
        if (id.isBlank() || store.lireEtat().workspaceId == null) return null
        val meta = store.meta(table, CleSync.texte(listOf(id)))
                ?: return StatutFicheSync(PorteeFiche.LOCALE)
        val portee = when (meta.portee) {
            TablesSynchronisees.PORTEE_PARTAGEE -> PorteeFiche.PARTAGEE
            TablesSynchronisees.PORTEE_GROUPE -> PorteeFiche.GROUPE
            TablesSynchronisees.PORTEE_ANCIEN_ESPACE, TablesSynchronisees.PORTEE_ANCIEN_GROUPE -> PorteeFiche.ANCIEN_ESPACE
            else -> PorteeFiche.PERSONNELLE
        }
        return StatutFicheSync(portee, meta.serverVersion, meta.deprecated == true, meta.remplacePar?.takeIf { it.isNotBlank() })
    }

    override suspend fun remplacements(table: String, ids: Collection<String>): Map<String, String> {
        if (store.lireEtat().workspaceId == null) return emptyMap()
        val resultat = LinkedHashMap<String, String>()
        for (id in ids.toSet()) {
            var courant = id
            var vivant: String? = null
            val vus = mutableSetOf(id)
            while (true) {
                val suivant = store.meta(table, CleSync.texte(listOf(courant)))
                        ?.takeIf { it.deprecated == true }?.remplacePar?.takeIf { it.isNotBlank() } ?: break
                if (!vus.add(suivant)) break
                courant = suivant
                if (store.lireLigne(table, CleSync.texte(listOf(suivant))) != null) vivant = suivant
            }
            vivant?.let { resultat[id] = it }
        }
        return resultat
    }

    override suspend fun dupliquer(table: String, id: String): ResultatActionSync {
        val (client, espace) = clientEtEspace() ?: return ResultatActionSync(false, MESSAGE_CONNEXION)
        return try {
            val copie = client.dupliquer(espace, table, id)
            synchroniserMaintenant()
            ResultatActionSync(true, "Copie créée dans votre base : elle arrive avec la synchronisation en cours.", copie.id)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            echecAction(e)
        }
    }

    override suspend fun lireFiche(table: String, id: String): Map<String, List<JsonObject>>? {
        if (TablesSynchronisees.table(table)?.versionnee != true) return null
        return CatalogueSync.lireFamille(store, table, id)
    }

    override suspend fun proposer(
            table: String,
            id: String,
            revision: Boolean,
            justification: String,
            source: String?,
            lignes: Map<String, List<JsonObject>>?
    ): ResultatActionSync {
        if (justification.isBlank()) return ResultatActionSync(false, "La justification est obligatoire.")
        val (client, espace) = clientEtEspace() ?: return ResultatActionSync(false, MESSAGE_CONNEXION)
        val corps = if (revision) {
            val famille = lignes ?: CatalogueSync.lireFamille(store, table, id)
                    ?: return ResultatActionSync(false, "Fiche introuvable sur cet appareil.")
            buildJsonObject {
                put("kind", "revision"); put("targetTable", table); put("targetId", id)
                put("content", buildJsonObject {
                    put("table", table); put("rowId", id)
                    put("rows", JsonObject(famille.mapValues { (_, lignes) -> JsonArray(lignes) }))
                })
                put("justification", justification.trim())
                source?.trim()?.takeIf { it.isNotEmpty() }?.let { put("source", it) }
            }
        } else {
            val enAttente = store.attente(inclureBloquees = true).any { m ->
                m.table == table && m.cle == CleSync.texte(listOf(id)) ||
                        CatalogueSync.racineDe(store, m.table, m.cle) == (table to id)
            }
            if (enAttente) return ResultatActionSync(false, "Des modifications de cette fiche ne sont pas encore envoyées : synchronisez d'abord.")
            buildJsonObject {
                put("kind", "creation"); put("workspaceId", espace); put("targetTable", table); put("targetId", id)
                put("justification", justification.trim())
                source?.trim()?.takeIf { it.isNotEmpty() }?.let { put("source", it) }
            }
        }
        return try {
            val proposition = client.proposer(corps)
            ResultatActionSync(true, "Proposition envoyée : un administrateur l'examinera.", proposition.id)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            echecAction(e)
        }
    }

    override suspend fun mesPropositions(): ResultatPropositions {
        val client = api?.takeIf { it.aUneSession() } ?: return ResultatPropositions(erreur = MESSAGE_CONNEXION)
        return try {
            ResultatPropositions(client.mesPropositions())
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            ResultatPropositions(erreur = echecAction(e).message)
        }
    }

    override suspend fun examens(): fr.vetbrain.vetnutri_mp.Examens.ServiceExamens? {
        val client = api ?: store.lireEtat().serverUrl?.let { client(it) } ?: return null
        return if (client.aUneSession()) fr.vetbrain.vetnutri_mp.Examens.ClientExamens(client) else null
    }

    override suspend fun recherche(): fr.vetbrain.vetnutri_mp.Recherche.ServiceRecherche? {
        val etatLocal = store.lireEtat()
        val espace = etatLocal.workspaceId ?: return null
        val client = api ?: etatLocal.serverUrl?.let { client(it) } ?: return null
        return if (client.aUneSession()) fr.vetbrain.vetnutri_mp.Recherche.ClientRecherche(client, espace) else null
    }

    override suspend fun auteurs(): fr.vetbrain.vetnutri_mp.Compte.ServiceAuteurs? {
        val etatLocal = store.lireEtat()
        val espace = etatLocal.workspaceId ?: return null
        val client = api ?: etatLocal.serverUrl?.let { client(it) } ?: return null
        return if (client.aUneSession()) fr.vetbrain.vetnutri_mp.Compte.ClientAuteurs(client, espace) else null
    }

    override suspend fun cas(): fr.vetbrain.vetnutri_mp.Cas.ServiceCas? {
        val client = api ?: store.lireEtat().serverUrl?.let { client(it) } ?: return null
        return if (client.aUneSession()) fr.vetbrain.vetnutri_mp.Cas.ClientCas(client) else null
    }

    override suspend fun membres(): fr.vetbrain.vetnutri_mp.Compte.ServiceMembres? {
        val client = api ?: store.lireEtat().serverUrl?.let { client(it) } ?: return null
        return if (client.aUneSession()) fr.vetbrain.vetnutri_mp.Compte.ClientMembres(client) else null
    }

    override suspend fun identiteEspaces(): fr.vetbrain.vetnutri_mp.Compte.ServiceIdentiteEspace? {
        val client = api ?: store.lireEtat().serverUrl?.let { client(it) } ?: return null
        return if (client.aUneSession()) fr.vetbrain.vetnutri_mp.Compte.ClientIdentiteEspace(client) else null
    }

    override suspend fun annonces(): fr.vetbrain.vetnutri_mp.Compte.ServiceAnnonces? {
        val client = api ?: store.lireEtat().serverUrl?.let { client(it) } ?: return null
        return if (client.aUneSession()) fr.vetbrain.vetnutri_mp.Compte.ClientAnnonces(client) else null
    }

    override suspend fun compte(): fr.vetbrain.vetnutri_mp.Compte.ServiceCompte? {
        val client = api ?: store.lireEtat().serverUrl?.let { client(it) } ?: return null
        return if (client.aUneSession()) fr.vetbrain.vetnutri_mp.Compte.ClientCompte(client) else null
    }

    override suspend fun administration(): fr.vetbrain.vetnutri_mp.Administration.ServiceAdministration? {
        val client = api ?: store.lireEtat().serverUrl?.let { client(it) } ?: return null
        return if (client.aUneSession()) fr.vetbrain.vetnutri_mp.Administration.ClientAdministration(client) else null
    }

    private suspend fun clientEtEspace(): Pair<SyncApiClient, String>? {
        val client = api?.takeIf { it.aUneSession() } ?: return null
        val espace = store.lireEtat().workspaceId ?: return null
        return client to espace
    }

    private fun echecAction(e: Exception): ResultatActionSync {
        if (e is ApiException && e.authentificationRequise) {
            _etat.update { it.copy(sessionOuverte = false, reconnexionRequise = true) }
        }
        AppLog.w("SyncManager", "Action refusée : ${e.message}")
        return ResultatActionSync(false, messageErreur(e))
    }

    // --- Interne ------------------------------------------------------------------------------

    private fun client(adresse: String): SyncApiClient {
        api?.takeIf { it.baseUrl == adresse }?.let { return it }
        http?.close()
        val nouveau = creerClient()
        http = nouveau
        return SyncApiClient(nouveau, adresse, sessions).also { api = it }
    }

    /**
     * Lance un passage : celui en cours s'il est de même nature, sinon un nouveau qui attend la
     * fin du passage en cours (un envoi initial demandé pendant une synchronisation déclenchée par
     * l'anti-rebond n'est jamais remplacé par elle).
     */
    private fun lancer(action: ActionSync): Job {
        while (true) {
            val courant = passage.load()
            if (courant != null && courant.job.isActive && courant.action == action) return courant.job
            val precedent = courant?.job?.takeIf { it.isActive }
            val job = scope.launch(AppDispatchers.IO, start = CoroutineStart.LAZY) {
                precedent?.join()
                executer(action)
            }
            if (passage.compareAndSet(courant, Passage(action, job, precedent))) {
                job.start()
                return job
            }
            job.cancel()
        }
    }

    private suspend fun executer(action: ActionSync) {
        verrou.withLock {
            val client = api
            if (client == null) {
                _etat.update { it.copy(derniereErreur = "Indiquez d'abord l'adresse du serveur.") }
                return@withLock
            }
            val local = store.lireEtat()
            // Association changée depuis la demande (anti-rebond d'avant une dissociation…) : rien à faire.
            if (action == ActionSync.SYNCHRONISER && (local.workspaceId == null || !local.initialUploadDone)) return@withLock
            _etat.update { it.copy(enCours = true, derniereErreur = null) }
            try {
                val moteur = SyncEngine(store, client, dossierTemporaire) { etape -> _etat.update { it.copy(etape = etape) } }
                val bilan = when (action) {
                    ActionSync.SYNCHRONISER -> moteur.synchroniser()
                    ActionSync.ENVOI_INITIAL -> moteur.envoiInitial()
                }
                _etat.update { it.copy(dernierBilan = bilan, reconnexionRequise = false, sessionOuverte = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                signalerErreur(e)
            } finally {
                _etat.update { it.copy(enCours = false, etape = null) }
                try {
                    rafraichir()
                } catch (e: Exception) {
                    e.rethrowIfCancellation()
                    AppLog.w("SyncManager", "État non relu : ${e.message}")
                }
            }
        }
    }

    /** Rôle du compte dans l'espace associé, tel que le serveur l'annonce (il a pu changer). */
    private suspend fun noterRole(espaces: List<EspaceApi>) {
        val local = store.lireEtat()
        val espace = espaces.firstOrNull { it.id == local.workspaceId } ?: return
        if (espace.role != local.workspaceRole) {
            store.modifierEtat { it.copy(workspaceRole = espace.role, workspaceName = espace.name) }
            rafraichir()
        }
    }

    private suspend fun signalerErreur(e: Exception) {
        val message = messageErreur(e)
        if (e is ApiException) {
            AppLog.w("SyncManager", "Synchronisation interrompue : $message (HTTP ${e.status}, code ${e.code})")
        } else {
            // Erreur locale (base, lecture de l'instantané…) : la trace dit où.
            AppLog.w("SyncManager", "Synchronisation interrompue : $message", e)
        }
        if (e is ApiException && e.authentificationRequise) {
            _etat.update { it.copy(sessionOuverte = false, reconnexionRequise = true) }
        }
        store.modifierEtat { it.copy(lastError = message) }
        _etat.update { it.copy(derniereErreur = message) }
    }

    private fun messageErreur(e: Exception): String = when {
        e is ApiException && e.authentificationRequise -> "Session expirée : reconnectez-vous."
        e is ApiException && e.status == 429 ->
            "Trop de demandes : réessayez" + (e.retryAfterSeconds?.let { " dans $it s." } ?: " plus tard.")
        e is SyncException -> e.message ?: "Synchronisation impossible."
        else -> "Synchronisation impossible : ${e.message ?: e::class.simpleName}"
    }

    /** Modification locale notée : passage [antiRebondMs] après la dernière. */
    private suspend fun modificationLocale() {
        rafraichir()
        val local = store.lireEtat()
        if (local.workspaceId == null || !local.initialUploadDone || api?.aUneSession() != true) return
        if (store.compterAttente().first == 0) return
        val nouveau = scope.launch(AppDispatchers.IO, start = CoroutineStart.LAZY) {
            delay(antiRebondMs)
            synchroniserMaintenant()
        }
        antiRebond.exchange(nouveau)?.cancel()
        nouveau.start()
    }

    private suspend fun rafraichir() {
        val local = store.lireEtat()
        val (enAttente, bloquees) = store.compterAttente()
        val nonVus = store.conflits().count { !it.vu }
        val recuesEnInstance = store.compterRecuesEnInstance()
        val anciennes = store.compterDonneesAnciensEspaces()
        _etat.update { e ->
            e.copy(
                    adresseServeur = local.serverUrl,
                    compte = local.accountId?.let { CompteSync(it, local.accountEmail.orEmpty(), local.accountName) },
                    espace = local.workspaceId?.let { EspaceApi(it, local.workspaceType.orEmpty(), local.workspaceName.orEmpty(), local.workspaceRole) },
                    envoiInitialFait = local.initialUploadDone,
                    modificationsEnAttente = enAttente,
                    modificationsRefusees = bloquees,
                    conflitsNonVus = nonVus,
                    derniereSynchronisation = local.lastSyncAt,
                    derniereErreur = e.derniereErreur ?: local.lastError,
                    versionCatalogue = local.catalogVersion,
                    lignesRecuesEnAttente = recuesEnInstance,
                    donneesAnciensEspaces = anciennes
            )
        }
    }

    companion object {
        /** Délai entre la dernière modification locale et l'envoi automatique. */
        const val ANTI_REBOND_MS = 30_000L

        private const val MESSAGE_CONNEXION = "Connectez-vous et choisissez un espace d'abord."

        /** Tables comptées dans l'aperçu du premier envoi, dans l'ordre d'affichage. */
        val TABLES_APERCU = listOf(
                "ANIMALS", "CONSULTATIONS", "RATIONS", "RECETTES", "FOOD", "REFERENCE_EV",
                "EQUATIONS", "BIBLIO_REFS", "HTML_SECTIONS", "MULTI_RATION_EXPLORATIONS"
        )
    }
}
