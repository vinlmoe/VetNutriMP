package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.EnLigne.ClientApiEnLigne
import fr.vetbrain.vetnutri_mp.EnLigne.MagasinEnLigne
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.ProfilApi
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Étapes de la version web : connexion, choix de l'espace, espace ouvert. */
sealed class EtatSessionWeb {
    data object Demarrage : EtatSessionWeb()

    data class Connexion(
            val totpDemande: Boolean = false,
            val erreur: String? = null,
            val enCours: Boolean = false,
            /** Information (inscription envoyée, compte supprimé). */
            val info: String? = null
    ) : EtatSessionWeb()

    /** Création d'un compte (case des conditions d'utilisation obligatoire). */
    data class Inscription(
            val erreur: String? = null,
            val enCours: Boolean = false
    ) : EtatSessionWeb()

    data class ChoixEspace(
            val profil: ProfilApi,
            val erreur: String? = null,
            val enCours: Boolean = false
    ) : EtatSessionWeb()

    data class EspaceOuvert(val profil: ProfilApi, val espace: EspaceApi) : EtatSessionWeb()
}

/**
 * Session de la version web : reprise de la session du navigateur (`GET /auth/me`), connexion
 * (code de double authentification si le serveur le demande), choix de l'espace puis lecture de
 * ses données en mémoire ([MagasinEnLigne.charger]). Rien n'est gardé sur le poste : un
 * rechargement de la page relit tout depuis le serveur.
 */
class SessionWebViewModel(
        private val api: ClientApiEnLigne,
        private val magasin: MagasinEnLigne,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main,
        /** Oubli de ce qui appartient au compte (préférences du praticien), en fin de session. */
        private val finDeSession: suspend () -> Unit = {}
) : ViewModel() {

    /** Compte de la session ouverte (une connexion par un autre compte oublie celle d'avant). */
    private var compte: String? = null

    private suspend fun terminerSession() {
        compte = null
        try {
            finDeSession()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("SessionWebViewModel", "Fin de session incomplète : ${e.message}")
        }
    }

    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _etat = MutableStateFlow<EtatSessionWeb>(EtatSessionWeb.Demarrage)
    val etat: StateFlow<EtatSessionWeb> = _etat.asStateFlow()

    private val _rappelConditions = MutableStateFlow(false)

    /**
     * Vrai quand le compte n'a pas accepté la version publiée des conditions d'utilisation
     * (compte antérieur à la 3.4.0, nouvelle version) : la page le rappelle à l'ouverture.
     */
    val rappelConditions: StateFlow<Boolean> = _rappelConditions.asStateFlow()

    init {
        // Session expirée ou fermée ailleurs pendant qu'un espace est ouvert : retour à la
        // connexion, données de l'espace oubliées (au lieu de « Connexion requise » à chaque essai).
        scope.launch {
            api.sessionPerdue.collect { perdue ->
                val courant = _etat.value
                if (perdue && (courant is EtatSessionWeb.EspaceOuvert || courant is EtatSessionWeb.ChoixEspace)) {
                    magasin.vider()
                    terminerSession()
                    _etat.value = EtatSessionWeb.Connexion(erreur = translate("web.session.expiree"))
                }
            }
        }
    }

    /** Reprend la session ouverte dans ce navigateur, sinon affiche la connexion. */
    fun demarrer() {
        scope.launch {
            _etat.value = try {
                apresConnexion(api.profil())
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.d("SessionWebViewModel", "Pas de session à reprendre : ${e.message}")
                // Pas de session : connexion sans message ; serveur injoignable ou en erreur : dit.
                EtatSessionWeb.Connexion(erreur = if ((e as? ApiException)?.authentificationRequise == true) null else e.message)
            }
        }
    }

    fun connecter(email: String, motDePasse: String, codeTotp: String) {
        val courant = _etat.value as? EtatSessionWeb.Connexion ?: EtatSessionWeb.Connexion()
        if (courant.enCours) return
        if (email.isBlank() || motDePasse.isEmpty()) {
            _etat.value = courant.copy(erreur = translate("web.connexion.champsManquants"))
            return
        }
        _etat.value = courant.copy(enCours = true, erreur = null)
        scope.launch {
            _etat.value = try {
                apresConnexion(api.connecter(email, motDePasse, codeTotp.takeIf { courant.totpDemande }))
            } catch (e: ApiException) {
                when (e.code) {
                    "totp_required" -> EtatSessionWeb.Connexion(totpDemande = true)
                    else -> courant.copy(enCours = false, erreur = e.message, totpDemande = courant.totpDemande || e.code == "invalid_totp")
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                courant.copy(enCours = false, erreur = e.message ?: translate("web.connexion.impossible"))
            }
        }
    }

    /** Un seul espace : ouvert directement ; sinon l'utilisateur choisit. */
    private suspend fun apresConnexion(profil: ProfilApi): EtatSessionWeb {
        if (compte != null && compte != profil.user.id) terminerSession()
        compte = profil.user.id
        _rappelConditions.value = profil.terms?.upToDate == false
        val seul = profil.workspaces.singleOrNull() ?: return EtatSessionWeb.ChoixEspace(profil)
        return ouvrir(profil, seul)
    }

    private suspend fun ouvrir(profil: ProfilApi, espace: EspaceApi): EtatSessionWeb = try {
        magasin.charger(espace.id)
        EtatSessionWeb.EspaceOuvert(profil, espace)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        if ((e as? ApiException)?.authentificationRequise == true) EtatSessionWeb.Connexion(erreur = e.message)
        else EtatSessionWeb.ChoixEspace(profil, erreur = e.message ?: translate("web.espace.erreurLecture"))
    }

    fun choisirEspace(espace: EspaceApi) {
        val courant = _etat.value as? EtatSessionWeb.ChoixEspace ?: return
        if (courant.enCours) return
        _etat.value = courant.copy(enCours = true, erreur = null)
        scope.launch { _etat.value = ouvrir(courant.profil, espace) }
    }

    /**
     * Retour au choix de l'espace (les données de l'espace quitté restent en mémoire jusqu'au
     * suivant). La liste des espaces est relue : une école créée ou rejointe depuis la connexion
     * y figure.
     */
    fun changerEspace() {
        val courant = _etat.value as? EtatSessionWeb.EspaceOuvert ?: return
        scope.launch {
            val profil = profilAJour(courant.profil) ?: return@launch
            if (_etat.value === courant) _etat.value = EtatSessionWeb.ChoixEspace(profil)
        }
    }

    /** Profil relu (espaces du compte) ; l'ancien si la lecture échoue ; null si la session est perdue. */
    private suspend fun profilAJour(ancien: ProfilApi): ProfilApi? = try {
        api.profil().takeIf { it.user.id == ancien.user.id } ?: ancien
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        if ((e as? ApiException)?.authentificationRequise == true) {
            _etat.value = EtatSessionWeb.Connexion(erreur = e.message)
            null
        } else {
            AppLog.d("SessionWebViewModel", "Espaces non relus : ${e.message}")
            ancien
        }
    }

    /** Relit les changements faits ailleurs (autre poste, application installée). */
    fun actualiser(apres: () -> Unit = {}) {
        scope.launch {
            try {
                magasin.rafraichir()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                if ((e as? ApiException)?.authentificationRequise == true) _etat.value = EtatSessionWeb.Connexion(erreur = e.message)
                else fr.vetbrain.vetnutri_mp.Utils.UserErrors.report(e.message ?: translate("web.erreur.lecture"), e)
            }
            // Espaces du compte relus (école créée ou rejointe : « Changer d'espace » apparaît)
            (_etat.value as? EtatSessionWeb.EspaceOuvert)?.let { ouvert ->
                val profil = profilAJour(ouvert.profil)
                if (profil != null && _etat.value === ouvert) _etat.value = ouvert.copy(profil = profil)
            }
            apres()
        }
    }

    /**
     * Ferme la session sur le serveur. Si le serveur ne l'a pas fermée (réseau coupé, serveur
     * occupé), la page reste dans l'espace et le signale : le cookie de session, que la page ne
     * peut pas effacer, ouvrirait encore l'espace au prochain rechargement (poste partagé).
     */
    fun deconnecter() {
        scope.launch {
            if (api.deconnecter()) {
                magasin.vider()
                terminerSession()
                _etat.value = EtatSessionWeb.Connexion()
            } else {
                fr.vetbrain.vetnutri_mp.Utils.UserErrors.report(translate("web.deconnexion.impossible"))
            }
        }
    }

    fun ouvrirInscription() {
        if (_etat.value is EtatSessionWeb.Connexion) _etat.value = EtatSessionWeb.Inscription()
    }

    fun retourConnexion() {
        if (_etat.value is EtatSessionWeb.Inscription) _etat.value = EtatSessionWeb.Connexion()
    }

    /**
     * Inscription : la case des conditions d'utilisation doit être cochée (vérifié aussi par le
     * serveur, qui note la version acceptée). Le serveur répond de la même façon que l'adresse ait
     * déjà un compte ou non : son message est affiché sur l'écran de connexion.
     */
    fun inscrire(
            email: String,
            motDePasse: String,
            nom: String,
            profession: String,
            numeroOrdre: String,
            cleInvitation: String,
            conditionsAcceptees: Boolean,
            ecole: String = ""
    ) {
        val courant = _etat.value as? EtatSessionWeb.Inscription ?: return
        if (courant.enCours) return
        when {
            email.isBlank() || motDePasse.isEmpty() || nom.isBlank() ->
                return run { _etat.value = courant.copy(erreur = translate("web.inscription.champsManquants")) }
            profession == fr.vetbrain.vetnutri_mp.Compte.TypeCompte.ENSEIGNANT && ecole.isBlank() ->
                return run { _etat.value = courant.copy(erreur = translate("profil.ecole.requise")) }
            !conditionsAcceptees ->
                return run { _etat.value = courant.copy(erreur = translate("web.inscription.caseRequise")) }
        }
        _etat.value = courant.copy(enCours = true, erreur = null)
        scope.launch {
            _etat.value = try {
                val message = api.inscrire(email, motDePasse, nom, profession, numeroOrdre, cleInvitation, true,
                        fr.vetbrain.vetnutri_mp.Compte.VERSION_CONDITIONS, ecole)
                EtatSessionWeb.Connexion(info = message)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                courant.copy(enCours = false, erreur = e.message ?: translate("web.connexion.impossible"))
            }
        }
    }

    /** Rappel des conditions écarté pour cette page (« Plus tard ») ; il revient à la connexion suivante. */
    fun reporterConditions() {
        _rappelConditions.value = false
    }

    /** Accepte la version des conditions dont le texte est proposé par cette page. */
    fun accepterConditions() {
        scope.launch {
            try {
                fr.vetbrain.vetnutri_mp.Compte.ClientCompte(api).accepterConditions(fr.vetbrain.vetnutri_mp.Compte.VERSION_CONDITIONS)
                _rappelConditions.value = false
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                fr.vetbrain.vetnutri_mp.Utils.UserErrors.report(e.message ?: translate("web.erreur.enregistrement"), e)
            }
        }
    }

    /**
     * Compte supprimé (Paramètres > Mon compte) : le serveur a fermé la session ; la page oublie
     * l'espace et les préférences du compte et revient à la connexion.
     */
    fun compteSupprime() {
        scope.launch {
            magasin.vider()
            terminerSession()
            _rappelConditions.value = false
            _etat.value = EtatSessionWeb.Connexion(info = translate("web.compte.supprime"))
        }
    }

    override fun onCleared() {
        scope.cancel()
    }
}
