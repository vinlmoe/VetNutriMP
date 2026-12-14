package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Recherche.AccordRecherche
import fr.vetbrain.vetnutri_mp.Recherche.ServiceRecherche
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
        val erreur: String? = null
)

/** État de la case « Exclure de la recherche » de la fiche d'un animal. */
data class EcranExclusionRecherche(
        val disponible: Boolean? = null,
        val chargement: Boolean = false,
        val exclu: Boolean = false,
        val erreur: String? = null
)

/**
 * Accord de l'espace pour la recherche sur données anonymisées (Paramètres). [fournisseur] donne
 * le service de l'espace ouvert (version web) ou associé (application) ; null sans compte.
 */
class AccordRechercheViewModel(
        private val fournisseur: suspend () -> ServiceRecherche?,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranAccordRecherche())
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
            _ecran.update { it.copy(erreur = translate("recherche.erreur", e.message ?: "")) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    fun charger(): Job = action { s ->
        val accord = s.accord()
        _ecran.update { it.copy(accord = accord, caseCochee = false) }
    }

    fun cocher(valeur: Boolean) = _ecran.update { it.copy(caseCochee = valeur) }

    /** Donne l'accord : seulement après la case cochée, pour la version de la règle affichée. */
    fun donnerAccord(): Job = action { s ->
        val etat = _ecran.value
        val accord = etat.accord.orUserError("l'accord de l'espace n'est pas chargé") ?: return@action
        if (!etat.caseCochee || !accord.canDecide) return@action
        val nouveau = s.definirAccord(true, accord.currentPolicyVersion)
        _ecran.update { it.copy(accord = nouveau, caseCochee = false, message = translate("recherche.accord.donne")) }
    }

    fun demanderRetrait() = _ecran.update { it.copy(retraitDemande = true) }

    fun annulerRetrait() = _ecran.update { it.copy(retraitDemande = false) }

    fun confirmerRetrait(): Job = action { s ->
        _ecran.update { it.copy(retraitDemande = false) }
        val accord = _ecran.value.accord.orUserError("l'accord de l'espace n'est pas chargé") ?: return@action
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
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranExclusionRecherche())
    val ecran: StateFlow<EcranExclusionRecherche> = _ecran.asStateFlow()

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
        _ecran.update { it.copy(disponible = true, chargement = true, erreur = null) }
        try {
            bloc(service)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Recherche", "Opposition non enregistrée : ${e.message}")
            _ecran.update { it.copy(erreur = translate("recherche.erreur", e.message ?: "")) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    fun charger(): Job = action { s ->
        val exclusion = s.exclusion(animalId)
        _ecran.update { it.copy(exclu = exclusion.optedOut) }
    }

    fun definir(exclu: Boolean): Job = action { s ->
        val exclusion = s.definirExclusion(animalId, exclu)
        _ecran.update { it.copy(exclu = exclusion.optedOut) }
    }
}
