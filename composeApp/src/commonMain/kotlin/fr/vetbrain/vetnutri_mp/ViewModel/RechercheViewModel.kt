package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Recherche.AccordRecherche
import fr.vetbrain.vetnutri_mp.Recherche.ServiceRecherche
import fr.vetbrain.vetnutri_mp.Recherche.VERSION_TEXTE_RECHERCHE
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.orUserError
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

/** État de la section « Recherche sur données anonymisées » de Paramètres. */
data class EcranAccordRecherche(
        /** null : pas encore vérifié ; faux : aucun compte connecté ni espace associé. */
        val disponible: Boolean? = null,
        val chargement: Boolean = false,
        val accord: AccordRecherche? = null,
        /** Case « J'ai lu… et je donne mon accord » cochée avant l'envoi (jamais cochée d'avance). */
        val caseCochee: Boolean = false,
        /** Retrait demandé : confirmation affichée. */
        val retraitDemande: Boolean = false,
        val message: String? = null,
        val erreur: String? = null,
        /** Version de la règle dont le texte est affiché (livré avec l'application). */
        val versionTexte: String = VERSION_TEXTE_RECHERCHE
) {
    /**
     * Faux quand la règle du serveur n'est plus celle du texte affiché (application à mettre à
     * jour) : l'accord ne peut pas être donné.
     */
    val texteAJour: Boolean get() = accord == null || accord.currentPolicyVersion == versionTexte
}

/** État de la case « Exclure de la recherche » de la fiche d'un animal. */
data class EcranExclusionRecherche(
        val disponible: Boolean? = null,
        val chargement: Boolean = false,
        val exclu: Boolean = false,
        /** Faux pour le rôle lecture (réponse du serveur) : case affichée mais désactivée. */
        val modifiable: Boolean = true,
        /**
         * Fiche d'un espace quitté (application installée) : son opposition est tenue par l'espace
         * qui la détient sur le serveur, pas par l'espace associé ; case masquée.
         */
        val ancienEspace: Boolean = false,
        val erreur: String? = null
)

/**
 * Accord de l'espace pour la recherche sur données anonymisées (Paramètres). [fournisseur] donne
 * le service de l'espace ouvert (version web) ou associé (application) ; null sans compte.
 */
class AccordRechercheViewModel(
        private val fournisseur: suspend () -> ServiceRecherche?,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main,
        versionTexte: String = VERSION_TEXTE_RECHERCHE
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranAccordRecherche(versionTexte = versionTexte))
    val ecran: StateFlow<EcranAccordRecherche> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    private fun action(bloc: suspend (ServiceRecherche) -> Unit): Job = scope.launch {
        val service = try {
            fournisseur()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Recherche", "Service indisponible : ${e.message}")
            null
        }
        if (service == null) {
            _ecran.update { it.copy(disponible = false, chargement = false) }
            return@launch
        }
        _ecran.update { it.copy(disponible = true, chargement = true, erreur = null, message = null) }
        try {
            bloc(service)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Recherche", "Action refusée : ${e.message}")
            _ecran.update { it.copy(erreur = translate("recherche.erreur", e.messageLisible())) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    fun charger(): Job = action { s ->
        val accord = s.accord()
        _ecran.update { it.copy(accord = accord, caseCochee = false) }
    }

    fun cocher(valeur: Boolean) = _ecran.update { it.copy(caseCochee = valeur) }

    /**
     * Donne l'accord : seulement après la case cochée, pour la version du texte affiché (jamais
     * la version renvoyée par le serveur : un texte changé depuis donne 409 `policy_outdated`).
     */
    fun donnerAccord(): Job = action { s ->
        val etat = _ecran.value
        val accord = etat.accord.orUserError(translate("erreur.raison.accordNonCharge")) ?: return@action
        if (!etat.caseCochee || !accord.canDecide) return@action
        if (!etat.texteAJour) {
            _ecran.update { it.copy(caseCochee = false, erreur = translate("recherche.accord.texteAncien", accord.currentPolicyVersion, etat.versionTexte)) }
            return@action
        }
        val nouveau = s.definirAccord(true, etat.versionTexte)
        _ecran.update { it.copy(accord = nouveau, caseCochee = false, message = translate("recherche.accord.donne")) }
    }

    fun demanderRetrait() = _ecran.update { it.copy(retraitDemande = true) }

    fun annulerRetrait() = _ecran.update { it.copy(retraitDemande = false) }

    fun confirmerRetrait(): Job = action { s ->
        _ecran.update { it.copy(retraitDemande = false) }
        val accord = _ecran.value.accord.orUserError(translate("erreur.raison.accordNonCharge")) ?: return@action
        // Retrait : toujours possible, quelle que soit la version (le serveur ne la vérifie pas).
        val nouveau = s.definirAccord(false, accord.currentPolicyVersion)
        _ecran.update { it.copy(accord = nouveau, message = translate("recherche.accord.retire")) }
    }
}

/**
 * Opposition du client à la réutilisation des données de son animal (« Exclure de la recherche »
 * sur la fiche). Enregistrée sur le serveur, pour l'espace ouvert ou associé.
 */
class ExclusionRechercheViewModel(
        private val fournisseur: suspend () -> ServiceRecherche?,
        private val animalId: String,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main,
        /** Vrai pour une fiche d'un espace quitté (portée `former_workspace` de l'appareil). */
        private val ficheDUnAncienEspace: suspend () -> Boolean = { false }
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranExclusionRecherche())
    val ecran: StateFlow<EcranExclusionRecherche> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    private fun action(bloc: suspend (ServiceRecherche) -> Unit): Job = scope.launch {
        val ancien = try {
            ficheDUnAncienEspace()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Recherche", "Portée de la fiche inconnue : ${e.message}")
            false
        }
        if (ancien) {
            // L'espace associé n'est pas celui qui détient la fiche : ni lecture ni écriture.
            _ecran.update { it.copy(disponible = true, ancienEspace = true, chargement = false) }
            return@launch
        }
        val service = try {
            fournisseur()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Recherche", "Service indisponible : ${e.message}")
            null
        }
        if (service == null) {
            _ecran.update { it.copy(disponible = false, chargement = false) }
            return@launch
        }
        _ecran.update { it.copy(disponible = true, ancienEspace = false, chargement = true, erreur = null) }
        try {
            bloc(service)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Recherche", "Opposition non enregistrée : ${e.message}")
            _ecran.update { it.copy(erreur = translate("recherche.erreur", e.messageLisible())) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    fun charger(): Job = action { s ->
        val exclusion = s.exclusion(animalId)
        _ecran.update { it.copy(exclu = exclusion.optedOut, modifiable = exclusion.canChange) }
    }

    /** Sans effet pour le rôle lecture (le serveur refuserait). */
    fun definir(exclu: Boolean): Job = action { s ->
        if (!_ecran.value.modifiable) return@action
        val exclusion = s.definirExclusion(animalId, exclu)
        _ecran.update { it.copy(exclu = exclusion.optedOut, modifiable = exclusion.canChange) }
    }
}
