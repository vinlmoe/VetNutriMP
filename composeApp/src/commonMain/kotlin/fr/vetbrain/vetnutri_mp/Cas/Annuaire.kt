package fr.vetbrain.vetnutri_mp.Cas

import fr.vetbrain.vetnutri_mp.Data.remiseDeLAnimal
import fr.vetbrain.vetnutri_mp.Data.tentativeDeLAnimal
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import kotlinx.serialization.Serializable

/**
 * Inscription dans l'annuaire des référents et des enseignants (volontaire : personne n'y figure
 * d'office). Ni adresse de connexion ni numéro d'ordre : seulement ce que le compte a choisi de
 * montrer pour qu'on lui adresse un cas.
 */
@Serializable
data class FicheAnnuaire(
        val userId: String = "",
        val displayName: String = "",
        /** [TypeAnnuaire] : suit le type du compte. */
        val kind: String = TypeAnnuaire.VETERINAIRE,
        /** Codes de [DomainesAnnuaire]. */
        val specialties: List<String> = emptyList(),
        val structure: String? = null,
        val city: String? = null,
        val presentation: String? = null,
        /** Faux : visible, mais ne reçoit pas de cas adressés. */
        val acceptsCases: Boolean = true,
        val mine: Boolean = false,
        val updatedAt: String? = null
)

/** Ce que le compte connecté peut faire dans l'annuaire. */
@Serializable
data class ContactCas(
        val userId: String = "",
        val displayName: String = "",
        /** Dernier cas échangé (correspondant récent). */
        val lastAt: String? = null,
        /** Espace commun (collègue) : nom, type (`cabinet`, `ecole`) et rôle du collègue. */
        val workspace: String? = null,
        val workspaceType: String? = null,
        val role: String? = null
) {
    /** Destinataire choisi : un contact reçoit le cas sans être inscrit à l'annuaire. */
    fun commeFiche(): FicheAnnuaire = FicheAnnuaire(userId = userId, displayName = displayName, structure = workspace, acceptsCases = true)
}

/**
 * Contacts à qui adresser un cas sans passer par l'annuaire : correspondants récents (cas reçus de
 * lui ou adressés à lui) et collègues (vétérinaires et responsables d'une clinique ou d'une école
 * commune, enseignants de son école pour un étudiant).
 */
@Serializable
data class ContactsCas(val recent: List<ContactCas> = emptyList(), val colleagues: List<ContactCas> = emptyList()) {
    /** Récents d'abord, puis les collègues qui n'y sont pas. */
    fun suggestions(): List<ContactCas> = recent + colleagues.filter { c -> recent.none { it.userId == c.userId } }
}

@Serializable
data class MonAnnuaire(
        /** Son inscription (null : pas inscrit). */
        val entry: FicheAnnuaire? = null,
        /** Faux pour un étudiant ou un autre type de compte : il consulte seulement. */
        val allowed: Boolean = false,
        val kind: String? = null,
        /** École déclarée d'un enseignant : proposée comme structure. */
        val school: String? = null
)

object TypeAnnuaire {
    const val VETERINAIRE = "veterinaire"
    const val ENSEIGNANT = "enseignant"
    val TOUS = listOf(VETERINAIRE, ENSEIGNANT)
}

/** Domaines proposés (liste fermée, même liste que le serveur : `Cases/Directory::DOMAINES`). */
object DomainesAnnuaire {
    val TOUS = listOf(
            "nutrition", "medecine_interne", "nephrologie", "gastroenterologie", "endocrinologie",
            "dermatologie", "cardiologie", "oncologie", "comportement", "reproduction",
            "nac", "equine", "rente", "faune"
    )
    const val MAX = 6
    fun cle(code: String) = "annuaire.domaine.$code"
}

/** Délai souhaité par l'auteur d'un cas adressé (valeurs du serveur). */
object UrgenceCas {
    const val ROUTINE = "routine"
    const val SOUS_48H = "soon"
    const val URGENT = "urgent"
    val TOUTES = listOf(ROUTINE, SOUS_48H, URGENT)
    fun cle(code: String) = "cas.urgence.$code"
}

/** Courriels de suivi des cas (valeurs du serveur). */
object CourrielsCas {
    const val CHAQUE = "each"
    const val AUCUN = "none"
}

/**
 * Type proposé d'abord dans le choix d'un destinataire : un compte qui ne peut pas s'inscrire
 * (étudiant) cherche le plus souvent un enseignant ; sinon tous les types.
 */
fun MonAnnuaire?.typeProposeParDefaut(): String? = if (this != null && !allowed) TypeAnnuaire.ENSEIGNANT else null

/** Texte de recherche d'une fiche : nom, structure, localité, présentation, domaines (libellés compris). */
fun FicheAnnuaire.correspond(requete: String, libelleDomaine: (String) -> String = { it }): Boolean =
        Recherche.correspond(requete, displayName, structure.orEmpty(), city.orEmpty(), presentation.orEmpty(),
                specialties.joinToString(" ") { libelleDomaine(it) })

/**
 * Cas reçu d'où vient la fiche [animalId] (duplicata « copie-<cas>-<n>- ») : l'envoyer depuis
 * cette fiche propose un retour de référé à son auteur. Null pour une autre fiche.
 */
fun casRecuDOrigine(animalId: String?, recus: List<CasEnvoye>): CasEnvoye? {
    if (!fr.vetbrain.vetnutri_mp.Data.estDuplicataDeCas(animalId)) return null  // fiche de lecture : pas un duplicata

    val casId = remiseDeLAnimal(animalId) ?: return null
    return recus.firstOrNull { it.id == casId && !it.mine }
}

/** Adresse électronique plausible (le serveur la vérifie). */
fun adresseValide(texte: String): Boolean = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(texte.trim()) && texte.trim().length <= 254

/**
 * Duplicatas des cas reçus présents dans la base (« copie-<cas>-1- ») : identifiant du cas →
 * identifiant de la fiche, pour proposer « Ouvrir mon duplicata » plutôt qu'un nouveau duplicata.
 */
fun duplicatasDesCas(animalIds: Collection<String>): Map<String, String> =
        animalIds.mapNotNull { id -> remiseDeLAnimal(id)?.takeIf { fr.vetbrain.vetnutri_mp.Data.estDuplicataDeCas(id) }?.let { it to id } }.toMap()
