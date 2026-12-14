package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Data.ChangementFiche
import fr.vetbrain.vetnutri_mp.Data.ComparaisonFiche
import fr.vetbrain.vetnutri_mp.Data.LignesFiche
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.PorteeFiche
import fr.vetbrain.vetnutri_mp.Sync.StatutFicheSync
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Révision saisie dans l'écran d'une fiche partagée, prête à être proposée : [changements] par
 * rapport à la fiche ouverte (le résumé montré avant l'envoi) et [lignes], la fiche enregistrée
 * avec ces corrections (null : fiche illisible, la demande part sans contenu modifié).
 */
data class RevisionPreparee(val changements: List<ChangementFiche>, val lignes: LignesFiche?)

/**
 * Statut d'une fiche du catalogue (aliment, référentiel, équation, référence) vis-à-vis de la
 * synchronisation, et actions sur la base partagée : « Dupliquer dans ma base », « Demander une
 * révision » (fiche partagée) ou « Proposer pour la base partagée » (fiche personnelle).
 */
class FicheSyncViewModel(
        private val service: SynchronisationService,
        val table: String,
        val id: String,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _statut = MutableStateFlow<StatutFicheSync?>(null)
    /** Null : aucun espace associé (ou fiche nouvelle), rien à afficher, fiche modifiable. */
    val statut: StateFlow<StatutFicheSync?> = _statut.asStateFlow()

    private val _enCours = MutableStateFlow(false)
    val enCours: StateFlow<Boolean> = _enCours.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _revision = MutableStateFlow<RevisionPreparee?>(null)
    /** Corrections saisies à proposer ; null : demande de révision sans modification saisie. */
    val revision: StateFlow<RevisionPreparee?> = _revision.asStateFlow()

    /** Session ouverte : les actions sur la base partagée sont possibles. */
    val sessionOuverte: StateFlow<Boolean> get() = _sessionOuverte
    private val _sessionOuverte = MutableStateFlow(service.etat.value.sessionOuverte)

    init {
        // Relu à chaque fin de passage (la fiche a pu changer de portée ou être remplacée)
        scope.launch {
            service.etat.map { Triple(it.espace?.id, it.derniereSynchronisation, it.sessionOuverte) }
                    .distinctUntilChanged()
                    .collect { (_, _, session) ->
                        _sessionOuverte.value = session
                        relire()
                    }
        }
    }

    private suspend fun relire() {
        _statut.value = try {
            service.statutFiche(table, id)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("FicheSyncViewModel", "Statut de $table/$id illisible : ${e.message}")
            null
        }
    }

    /** Les boutons Enregistrer / Supprimer de la fiche sont masqués. */
    val lectureSeule: Boolean get() = _statut.value?.lectureSeule == true

    fun dupliquer() = agir { service.dupliquer(table, id).message }

    /**
     * Prépare la demande de révision avec ce que l'écran a saisi : [ouverte] et [saisie] sont
     * les lignes de la fiche ouverte et de la fiche telle qu'elle serait enregistrée, passées
     * par la même conversion. Leurs écarts s'appliquent à la fiche enregistrée : seules les
     * corrections de l'utilisateur partent, le reste de la fiche est repris tel quel.
     */
    fun preparerRevision(ouverte: LignesFiche, saisie: LignesFiche): Job = scope.launch {
        val changements = ComparaisonFiche.comparer(table, ouverte, saisie)
        val enregistree = try {
            service.lireFiche(table, id)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("FicheSyncViewModel", "Fiche $table/$id illisible : ${e.message}")
            null
        }
        _revision.value = RevisionPreparee(changements, enregistree?.let { ComparaisonFiche.appliquer(table, it, changements) })
    }

    fun oublierRevision() {
        _revision.value = null
    }

    /** Fiche partagée : demande de révision ; fiche personnelle : proposition de partage. */
    fun proposer(justification: String, source: String?) = agir {
        val revision = _statut.value?.portee == PorteeFiche.PARTAGEE
        val saisie = _revision.value?.takeIf { revision && it.changements.isNotEmpty() }?.lignes
        _revision.value = null
        service.proposer(table, id, revision, justification, source, saisie).message
    }

    fun effacerMessage() {
        _message.value = null
    }

    private fun agir(action: suspend () -> String) {
        if (_enCours.value) return
        scope.launch {
            _enCours.value = true
            try {
                _message.value = action()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("FicheSyncViewModel", "Action impossible : ${e.message}")
                _message.value = e.message ?: translate("sync.msg.actionImpossible")
            } finally {
                _enCours.value = false
            }
        }
    }

    override fun onCleared() {
        scope.cancel()
    }
}

/**
 * Garde des suppressions depuis les listes du catalogue (aliments, référentiels, équations,
 * références) : une fiche de la base partagée ou d'un groupe n'est pas supprimée ; l'utilisateur
 * voit pourquoi (UserErrorDialog).
 */
class GardeSuppressionCatalogueViewModel(
        private val service: SynchronisationService,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    /** Appelle [supprimer] si la fiche peut l'être ; sinon signale le refus. */
    fun supprimerSiAutorise(table: String, id: String, supprimer: () -> Unit): Job = scope.launch {
        if (estProtegee(table, id)) UserErrors.report(translate("sync.fiche.suppressionInterdite"))
        else supprimer()
    }

    /** Fiche en lecture seule (statut illisible : non protégée, comme sans synchronisation). */
    suspend fun estProtegee(table: String, id: String): Boolean = try {
        service.statutFiche(table, id)?.lectureSeule == true
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        AppLog.w("GardeSuppression", "Statut de $table/$id illisible : ${e.message}")
        false
    }

    override fun onCleared() {
        scope.cancel()
    }
}

/**
 * Versions remplacées dans une ration : pour chaque aliment cité, la nouvelle version présente
 * sur l'appareil (« nouvelle version disponible »).
 */
class VersionsRationViewModel(
        private val service: SynchronisationService,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private val ids = MutableStateFlow<List<String>>(emptyList())

    private val _remplacements = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Identifiant cité → identifiant de la nouvelle version. */
    val remplacements: StateFlow<Map<String, String>> = _remplacements.asStateFlow()

    init {
        scope.launch {
            kotlinx.coroutines.flow.combine(ids, service.etat.map { it.espace?.id to it.derniereSynchronisation }.distinctUntilChanged()) { liste, _ -> liste }
                    .collect { liste ->
                        _remplacements.value = try {
                            if (liste.isEmpty()) emptyMap() else service.remplacements("FOOD", liste)
                        } catch (e: Exception) {
                            e.rethrowIfCancellation()
                            AppLog.w("VersionsRationViewModel", "Versions non relues : ${e.message}")
                            emptyMap()
                        }
                    }
        }
    }

    /** Aliments de la ration affichée. */
    fun suivre(aliments: List<String>) {
        ids.value = aliments.distinct()
    }

    override fun onCleared() {
        scope.cancel()
    }
}
