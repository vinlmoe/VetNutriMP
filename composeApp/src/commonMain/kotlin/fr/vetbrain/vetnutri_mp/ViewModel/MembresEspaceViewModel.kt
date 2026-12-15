package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Compte.CleInvitation
import fr.vetbrain.vetnutri_mp.Compte.MembreEspace
import fr.vetbrain.vetnutri_mp.Compte.RoleEspace
import fr.vetbrain.vetnutri_mp.Compte.ServiceMembres
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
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

data class EcranMembresEspace(
        /** Espaces partagés du compte ; null avant la première lecture. */
        val espaces: List<EspaceApi>? = null,
        /** Espace dont les membres sont affichés. */
        val espace: EspaceApi? = null,
        val membres: List<MembreEspace> = emptyList(),
        /** Clés d'invitation (responsable seulement). */
        val cles: List<CleInvitation> = emptyList(),
        /** Clé qui vient d'être créée : sa valeur n'est montrée qu'une fois. */
        val cleCreee: CleInvitation? = null,
        val chargement: Boolean = false,
        val erreur: String? = null,
        val message: String? = null
) {
    /** Le compte gère-t-il l'espace ouvert (rôles, retraits, clés) ? */
    val gestion: Boolean get() = espace?.role == RoleEspace.RESPONSABLE
}

/**
 * Membres d'un espace partagé (« Mon compte ») : liste pour tout membre ; pour le responsable,
 * changement de rôle, retrait et clés d'invitation. Le serveur garde le dernier mot (un espace
 * ne reste jamais sans responsable) : son refus est affiché tel quel.
 */
class MembresEspaceViewModel(
        private val fournisseur: suspend () -> ServiceMembres?,
        /** Appelé après un renommage ou un départ : les autres écrans relisent la liste des espaces. */
        private val apresChangement: suspend () -> Unit = {},
        dispatcher: CoroutineDispatcher = AppDispatchers.Main,
        private val maintenant: () -> kotlin.time.Instant = { Clock.System.now() }
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranMembresEspace())
    val ecran: StateFlow<EcranMembresEspace> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    private fun action(bloc: suspend (ServiceMembres) -> Unit): Job = scope.launch {
        val service = try {
            fournisseur()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("MembresEspace", "Service indisponible : ${e.message}")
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

    /** Espaces partagés du compte (rien n'est affiché sans session ni espace partagé). */
    fun charger(): Job = action { s -> _ecran.update { it.copy(espaces = s.espacesPartages()) } }

    fun ouvrir(espace: EspaceApi): Job {
        _ecran.update { it.copy(espace = espace, membres = emptyList(), cles = emptyList(), cleCreee = null, erreur = null, message = null) }
        return action { lire(it) }
    }

    fun fermer() {
        _ecran.update { it.copy(espace = null, membres = emptyList(), cles = emptyList(), cleCreee = null, erreur = null, message = null) }
    }

    private suspend fun lire(s: ServiceMembres) {
        val espace = _ecran.value.espace ?: return
        val membres = s.membres(espace.id)
        val cles = if (_ecran.value.gestion) s.cles(espace.id) else emptyList()
        _ecran.update { if (it.espace?.id == espace.id) it.copy(membres = membres, cles = cles) else it }
    }

    fun changerRole(membre: MembreEspace, role: String): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        if (membre.role == role) return@action
        s.changerRole(espace.id, membre.userId, role)
        lire(s)
        _ecran.update {
            it.copy(message = translate("membres.roleChange", membre.displayName, translate(RoleEspace.cleLibelle(role, espace.type))))
        }
    }

    fun retirer(membre: MembreEspace): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        s.retirer(espace.id, membre.userId)
        lire(s)
        _ecran.update { it.copy(message = translate("membres.retire", membre.displayName)) }
    }

    /** Nouveau nom de l'espace ouvert (responsable) : 1 à 200 caractères. */
    fun renommer(nom: String): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        val saisi = nom.trim()
        if (saisi.isEmpty() || saisi.length > 200) {
            _ecran.update { it.copy(erreur = translate("membres.renommer.saisie")) }
            return@action
        }
        if (saisi == espace.name) return@action
        val renomme = espace.copy(name = s.renommer(espace.id, saisi))
        _ecran.update { e ->
            e.copy(
                    espace = if (e.espace?.id == renomme.id) renomme else e.espace,
                    espaces = e.espaces?.map { if (it.id == renomme.id) renomme else it },
                    message = translate("membres.renomme", renomme.name)
            )
        }
        apresChangement()
    }

    /**
     * Le compte [monId] quitte l'espace ouvert. Refusé sur le poste pour l'espace [espaceUtiliseId]
     * (ouvert dans la page, ou associé à l'appareil) : ses données sont à l'écran ou en cours de
     * synchronisation. Le serveur refuse le départ du dernier responsable.
     */
    fun quitter(monId: String?, espaceUtiliseId: String?): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        if (monId == null) return@action
        if (espace.id == espaceUtiliseId) {
            _ecran.update { it.copy(erreur = translate("membres.quitter.espaceOuvert")) }
            return@action
        }
        s.retirer(espace.id, monId)
        _ecran.update { e ->
            e.copy(
                    espace = null, membres = emptyList(), cles = emptyList(), cleCreee = null,
                    espaces = e.espaces?.filterNot { it.id == espace.id }
            )
        }
        apresChangement()
    }

    /** Nouvelle clé : [jours] de validité (1 à 365), [utilisations] possibles (au moins 1). */
    fun creerCle(role: String, jours: Int, utilisations: Int): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        if (jours !in 1..365 || utilisations !in 1..10000) {
            _ecran.update { it.copy(erreur = translate("membres.cle.saisie")) }
            return@action
        }
        val cle = s.creerCle(espace.id, role, (maintenant() + jours.days).toString(), utilisations)
        lire(s)
        _ecran.update { it.copy(cleCreee = cle) }
    }

    fun oublierCleCreee() {
        _ecran.update { it.copy(cleCreee = null) }
    }

    fun revoquerCle(cle: CleInvitation): Job = action { s ->
        val espace = _ecran.value.espace ?: return@action
        s.revoquerCle(espace.id, cle.id)
        lire(s)
        _ecran.update { it.copy(message = translate("membres.cle.revoquee")) }
    }
}
