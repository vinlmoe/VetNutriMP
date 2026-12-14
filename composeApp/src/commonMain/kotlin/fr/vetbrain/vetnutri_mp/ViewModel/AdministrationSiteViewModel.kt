package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.lifecycle.ViewModel
import fr.vetbrain.vetnutri_mp.Administration.ChangementEnAttente
import fr.vetbrain.vetnutri_mp.Administration.ComparaisonProposition
import fr.vetbrain.vetnutri_mp.Administration.CompteAdmin
import fr.vetbrain.vetnutri_mp.Administration.EntreeJournal
import fr.vetbrain.vetnutri_mp.Administration.InvitationAdmin
import fr.vetbrain.vetnutri_mp.Administration.PropositionAdmin
import fr.vetbrain.vetnutri_mp.Administration.ServiceAdministration
import fr.vetbrain.vetnutri_mp.Administration.StatutCompte
import fr.vetbrain.vetnutri_mp.Administration.StatutProposition
import fr.vetbrain.vetnutri_mp.Compte.DemandeOrganisation
import fr.vetbrain.vetnutri_mp.Compte.StatutDemande
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.ApiException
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

/** État de l'écran « Administration du site ». */
data class EcranAdministration(
        /** null : pas encore vérifié ; faux : aucun compte connecté. */
        val disponible: Boolean? = null,
        /** Le serveur refuse l'administration à ce compte ou à cette session (403). */
        val accesRefuse: Boolean = false,
        val chargement: Boolean = false,
        val message: String? = null,
        val erreur: String? = null,
        // Comptes
        val statutComptes: String = StatutCompte.EN_ATTENTE,
        val comptes: List<CompteAdmin> = emptyList(),
        // Organisations (cliniques, enseignement)
        val statutDemandes: String = StatutDemande.EN_ATTENTE,
        val demandes: List<DemandeOrganisation> = emptyList(),
        // Base partagée
        val statutPropositions: String = StatutProposition.EN_ATTENTE,
        val propositions: List<PropositionAdmin> = emptyList(),
        val totalPropositions: Int = 0,
        /** Proposition ouverte, comparée à la fiche partagée. */
        val comparaison: ComparaisonProposition? = null,
        val changements: List<ChangementEnAttente> = emptyList(),
        // Journal et clés
        val journal: List<EntreeJournal> = emptyList(),
        /** Faux quand la dernière page du journal a été lue. */
        val journalASuivre: Boolean = false,
        val invitations: List<InvitationAdmin> = emptyList()
)

/**
 * Administration du site : validation des inscriptions, rôles, désactivation, réinitialisation
 * de la double authentification, propositions pour la base partagée et publication, journal,
 * clés d'invitation. [fournisseur] donne le service de la session (null sans compte connecté).
 * Chaque action relit ce qu'elle a changé : la liste affichée est toujours celle du serveur.
 */
class AdministrationSiteViewModel(
        private val fournisseur: suspend () -> ServiceAdministration?,
        dispatcher: CoroutineDispatcher = AppDispatchers.Main
) : ViewModel() {
    private val scope = CoroutineScope(dispatcher + SupervisorJob())

    private val _ecran = MutableStateFlow(EcranAdministration())
    val ecran: StateFlow<EcranAdministration> = _ecran.asStateFlow()

    override fun onCleared() {
        scope.cancel()
    }

    fun effacerMessage() = _ecran.update { it.copy(message = null, erreur = null) }

    private fun action(bloc: suspend (ServiceAdministration) -> Unit): Job = scope.launch {
        val service = try {
            fournisseur()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("Administration", "Service indisponible : ${e.message}")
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
            AppLog.w("Administration", "Action refusée : ${e.message}")
            // Seuls ces deux refus ferment l'écran ; un autre 403 (double authentification
            // obligatoire pour un administrateur…) est une action refusée, montrée comme telle.
            if (e is ApiException && e.code in REFUS_D_ACCES) {
                _ecran.update { it.copy(accesRefuse = true) }
            } else {
                _ecran.update { it.copy(erreur = translate("admin.erreur", e.message ?: "")) }
            }
        } finally {
            _ecran.update { it.copy(chargement = false) }
        }
    }

    /** Relit les comptes, les propositions et les changements en attente. */
    fun charger(): Job = action { s ->
        _ecran.update { it.copy(accesRefuse = false) }
        lireComptes(s)
        lireDemandes(s)
        lirePropositions(s)
        lireChangements(s)
    }

    private suspend fun lireDemandes(s: ServiceAdministration) {
        val demandes = try {
            s.demandesOrganisation(_ecran.value.statutDemandes)
        } catch (e: ApiException) {
            // Serveur d'une version antérieure, sans les demandes d'organisation.
            if (e.status != 404) throw e
            emptyList()
        }
        _ecran.update { it.copy(demandes = demandes) }
    }

    private suspend fun lireComptes(s: ServiceAdministration) {
        val comptes = s.comptes(_ecran.value.statutComptes)
        _ecran.update { it.copy(comptes = comptes) }
    }

    private suspend fun lirePropositions(s: ServiceAdministration) {
        val liste = s.propositions(_ecran.value.statutPropositions)
        _ecran.update { it.copy(propositions = liste.proposals, totalPropositions = liste.total) }
    }

    private suspend fun lireChangements(s: ServiceAdministration) {
        val changements = s.changementsEnAttente()
        _ecran.update { it.copy(changements = changements) }
    }

    // --- Comptes ------------------------------------------------------------------------------

    fun choisirStatutComptes(statut: String): Job {
        _ecran.update { it.copy(statutComptes = statut, comptes = emptyList()) }
        return action { lireComptes(it) }
    }

    fun valider(compte: CompteAdmin): Job = action { s ->
        s.valider(compte.id)
        lireComptes(s)
        _ecran.update { it.copy(message = translate("admin.comptes.valide", nom(compte))) }
    }

    fun refuser(compte: CompteAdmin, motif: String): Job = action { s ->
        if (motif.isBlank()) return@action
        s.refuser(compte.id, motif)
        lireComptes(s)
        _ecran.update { it.copy(message = translate("admin.comptes.refuse", nom(compte))) }
    }

    fun changerRole(compte: CompteAdmin, administrateur: Boolean): Job = action { s ->
        s.changerRole(compte.id, if (administrateur) "admin" else "user")
        lireComptes(s)
        _ecran.update {
            it.copy(message = translate(if (administrateur) "admin.comptes.nomme" else "admin.comptes.retire", nom(compte)))
        }
    }

    fun desactiver(compte: CompteAdmin): Job = action { s ->
        s.desactiver(compte.id)
        lireComptes(s)
        _ecran.update { it.copy(message = translate("admin.comptes.desactive", nom(compte))) }
    }

    fun reinitialiserTotp(compte: CompteAdmin): Job = action { s ->
        s.reinitialiserTotp(compte.id)
        lireComptes(s)
        _ecran.update { it.copy(message = translate("admin.comptes.totpReinitialise", nom(compte))) }
    }

    private fun nom(compte: CompteAdmin): String = compte.displayName?.takeIf { it.isNotBlank() } ?: compte.email

    // --- Organisations ------------------------------------------------------------------------

    fun choisirStatutDemandes(statut: String): Job {
        _ecran.update { it.copy(statutDemandes = statut, demandes = emptyList()) }
        return action { lireDemandes(it) }
    }

    fun accepterOrganisation(demande: DemandeOrganisation): Job = action { s ->
        s.accepterOrganisation(demande.id)
        lireDemandes(s)
        _ecran.update { it.copy(message = translate("admin.organisations.acceptee", demande.name)) }
    }

    fun refuserOrganisation(demande: DemandeOrganisation, motif: String): Job = action { s ->
        if (motif.isBlank()) return@action
        s.refuserOrganisation(demande.id, motif)
        lireDemandes(s)
        _ecran.update { it.copy(message = translate("admin.organisations.refusee", demande.name)) }
    }

    // --- Base partagée ------------------------------------------------------------------------

    fun choisirStatutPropositions(statut: String): Job {
        _ecran.update { it.copy(statutPropositions = statut, propositions = emptyList(), totalPropositions = 0) }
        return action { lirePropositions(it) }
    }

    fun ouvrirProposition(proposition: PropositionAdmin): Job = action { s ->
        val comparaison = s.comparaison(proposition.id)
        _ecran.update { it.copy(comparaison = comparaison) }
    }

    fun fermerProposition() = _ecran.update { it.copy(comparaison = null) }

    /** Décision sur la proposition ouverte, avec la version relue dans la comparaison. */
    private fun decider(message: String, bloc: suspend (ServiceAdministration, PropositionAdmin) -> Unit): Job = action { s ->
        val proposition = _ecran.value.comparaison?.proposal ?: return@action
        try {
            bloc(s, proposition)
        } catch (e: ApiException) {
            if (e.code == "row_version_mismatch") {
                // L'auteur a modifié sa proposition depuis la lecture : elle est relue, rien n'est décidé.
                val relue = s.comparaison(proposition.id)
                _ecran.update { it.copy(comparaison = relue) }
                throw ApiException(e.status, e.code, translate("admin.propositions.modifiee"))
            }
            throw e
        }
        _ecran.update { it.copy(comparaison = null) }
        lirePropositions(s)
        lireChangements(s)
        _ecran.update { it.copy(message = message) }
    }

    fun accepter(reponse: String): Job =
            decider(translate("admin.propositions.acceptee")) { s, p -> s.accepter(p.id, p.rowVersion, reponse) }

    fun refuserProposition(reponse: String): Job {
        if (reponse.isBlank()) return Job().apply { complete() }
        return decider(translate("admin.propositions.refusee")) { s, p -> s.refuserProposition(p.id, p.rowVersion, reponse) }
    }

    fun demanderComplement(reponse: String): Job {
        if (reponse.isBlank()) return Job().apply { complete() }
        return decider(translate("admin.propositions.complementDemande")) { s, p -> s.demanderComplement(p.id, p.rowVersion, reponse) }
    }

    fun annulerChangement(changement: ChangementEnAttente): Job = action { s ->
        s.annulerChangement(changement.id)
        lireChangements(s)
        lirePropositions(s)
        _ecran.update { it.copy(message = translate("admin.publication.annule")) }
    }

    fun publier(notes: String): Job = action { s ->
        if (notes.isBlank()) return@action
        val publication = s.publier(notes)
        lireChangements(s)
        lirePropositions(s)
        _ecran.update {
            it.copy(message = translate("admin.publication.faite", publication.version.toString(), publication.changes.toString()))
        }
    }

    // --- Journal et clés d'invitation ---------------------------------------------------------

    fun chargerJournal(): Job = action { s ->
        val entrees = s.journal()
        _ecran.update { it.copy(journal = entrees, journalASuivre = entrees.size >= PAGE_JOURNAL) }
    }

    fun journalSuivant(): Job = action { s ->
        val dernier = _ecran.value.journal.lastOrNull()?.id ?: return@action
        val entrees = s.journal(dernier)
        _ecran.update { it.copy(journal = it.journal + entrees, journalASuivre = entrees.size >= PAGE_JOURNAL) }
    }

    fun chargerInvitations(): Job = action { s ->
        val cles = s.invitations()
        _ecran.update { it.copy(invitations = cles) }
    }

    private companion object {
        /** Compte non administrateur, ou session ouverte sans double authentification (`Http/Kernel.php`). */
        val REFUS_D_ACCES = setOf("admin_required", "admin_totp_required")

        /** Taille d'une page du journal demandée au serveur. */
        const val PAGE_JOURNAL = 100
    }
}
