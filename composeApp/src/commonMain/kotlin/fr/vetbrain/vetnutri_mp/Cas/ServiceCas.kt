package fr.vetbrain.vetnutri_mp.Cas

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLParameter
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
        /** Destinataire : autres comptes qui lisent le cas et ses commentaires (null : serveur ancien ou auteur). */
        val otherRecipients: Int? = null,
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
        val recipients: List<DestinataireCas>? = null,
        /** Délai souhaité par l'auteur ([UrgenceCas]) ; null : non précisé. */
        val urgency: String? = null,
        /** Adressé au compte par l'annuaire ou par son adresse, sans lien (destinataire). */
        val addressed: Boolean = false,
        /** Adressé à l'adresse électronique du compte, et non choisi dans l'annuaire (destinataire). */
        val viaEmail: Boolean = false,
        /**
         * Co-auteur de la fiche envoyée (collègue de l'auteur qui a fait une de ses consultations) :
         * accès gardé au cas et aux commentaires, pas d'avis à rendre ; [animalId] est la fiche d'origine.
         */
        val coauthor: Boolean = false,
        /** Lecture seule : le destinataire ne le duplique pas dans sa base. */
        val readOnly: Boolean = false,
        /** Retour de référé : le cas d'origine, s'il se lit encore. */
        val replyTo: CasDOrigine? = null,
        /** Adresses électroniques saisies à l'envoi (auteur seulement). */
        val invitations: List<InvitationCas>? = null
)

/** Cas auquel répond un retour de référé. */
@Serializable
data class CasDOrigine(val id: String = "", val title: String = "")

/**
 * Adresse saisie par l'auteur : le compte de cette adresse a reçu le cas, ou une invitation à
 * s'inscrire est partie (l'auteur ne sait pas lequel ; le destinataire apparaît dans le suivi
 * quand il a ouvert le cas).
 */
@Serializable
data class InvitationCas(val email: String = "", val sentAt: String? = null, val expiresAt: String? = null)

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
        val depot: String? = null,
        /** Comptes de l'annuaire qui reçoivent le cas aussitôt (5 au plus). */
        val destinataires: List<String> = emptyList(),
        /** [UrgenceCas], pour un cas adressé. */
        val urgence: String? = null,
        /** Adresses électroniques : reçu aussitôt par un compte, sinon invitation à s'inscrire. */
        val courriels: List<String> = emptyList(),
        /** Retour de référé : identifiant du cas reçu auquel on répond (son auteur reçoit le retour). */
        val reponseA: String? = null,
        /** Le destinataire lit le cas sans pouvoir le dupliquer dans sa base. */
        val lectureSeule: Boolean = false,
        /** Comptes qui ont créé ou modifié une consultation de la fiche : ils gardent l'accès au cas. */
        val coAuteurs: List<String> = emptyList()
)

/** Réglage des cas reçus : espace où ils s'ouvrent et se dupliquent (null : l'espace ouvert). */
@Serializable
data class ReglageCas(val importWorkspaceId: String? = null)

data class CasDuCompte(val envoyes: List<CasEnvoye> = emptyList(), val recus: List<CasEnvoye> = emptyList())

/** Cas créé et jeton de son lien, donné une seule fois par le serveur. */
data class CasCree(val cas: CasEnvoye, val jeton: String)

interface ServiceCas {
    suspend fun liste(): CasDuCompte

    /** Envoie [contenu] (export JSON de l'animal). */
    suspend fun envoyer(titre: String, message: String?, contenu: String, anonymise: Boolean, options: OptionsEnvoiCas = OptionsEnvoiCas()): CasCree

    /** L'auteur d'un cas vivant renvoie sa fiche ; le cas tel que le serveur le garde. */
    /** Nouveau contenu (cas vivant, ou cas figé mis à jour à la demande), même fil de commentaires. */
    suspend fun mettreAJour(casId: String, contenu: String, coAuteurs: List<String> = emptyList()): CasEnvoye

    /** Espace des cas reçus ; null si le serveur ne connaît pas ce réglage. */
    suspend fun reglage(): ReglageCas? = null

    suspend fun choisirEspaceDesCas(espaceId: String?): ReglageCas = ReglageCas(espaceId)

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

    /** Recherche dans l'annuaire (inscriptions volontaires) ; null si le serveur ne le connaît pas. */
    suspend fun annuaire(recherche: String, type: String?, domaine: String?): List<FicheAnnuaire>?

    /** Inscription du compte ; null si le serveur ne connaît pas l'annuaire. */
    suspend fun monAnnuaire(): MonAnnuaire?

    /** Correspondants récents et collègues ([ContactsCas]) ; null si le serveur ne les connaît pas. */
    suspend fun contacts(): ContactsCas? = null

    suspend fun inscrireAnnuaire(domaines: List<String>, structure: String?, localite: String?, presentation: String?, accepteCas: Boolean): FicheAnnuaire

    suspend fun retirerAnnuaire()

    /** Courriels de suivi des cas ([CourrielsCas]) ; null si le serveur ne les connaît pas. */
    suspend fun courriels(): String?

    suspend fun choisirCourriels(choix: String): String
}

/** Adresse à transmettre au destinataire ; il la colle dans « Ouvrir un lien ». */
fun lienDuCas(site: String, jeton: String): String = "${site.trimEnd('/')}/#cas=$jeton"

/** Lien permanent d'une boîte de dépôt ; l'étudiant le colle dans « Envoyer pour avis ou correction ». */
fun lienDeDepot(site: String, jeton: String): String = "${site.trimEnd('/')}/#depot=$jeton"

/** Vrai pour un lien de dépôt (et non le lien d'un cas). */
fun estLienDeDepot(lien: String): Boolean = lien.contains("depot=")

/**
 * Lien d'un cas ou d'une boîte de dépôt arrivé par l'adresse de la page (version web) : il vaut
 * accès, il est donc retiré de l'adresse (historique, rechargement, capture d'écran) dès la
 * lecture et gardé ici le temps que l'écran des cas le propose, une seule fois ([prendre]).
 */
object LienRecuParLAdresse {
    private var lien: String? = null

    fun retenir(valeur: String) {
        lien = valeur.takeIf { it.isNotBlank() }
    }

    fun prendre(): String? = lien.also { lien = null }

    fun oublier() {
        lien = null
    }
}

class ClientCas(private val api: AppelApi) : ServiceCas {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private suspend fun <T> lire(methode: String, chemin: String, lecteur: KSerializer<T>, corps: String? = null): T {
        val texte = api.appelJson(methode, chemin, corps)
        return try {
            json.decodeFromString(lecteur, texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException(translate("sync.erreur.reponse"), e)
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
            val live: Boolean, val animalId: String?, val dropbox: String?,
            val recipients: List<String>? = null, val urgency: String? = null,
            val emails: List<String>? = null, val replyTo: String? = null, val readOnly: Boolean = false,
            val coAuthors: List<String>? = null
    )

    @Serializable
    private data class CorpsContenu(val content: String, val coAuthors: List<String>? = null)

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
                options.vivant, options.animalId, options.depot?.trim()?.takeIf { it.isNotEmpty() },
                options.destinataires.distinct().takeIf { it.isNotEmpty() },
                options.urgence.takeIf { options.destinataires.isNotEmpty() || options.courriels.isNotEmpty() || options.reponseA != null },
                options.courriels.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.takeIf { it.isNotEmpty() },
                options.reponseA, options.lectureSeule, options.coAuteurs.filter { it.isNotBlank() }.distinct().takeIf { it.isNotEmpty() }
        )
        val reponse = lire("POST", "/cases", ReponseCas.serializer(), json.encodeToString(CorpsEnvoi.serializer(), corps))
        return CasCree(reponse.case, reponse.token)
    }

    override suspend fun mettreAJour(casId: String, contenu: String, coAuteurs: List<String>): CasEnvoye = lire(
            "POST", "/cases/${id(casId)}/content", ReponseCas.serializer(),
            json.encodeToString(CorpsContenu.serializer(), CorpsContenu(contenu, coAuteurs.filter { it.isNotBlank() }.distinct().takeIf { it.isNotEmpty() }))
    ).case

    override suspend fun reglage(): ReglageCas? = siConnu { lire("GET", "/cases/settings", ReglageCas.serializer()) }

    override suspend fun choisirEspaceDesCas(espaceId: String?): ReglageCas =
            lire("PUT", "/cases/settings", ReglageCas.serializer(), json.encodeToString(ReglageCas.serializer(), ReglageCas(espaceId)))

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

    // --- Annuaire et courriels de suivi ---------------------------------------------------------

    @Serializable
    private data class ReponseAnnuaire(val entries: List<FicheAnnuaire> = emptyList())

    @Serializable
    private data class ReponseFiche(val entry: FicheAnnuaire = FicheAnnuaire())

    @Serializable
    private data class CorpsInscription(
            val specialties: List<String>, val structure: String?, val city: String?, val presentation: String?, val acceptsCases: Boolean
    )

    @Serializable
    private data class Courriels(val mail: String = CourrielsCas.CHAQUE)

    /** Serveur plus ancien, sans annuaire : null. */
    private suspend fun <T> siConnu(bloc: suspend () -> T): T? = try {
        bloc()
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    override suspend fun annuaire(recherche: String, type: String?, domaine: String?): List<FicheAnnuaire>? = siConnu {
        val parametres = listOfNotNull(
                recherche.trim().takeIf { it.isNotEmpty() }?.let { "q=" + it.take(200).encodeURLParameter() },
                type?.let { "kind=" + it.encodeURLParameter() },
                domaine?.let { "specialty=" + it.encodeURLParameter() }
        )
        lire("GET", "/directory" + if (parametres.isEmpty()) "" else "?" + parametres.joinToString("&"), ReponseAnnuaire.serializer()).entries
    }

    override suspend fun monAnnuaire(): MonAnnuaire? = siConnu { lire("GET", "/directory/me", MonAnnuaire.serializer()) }

    override suspend fun contacts(): ContactsCas? = siConnu { lire("GET", "/cases/contacts", ContactsCas.serializer()) }

    override suspend fun inscrireAnnuaire(domaines: List<String>, structure: String?, localite: String?, presentation: String?, accepteCas: Boolean): FicheAnnuaire {
        val corps = CorpsInscription(
                domaines.distinct(), structure?.trim()?.takeIf { it.isNotEmpty() }, localite?.trim()?.takeIf { it.isNotEmpty() },
                presentation?.trim()?.takeIf { it.isNotEmpty() }, accepteCas
        )
        return lire("PUT", "/directory/me", ReponseFiche.serializer(), json.encodeToString(CorpsInscription.serializer(), corps)).entry
    }

    override suspend fun retirerAnnuaire() {
        api.appelJson("DELETE", "/directory/me", null)
    }

    override suspend fun courriels(): String? = siConnu { lire("GET", "/case-notifications", Courriels.serializer()).mail }

    override suspend fun choisirCourriels(choix: String): String =
            lire("PUT", "/case-notifications", Courriels.serializer(), json.encodeToString(Courriels.serializer(), Courriels(choix))).mail
}
