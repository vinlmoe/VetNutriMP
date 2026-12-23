package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Compte.AnnonceSite
import fr.vetbrain.vetnutri_mp.Compte.ServiceAnnonces
import fr.vetbrain.vetnutri_mp.Compte.ServiceMembres
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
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

data class EcranAnnonces(
        val annonces: List<AnnonceSite> = emptyList(),
        /** Cliniques et écoles du compte dont l'effacement est programmé. */
        val fermetures: List<EspaceApi> = emptyList(),
        /** Bandeaux masqués jusqu'à la fermeture de l'application. */
        private val masques: Set<String> = emptySet()
) {
    val annoncesVisibles: List<AnnonceSite> get() = annonces.filter { it.id !in masques }
    val fermeturesVisibles: List<EspaceApi> get() = fermetures.filter { cle(it) !in masques }

    internal fun masquer(cle: String) = copy(masques = masques + cle)

    companion object {
        /** Une nouvelle date de fermeture remontre le bandeau. */
        fun cle(espace: EspaceApi) = "${espace.id} ${espace.closingAt}"
    }
}

/**
 * Bandeaux en tête de l'application : annonces du site et fermeture prochaine d'une organisation
 * du compte. Sans session, rien n'est demandé au serveur ; un échec se tait (le bandeau est accessoire).
 */
class AnnoncesViewModel(
        private val annonces: suspend () -> ServiceAnnonces?,
        private val membres: suspend () -> ServiceMembres? = { null },
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranAnnonces())
    val ecran: StateFlow<EcranAnnonces> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    fun charger(): Job = scope.launch {
        lire { annonces()?.enCours().orEmpty() }?.let { lues -> _ecran.update { it.copy(annonces = lues) } }
        lire { membres()?.espacesPartages().orEmpty().filter { it.closingAt != null } }?.let { lues -> _ecran.update { it.copy(fermetures = lues) } }
    }

    private suspend fun <T> lire(lecture: suspend () -> T): T? = try {
        lecture()
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        AppLog.d("Annonces", "Lecture impossible : ${e.message}")
        null
    }

    fun masquer(annonce: AnnonceSite) = _ecran.update { it.masquer(annonce.id) }

    fun masquer(espace: EspaceApi) = _ecran.update { it.masquer(EcranAnnonces.cle(espace)) }

    companion object {
        /** Une maintenance annoncée en cours de journée doit se voir sans rouvrir l'application. */
        const val PERIODE_MS = 15 * 60 * 1000L
    }
}
