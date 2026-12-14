package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Version des conditions générales d'utilisation et de la politique de confidentialité publiées
 * par le site (`server/public/cgu.html`, `confidentialite.html`, `terms.html`, `privacy.html` ;
 * source : docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex). C'est elle qu'on envoie à l'inscription
 * et à l'acceptation d'une nouvelle version : une page dont le texte est plus ancien que celui du
 * serveur reçoit 409 `terms_outdated`. À changer avec `VetNutri\Legal\Terms::VERSION`.
 */
const val VERSION_CONDITIONS = "2026-12-14"

/**
 * Droits du titulaire du compte connecté (RGPD) : export de toutes ses données, suppression du
 * compte, acceptation d'une nouvelle version des conditions d'utilisation. Mêmes appels pour la
 * version web (session de la page) et les applications installées (session de l'appareil).
 */
interface ServiceCompte {
    /** Toutes les données du compte, déchiffrées (texte JSON à enregistrer tel quel). */
    suspend fun exporter(): String

    /** Ce que la suppression ferait (espaces effacés ou quittés, obstacles). */
    suspend fun impactSuppression(): ImpactSuppression

    /** Supprime le compte ; [codeTotp] si la double authentification est active. */
    suspend fun supprimer(motDePasse: String, codeTotp: String?): ResultatSuppression

    /** État de l'acceptation des conditions par le compte. */
    suspend fun conditions(): EtatConditions

    /** Accepte la version [version] des conditions (celle dont le texte est proposé). */
    suspend fun accepterConditions(version: String = VERSION_CONDITIONS): EtatConditions
}

@Serializable
data class EspaceResume(val id: String, val type: String, val name: String = "", val role: String? = null)

@Serializable
data class ObstacleSuppression(
        val id: String,
        val type: String,
        val name: String = "",
        val otherMembers: Int = 0,
        val students: Int = 0
)

@Serializable
data class ImpactSuppression(
        val canDelete: Boolean = false,
        /** Cabinets ou écoles dont le compte est le seul responsable et qui ont d'autres membres. */
        val blockers: List<ObstacleSuppression> = emptyList(),
        /** Dernier administrateur actif : la suppression est refusée. */
        val lastAdmin: Boolean = false,
        val workspacesDeleted: List<EspaceResume> = emptyList(),
        val workspacesLeft: List<EspaceResume> = emptyList(),
        val examSubmissionsDeleted: Int = 0,
        val totpRequired: Boolean = false,
        /** Groupes de partage dont un espace effacé est le seul responsable alors que d'autres membres restent. */
        val groupBlockers: List<GroupeSuppression> = emptyList(),
        /** Groupes de partage supprimés (aucun autre membre). */
        val groupsDeleted: List<GroupeSuppression> = emptyList(),
        /** Groupes de partage quittés ; les partages de vos espaces y disparaissent. */
        val groupsLeft: List<GroupeSuppression> = emptyList()
)

@Serializable
data class GroupeSuppression(
        val id: String = "",
        val name: String = "",
        val otherMembers: Int = 0,
        val sharesRemoved: Int = 0
)

@Serializable
data class ResultatSuppression(val deleted: Boolean = false, val workspacesDeleted: Int = 0, val workspacesLeft: Int = 0)

@Serializable
data class EtatConditions(
        val acceptedVersion: String? = null,
        val acceptedAt: String? = null,
        val currentVersion: String = "",
        val upToDate: Boolean = false
)

/** [ServiceCompte] par l'API (`/account/…`, `/auth/me`), pour les deux clients (voir [AppelApi]). */
class ClientCompte(private val api: AppelApi) : ServiceCompte {

    private suspend fun <T> lire(methode: String, chemin: String, lecteur: KSerializer<T>, corps: String? = null): T {
        val texte = api.appelJson(methode, chemin, corps)
        return try {
            json.decodeFromString(lecteur, texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException("Réponse inattendue du serveur.", e)
        }
    }

    override suspend fun exporter(): String = api.appelJson("GET", "/account/export", null)

    override suspend fun impactSuppression(): ImpactSuppression =
            lire("GET", "/account/deletion", ImpactSuppression.serializer())

    override suspend fun supprimer(motDePasse: String, codeTotp: String?): ResultatSuppression =
            lire("POST", "/account/delete", ResultatSuppression.serializer(),
                    json.encodeToString(CorpsSuppression.serializer(), CorpsSuppression(motDePasse, codeTotp?.trim()?.takeIf { it.isNotEmpty() })))

    override suspend fun conditions(): EtatConditions =
            lire("GET", "/auth/me", ProfilConditions.serializer()).terms ?: EtatConditions(currentVersion = VERSION_CONDITIONS)

    override suspend fun accepterConditions(version: String): EtatConditions =
            lire("POST", "/account/terms", EtatConditions.serializer(),
                    json.encodeToString(CorpsConditions.serializer(), CorpsConditions(version)))

    @Serializable
    private data class CorpsSuppression(val password: String, val totp: String? = null)

    @Serializable
    private data class CorpsConditions(val termsVersion: String)

    @Serializable
    private data class ProfilConditions(val terms: EtatConditions? = null)

    companion object {
        internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    }
}

/**
 * Adresses des pages publiées par le site : conditions d'utilisation et politique de
 * confidentialité, en français ou en anglais (les autres langues ont la version anglaise).
 */
object PagesLegales {
    /**
     * Site du service en ligne quand l'application n'a pas d'adresse de serveur (application
     * installée jamais associée). À confirmer par l'éditeur avant la sortie (docs/RECETTE_3.4.0.tex).
     */
    const val SITE_PAR_DEFAUT = "https://app.vetbrain.fr"

    fun conditions(site: String?, langue: String): String =
            racine(site) + if (langue == "fr") "/cgu.html" else "/terms.html"

    fun confidentialite(site: String?, langue: String): String =
            racine(site) + if (langue == "fr") "/confidentialite.html" else "/privacy.html"

    private fun racine(site: String?): String =
            site?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: SITE_PAR_DEFAUT
}
