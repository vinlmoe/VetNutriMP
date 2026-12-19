package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.ApercuEnvoiInitial
import fr.vetbrain.vetnutri_mp.Sync.ConflitAffiche
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.EtatSynchronisation
import fr.vetbrain.vetnutri_mp.Sync.PropositionApi
import fr.vetbrain.vetnutri_mp.Sync.RefusAffiche
import fr.vetbrain.vetnutri_mp.Sync.ResultatConnexion
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes

/** Premier envoi demandé : espace visé, aperçu des données, changement d'espace ou non. */
data class EnvoiDemande(val espace: EspaceApi, val apercu: ApercuEnvoiInitial, val changementEspace: Boolean)

/** État de l'écran Paramètres > Compte et synchronisation (en plus de [EtatSynchronisation]). */
data class EcranSync(
        val actionEnCours: Boolean = false,
        /** Le serveur demande le code de double authentification. */
        val codeRequis: Boolean = false,
        val message: String? = null,
        val erreur: String? = null,
        /** Espace d'un autre que l'espace associé : confirmation explicite avant tout. */
        val changementDemande: EspaceApi? = null,
        val envoiDemande: EnvoiDemande? = null,
        val conflits: List<ConflitAffiche> = emptyList(),
        val refus: List<RefusAffiche> = emptyList(),
        val propositions: List<PropositionApi>? = null,
        val erreurPropositions: String? = null
)

/**
 * Connexion par Google ou Apple en cours dans le navigateur du système : code de contrôle montré,
 * puis code de double authentification ou formulaire d'inscription si le serveur les demande.
 */
data class EtatConnexionExterne(
        val demande: fr.vetbrain.vetnutri_mp.Compte.DemandeConnexionExterne,
        val codeRequis: Boolean = false,
        val inscription: fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.InscriptionRequise? = null,
        val erreur: String? = null,
        val enCours: Boolean = false
)

/**
 * Compte et synchronisation (Paramètres). Toute la logique passe par [SynchronisationService] ;
 * la vue n'affiche que [etat] et [ecran].
 */
class SyncViewModel(
        private val service: SynchronisationService,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    val etat: StateFlow<EtatSynchronisation> = service.etat

    /** Une base par espace sur cet appareil : changer d'espace ne met pas l'actuel de côté. */
    val basesParEspace: Boolean get() = service.basesParEspace

    private val _ecran = MutableStateFlow(EcranSync())
    val ecran: StateFlow<EcranSync> = _ecran.asStateFlow()

    init {
        // Listes relues à l'ouverture et à la fin de chaque passage
        scope.launch {
            var enCours: Boolean? = null
            service.etat.collect { e ->
                if (enCours != false && !e.enCours) rechargerListes()
                enCours = e.enCours
            }
        }
    }

    // --- Serveur et connexion ----------------------------------------------------------------

    fun enregistrerServeur(adresse: String) = action {
        val erreur = service.definirServeur(adresse)
        if (erreur == null) info(translate("sync.msg.serveurEnregistre")) else echec(erreur)
    }

    fun connecter(email: String, motDePasse: String, codeTotp: String?) = action {
        if (email.isBlank() || motDePasse.isEmpty()) return@action echec(translate("sync.msg.identifiantsRequis"))
        val code = codeTotp?.let(::normaliserCodeDoubleAuthentification)?.takeIf { it.isNotBlank() }
        when (val r = service.connecter(email, motDePasse, code)) {
            is ResultatConnexion.Connecte -> {
                _ecran.update { it.copy(codeRequis = false) }
                info(translate("sync.msg.connecte"))
                chargerPropositions()
            }
            is ResultatConnexion.CodeRequis -> {
                _ecran.update { it.copy(codeRequis = true) }
                echec(r.message)
            }
            is ResultatConnexion.Erreur -> echec(r.message)
        }
    }

    // --- Connexion par Google ou Apple ----------------------------------------------------------

    private val _fournisseurs = MutableStateFlow<List<String>>(emptyList())

    /** Fournisseurs d'identité proposés par le serveur (boutons « Continuer avec … »). */
    val fournisseurs: StateFlow<List<String>> = _fournisseurs.asStateFlow()

    private val _externe = MutableStateFlow<EtatConnexionExterne?>(null)
    val connexionExterne: StateFlow<EtatConnexionExterne?> = _externe.asStateFlow()

    private var attenteExterne: Job? = null

    fun chargerFournisseurs() {
        scope.launch { _fournisseurs.value = service.fournisseursExternes() }
    }

    /**
     * Ouvre la connexion [fournisseur] dans le navigateur ([ouvrir]) puis attend qu'elle y soit
     * confirmée (interrogation du serveur toutes les [INTERVALLE_ATTENTE_MS], 10 minutes au plus).
     */
    fun commencerConnexionExterne(fournisseur: String, ouvrir: (String) -> Unit) {
        annulerConnexionExterne()
        attenteExterne = scope.launch {
            val demande = service.commencerConnexionExterne(fournisseur)
                    ?: return@launch echec(etat.value.derniereErreur ?: translate("externe.erreur.indisponible"))
            _externe.value = EtatConnexionExterne(demande)
            _ecran.update { it.copy(erreur = null, message = null) }
            try {
                ouvrir(demande.adresse)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("SyncViewModel", "Navigateur non ouvert : ${e.message}")
                _externe.value = null
                return@launch echec(translate("externe.erreur.navigateur"))
            }
            val fin = kotlin.time.TimeSource.Monotonic.markNow() + 10.minutes
            while (fin.hasNotPassedNow()) {
                kotlinx.coroutines.delay(INTERVALLE_ATTENTE_MS)
                val courant = _externe.value ?: return@launch
                if (courant.demande !== demande || courant.codeRequis || courant.inscription != null) return@launch
                if (traiterExterne(demande, service.terminerConnexionExterne(demande))) return@launch
            }
            _externe.value = null
            echec(translate("externe.erreur.expiree"))
        }
    }

    /** Code de double authentification demandé pour terminer la connexion. */
    fun envoyerCodeExterne(code: String) = finirExterne(codeTotp = normaliserCodeDoubleAuthentification(code).takeIf { it.isNotBlank() })

    /** Formulaire d'inscription d'un compte créé avec Google ou Apple. */
    fun inscrireExterne(inscription: fr.vetbrain.vetnutri_mp.Compte.InscriptionExterne) {
        inscription.manque()?.let { cle -> return _externe.update { it?.copy(erreur = translate(cle)) } }
        finirExterne(inscription = inscription)
    }

    fun annulerConnexionExterne() {
        attenteExterne?.cancel()
        attenteExterne = null
        _externe.value = null
    }

    private fun finirExterne(codeTotp: String? = null, inscription: fr.vetbrain.vetnutri_mp.Compte.InscriptionExterne? = null) {
        val courant = _externe.value ?: return
        if (courant.enCours) return
        _externe.value = courant.copy(enCours = true, erreur = null)
        scope.launch {
            traiterExterne(courant.demande, service.terminerConnexionExterne(courant.demande, codeTotp, inscription))
        }
    }

    /** Applique la réponse du serveur ; vrai quand l'attente est finie (connecté, formulaire ou échec). */
    private fun traiterExterne(
            demande: fr.vetbrain.vetnutri_mp.Compte.DemandeConnexionExterne,
            r: fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne
    ): Boolean {
        val courant = _externe.value?.takeIf { it.demande === demande } ?: return true
        return when (r) {
            is fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.Connecte -> {
                _externe.value = null
                _ecran.update { it.copy(codeRequis = false) }
                info(translate("sync.msg.connecte"))
                chargerPropositions()
                true
            }
            fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.EnAttente -> {
                _externe.value = courant.copy(enCours = false)
                false
            }
            is fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.CodeRequis -> {
                _externe.value = courant.copy(codeRequis = true, enCours = false, erreur = null)
                true
            }
            is fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.InscriptionRequise -> {
                _externe.value = courant.copy(inscription = r, enCours = false, erreur = null)
                true
            }
            is fr.vetbrain.vetnutri_mp.Compte.ResultatConnexionExterne.Erreur -> {
                if (r.definitive) {
                    _externe.value = null
                    echec(r.message)
                    true
                } else {
                    _externe.value = courant.copy(enCours = false, erreur = r.message)
                    courant.codeRequis || courant.inscription != null
                }
            }
        }
    }

    fun rechargerEspaces() = action { service.rechargerEspaces() }

    fun deconnecter() = action {
        service.deconnecter()
        _ecran.update { it.copy(propositions = null, codeRequis = false) }
        info(translate("sync.msg.deconnecte"))
    }

    /** Arrête la synchronisation de cet appareil (les données locales restent). */
    fun dissocier() = action {
        service.dissocier()
        _ecran.update { it.copy(propositions = null) }
        info(translate("sync.msg.dissocie"))
    }

    /** Retire de l'appareil les données des espaces quittés (confirmées par l'utilisateur). */
    fun supprimerDonneesAnciensEspaces() = action {
        val n = service.supprimerDonneesAnciensEspaces()
        info(translate("sync.msg.anciensRetires", n.toString()))
    }

    // --- Espace et premier envoi -------------------------------------------------------------

    /**
     * Choix d'un espace dans la liste : même espace, rien ; autre espace alors qu'un espace est
     * associé, confirmation explicite ; sinon dialogue du premier envoi.
     */
    fun demanderEspace(espaceId: String) = action {
        val espace = etat.value.espacesDisponibles.firstOrNull { it.id == espaceId }
                ?: return@action echec(translate("sync.msg.espaceIntrouvable"))
        val actuel = etat.value.espace
        when {
            actuel?.id == espace.id && etat.value.envoiInitialFait -> Unit
            actuel != null && actuel.id != espace.id -> _ecran.update { it.copy(changementDemande = espace) }
            else -> preparerEnvoi(espace, changement = false)
        }
    }

    /** Changement d'espace confirmé : reste le dialogue du premier envoi. */
    fun confirmerChangement() = action {
        val espace = _ecran.value.changementDemande ?: return@action
        _ecran.update { it.copy(changementDemande = null) }
        // Une base par espace : l'application rouvre la base de l'autre espace (créée et remplie par
        // son premier passage) ; celui-ci garde la sienne, rien n'est envoyé ailleurs
        if (service.basesParEspace) {
            service.changerEspace(espace.id)?.let { return@action echec(it) }
            info(translate("sync.msg.basculeEspace", espace.name))
            return@action
        }
        preparerEnvoi(espace, changement = true)
    }

    fun annulerChangement() = _ecran.update { it.copy(changementDemande = null) }

    /** Appareil associé dont le premier envoi n'est pas fait : le proposer de nouveau. */
    fun reprendreEnvoi() = action {
        val espace = etat.value.espace ?: return@action
        preparerEnvoi(etat.value.espacesDisponibles.firstOrNull { it.id == espace.id } ?: espace, changement = false)
    }

    private suspend fun preparerEnvoi(espace: EspaceApi, changement: Boolean) {
        val apercu = service.apercuEnvoiInitial()
        _ecran.update { it.copy(envoiDemande = EnvoiDemande(espace, apercu, changement)) }
    }

    /** « Envoyer » : association à l'espace (changement compris) puis premier envoi. */
    fun confirmerEnvoi() = action {
        val demande = _ecran.value.envoiDemande ?: return@action
        _ecran.update { it.copy(envoiDemande = null) }
        val erreur = if (demande.changementEspace) service.changerEspace(demande.espace.id)
        else service.choisirEspace(demande.espace.id)
        if (erreur != null) return@action echec(erreur)
        service.envoyerDonneesLocales()
        info(translate("sync.msg.envoiLance", demande.espace.name))
    }

    /** « Ne pas envoyer » : rien ne change, l'appareil reste comme il était. */
    fun annulerEnvoi() = _ecran.update { it.copy(envoiDemande = null) }

    // --- Passages ----------------------------------------------------------------------------

    fun synchroniser(): Job = scope.launch { service.synchroniserMaintenant() }

    fun annulerPassage() = service.annuler()

    // --- Conflits, refus, propositions -------------------------------------------------------

    fun marquerConflitsVus() = action {
        service.marquerConflitsVus()
        rechargerListes()
    }

    fun reessayerRefus() = action { service.reessayerRefus() }

    fun chargerPropositions() = action {
        if (!etat.value.sessionOuverte) return@action
        val r = service.mesPropositions()
        _ecran.update { it.copy(propositions = r.propositions.takeIf { r.erreur == null }, erreurPropositions = r.erreur) }
    }

    fun effacerMessage() = _ecran.update { it.copy(message = null, erreur = null) }

    private suspend fun rechargerListes() {
        try {
            val conflits = service.conflitsAffiches()
            val refus = service.refusAffiches()
            _ecran.update { it.copy(conflits = conflits, refus = refus) }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("SyncViewModel", "Conflits et refus non relus : ${e.message}")
        }
    }

    private fun info(message: String) = _ecran.update { it.copy(message = message, erreur = null) }

    private fun echec(message: String) = _ecran.update { it.copy(erreur = message, message = null) }

    private fun action(bloc: suspend () -> Unit): Job = scope.launch {
        _ecran.update { it.copy(actionEnCours = true) }
        try {
            bloc()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("SyncViewModel", "Action impossible : ${e.message}")
            echec(e.message ?: translate("sync.msg.actionImpossible"))
        } finally {
            _ecran.update { it.copy(actionEnCours = false) }
        }
    }

    override fun onCleared() {
        scope.cancel()
    }

    companion object {
        /** Interrogation du serveur pendant la connexion par Google ou Apple dans le navigateur. */
        const val INTERVALLE_ATTENTE_MS = 2000L

        /**
         * Saisie du code de double authentification : code de l'application (chiffres) ou code de
         * secours du serveur (Base32, « ABCDE-FGHIJ ») ; lettres en majuscules, au plus 11 caractères.
         */
        fun normaliserCodeDoubleAuthentification(texte: String): String =
                texte.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' }.uppercase().take(11)
    }
}
