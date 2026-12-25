package fr.vetbrain.vetnutri_mp.Administration

import fr.vetbrain.vetnutri_mp.Compte.AnnonceSite
import fr.vetbrain.vetnutri_mp.Compte.ReponseAnnonces
import fr.vetbrain.vetnutri_mp.Compte.DemandeOrganisation
import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import fr.vetbrain.vetnutri_mp.Data.ChangementFiche
import fr.vetbrain.vetnutri_mp.Data.ComparaisonFiche
import fr.vetbrain.vetnutri_mp.Data.LignesFiche
import fr.vetbrain.vetnutri_mp.Data.NatureChangement
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Administration du site par un compte administrateur dont la session est validée par la double
 * authentification (sinon le serveur répond 403) : comptes (validation des inscriptions, rôles,
 * désactivation, réinitialisation de la double authentification), journal, clés d'invitation,
 * propositions pour la base partagée et publication, pilotage et statistiques ([StatistiquesSite]),
 * extraction pour la recherche ([JournalRecherche]). Routes `/admin/…` du serveur
 * (`server/src/Routes/admin.php`, `admin_catalog.php`).
 */
interface ServiceAdministration {
    /** Comptes d'un statut ([StatutCompte]), les plus anciens d'abord. */
    suspend fun comptes(statut: String, decalage: Int = 0): List<CompteAdmin>

    /** Comptes qui demandent un changement de type (profession), les plus anciennes demandes d'abord. */
    suspend fun demandesTypeCompte(): List<CompteAdmin>

    /** Accepte ou refuse le changement de type demandé par le compte ; un courriel le lui annonce. */
    suspend fun deciderTypeCompte(compteId: String, accepter: Boolean): CompteAdmin

    /**
     * Valide une inscription en attente, réactive un compte désactivé ou lève la restriction d'un
     * compte invité. [sansCourriel] : valide aussi un compte dont l'adresse n'a pas été confirmée
     * (courriel jamais reçu) ; le serveur la garde notée « non confirmée ».
     */
    suspend fun valider(compteId: String, sansCourriel: Boolean = false): CompteAdmin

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

    /**
     * Fiche proposée (`{table, rowId, rows}`), pour la revoir en entier ; null si le serveur ne
     * la donne pas.
     */
    suspend fun contenuProposition(propositionId: String): JsonObject?

    /**
     * Accepte la proposition relue en version [versionLue] : elle devient un changement en
     * attente. [contenu] : fiche retouchée par l'administrateur (écarts écartés ou valeurs
     * corrigées) ; null : la proposition telle quelle.
     */
    suspend fun accepter(propositionId: String, versionLue: Int, reponse: String?, contenu: JsonObject? = null)

    suspend fun refuserProposition(propositionId: String, versionLue: Int, reponse: String)

    suspend fun demanderComplement(propositionId: String, versionLue: Int, reponse: String)

    /** Fiches en vigueur de la base partagée dont le nom contient [texte] (vide : les premières). 404 : serveur antérieur. */
    suspend fun fichesPartagees(table: String, texte: String): FichesPartagees

    /** Fiche partagée entière, pour la corriger. */
    suspend fun fichePartagee(table: String, rowId: String): ContenuFichePartagee

    /** Nouvelle version d'une fiche partagée ([contenu] : `{table, rowId, rows}`), en attente de publication. */
    suspend fun nouvelleVersionFiche(table: String, rowId: String, contenu: JsonObject)

    /** Retrait d'une fiche partagée, sans remplaçante, en attente de publication ; [motif] facultatif. */
    suspend fun retirerFiche(table: String, rowId: String, motif: String)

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

    /**
     * Pilotage : files d'attente de l'administration et statistiques d'usage, avec l'évolution
     * des [mois] derniers mois. Des nombres seulement.
     */
    suspend fun statistiques(mois: Int = 12): StatistiquesSite

    /** Journal des extractions pour la recherche et de leurs transmissions (sans destinataire ni fichier). */
    suspend fun extractionsRecherche(): JournalRecherche

    /**
     * Lance une extraction de données anonymisées. [DemandeExtraction.code] : code de double
     * authentification frais (403 `totp_invalid` sinon), comme pour les deux actions suivantes.
     */
    suspend fun lancerExtraction(demande: DemandeExtraction): ResultatExtraction

    /** Note la transmission d'un jeu à un chercheur, après signature de son engagement ([signeLe] : AAAA-MM-JJ). */
    suspend fun noterTransmission(extractionId: String, code: String, destinataire: String, engagement: String, signeLe: String)

    /** Contenu du jeu de données, tel qu'il a été extrait (refusé si le fichier a changé ou disparu). */
    suspend fun telechargerExtraction(extractionId: String, code: String): String

    /**
     * Domaines d'adresse validés automatiquement : une inscription dont l'adresse confirmée en est
     * (sous-domaines compris) devient active sans attendre. 404 : serveur sans cette liste.
     */
    suspend fun domainesValides(): ListeDomaines

    /**
     * Ajoute un domaine, ou change sa note et son rattachement ; rend la liste. [espaceId] :
     * cabinet ou école où le compte entre ([role] : `veterinaire`, `assistant`, `lecture` ; dans
     * une école, un étudiant est inscrit comme étudiant quel que soit le rôle). 422 : domaine
     * invalide, messagerie ouverte à tous, clinique sans rôle.
     */
    suspend fun ajouterDomaineValide(domaine: String, note: String?, espaceId: String? = null, role: String? = null): ListeDomaines

    /** Retire un domaine ; rend la liste. */
    suspend fun retirerDomaineValide(domaine: String): ListeDomaines

    /** Fiche d'un compte : organisations, écoles, sessions ouvertes, historique. 404 : serveur antérieur. */
    suspend fun ficheCompte(compteId: String): FicheCompte

    /** Ferme les sessions ouvertes d'un compte (les siennes : sauf celle-ci) ; rend leur nombre. */
    suspend fun fermerSessions(compteId: String): Int

    /** Révoque une clé d'invitation ; les membres déjà entrés restent. */
    suspend fun revoquerInvitation(invitationId: String)

    /** Cabinets et écoles, les plus récents d'abord. 404 : serveur antérieur. */
    suspend fun organisations(): List<OrganisationAdmin>

    suspend fun organisation(id: String): DetailOrganisation

    /**
     * Fait entrer un compte actif, trouvé par son [courriel]. Comme les deux actions suivantes : les
     * responsables sont prévenus par courriel, jamais soi-même (403 `self_membership_forbidden`).
     */
    suspend fun ajouterMembre(organisationId: String, courriel: String, role: String): DetailOrganisation

    suspend fun changerRoleMembre(organisationId: String, compteId: String, role: String): DetailOrganisation

    suspend fun retirerMembre(organisationId: String, compteId: String): DetailOrganisation

    /** Annonces du site, passées comprises, les plus récentes d'abord. 404 : serveur antérieur. */
    suspend fun annonces(): List<AnnonceSite>

    /** Publie une annonce ; [debut] null : tout de suite. Dates ISO 8601. */
    suspend fun publierAnnonce(nature: String, fr: String, en: String, zh: String, debut: String?, fin: String): AnnonceSite
    suspend fun retirerAnnonce(annonceId: String)

    /** État technique et alertes. 404 : serveur antérieur. */
    suspend fun etatServeur(): EtatServeur

    /** Lance la purge de la tâche planifiée ; rend le nombre de lignes effacées par nature. */
    suspend fun purger(): Map<String, Int>

    /** Envoie un courriel d'essai à l'administrateur ; faux si l'envoi a échoué. */
    suspend fun essayerCourriel(): Boolean

    /** Note qu'une sauvegarde vient d'être restaurée avec succès sur une base d'essai. */
    suspend fun noterEssaiRestauration(): EssaiRestauration?

    /** Active ou coupe le résumé quotidien de l'administrateur connecté. */
    suspend fun reglerResume(actif: Boolean): ResumeQuotidien?

    /** Applique les migrations en attente ; [code] : code de double authentification frais (403 `totp_invalid`). */
    suspend fun appliquerMigrations(code: String): List<String>
}

/** Organisation (cabinet ou école) à laquelle un domaine rattache. */
@Serializable
data class OrganisationDomaine(val id: String = "", val type: String = "", val name: String = "")

/** Domaine d'adresse validé automatiquement à l'inscription, et organisation où il fait entrer. */
@Serializable
data class DomaineValide(
        val domain: String = "",
        val note: String? = null,
        val workspace: OrganisationDomaine? = null,
        val memberRole: String? = null,
        val createdAt: String? = null
)

/** Domaines et organisations proposées au rattachement. */
@Serializable
data class ListeDomaines(val domains: List<DomaineValide> = emptyList(), val organisations: List<OrganisationDomaine> = emptyList())

object StatutCompte {
    const val EN_ATTENTE = "pending_admin"
    const val ACTIF = "active"
    const val DESACTIVE = "disabled"
    const val REFUSE = "refused"
    const val ADRESSE_A_CONFIRMER = "pending_email"
    val TOUS = listOf(EN_ATTENTE, ACTIF, DESACTIVE, REFUSE, ADRESSE_A_CONFIRMER)

    /** Tous les comptes, pour en retrouver un sans connaître son statut (serveur : `all`). */
    const val SANS_FILTRE = "all"
    val FILTRES = TOUS + SANS_FILTRE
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
        val invitedOnly: Boolean = false,
        /** Établissement déclaré (enseignant). */
        val school: String? = null,
        /** Changement de type de compte demandé par le titulaire. */
        val professionRequest: fr.vetbrain.vetnutri_mp.Compte.DemandeTypeCompte? = null,
        /** Pré-tri de l'inscription par le serveur ; null : compte antérieur, ou serveur sans pré-tri. */
        val screening: PreTriInscription? = null,
        /** Un cas adressé à cette adresse attend le compte (invité par un confrère). */
        val caseInvite: Boolean = false,
        /** Domaine qui a validé le compte automatiquement (null : validé autrement). */
        val autoDomain: String? = null
) {
    val administrateur: Boolean get() = role == "admin"
}

/**
 * Pré-tri d'une inscription (serveur : `Auth/SignupScreening`) : signaux d'une inscription étrange
 * ou faite par un programme, pour aider l'administrateur à décider. Il ne refuse rien.
 */
@Serializable
data class PreTriInscription(
        /** `ok`, `check` (à vérifier) ou `suspect`. */
        val level: String = OK,
        val score: Int = 0,
        /** Codes des signaux (`hors_navigateur`, `courriel_jetable`…), libellés par `admin.pretri.signal.<code>`. */
        val flags: List<String> = emptyList()
) {
    val suspect: Boolean get() = level == SUSPECT
    val aVerifier: Boolean get() = level == A_VERIFIER

    companion object {
        const val OK = "ok"
        const val A_VERIFIER = "check"
        const val SUSPECT = "suspect"
    }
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
        val createdAt: String? = null,
        /** Noms relus par le serveur à la lecture (jamais enregistrés dans le journal) ; null : compte supprimé, ou serveur antérieur. */
        val adminName: String? = null,
        val targetName: String? = null,
        val workspaceName: String? = null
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

/**
 * Écarts de la comparaison du serveur (de la fiche partagée actuelle vers la proposition), pour
 * la revue case par case. [propose] : lignes de la proposition, où se retrouve chaque ligne
 * modifiée (le serveur ne donne que les colonnes propres de sa clé).
 */
fun ComparaisonProposition.changements(racine: String, propose: LignesFiche): List<ChangementFiche> {
    val resultat = ArrayList<ChangementFiche>()
    for (t in tables) {
        for (l in t.rows) {
            when (l.status) {
                "added", "removed" -> {
                    val ligne = l.row ?: continue
                    resultat += ChangementFiche(
                            t.table, ComparaisonFiche.cle(racine, t.table, ligne),
                            if (l.status == "added") NatureChangement.AJOUTEE else NatureChangement.RETIREE, ligne = ligne
                    )
                }
                "changed" -> {
                    val cleServeur = l.key as? JsonObject
                    val ligne = propose[t.table].orEmpty().firstOrNull { candidate ->
                        t.table == racine || cleServeur != null && cleServeur.all { (c, v) -> ComparaisonFiche.memeValeur(candidate[c], v) }
                    } ?: continue
                    val cle = ComparaisonFiche.cle(racine, t.table, ligne)
                    for (c in l.columns) {
                        resultat += ChangementFiche(t.table, cle, NatureChangement.MODIFIEE, c.column, c.before ?: JsonNull, c.after ?: JsonNull)
                    }
                }
            }
        }
    }
    return resultat
}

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

/** Fiche de la base partagée trouvée par une recherche ; [pending] : un changement attend la publication. */
@Serializable
data class FichePartageeResume(
        val table: String,
        val rowId: String,
        val label: String = "",
        val detail: String? = null,
        val version: Int = 0,
        val pending: Boolean = false
)

/** [more] : d'autres fiches correspondent, la recherche est à préciser. */
@Serializable
data class FichesPartagees(val fiches: List<FichePartageeResume> = emptyList(), val more: Boolean = false)

@Serializable
data class ContenuFichePartagee(val content: JsonObject, val version: Int = 0, val pending: Boolean = false)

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
            throw SyncException(translate("sync.erreur.reponse"), e)
        }
    }

    private fun <T> corps(lecteur: KSerializer<T>, valeur: T): String = json.encodeToString(lecteur, valeur)

    private fun id(valeur: String) = valeur.encodeURLPathPart()

    override suspend fun comptes(statut: String, decalage: Int): List<CompteAdmin> =
            lire("GET", "/admin/accounts?status=${statut.encodeURLParameter()}&limit=$PAGE_COMPTES" + (if (decalage > 0) "&offset=$decalage" else ""), ReponseComptes.serializer()).accounts

    override suspend fun demandesTypeCompte(): List<CompteAdmin> =
            lire("GET", "/admin/profession-requests?limit=500", ReponseComptes.serializer()).accounts

    override suspend fun deciderTypeCompte(compteId: String, accepter: Boolean): CompteAdmin =
            lire("POST", "/admin/accounts/${id(compteId)}/profession", ReponseCompte.serializer(), "{\"accept\": $accepter}").compte()

    override suspend fun valider(compteId: String, sansCourriel: Boolean): CompteAdmin =
            lire("POST", "/admin/accounts/${id(compteId)}/validate", ReponseCompte.serializer(),
                    if (sansCourriel) "{\"withoutEmail\": true}" else "{}").compte()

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

    override suspend fun domainesValides(): ListeDomaines =
            lire("GET", "/admin/auto-domains", ListeDomaines.serializer())

    // Les réponses d'ajout et de retrait ne portent pas les organisations : relues ensuite
    override suspend fun ajouterDomaineValide(domaine: String, note: String?, espaceId: String?, role: String?): ListeDomaines {
        lire("POST", "/admin/auto-domains", ListeDomaines.serializer(), corps(CorpsDomaine.serializer(), CorpsDomaine(
                domaine.trim(), note?.trim()?.takeIf { it.isNotEmpty() }, espaceId, role.takeIf { espaceId != null }
        )))
        return domainesValides()
    }

    override suspend fun retirerDomaineValide(domaine: String): ListeDomaines {
        lire("DELETE", "/admin/auto-domains/${id(domaine)}", ListeDomaines.serializer())
        return domainesValides()
    }

    override suspend fun invitations(): List<InvitationAdmin> =
            lire("GET", "/admin/invitations?limit=500", ReponseInvitations.serializer()).invitations

    override suspend fun propositions(statut: String): ListePropositions =
            lire("GET", "/admin/catalog/proposals?status=${statut.encodeURLParameter()}&limit=200", ListePropositions.serializer())

    override suspend fun comparaison(propositionId: String): ComparaisonProposition =
            lire("GET", "/admin/catalog/proposals/${id(propositionId)}/diff", ComparaisonProposition.serializer())

    override suspend fun contenuProposition(propositionId: String): JsonObject? {
        val texte = api.appelJson("GET", "/catalog/proposals/${id(propositionId)}", null)
        return try {
            ((json.parseToJsonElement(texte) as? JsonObject)?.get("proposal") as? JsonObject)?.get("content") as? JsonObject
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException(translate("sync.erreur.reponse"), e)
        }
    }

    override suspend fun accepter(propositionId: String, versionLue: Int, reponse: String?, contenu: JsonObject?) {
        decider(propositionId, "accept", versionLue, reponse, contenu)
    }

    override suspend fun refuserProposition(propositionId: String, versionLue: Int, reponse: String) {
        decider(propositionId, "refuse", versionLue, reponse)
    }

    override suspend fun demanderComplement(propositionId: String, versionLue: Int, reponse: String) {
        decider(propositionId, "request-info", versionLue, reponse)
    }

    private suspend fun decider(propositionId: String, decision: String, versionLue: Int, reponse: String?, contenu: JsonObject? = null) {
        api.appelJson("POST", "/admin/catalog/proposals/${id(propositionId)}/$decision",
                corps(CorpsDecision.serializer(), CorpsDecision(versionLue, reponse?.trim()?.takeIf { it.isNotEmpty() }, contenu)))
    }

    override suspend fun changementsEnAttente(): List<ChangementEnAttente> =
            lire("GET", "/admin/catalog/pending", ReponseChangements.serializer()).changes

    override suspend fun fichesPartagees(table: String, texte: String): FichesPartagees =
            lire("GET", "/admin/catalog/fiches?table=${table.encodeURLParameter()}&q=${texte.trim().encodeURLParameter()}&limit=50", FichesPartagees.serializer())

    private fun cheminFiche(table: String, rowId: String) = "/admin/catalog/fiches/${id(table)}/${id(rowId)}"

    override suspend fun fichePartagee(table: String, rowId: String): ContenuFichePartagee =
            lire("GET", cheminFiche(table, rowId), ContenuFichePartagee.serializer())

    override suspend fun nouvelleVersionFiche(table: String, rowId: String, contenu: JsonObject) {
        api.appelJson("POST", cheminFiche(table, rowId) + "/new-version", buildJsonObject { put("content", contenu) }.toString())
    }

    override suspend fun retirerFiche(table: String, rowId: String, motif: String) {
        api.appelJson("POST", cheminFiche(table, rowId) + "/deprecate",
                buildJsonObject { motif.trim().takeIf { it.isNotEmpty() }?.let { put("reason", it) } }.toString())
    }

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

    override suspend fun statistiques(mois: Int): StatistiquesSite =
            lire("GET", "/admin/stats?months=$mois", StatistiquesSite.serializer())

    override suspend fun extractionsRecherche(): JournalRecherche =
            lire("GET", "/admin/research/exports", JournalRecherche.serializer())

    override suspend fun lancerExtraction(demande: DemandeExtraction): ResultatExtraction =
            lire("POST", "/admin/research/exports", ReponseExtraction.serializer(), corps(DemandeExtraction.serializer(), demande)).export

    override suspend fun noterTransmission(extractionId: String, code: String, destinataire: String, engagement: String, signeLe: String) {
        api.appelJson("POST", "/admin/research/exports/${id(extractionId)}/transmissions",
                corps(CorpsTransmission.serializer(), CorpsTransmission(code.trim(), destinataire.trim(), engagement.trim(), signeLe.trim())))
    }

    override suspend fun telechargerExtraction(extractionId: String, code: String): String =
            api.appelJson("POST", "/admin/research/exports/${id(extractionId)}/download", corps(CorpsCode.serializer(), CorpsCode(code.trim())))

    override suspend fun ficheCompte(compteId: String): FicheCompte =
            lire("GET", "/admin/accounts/${id(compteId)}", FicheCompte.serializer())

    override suspend fun fermerSessions(compteId: String): Int =
            lire("POST", "/admin/users/${id(compteId)}/sessions/close", ReponseSessions.serializer(), "{}").closed

    override suspend fun revoquerInvitation(invitationId: String) {
        api.appelJson("POST", "/admin/invitations/${id(invitationId)}/revoke", "{}")
    }

    override suspend fun organisations(): List<OrganisationAdmin> =
            lire("GET", "/admin/workspaces?limit=500", ReponseOrganisations.serializer()).workspaces

    override suspend fun organisation(id: String): DetailOrganisation =
            lire("GET", "/admin/workspaces/${id(id)}", DetailOrganisation.serializer())

    override suspend fun ajouterMembre(organisationId: String, courriel: String, role: String): DetailOrganisation =
            lire("POST", "/admin/workspaces/${id(organisationId)}/members", DetailOrganisation.serializer(),
                    corps(CorpsMembre.serializer(), CorpsMembre(courriel.trim(), role)))

    override suspend fun changerRoleMembre(organisationId: String, compteId: String, role: String): DetailOrganisation =
            lire("PATCH", "/admin/workspaces/${id(organisationId)}/members/${id(compteId)}", DetailOrganisation.serializer(),
                    corps(CorpsRole.serializer(), CorpsRole(role)))

    override suspend fun retirerMembre(organisationId: String, compteId: String): DetailOrganisation =
            lire("DELETE", "/admin/workspaces/${id(organisationId)}/members/${id(compteId)}", DetailOrganisation.serializer())

    override suspend fun annonces(): List<AnnonceSite> =
            lire("GET", "/admin/notices", ReponseAnnonces.serializer()).notices

    override suspend fun publierAnnonce(nature: String, fr: String, en: String, zh: String, debut: String?, fin: String): AnnonceSite = lire(
            "POST", "/admin/notices", AnnonceSite.serializer(),
            buildJsonObject {
                put("kind", nature); put("fr", fr); put("en", en); put("zh", zh)
                debut?.let { put("startsAt", it) }
                put("endsAt", fin)
            }.toString()
    )

    override suspend fun retirerAnnonce(annonceId: String) {
        api.appelJson("DELETE", "/admin/notices/${annonceId.encodeURLPathPart()}", null)
    }

    override suspend fun etatServeur(): EtatServeur = lire("GET", "/admin/server", EtatServeur.serializer())

    override suspend fun purger(): Map<String, Int> =
            lire("POST", "/admin/server/purge", ReponsePurge.serializer(), "{}").result

    override suspend fun essayerCourriel(): Boolean =
            lire("POST", "/admin/server/mail-test", ReponseCourriel.serializer(), "{}").sent

    override suspend fun noterEssaiRestauration(): EssaiRestauration? =
            lire("POST", "/admin/server/restore-test", ReponseEssai.serializer(), "{}").restoreTest

    override suspend fun reglerResume(actif: Boolean): ResumeQuotidien? =
            lire("POST", "/admin/server/digest", ReponseResume.serializer(),
                    corps(CorpsResume.serializer(), CorpsResume(if (actif) ResumeQuotidien.QUOTIDIEN else ResumeQuotidien.AUCUN))).digest

    override suspend fun appliquerMigrations(code: String): List<String> =
            lire("POST", "/admin/server/migrate", ReponseMigrations.serializer(), corps(CorpsCode.serializer(), CorpsCode(code.trim()))).applied

    @Serializable
    private data class ReponseSessions(val closed: Int = 0)

    @Serializable
    private data class ReponseOrganisations(val workspaces: List<OrganisationAdmin> = emptyList())

    @Serializable
    private data class CorpsMembre(val email: String, val role: String)

    @Serializable
    private data class ReponsePurge(val result: Map<String, Int> = emptyMap())

    @Serializable
    private data class ReponseCourriel(val sent: Boolean = false)

    @Serializable
    private data class ReponseEssai(val restoreTest: EssaiRestauration? = null)

    @Serializable
    private data class CorpsResume(val mail: String)

    @Serializable
    private data class ReponseResume(val digest: ResumeQuotidien? = null)

    @Serializable
    private data class ReponseMigrations(val applied: List<String> = emptyList())

    @Serializable
    private data class ReponseExtraction(val export: ResultatExtraction)

    @Serializable
    private data class CorpsTransmission(val code: String, val recipient: String, val commitmentRef: String, val commitmentDate: String)

    @Serializable
    private data class CorpsCode(val code: String)

    @Serializable
    private data class ReponseDemandes(val requests: List<DemandeOrganisation> = emptyList())

    @Serializable
    private data class ReponseDemande(val request: DemandeOrganisation)

    @Serializable
    private data class ReponseComptes(val accounts: List<CompteAdmin> = emptyList())

    /** Le serveur nomme le compte `account` (inscriptions) ou `user` (rôle, désactivation, TOTP). */
    @Serializable
    private data class ReponseCompte(val account: CompteAdmin? = null, val user: CompteAdmin? = null) {
        fun compte(): CompteAdmin = account ?: user ?: throw SyncException(translate("sync.erreur.reponse"))
    }

    @Serializable
    private data class ReponseJournal(val entries: List<EntreeJournal> = emptyList())

    @Serializable
    private data class ReponseInvitations(val invitations: List<InvitationAdmin> = emptyList())

    @Serializable
    private data class CorpsDomaine(val domain: String, val note: String? = null, val workspaceId: String? = null, val memberRole: String? = null)

    @Serializable
    private data class ReponseChangements(val changes: List<ChangementEnAttente> = emptyList())

    @Serializable
    private data class CorpsMotif(val reason: String)

    @Serializable
    private data class CorpsRole(val role: String)

    @Serializable
    private data class CorpsDecision(val rowVersion: Int, val response: String? = null, val content: JsonObject? = null)

    @Serializable
    private data class CorpsNotes(val notes: String)

    companion object {
        /** Comptes lus par appel (maximum du serveur). */
        const val PAGE_COMPTES = 500
        internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    }
}
