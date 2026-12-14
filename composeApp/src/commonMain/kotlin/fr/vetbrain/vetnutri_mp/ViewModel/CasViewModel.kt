package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Cas.CasEnvoye
import fr.vetbrain.vetnutri_mp.Cas.CommentaireCas
import fr.vetbrain.vetnutri_mp.Cas.ServiceCas
import fr.vetbrain.vetnutri_mp.Cas.lienDuCas
import fr.vetbrain.vetnutri_mp.Data.ResumeCas
import fr.vetbrain.vetnutri_mp.Data.preparerCasAEnvoyer
import fr.vetbrain.vetnutri_mp.Data.resumeCas
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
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

/** État de l'écran des cas envoyés et reçus, et du dialogue d'envoi de la fiche animal. */
data class EcranCas(
        val chargement: Boolean = false,
        /** Faux sans compte connecté : l'écran l'explique. */
        val disponible: Boolean = true,
        val envoyes: List<CasEnvoye> = emptyList(),
        val recus: List<CasEnvoye> = emptyList(),
        /** Cas affiché (null : listes). */
        val ouvert: CasEnvoye? = null,
        val resume: ResumeCas? = null,
        val commentaires: List<CommentaireCas> = emptyList(),
        /** Lien du cas qui vient d'être envoyé, à transmettre (montré une seule fois). */
        val lienCree: String? = null,
        val message: String? = null,
        val erreur: String? = null
)

/**
 * Cas envoyés pour avis ou correction (hors examen aussi) : envoi d'une copie figée, ouverture
 * par lien, commentaires accrochés aux éléments du cas. [site] : adresse du serveur, pour écrire
 * le lien à transmettre.
 */
class CasViewModel(
        private val fournisseur: suspend () -> ServiceCas?,
        private val site: () -> String,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranCas())
    val ecran: StateFlow<EcranCas> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    private fun action(bloc: suspend (ServiceCas) -> Unit): Job = scope.launch {
        _ecran.update { it.copy(chargement = true, erreur = null, message = null) }
        try {
            val service = fournisseur()
            if (service == null) {
                _ecran.update { it.copy(disponible = false) }
            } else {
                _ecran.update { it.copy(disponible = true) }
                bloc(service)
            }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            _ecran.update { it.copy(erreur = e.message ?: translate("cas.erreur")) }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    private suspend fun lireListes(s: ServiceCas) {
        val cas = s.liste()
        _ecran.update { it.copy(envoyes = cas.envoyes, recus = cas.recus) }
    }

    fun charger(): Job = action { lireListes(it) }

    fun effacerMessage() = _ecran.update { it.copy(message = null, erreur = null) }

    fun oublierLien() = _ecran.update { it.copy(lienCree = null) }

    // --- Lecture ------------------------------------------------------------------------------

    private suspend fun afficher(s: ServiceCas, casId: String) {
        val cas = s.lire(casId)
        val commentaires = s.commentaires(casId)
        _ecran.update { it.copy(ouvert = cas, resume = resumeCas(cas.content), commentaires = commentaires) }
    }

    /** Ouvre un cas reçu par son lien (ou son jeton), puis l'affiche. */
    fun ouvrirLien(lien: String): Job = action { s ->
        if (lien.isBlank()) return@action
        val cas = s.ouvrir(lien)
        lireListes(s)
        afficher(s, cas.id)
    }

    fun ouvrir(cas: CasEnvoye): Job = action { afficher(it, cas.id) }

    fun fermer(): Job {
        _ecran.update { it.copy(ouvert = null, resume = null, commentaires = emptyList()) }
        return action { lireListes(it) }
    }

    // --- Commentaires -------------------------------------------------------------------------

    fun commenter(ancre: String, ancreId: String?, nature: String, texte: String, parentId: String? = null): Job = action { s ->
        val cas = _ecran.value.ouvert ?: return@action
        if (texte.isBlank()) return@action
        val commentaire = s.commenter(cas.id, ancre, ancreId, nature, texte, parentId)
        _ecran.update { it.copy(commentaires = it.commentaires + commentaire) }
    }

    fun traiter(commentaire: CommentaireCas, traite: Boolean): Job = action { s ->
        val cas = _ecran.value.ouvert ?: return@action
        val modifie = s.traiter(cas.id, commentaire.id, traite)
        _ecran.update { e -> e.copy(commentaires = e.commentaires.map { if (it.id == modifie.id) modifie else it }) }
    }

    fun supprimerCommentaire(commentaire: CommentaireCas): Job = action { s ->
        val cas = _ecran.value.ouvert ?: return@action
        s.supprimerCommentaire(cas.id, commentaire.id)
        // Les réponses partent avec le commentaire
        _ecran.update { e -> e.copy(commentaires = e.commentaires.filter { it.id != commentaire.id && it.parentId != commentaire.id }) }
    }

    // --- Cas envoyés --------------------------------------------------------------------------

    /**
     * Envoie la consultation [consultationId] de l'animal exporté par [exporter] ; le lien à
     * transmettre est gardé dans [EcranCas.lienCree].
     */
    fun envoyer(
            titre: String,
            message: String,
            consultationId: String?,
            anonymiser: Boolean,
            joursValidite: Int?,
            exporter: suspend () -> String
    ): Job = action { s ->
        if (titre.isBlank()) return@action
        if (consultationId == null) {
            _ecran.update { it.copy(erreur = translate("cas.envoi.sansConsultation")) }
            return@action
        }
        val contenu = try {
            preparerCasAEnvoyer(exporter(), consultationId, anonymiser)
        } catch (e: IllegalArgumentException) {
            _ecran.update { it.copy(erreur = e.message ?: translate("cas.erreur")) }
            return@action
        }
        val cree = s.envoyer(titre, message, contenu, anonymiser, joursValidite)
        _ecran.update { it.copy(lienCree = lienDuCas(site(), cree.jeton), envoyes = listOf(cree.cas) + it.envoyes) }
    }

    fun retirerLien(cas: CasEnvoye): Job = action { s ->
        s.retirerLien(cas.id)
        lireListes(s)
        _ecran.update { it.copy(message = translate("cas.lienRetire", cas.title)) }
    }

    fun supprimer(cas: CasEnvoye): Job = action { s ->
        s.supprimer(cas.id)
        _ecran.update { it.copy(ouvert = null, resume = null, commentaires = emptyList()) }
        lireListes(s)
    }

    /** Résultat de « Dupliquer dans ma base » (fait par l'appelant, qui a les dépôts). */
    fun duplique(erreur: String?) = _ecran.update {
        if (erreur == null) it.copy(message = translate("cas.duplique"), erreur = null) else it.copy(erreur = erreur, message = null)
    }
}
