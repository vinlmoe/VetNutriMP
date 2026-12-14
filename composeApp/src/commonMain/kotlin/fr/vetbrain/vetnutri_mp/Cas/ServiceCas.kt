package fr.vetbrain.vetnutri_mp.Cas

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Compte nommé sur un cas ou un commentaire ; [displayName] null si le compte n'existe plus. */
@Serializable
data class PersonneCas(val userId: String = "", val displayName: String? = null)

/**
 * Cas envoyé pour avis ou correction : copie figée d'une fiche (une consultation et ses rations),
 * ouverte par un lien avec un compte. La fiche de l'auteur n'est jamais modifiée.
 */
@Serializable
data class CasEnvoye(
        val id: String = "",
        val title: String = "",
        val message: String? = null,
        val sender: PersonneCas? = null,
        /** Envoyé par le compte connecté. */
        val mine: Boolean = false,
        val anonymized: Boolean = true,
        val bytes: Int = 0,
        /** Le lien vaut encore (ni retiré ni expiré). */
        val open: Boolean = true,
        val revoked: Boolean = false,
        val createdAt: String? = null,
        val expiresAt: String? = null,
        val comments: Int = 0,
        /** Commentaires pas encore marqués traités (hors réponses). */
        val openComments: Int = 0,
        /** Comptes qui ont ouvert le lien (auteur seulement). */
        val readers: Int? = null,
        /** Export JSON figé (lecture d'un cas seulement). */
        val content: String? = null
)

/** Commentaire de correction accroché à un élément du cas ([AncreCas]), ou réponse ([parentId]). */
@Serializable
data class CommentaireCas(
        val id: String = "",
        val parentId: String? = null,
        val anchorType: String = AncreCas.CAS,
        val anchorId: String? = null,
        val kind: String = NatureCommentaire.REMARQUE,
        val body: String = "",
        val resolved: Boolean = false,
        val author: PersonneCas? = null,
        val mine: Boolean = false,
        val createdAt: String? = null
)

/** Élément du cas auquel un commentaire s'accroche (valeurs du serveur). */
object AncreCas {
    const val CAS = "case"
    const val CONSULTATION = "consultation"
    const val RATION = "ration"
    const val LIGNE = "ration_line"
    const val NUTRIMENT = "nutrient"
}

object NatureCommentaire {
    const val REMARQUE = "remark"
    const val ERREUR = "error"
    const val A_CORRIGER = "to_fix"
    const val VALIDE = "ok"
    val TOUTES = listOf(REMARQUE, ERREUR, A_CORRIGER, VALIDE)
}

data class CasDuCompte(val envoyes: List<CasEnvoye> = emptyList(), val recus: List<CasEnvoye> = emptyList())

/** Cas créé et jeton de son lien, donné une seule fois par le serveur. */
data class CasCree(val cas: CasEnvoye, val jeton: String)

interface ServiceCas {
    suspend fun liste(): CasDuCompte

    /** Envoie [contenu] (export JSON) ; [joursValidite] null : sans limite. */
    suspend fun envoyer(titre: String, message: String?, contenu: String, anonymise: Boolean, joursValidite: Int?): CasCree

    /** Ouvre un cas par son lien (ou son jeton) : il entre dans les cas reçus du compte. */
    suspend fun ouvrir(lien: String): CasEnvoye

    /** Le cas avec son contenu figé. */
    suspend fun lire(casId: String): CasEnvoye

    /** L'auteur retire le lien : les destinataires ne lisent plus le cas. */
    suspend fun retirerLien(casId: String)

    /** L'auteur supprime le cas et ses commentaires ; un destinataire le retire de sa liste. */
    suspend fun supprimer(casId: String)

    suspend fun commentaires(casId: String): List<CommentaireCas>

    suspend fun commenter(casId: String, ancre: String, ancreId: String?, nature: String, texte: String, parentId: String?): CommentaireCas

    suspend fun traiter(casId: String, commentaireId: String, traite: Boolean): CommentaireCas

    suspend fun supprimerCommentaire(casId: String, commentaireId: String)
}

/** Adresse à transmettre au destinataire ; il la colle dans « Ouvrir un lien ». */
fun lienDuCas(site: String, jeton: String): String = "${site.trimEnd('/')}/#cas=$jeton"

class ClientCas(private val api: AppelApi) : ServiceCas {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private suspend fun <T> lire(methode: String, chemin: String, lecteur: KSerializer<T>, corps: String? = null): T {
        val texte = api.appelJson(methode, chemin, corps)
        return try {
            json.decodeFromString(lecteur, texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException("Réponse inattendue du serveur.", e)
        }
    }

    private fun id(valeur: String) = valeur.encodeURLPathPart()

    @Serializable
    private data class ReponseListe(val sent: List<CasEnvoye> = emptyList(), val received: List<CasEnvoye> = emptyList())

    @Serializable
    private data class ReponseCas(val case: CasEnvoye = CasEnvoye(), val token: String = "")

    @Serializable
    private data class ReponseCommentaires(val comments: List<CommentaireCas> = emptyList())

    @Serializable
    private data class CorpsEnvoi(
            val title: String, val message: String?, val content: String, val anonymized: Boolean, val expiresInDays: Int?
    )

    @Serializable
    private data class CorpsLien(val token: String)

    @Serializable
    private data class CorpsCommentaire(
            val anchorType: String, val anchorId: String?, val kind: String, val body: String, val parentId: String?
    )

    @Serializable
    private data class CorpsTraite(val resolved: Boolean)

    override suspend fun liste(): CasDuCompte =
            lire("GET", "/cases", ReponseListe.serializer()).let { CasDuCompte(it.sent, it.received) }

    override suspend fun envoyer(titre: String, message: String?, contenu: String, anonymise: Boolean, joursValidite: Int?): CasCree {
        val corps = CorpsEnvoi(titre.trim(), message?.trim()?.takeIf { it.isNotEmpty() }, contenu, anonymise, joursValidite)
        val reponse = lire("POST", "/cases", ReponseCas.serializer(), json.encodeToString(CorpsEnvoi.serializer(), corps))
        return CasCree(reponse.case, reponse.token)
    }

    override suspend fun ouvrir(lien: String): CasEnvoye =
            lire("POST", "/cases/open", ReponseCas.serializer(), json.encodeToString(CorpsLien.serializer(), CorpsLien(lien.trim()))).case

    override suspend fun lire(casId: String): CasEnvoye = lire("GET", "/cases/${id(casId)}", ReponseCas.serializer()).case

    override suspend fun retirerLien(casId: String) {
        api.appelJson("POST", "/cases/${id(casId)}/revoke", "{}")
    }

    override suspend fun supprimer(casId: String) {
        api.appelJson("DELETE", "/cases/${id(casId)}", null)
    }

    override suspend fun commentaires(casId: String): List<CommentaireCas> =
            lire("GET", "/cases/${id(casId)}/comments", ReponseCommentaires.serializer()).comments

    override suspend fun commenter(casId: String, ancre: String, ancreId: String?, nature: String, texte: String, parentId: String?): CommentaireCas =
            lire("POST", "/cases/${id(casId)}/comments", CommentaireCas.serializer(),
                    json.encodeToString(CorpsCommentaire.serializer(), CorpsCommentaire(ancre, ancreId, nature, texte.trim(), parentId)))

    override suspend fun traiter(casId: String, commentaireId: String, traite: Boolean): CommentaireCas =
            lire("POST", "/cases/${id(casId)}/comments/${id(commentaireId)}/resolve", CommentaireCas.serializer(),
                    json.encodeToString(CorpsTraite.serializer(), CorpsTraite(traite)))

    override suspend fun supprimerCommentaire(casId: String, commentaireId: String) {
        api.appelJson("DELETE", "/cases/${id(casId)}/comments/${id(commentaireId)}", null)
    }
}
