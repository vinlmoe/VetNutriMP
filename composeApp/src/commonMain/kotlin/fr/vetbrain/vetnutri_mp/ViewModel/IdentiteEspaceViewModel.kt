package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Compte.CoordonneesEspace
import fr.vetbrain.vetnutri_mp.Compte.IdentiteEspace
import fr.vetbrain.vetnutri_mp.Compte.ServiceIdentiteEspace
import fr.vetbrain.vetnutri_mp.Localization.translate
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

data class EcranIdentiteEspace(
        val identite: IdentiteEspace? = null,
        val chargement: Boolean = false,
        val message: String? = null,
        val erreur: String? = null
)

/**
 * Coordonnées et logo d'un espace (en-tête des comptes rendus et ordonnances), modifiés par son
 * responsable. [espaceOuvert] : l'en-tête des documents de cette page suit aussitôt.
 */
class IdentiteEspaceViewModel(
        private val espaceId: String,
        private val fournisseur: suspend () -> ServiceIdentiteEspace?,
        private val espaceOuvert: Boolean,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private val _ecran = MutableStateFlow(EcranIdentiteEspace())
    val ecran: StateFlow<EcranIdentiteEspace> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    private fun action(bloc: suspend (ServiceIdentiteEspace) -> Unit): Job = scope.launch {
        val service = try {
            fournisseur()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("IdentiteEspace", "Service indisponible : ${e.message}")
            null
        } ?: return@launch
        _ecran.update { it.copy(chargement = true, erreur = null, message = null) }
        try {
            bloc(service)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            _ecran.update { it.copy(erreur = e.message ?: translate("membres.erreur")) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    private fun retenir(identite: IdentiteEspace, message: String? = null) {
        _ecran.update { it.copy(identite = identite, message = message) }
        if (espaceOuvert) fr.vetbrain.vetnutri_mp.Export.IdentiteDocuments.courante = identite.pourDocuments()
    }

    fun charger(): Job = action { s -> retenir(s.identite(espaceId)) }

    fun enregistrer(coordonnees: CoordonneesEspace): Job = action { s ->
        retenir(s.modifierCoordonnees(espaceId, coordonnees, _ecran.value.identite?.brut), translate("espace.identite.enregistree"))
    }

    /** Logo choisi par [choisir] (base64 d'une image PNG ou JPEG ; null : choix annulé). */
    fun choisirLogo(choisir: suspend () -> String?): Job = action { s ->
        val base64 = choisir() ?: return@action
        val logo = s.poserLogo(espaceId, base64)
        _ecran.value.identite?.let { retenir(it.copy(logo = logo), translate("espace.identite.logoPose")) }
    }

    fun retirerLogo(): Job = action { s ->
        s.retirerLogo(espaceId)
        _ecran.value.identite?.let { retenir(it.copy(logo = null), translate("espace.identite.logoRetire")) }
    }
}
