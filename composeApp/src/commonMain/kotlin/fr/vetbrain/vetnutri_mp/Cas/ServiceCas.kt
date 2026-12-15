package fr.vetbrain.vetnutri_mp.Cas

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Sync.ApiException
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
 * Cas envoyé pour avis ou correction : copie de la fiche d'un animal (entière), ouverte par un
 * lien avec un compte, dans la fiche animal habituelle. Figé : le contenu de l'envoi ne change
 * plus. Vivant ([live]) : l'application de l'auteur renvoie la fiche quand elle change. Les
 * commentaires ne modifient jamais la fiche de l'auteur.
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
        /** Cas vivant : le lien montre la fiche du moment. */
        val live: Boolean = false,
        /** Animal d'origine (auteur seulement) : cas à tenir à jour quand cette fiche change. */
        val animalId: String? = null,
        /** Nom de la boîte de dépôt où le cas a été déposé. */
        val dropbox: String? = null,
        /** Dernier renvoi du contenu d'un cas vivant. */
        val updatedAt: String? = null,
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
        /** Export JSON de l'animal (lecture d'un cas seulement). */
        val content: String? = null,
        /** Reçu et jamais ouvert (destinataire). */
        val unread: Boolean = false,
        /** Commentaires des autres depuis la dernière lecture du compte. */
        val newComments: Int = 0,
        /** Fiche vivante modifiée depuis la dernière lecture (destinataire). */
        val contentChanged: Boolean = false,
        /** Envoi, mise à jour ou dernier commentaire : ordre des listes. */
        val lastActivityAt: String? = null,
        /** Où en est le compte, destinataire du cas ([EtatCas]) ; null pour l'auteur. */
        val status: String? = null,
        /** Suivi de chaque destinataire (auteur seulement). */
        val recipients: List<DestinataireCas>? = null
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

/**
 * Boîte de dépôt : lien permanent d'un compte (un enseignant) où d'autres comptes déposent leurs
 * cas. Le lien ([token]) ne sert qu'à déposer ; son propriétaire peut le relire.
 */
@Serializable
data class BoiteDepot(
        val id: String = "",
        val title: String = "",
        val token: String = "",
        val createdAt: String? = null,
        /** Cas déposés. */
        val cases: Int = 0
)

/** Ce qu'un déposant voit d'une boîte avant d'y envoyer un cas. */
@Serializable
data class BoiteVerifiee(val title: String = "", val owner: PersonneCas? = null)

/** Options d'un envoi : validité, cas vivant, dépôt dans la boîte d'un enseignant. */
data class OptionsEnvoiCas(
        /** null : le lien ne périme pas. */
        val joursValidite: Int? = null,
        val vivant: Boolean = false,
        val animalId: String? = null,
        /** Lien d'une boîte de dépôt (ou son jeton). */
        val depot: String? = null
)

data class CasDuCompte(val envoyes: List<CasEnvoye> = emptyList(), val recus: List<CasEnvoye> = emptyList())

/** Cas créé et jeton de son lien, donné une seule fois par le serveur. */
data class CasCree(val cas: CasEnvoye, val jeton: String)

interface ServiceCas {
    suspend fun liste(): CasDuCompte

    /** Envoie [contenu] (export JSON de l'animal). */
    suspend fun envoyer(titre: String, message: String?, contenu: String, anonymise: Boolean, options: OptionsEnvoiCas = OptionsEnvoiCas()): CasCree

    /** L'auteur d'un cas vivant renvoie sa fiche ; le cas tel que le serveur le garde. */
    suspend fun mettreAJour(casId: String, contenu: String): CasEnvoye

    /** Boîtes de dépôt du compte ; liste vide si le serveur ne les connaît pas. */
    suspend fun boites(): List<BoiteDepot>

    suspend fun creerBoite(titre: String): BoiteDepot

    /** Supprime la boîte : son lien ne reçoit plus rien, les cas déjà déposés restent. */
    suspend fun supprimerBoite(boiteId: String)

    /** Nom et propriétaire de la boîte d'un lien de dépôt. */
    suspend fun verifierBoite(lien: String): BoiteVerifiee

    /** Ouvre un cas par son lien (ou son jeton) : il entre dans les cas reçus du compte. */
    suspend fun ouvrir(lien: String): CasEnvoye

    /** Le cas avec son contenu. */
    suspend fun lire(casId: String): CasEnvoye

    /** Le destinataire dit où il en est ([EtatCas]) ; l'auteur le lit dans son suivi. */
    suspend fun changerEtat(casId: String, etat: String): CasEnvoye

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

/** Lien permanent d'une boîte de dépôt ; l'étudiant le colle dans « Envoyer pour avis ou correction ». */
fun lienDeDepot(site: String, jeton: String): String = "${site.trimEnd('/')}/#depot=$jeton"

/** Vrai pour un lien de dépôt (et non le lien d'un cas). */
fun estLienDeDepot(lien: String): Boolean = lien.contains("depot=")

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
            val title: String, val message: String?, val content: String, val anonymized: Boolean, val expiresInDays: Int?,
            val live: Boolean, val animalId: String?, val dropbox: String?
    )

    @Serializable
    private data class CorpsContenu(val content: String)

    @Serializable
    private data class CorpsTitre(val title: String)

    @Serializable
    private data class ReponseBoites(val dropboxes: List<BoiteDepot> = emptyList())

    @Serializable
    private data class ReponseBoite(val dropbox: BoiteDepot = BoiteDepot())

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

    override suspend fun envoyer(titre: String, message: String?, contenu: String, anonymise: Boolean, options: OptionsEnvoiCas): CasCree {
        val corps = CorpsEnvoi(
                titre.trim(), message?.trim()?.takeIf { it.isNotEmpty() }, contenu, anonymise, options.joursValidite,
                options.vivant, options.animalId, options.depot?.trim()?.takeIf { it.isNotEmpty() }
        )
        val reponse = lire("POST", "/cases", ReponseCas.serializer(), json.encodeToString(CorpsEnvoi.serializer(), corps))
        return CasCree(reponse.case, reponse.token)
    }

    override suspend fun mettreAJour(casId: String, contenu: String): CasEnvoye =
            lire("POST", "/cases/${id(casId)}/content", ReponseCas.serializer(), json.encodeToString(CorpsContenu.serializer(), CorpsContenu(contenu))).case

    override suspend fun boites(): List<BoiteDepot> = try {
        lire("GET", "/case-dropboxes", ReponseBoites.serializer()).dropboxes
    } catch (e: ApiException) {
        // Serveur plus ancien, sans boîtes de dépôt
        if (e.status == 404) emptyList() else throw e
    }

    override suspend fun creerBoite(titre: String): BoiteDepot =
            lire("POST", "/case-dropboxes", ReponseBoite.serializer(), json.encodeToString(CorpsTitre.serializer(), CorpsTitre(titre.trim()))).dropbox

    override suspend fun supprimerBoite(boiteId: String) {
        api.appelJson("DELETE", "/case-dropboxes/${id(boiteId)}", null)
    }

    override suspend fun verifierBoite(lien: String): BoiteVerifiee =
            lire("POST", "/case-dropboxes/check", BoiteVerifiee.serializer(), json.encodeToString(CorpsLien.serializer(), CorpsLien(lien.trim())))

    override suspend fun ouvrir(lien: String): CasEnvoye =
            lire("POST", "/cases/open", ReponseCas.serializer(), json.encodeToString(CorpsLien.serializer(), CorpsLien(lien.trim()))).case

    override suspend fun lire(casId: String): CasEnvoye = lire("GET", "/cases/${id(casId)}", ReponseCas.serializer()).case

    @Serializable
    private data class CorpsEtat(val status: String)

    override suspend fun changerEtat(casId: String, etat: String): CasEnvoye =
            lire("POST", "/cases/${id(casId)}/status", ReponseCas.serializer(), json.encodeToString(CorpsEtat.serializer(), CorpsEtat(etat))).case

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
