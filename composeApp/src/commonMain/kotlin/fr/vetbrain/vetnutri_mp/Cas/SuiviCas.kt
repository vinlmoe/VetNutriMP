package fr.vetbrain.vetnutri_mp.Cas

import fr.vetbrain.vetnutri_mp.Utils.Recherche
import kotlinx.serialization.Serializable

/** Où en est un destinataire d'un cas (valeurs du serveur). */
object EtatCas {
    const val A_TRAITER = "new"
    const val EN_COURS = "in_progress"
    const val AVIS_RENDU = "done"
    val TOUS = listOf(A_TRAITER, EN_COURS, AVIS_RENDU)
}

/** Suivi d'un destinataire, lu par l'auteur du cas ; [displayName] null si le compte n'existe plus. */
@Serializable
data class DestinataireCas(
        val userId: String? = null,
        val displayName: String? = null,
        /** Adressé par l'annuaire (et non par un lien ou une boîte de dépôt). */
        val addressed: Boolean = false,
        /** Co-auteur de la fiche (collègue), et non destinataire. */
        val coauthor: Boolean = false,
        /** Lien ouvert, ou cas déposé dans sa boîte. */
        val receivedAt: String? = null,
        /** Dernière lecture du cas (null : reçu, jamais ouvert). */
        val seenAt: String? = null,
        val status: String = EtatCas.A_TRAITER,
        val statusAt: String? = null
)

/** Tri de la boîte de réception. */
enum class FiltreReception(val cle: String) {
    A_TRAITER("cas.filtre.aTraiter"), EN_COURS("cas.filtre.enCours"), AVIS_RENDUS("cas.filtre.rendus"), TOUS("cas.filtre.tous")
}

/** Quelque chose attend d'être lu : cas jamais ouvert, commentaire reçu, fiche vivante modifiée. */
val CasEnvoye.aDuNouveau: Boolean get() = unread || newComments > 0 || contentChanged

/**
 * Cas reçus à montrer : ceux de l'état choisi, puis la recherche (titre, auteur, boîte, message).
 * « À traiter » : tout cas dont l'avis n'est pas rendu (nouveau ou en cours : un premier commentaire
 * ne le fait pas disparaître), et un cas rendu qui reçoit du nouveau (réponse de l'auteur).
 */
fun List<CasEnvoye>.filtres(filtre: FiltreReception, recherche: String = ""): List<CasEnvoye> = filter { cas ->
    val dansLeFiltre = when (filtre) {
        FiltreReception.TOUS -> true
        // Co-auteur : pas d'avis à rendre ; à traiter seulement quand il y a du nouveau
        FiltreReception.A_TRAITER -> if (cas.coauthor) cas.aDuNouveau else cas.status != EtatCas.AVIS_RENDU || cas.aDuNouveau
        FiltreReception.EN_COURS -> !cas.coauthor && cas.status == EtatCas.EN_COURS
        FiltreReception.AVIS_RENDUS -> !cas.coauthor && cas.status == EtatCas.AVIS_RENDU && !cas.aDuNouveau
    }
    dansLeFiltre && Recherche.correspond(recherche, cas.title, cas.sender?.displayName.orEmpty(), cas.dropbox.orEmpty(), cas.message.orEmpty())
}

/** Cas envoyés à montrer : recherche sur le titre, la boîte et les destinataires. */
fun List<CasEnvoye>.recherches(recherche: String): List<CasEnvoye> = filter { cas ->
    Recherche.correspond(recherche, cas.title, cas.dropbox.orEmpty(), cas.message.orEmpty(),
            cas.recipients.orEmpty().joinToString(" ") { it.displayName.orEmpty() })
}

/** Nombre de cas qui ont du nouveau, pour la pastille de l'icône et des onglets. */
fun List<CasEnvoye>.nouveautes(): Int = count { it.aDuNouveau }
