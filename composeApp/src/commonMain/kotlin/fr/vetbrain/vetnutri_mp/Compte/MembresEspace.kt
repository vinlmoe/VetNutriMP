package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Examens.EtudiantInscrit
import fr.vetbrain.vetnutri_mp.Examens.GroupeEtudiants
import fr.vetbrain.vetnutri_mp.Examens.ReponseEtudiants
import fr.vetbrain.vetnutri_mp.Examens.ReponseGroupes
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Rôles d'un membre dans un espace partagé (serveur : `Workspace/Role.php`). Le rôle décide des
 * droits dans l'espace ; le type de compte (vétérinaire, enseignant…) n'en donne aucun.
 */
object RoleEspace {
    const val RESPONSABLE = "responsable"
    const val VETERINAIRE = "veterinaire"
    const val ASSISTANT = "assistant"
    const val LECTURE = "lecture"

    /** Transmission : le responsable sortant quitte l'espace au lieu de prendre un autre rôle. */
    const val DEPART = "leave"

    /** Ce que devient le responsable qui transmet l'espace. */
    val APRES_TRANSMISSION = listOf(VETERINAIRE, ASSISTANT, LECTURE, DEPART)

    /** Clé d'une école : inscription d'un étudiant aux examens, sans accès à l'espace. */
    const val ETUDIANT = "etudiant"

    /** Rôles d'un membre, du plus large au plus restreint. */
    val MEMBRES = listOf(RESPONSABLE, VETERINAIRE, ASSISTANT, LECTURE)

    /** Rôles qu'une clé d'invitation peut donner dans un espace de ce [typeEspace]. */
    fun pourCle(typeEspace: String): List<String> =
            if (typeEspace == TypeOrganisation.ENSEIGNEMENT) MEMBRES + ETUDIANT else MEMBRES

    /**
     * Clé de traduction du rôle : le rôle « vétérinaire » s'appelle « enseignant » dans un
     * établissement d'enseignement (mêmes droits : il y prépare et note les examens).
     */
    fun cleLibelle(role: String, typeEspace: String): String =
            if (role == VETERINAIRE && typeEspace == TypeOrganisation.ENSEIGNEMENT) "sync.role.enseignant" else "sync.role.$role"
}

@Serializable
data class MembreEspace(
        val userId: String,
        val displayName: String = "",
        /** Type de compte déclaré ([TypeCompte]) : affiché, sans effet sur les droits. */
        val profession: String = "",
        /** [RoleEspace]. */
        val role: String = "",
        val joinedAt: String? = null,
        /** Double authentification activée ; donné aux seuls responsables (null sinon, ou serveur antérieur). */
        val totpEnabled: Boolean? = null
)

/** Clé d'invitation d'un espace ; [key] (clé brute) n'est connue qu'à la création. */
@Serializable
data class CleInvitation(
        val id: String,
        val role: String = "",
        val expiresAt: String? = null,
        val maxUses: Int = 0,
        val uses: Int = 0,
        val revokedAt: String? = null,
        val createdAt: String? = null,
        val key: String? = null,
        /** Clé demandée pour une adresse : le courriel est-il parti ? null : clé sans courriel. */
        val emailed: Boolean? = null,
        /** Clés personnelles envoyées à une promotion : [uses] et [maxUses] additionnés, révoquées d'un bloc. */
        val batch: Boolean = false
) {
    val revoquee: Boolean get() = revokedAt != null
    val epuisee: Boolean get() = maxUses in 1..uses
}

/** Vue d'ensemble d'un espace pour ses responsables : des nombres seulement (serveur : `WorkspaceOverview`). */
@Serializable
data class ApercuEspace(
        val membersByRole: Map<String, Int> = emptyMap(),
        val activeManagers: Int = 0,
        val students: Int = 0,
        val activeKeys: Int = 0,
        val animals: Int = 0,
        val consultations: Int = 0,
        val consultations30: Int = 0,
        val exams: Int = 0,
        /** Adresses acceptées par envoi d'une promotion ; 0 : serveur antérieur, sans cette invitation. */
        val classInviteSize: Int = 0,
        /** Groupes d'étudiants ; null : serveur antérieur, sans groupes. */
        val studentGroups: Int? = null,
        /** Membres actifs sans double authentification, et jours laissés quand elle devient exigée. */
        val withoutTotp: Int = 0,
        val totpGraceDays: Int = 0,
        /** Jours entre la fermeture demandée et l'effacement ; 0 : serveur antérieur, sans fermeture ni export. */
        val closureDelayDays: Int = 0,
        val lastActivityAt: String? = null
) {
    val membres: Int get() = membersByRole.values.sum()

    /** Un seul responsable actif : s'il part, plus personne ne gère l'espace. */
    val responsableUnique: Boolean get() = activeManagers <= 1
}

/** Ce qu'est devenue une adresse d'une promotion (serveur : `Workspace/ClassInvitations`). */
object EtatInvitation {
    const val ENVOYEE = "sent"
    const val DEJA_INSCRITE = "enrolled"
    const val INVALIDE = "invalid"
    const val PLAFOND = "limited"
    const val ECHEC = "failed"

    /** À garder dans la liste pour un nouvel essai. */
    val A_REPRENDRE = setOf(INVALIDE, PLAFOND, ECHEC)
}

@Serializable
data class ResultatInvitation(val email: String, val status: String = "")

/** Réponse à une partie de l'envoi ; [batchId] rattache la suite au même envoi (null : rien n'est encore parti). */
@Serializable
data class EnvoiPromotion(val batchId: String? = null, val results: List<ResultatInvitation> = emptyList())

/** Entrée du journal d'un espace ; libellé `membres.journal.action.<action>`. */
@Serializable
data class EntreeJournalEspace(
        val id: Long,
        val action: String = "",
        /** Auteur ; null : compte supprimé, ou intervention de l'administration du site ([bySite]). */
        val actorName: String? = null,
        val targetName: String? = null,
        val bySite: Boolean = false,
        val details: JsonObject? = null,
        val createdAt: String? = null
) {
    /** Rôle donné (changement de rôle, clé, entrée), s'il est noté. */
    val role: String? get() = listOf("to", "role").firstNotNullOfOrNull { (details?.get(it) as? JsonPrimitive)?.contentOrNull }

    /** Nombre d'adresses d'une promotion invitée. */
    val nombre: Int? get() = (details?.get("count") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
}

/**
 * Gestion d'un espace partagé (clinique, établissement d'enseignement) par ses membres : liste
 * (tout membre) ; rôle, retrait et clés d'invitation (responsable ; sinon 403 du serveur).
 */
interface ServiceMembres {
    /** Espaces partagés du compte, avec son rôle dans chacun. */
    suspend fun espacesPartages(): List<EspaceApi>
    suspend fun membres(espaceId: String): List<MembreEspace>
    suspend fun changerRole(espaceId: String, userId: String, role: String)
    suspend fun retirer(espaceId: String, userId: String)

    /** Renomme l'espace (responsable) ; rend le nom enregistré. */
    suspend fun renommer(espaceId: String, nom: String): String
    suspend fun cles(espaceId: String): List<CleInvitation>

    /**
     * Crée une clé ; la réponse porte la clé brute, montrée une seule fois. Avec un [courriel], le
     * serveur l'envoie aussi à cette adresse (qu'il ne garde pas) et elle ne sert qu'une fois.
     * [groupeId] : groupe où entre l'étudiant qui s'en sert (clé d'étudiant).
     */
    suspend fun creerCle(espaceId: String, role: String, expireLe: String, utilisations: Int, courriel: String? = null, groupeId: String? = null): CleInvitation
    suspend fun revoquerCle(espaceId: String, cleId: String)

    /**
     * Envoie à chaque adresse (au plus [ApercuEspace.classInviteSize] par appel) une clé d'étudiant
     * personnelle ; [lot] : envoi commencé par un appel précédent. École, responsable.
     */
    suspend fun inviterPromotion(espaceId: String, courriels: List<String>, expireLe: String, lot: String? = null, groupeId: String? = null): EnvoiPromotion

    /** Nombres de l'espace (responsable). 404 : serveur antérieur. */
    suspend fun apercu(espaceId: String): ApercuEspace

    /** Journal de l'espace (responsable), le plus récent d'abord ; [avant] : dernière entrée déjà lue. 404 : serveur antérieur. */
    suspend fun journal(espaceId: String, avant: Long? = null): List<EntreeJournalEspace>

    /** Étudiants inscrits d'une école (vétérinaire, responsable). */
    suspend fun etudiants(espaceId: String): List<EtudiantInscrit>

    /** Désinscrit un étudiant (responsable). */
    suspend fun retirerEtudiant(espaceId: String, userId: String)

    /** Désinscrit plusieurs étudiants (fin d'année ; responsable) ; rend le nombre d'inscriptions retirées. */
    suspend fun retirerEtudiants(espaceId: String, userIds: List<String>): Int

    /** Groupes d'étudiants d'une école ; les modifier est réservé aux responsables. */
    suspend fun groupes(espaceId: String): List<GroupeEtudiants>
    suspend fun creerGroupe(espaceId: String, nom: String): GroupeEtudiants
    suspend fun renommerGroupe(espaceId: String, groupeId: String, nom: String): GroupeEtudiants
    suspend fun supprimerGroupe(espaceId: String, groupeId: String)
    suspend fun changerGroupe(espaceId: String, groupeId: String, ajouts: List<String> = emptyList(), retraits: List<String> = emptyList()): GroupeEtudiants

    /** Exige la double authentification des membres après un délai ; ne plus l'exiger demande l'[identite]. */
    suspend fun exigerDoubleAuthentification(espaceId: String, exiger: Boolean, identite: Identite? = null): EspaceApi

    /** Données de l'espace en JSON (responsable), sans les copies d'examen. */
    suspend fun exporter(espaceId: String, identite: Identite): String

    /** Programme l'effacement de l'espace ([ApercuEspace.closureDelayDays] jours) ; [annulerFermeture] l'arrête. */
    suspend fun fermer(espaceId: String, identite: Identite): EspaceApi
    suspend fun annulerFermeture(espaceId: String): EspaceApi

    /**
     * Transmet l'espace : [userId] en devient responsable, le compte connecté prend [monRole]
     * ([RoleEspace.DEPART] : il quitte l'espace, et le retour est null).
     */
    suspend fun transmettre(espaceId: String, userId: String, monRole: String, identite: Identite): EspaceApi?

    /** Entre dans une clinique ou une école avec une clé ; le rôle rendu est celui de la clé ([RoleEspace.ETUDIANT] : inscrit, pas membre). */
    suspend fun rejoindre(cle: String): EspaceApi
}

/** Preuve d'identité redemandée avant une action grave ; [codeTotp] si la double authentification est active. */
class Identite(val motDePasse: String, val codeTotp: String? = null)

/** [ServiceMembres] sur l'API du serveur (`/workspaces/{id}/members` et `/invitations`). */
class ClientMembres(private val api: AppelApi) : ServiceMembres {

    private suspend fun <T> lire(methode: String, chemin: String, lecteur: KSerializer<T>, corps: String? = null): T {
        val texte = api.appelJson(methode, chemin, corps)
        return try {
            json.decodeFromString(lecteur, texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException(translate("sync.erreur.reponse"), e)
        }
    }

    private fun s(valeur: String) = valeur.encodeURLPathPart()

    override suspend fun espacesPartages(): List<EspaceApi> =
            lire("GET", "/workspaces", ReponseEspaces.serializer()).workspaces.filter { it.type in TypeOrganisation.TOUS }

    override suspend fun membres(espaceId: String): List<MembreEspace> =
            lire("GET", "/workspaces/${s(espaceId)}/members", ReponseMembres.serializer()).members

    override suspend fun changerRole(espaceId: String, userId: String, role: String) {
        api.appelJson("PATCH", "/workspaces/${s(espaceId)}/members/${s(userId)}", buildJsonObject { put("role", role) }.toString())
    }

    override suspend fun retirer(espaceId: String, userId: String) {
        api.appelJson("DELETE", "/workspaces/${s(espaceId)}/members/${s(userId)}", null)
    }

    override suspend fun renommer(espaceId: String, nom: String): String =
            lire("PATCH", "/workspaces/${s(espaceId)}", EspaceApi.serializer(), buildJsonObject { put("name", nom) }.toString()).name

    override suspend fun cles(espaceId: String): List<CleInvitation> =
            lire("GET", "/workspaces/${s(espaceId)}/invitations", ReponseCles.serializer()).invitations

    override suspend fun creerCle(espaceId: String, role: String, expireLe: String, utilisations: Int, courriel: String?, groupeId: String?): CleInvitation = lire(
            "POST", "/workspaces/${s(espaceId)}/invitations", CleInvitation.serializer(),
            buildJsonObject {
                put("role", role); put("expiresAt", expireLe); put("maxUses", utilisations)
                courriel?.let { put("email", it) }
                groupeId?.let { put("groupId", it) }
            }.toString()
    )

    override suspend fun revoquerCle(espaceId: String, cleId: String) {
        api.appelJson("DELETE", "/workspaces/${s(espaceId)}/invitations/${s(cleId)}", null)
    }

    override suspend fun inviterPromotion(espaceId: String, courriels: List<String>, expireLe: String, lot: String?, groupeId: String?): EnvoiPromotion = lire(
            "POST", "/workspaces/${s(espaceId)}/invitations/batch", EnvoiPromotion.serializer(),
            buildJsonObject {
                putJsonArray("emails") { courriels.forEach { add(it) } }
                put("expiresAt", expireLe)
                lot?.let { put("batchId", it) }
                groupeId?.let { put("groupId", it) }
            }.toString()
    )

    override suspend fun apercu(espaceId: String): ApercuEspace =
            lire("GET", "/workspaces/${s(espaceId)}/overview", ReponseApercu.serializer()).overview

    override suspend fun journal(espaceId: String, avant: Long?): List<EntreeJournalEspace> =
            lire("GET", "/workspaces/${s(espaceId)}/log" + (avant?.let { "?before=$it" } ?: ""), ReponseJournal.serializer()).entries

    override suspend fun etudiants(espaceId: String): List<EtudiantInscrit> =
            lire("GET", "/workspaces/${s(espaceId)}/students", ReponseEtudiants.serializer()).students

    override suspend fun retirerEtudiant(espaceId: String, userId: String) {
        api.appelJson("DELETE", "/workspaces/${s(espaceId)}/students/${s(userId)}", null)
    }

    override suspend fun retirerEtudiants(espaceId: String, userIds: List<String>): Int = lire(
            "POST", "/workspaces/${s(espaceId)}/students/remove", ReponseRetraits.serializer(),
            buildJsonObject { putJsonArray("userIds") { userIds.forEach { add(it) } } }.toString()
    ).removed

    override suspend fun groupes(espaceId: String): List<GroupeEtudiants> =
            lire("GET", "/workspaces/${s(espaceId)}/student-groups", ReponseGroupes.serializer()).groups

    override suspend fun creerGroupe(espaceId: String, nom: String): GroupeEtudiants =
            lire("POST", "/workspaces/${s(espaceId)}/student-groups", GroupeEtudiants.serializer(), buildJsonObject { put("name", nom) }.toString())

    override suspend fun renommerGroupe(espaceId: String, groupeId: String, nom: String): GroupeEtudiants =
            lire("PATCH", "/workspaces/${s(espaceId)}/student-groups/${s(groupeId)}", GroupeEtudiants.serializer(), buildJsonObject { put("name", nom) }.toString())

    override suspend fun supprimerGroupe(espaceId: String, groupeId: String) {
        api.appelJson("DELETE", "/workspaces/${s(espaceId)}/student-groups/${s(groupeId)}", null)
    }

    override suspend fun changerGroupe(espaceId: String, groupeId: String, ajouts: List<String>, retraits: List<String>): GroupeEtudiants = lire(
            "POST", "/workspaces/${s(espaceId)}/student-groups/${s(groupeId)}/students", GroupeEtudiants.serializer(),
            buildJsonObject {
                putJsonArray("add") { ajouts.forEach { add(it) } }
                putJsonArray("remove") { retraits.forEach { add(it) } }
            }.toString()
    )

    private fun JsonObjectBuilder.identite(identite: Identite?) {
        if (identite == null) return
        put("password", identite.motDePasse)
        identite.codeTotp?.takeIf { it.isNotBlank() }?.let { put("totp", it.trim()) }
    }

    override suspend fun exigerDoubleAuthentification(espaceId: String, exiger: Boolean, identite: Identite?): EspaceApi = lire(
            "PUT", "/workspaces/${s(espaceId)}/security", ReponseEntree.serializer(),
            buildJsonObject { put("requireTotp", exiger); identite(identite) }.toString()
    ).workspace

    override suspend fun exporter(espaceId: String, identite: Identite): String =
            api.appelJson("POST", "/workspaces/${s(espaceId)}/export", buildJsonObject { identite(identite) }.toString())

    override suspend fun fermer(espaceId: String, identite: Identite): EspaceApi = lire(
            "POST", "/workspaces/${s(espaceId)}/closure", ReponseEntree.serializer(), buildJsonObject { identite(identite) }.toString()
    ).workspace

    override suspend fun annulerFermeture(espaceId: String): EspaceApi =
            lire("DELETE", "/workspaces/${s(espaceId)}/closure", ReponseEntree.serializer()).workspace

    override suspend fun transmettre(espaceId: String, userId: String, monRole: String, identite: Identite): EspaceApi? = lire(
            "POST", "/workspaces/${s(espaceId)}/transfer", ReponseTransmission.serializer(),
            buildJsonObject { put("userId", userId); put("myRole", monRole); identite(identite) }.toString()
    ).workspace

    override suspend fun rejoindre(cle: String): EspaceApi =
            lire("POST", "/invitations/redeem", ReponseEntree.serializer(), buildJsonObject { put("key", cle.trim()) }.toString()).workspace

    @Serializable
    private data class ReponseRetraits(val removed: Int = 0)

    @Serializable
    private data class ReponseApercu(val overview: ApercuEspace = ApercuEspace())

    @Serializable
    private data class ReponseJournal(val entries: List<EntreeJournalEspace> = emptyList())

    @Serializable
    private data class ReponseTransmission(val workspace: EspaceApi? = null)

    @Serializable
    private data class ReponseEntree(val workspace: EspaceApi)

    @Serializable
    private data class ReponseEspaces(val workspaces: List<EspaceApi> = emptyList())

    @Serializable
    private data class ReponseMembres(val members: List<MembreEspace> = emptyList())

    @Serializable
    private data class ReponseCles(val invitations: List<CleInvitation> = emptyList())

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
