package fr.vetbrain.vetnutri_mp.Compte

import kotlinx.serialization.Serializable

/**
 * Création d'une organisation (clinique ou établissement d'enseignement) : un compte dépose une
 * demande, un administrateur du site l'accepte (l'espace est créé, le demandeur en devient
 * responsable) ou la refuse avec un motif. Serveur : `Workspace/WorkspaceRequests.php`.
 */
object TypeOrganisation {
    const val CLINIQUE = "cabinet"
    const val ENSEIGNEMENT = "ecole"
    val TOUS = listOf(CLINIQUE, ENSEIGNEMENT)
}

object StatutDemande {
    const val EN_ATTENTE = "pending"
    const val ACCEPTEE = "accepted"
    const val REFUSEE = "refused"
    const val RETIREE = "cancelled"
    val FILTRES = listOf(EN_ATTENTE, ACCEPTEE, REFUSEE, RETIREE)
}

/** Compte qui a déposé une demande (renseigné pour l'administration seulement). */
@Serializable
data class Demandeur(
        val id: String = "",
        val email: String = "",
        val displayName: String? = null,
        val profession: String? = null
)

@Serializable
data class DemandeOrganisation(
        val id: String,
        val userId: String = "",
        /** [TypeOrganisation]. */
        val type: String = "",
        val name: String = "",
        val message: String? = null,
        /** [StatutDemande]. */
        val status: String = "",
        /** Motif du refus. */
        val reason: String? = null,
        /** Espace créé à l'acceptation. */
        val workspaceId: String? = null,
        val createdAt: String? = null,
        val decidedAt: String? = null,
        val requester: Demandeur? = null
) {
    val enAttente: Boolean get() = status == StatutDemande.EN_ATTENTE
}

/** Code d'erreur du serveur quand la création directe d'un cabinet ou d'une école est refusée. */
const val ERREUR_VALIDATION_ORGANISATION = "workspace_validation_required"

/** Types de compte (profession déclarée), dans les valeurs du serveur. */
object TypeCompte {
    const val ENSEIGNANT = "enseignant"
    val TOUS = listOf("veterinaire", "etudiant", ENSEIGNANT, "autre")
}

/** Changement de type de compte demandé, en attente de la décision d'un administrateur. */
@Serializable
data class DemandeTypeCompte(val profession: String = "", val school: String? = null, val requestedAt: String? = null)

/** Données personnelles du compte connecté (`/account/profile`). */
@Serializable
data class ProfilCompte(
        val id: String = "",
        val email: String = "",
        val displayName: String? = null,
        val ordinalNumber: String? = null,
        val profession: String = "",
        /** Établissement déclaré (obligatoire pour un enseignant). */
        val school: String? = null,
        val professionRequest: DemandeTypeCompte? = null,
        /** Nouvelle adresse en attente de confirmation. */
        val emailChange: ChangementAdresse? = null,
        /** Le serveur sait changer l'adresse de connexion (faux : serveur antérieur). */
        val emailModifiable: Boolean = false
)

/** Changement d'adresse demandé : effectif quand le lien reçu à la nouvelle adresse est ouvert, avant [expiresAt]. */
@Serializable
data class ChangementAdresse(val email: String = "", val expiresAt: String? = null)
