package fr.vetbrain.vetnutri_mp.Administration

import fr.vetbrain.vetnutri_mp.Compte.DemandeOrganisation
import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Administration du site par un compte administrateur dont la session est validée par la double
 * authentification (sinon le serveur répond 403) : comptes (validation des inscriptions, rôles,
 * désactivation, réinitialisation de la double authentification), journal, clés d'invitation,
 * propositions pour la base partagée et publication. Routes `/admin/…` du serveur
 * (`server/src/Routes/admin.php`, `admin_catalog.php`).
 */
interface ServiceAdministration {
    /** Comptes d'un statut ([StatutCompte]), les plus anciens d'abord. */
    suspend fun comptes(statut: String): List<CompteAdmin>

    /** Valide une inscription en attente, réactive un compte désactivé ou lève la restriction d'un compte invité. */
    suspend fun valider(compteId: String): CompteAdmin

    /** Refuse une inscription ; [motif] est envoyé au demandeur (jamais journalisé). */
    suspend fun refuser(compteId: String, motif: String): CompteAdmin

    /** Rôle de site : `user` ou `admin`. */
    suspend fun changerRole(compteId: String, role: String): CompteAdmin

    suspend fun desactiver(compteId: String): CompteAdmin

    /** Compte non administrateur qui a perdu son application d'authentification. */
    suspend fun reinitialiserTotp(compteId: String): CompteAdmin

    /** Journal, entrées les plus récentes d'abord ; [avant] : identifiant de la dernière entrée déjà lue. */
    suspend fun journal(avant: Long? = null): List<EntreeJournal>

    suspend fun invitations(): List<InvitationAdmin>

    /** Propositions d'un statut ([StatutProposition] ; `all` : toutes), les plus anciennes d'abord. */
    suspend fun propositions(statut: String): ListePropositions

    /** Comparaison de la proposition avec la fiche partagée actuelle. */
    suspend fun comparaison(propositionId: String): ComparaisonProposition

    /** Accepte la proposition relue en version [versionLue] : elle devient un changement en attente. */
    suspend fun accepter(propositionId: String, versionLue: Int, reponse: String?)

    suspend fun refuserProposition(propositionId: String, versionLue: Int, reponse: String)

    suspend fun demanderComplement(propositionId: String, versionLue: Int, reponse: String)

    /** Changements décidés mais pas encore publiés. */
    suspend fun changementsEnAttente(): List<ChangementEnAttente>

    /** Annule un changement non publié ; sa proposition repasse en attente. */
    suspend fun annulerChangement(changementId: Long)

    /** Publie tous les changements en attente en une nouvelle version de la base partagée. */
    suspend fun publier(notes: String): Publication

    /** Demandes de création d'une organisation d'un statut ([StatutDemande]), les plus anciennes d'abord. */
    suspend fun demandesOrganisation(statut: String): List<DemandeOrganisation>

    /** Accepte la demande : le cabinet ou l'école est créé, le demandeur en devient responsable. */
    suspend fun accepterOrganisation(demandeId: String): DemandeOrganisation

    /** Refuse la demande ; [motif] est envoyé au demandeur (jamais journalisé). */
    suspend fun refuserOrganisation(demandeId: String, motif: String): DemandeOrganisation
}

object StatutCompte {
    const val EN_ATTENTE = "pending_admin"
    const val ACTIF = "active"
    const val DESACTIVE = "disabled"
    const val REFUSE = "refused"
    const val ADRESSE_A_CONFIRMER = "pending_email"
    val TOUS = listOf(EN_ATTENTE, ACTIF, DESACTIVE, REFUSE, ADRESSE_A_CONFIRMER)
}

object StatutProposition {
    const val EN_ATTENTE = "pending"
    const val COMPLEMENT_DEMANDE = "needs_info"
    const val ACCEPTEE = "accepted"
    const val REFUSEE = "refused"
    const val TOUTES = "all"
    val FILTRES = listOf(EN_ATTENTE, COMPLEMENT_DEMANDE, ACCEPTEE, REFUSEE, TOUTES)

    /** Une décision est encore possible. */
    fun ouverte(statut: String): Boolean = statut == EN_ATTENTE || statut == COMPLEMENT_DEMANDE
}

@Serializable
data class CompteAdmin(
        val id: String,
        val email: String = "",
        val displayName: String? = null,
        val ordinalNumber: String? = null,
        val profession: String? = null,
        val status: String = "",
        val role: String = "user",
        val totpEnabled: Boolean = false,
        val createdAt: String? = null,
        val emailVerifiedAt: String? = null,
        val validatedAt: String? = null,
        val lastLoginAt: String? = null,
        /** Compte entré par une clé d'invitation, sans création d'espace tant qu'il n'est pas validé. */
        val invitedOnly: Boolean = false
) {
    val administrateur: Boolean get() = role == "admin"
}

@Serializable
data class EntreeJournal(
        val id: Long,
        val adminId: String? = null,
        val action: String = "",
        val targetType: String? = null,
        val targetId: String? = null,
        /** Identifiants et statuts seulement (objet, ou liste vide). */
        val details: JsonElement? = null,
        val createdAt: String? = null
)

@Serializable
data class UsageCle(val userId: String = "", val usedAt: String? = null)

@Serializable
data class EspaceDeCle(val id: String = "", val type: String = "", val name: String = "")

@Serializable
data class InvitationAdmin(
        val id: String,
        val workspaceId: String = "",
        val role: String = "",
        val expiresAt: String? = null,
        val maxUses: Int = 0,
        val uses: Int = 0,
        val revokedAt: String? = null,
        val createdAt: String? = null,
        val valid: Boolean = false,
        val usedBy: List<UsageCle> = emptyList(),
        val workspace: EspaceDeCle? = null
)

@Serializable
data class AuteurProposition(val id: String = "", val displayName: String? = null)

@Serializable
data class PropositionAdmin(
        val id: String,
        /** `creation` (nouvelle fiche) ou `revision` (nouvelle version d'une fiche partagée). */
        val kind: String = "",
        val status: String = "",
        val targetTable: String = "",
        val targetId: String? = null,
        val label: String? = null,
        val justification: String? = null,
        val source: String? = null,
        val response: String? = null,
        val published: Boolean = false,
        val createdAt: String? = null,
        val updatedAt: String? = null,
        /** Version relue : à renvoyer avec la décision (409 si l'auteur a modifié entre-temps). */
        val rowVersion: Int = 0,
        val author: AuteurProposition? = null
)

@Serializable
data class ListePropositions(val proposals: List<PropositionAdmin> = emptyList(), val total: Int = 0)

@Serializable
data class ColonneComparee(
        val column: String = "",
        val before: JsonElement? = null,
        val after: JsonElement? = null,
        val deltaPercent: Double? = null
)

@Serializable
data class LigneComparee(
        val key: JsonElement? = null,
        /** `added`, `removed` ou `changed`. */
        val status: String = "",
        /** Ligne entière (ajoutée ou retirée). */
        val row: JsonObject? = null,
        /** Colonnes modifiées (ligne changée). */
        val columns: List<ColonneComparee> = emptyList()
)

@Serializable
data class TableComparee(val table: String = "", val rows: List<LigneComparee> = emptyList(), val unchanged: Int = 0)

@Serializable
data class ResumeComparaison(val added: Int = 0, val removed: Int = 0, val changed: Int = 0, val unchanged: Int = 0)

@Serializable
data class ComparaisonProposition(
        val proposal: PropositionAdmin,
        /** `shared` : comparée à la fiche partagée actuelle ; null : rien à comparer (création). */
        val base: String? = null,
        val tables: List<TableComparee> = emptyList(),
        val summary: ResumeComparaison = ResumeComparaison()
)

@Serializable
data class ChangementEnAttente(
        val id: Long,
        val action: String = "",
        val table: String = "",
        val targetId: String? = null,
        val newId: String? = null,
        val proposalId: String? = null,
        val label: String? = null,
        val reason: String? = null,
        val createdAt: String? = null
)

@Serializable
data class Publication(val version: Int = 0, val publishedAt: String? = null, val changes: Int = 0)

/** [ServiceAdministration] par l'API, pour la version web et les applications connectées (voir [AppelApi]). */
class ClientAdministration(private val api: AppelApi) : ServiceAdministration {

    private suspend fun <T> lire(methode: String, chemin: String, lecteur: KSerializer<T>, corps: String? = null): T {
        val texte = api.appelJson(methode, chemin, corps)
        return try {
            json.decodeFromString(lecteur, texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException("Réponse inattendue du serveur.", e)
        }
    }

    private fun <T> corps(lecteur: KSerializer<T>, valeur: T): String = json.encodeToString(lecteur, valeur)

    private fun id(valeur: String) = valeur.encodeURLPathPart()

    override suspend fun comptes(statut: String): List<CompteAdmin> =
            lire("GET", "/admin/accounts?status=${statut.encodeURLParameter()}&limit=500", ReponseComptes.serializer()).accounts

    override suspend fun valider(compteId: String): CompteAdmin =
            lire("POST", "/admin/accounts/${id(compteId)}/validate", ReponseCompte.serializer(), "{}").compte()

    override suspend fun refuser(compteId: String, motif: String): CompteAdmin =
            lire("POST", "/admin/accounts/${id(compteId)}/refuse", ReponseCompte.serializer(),
                    corps(CorpsMotif.serializer(), CorpsMotif(motif.trim()))).compte()

    override suspend fun changerRole(compteId: String, role: String): CompteAdmin =
            lire("POST", "/admin/users/${id(compteId)}/role", ReponseCompte.serializer(),
                    corps(CorpsRole.serializer(), CorpsRole(role))).compte()

    override suspend fun desactiver(compteId: String): CompteAdmin =
            lire("POST", "/admin/users/${id(compteId)}/disable", ReponseCompte.serializer(), "{}").compte()

    override suspend fun reinitialiserTotp(compteId: String): CompteAdmin =
            lire("POST", "/admin/users/${id(compteId)}/totp/reset", ReponseCompte.serializer(), "{}").compte()

    override suspend fun journal(avant: Long?): List<EntreeJournal> =
            lire("GET", "/admin/log?limit=100" + (avant?.let { "&before=$it" } ?: ""), ReponseJournal.serializer()).entries

    override suspend fun invitations(): List<InvitationAdmin> =
            lire("GET", "/admin/invitations?limit=500", ReponseInvitations.serializer()).invitations

    override suspend fun propositions(statut: String): ListePropositions =
            lire("GET", "/admin/catalog/proposals?status=${statut.encodeURLParameter()}&limit=200", ListePropositions.serializer())

    override suspend fun comparaison(propositionId: String): ComparaisonProposition =
            lire("GET", "/admin/catalog/proposals/${id(propositionId)}/diff", ComparaisonProposition.serializer())

    override suspend fun accepter(propositionId: String, versionLue: Int, reponse: String?) {
        decider(propositionId, "accept", versionLue, reponse)
    }

    override suspend fun refuserProposition(propositionId: String, versionLue: Int, reponse: String) {
        decider(propositionId, "refuse", versionLue, reponse)
    }

    override suspend fun demanderComplement(propositionId: String, versionLue: Int, reponse: String) {
        decider(propositionId, "request-info", versionLue, reponse)
    }

    private suspend fun decider(propositionId: String, decision: String, versionLue: Int, reponse: String?) {
        api.appelJson("POST", "/admin/catalog/proposals/${id(propositionId)}/$decision",
                corps(CorpsDecision.serializer(), CorpsDecision(versionLue, reponse?.trim()?.takeIf { it.isNotEmpty() })))
    }

    override suspend fun changementsEnAttente(): List<ChangementEnAttente> =
            lire("GET", "/admin/catalog/pending", ReponseChangements.serializer()).changes

    override suspend fun annulerChangement(changementId: Long) {
        api.appelJson("DELETE", "/admin/catalog/pending/$changementId", null)
    }

    override suspend fun publier(notes: String): Publication =
            lire("POST", "/admin/catalog/publish", Publication.serializer(), corps(CorpsNotes.serializer(), CorpsNotes(notes.trim())))

    override suspend fun demandesOrganisation(statut: String): List<DemandeOrganisation> =
            lire("GET", "/admin/workspace-requests?status=${statut.encodeURLParameter()}&limit=500", ReponseDemandes.serializer()).requests

    override suspend fun accepterOrganisation(demandeId: String): DemandeOrganisation =
            lire("POST", "/admin/workspace-requests/${id(demandeId)}/accept", ReponseDemande.serializer(), "{}").request

    override suspend fun refuserOrganisation(demandeId: String, motif: String): DemandeOrganisation =
            lire("POST", "/admin/workspace-requests/${id(demandeId)}/refuse", ReponseDemande.serializer(),
                    corps(CorpsMotif.serializer(), CorpsMotif(motif.trim()))).request

    @Serializable
    private data class ReponseDemandes(val requests: List<DemandeOrganisation> = emptyList())

    @Serializable
    private data class ReponseDemande(val request: DemandeOrganisation)

    @Serializable
    private data class ReponseComptes(val accounts: List<CompteAdmin> = emptyList())

    /** Le serveur nomme le compte `account` (inscriptions) ou `user` (rôle, désactivation, TOTP). */
    @Serializable
    private data class ReponseCompte(val account: CompteAdmin? = null, val user: CompteAdmin? = null) {
        fun compte(): CompteAdmin = account ?: user ?: throw SyncException("Réponse inattendue du serveur.")
    }

    @Serializable
    private data class ReponseJournal(val entries: List<EntreeJournal> = emptyList())

    @Serializable
    private data class ReponseInvitations(val invitations: List<InvitationAdmin> = emptyList())

    @Serializable
    private data class ReponseChangements(val changes: List<ChangementEnAttente> = emptyList())

    @Serializable
    private data class CorpsMotif(val reason: String)

    @Serializable
    private data class CorpsRole(val role: String)

    @Serializable
    private data class CorpsDecision(val rowVersion: Int, val response: String? = null)

    @Serializable
    private data class CorpsNotes(val notes: String)

    companion object {
        internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    }
}
