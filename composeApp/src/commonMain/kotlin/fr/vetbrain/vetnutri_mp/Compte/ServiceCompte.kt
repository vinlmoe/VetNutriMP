package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Version des conditions générales d'utilisation et de la politique de confidentialité publiées
 * par le site (`server/public/cgu.html`, `confidentialite.html`, `terms.html`, `privacy.html` ;
 * source : docs/POLITIQUE_CONFIDENTIALITE_ET_CGU.tex). C'est elle qu'on envoie à l'inscription
 * et à l'acceptation d'une nouvelle version : une page dont le texte est plus ancien que celui du
 * serveur reçoit 409 `terms_outdated`. À changer avec `VetNutri\Legal\Terms::VERSION`.
 */
const val VERSION_CONDITIONS = "2026-12-23"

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

    /** Rôle de site du compte et état de sa double authentification. */
    suspend fun securite(): EtatSecurite

    /**
     * Prépare la double authentification (mot de passe exigé) : secret à saisir dans une
     * application d'authentification. Rien n'est activé avant [confirmerTotp].
     */
    suspend fun preparerTotp(motDePasse: String): PreparationTotp

    /**
     * Active la double authentification avec un code de l'application ; renvoie les codes de
     * secours, montrés une seule fois. Les autres sessions du compte sont fermées.
     */
    suspend fun confirmerTotp(code: String): List<String>

    /** Données personnelles du compte. */
    suspend fun profil(): ProfilCompte

    /**
     * Modifie le profil (null : inchangé ; chaîne vide : efface le numéro d'ordre ou l'école).
     * Un autre [profession] que le type actuel devient une demande décidée par un
     * administrateur ; le type actuel retire la demande en attente.
     */
    suspend fun modifierProfil(nom: String?, numeroOrdre: String?, ecole: String?, profession: String?): ProfilCompte

    /**
     * Demande à changer l'adresse de connexion : un lien part à [courriel], l'adresse actuelle
     * sert jusqu'à son ouverture. La réponse est la même si [courriel] a déjà un compte (la
     * personne qui lit cette boîte est prévenue).
     */
    suspend fun changerAdresse(courriel: String, motDePasse: String, codeTotp: String?)

    suspend fun annulerChangementAdresse()

    /** Mes demandes de création d'une organisation, les plus récentes d'abord. */
    suspend fun demandesOrganisation(): List<DemandeOrganisation>

    /** Dépose une demande ([TypeOrganisation]) : un administrateur du site la valide ou la refuse. */
    suspend fun demanderOrganisation(type: String, nom: String, message: String?): DemandeOrganisation

    /** Retire une demande encore en attente. */
    suspend fun retirerDemandeOrganisation(demandeId: String)
}

/** Rôle de site et double authentification du compte connecté (`/auth/me`). */
data class EtatSecurite(
        val administrateur: Boolean = false,
        val totpActif: Boolean = false,
        /** La session en cours a été validée par un code : exigé pour administrer le site. */
        val sessionValidee: Boolean = false
) {
    /** Le compte peut ouvrir l'administration du site avec cette session. */
    val peutAdministrer: Boolean get() = administrateur && sessionValidee
}

@Serializable
data class PreparationTotp(val secret: String = "", val uri: String = "")

@Serializable
data class EspaceResume(val id: String, val type: String, val name: String = "", val role: String? = null)

@Serializable
data class ObstacleSuppression(
        val id: String,
        val type: String,
        val name: String = "",
        val otherMembers: Int = 0,
        /** Membres ou étudiants retirés récemment : l'organisation se ferme d'abord (délai de 30 jours). */
        val mustClose: Boolean = false,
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
            throw SyncException(translate("sync.erreur.reponse"), e)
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

    override suspend fun securite(): EtatSecurite {
        val profil = lire("GET", "/auth/me", ProfilSecurite.serializer())
        return EtatSecurite(
                administrateur = (profil.role ?: profil.user?.role) == "admin",
                totpActif = profil.user?.totpEnabled == true,
                sessionValidee = profil.session?.totpVerified == true
        )
    }

    override suspend fun preparerTotp(motDePasse: String): PreparationTotp =
            lire("POST", "/auth/totp/setup", PreparationTotp.serializer(),
                    json.encodeToString(CorpsMotDePasse.serializer(), CorpsMotDePasse(motDePasse)))

    override suspend fun confirmerTotp(code: String): List<String> =
            lire("POST", "/auth/totp/confirm", ReponseTotp.serializer(),
                    json.encodeToString(CorpsCode.serializer(), CorpsCode(code.filterNot { it.isWhitespace() }))).recoveryCodes

    override suspend fun profil(): ProfilCompte {
        val reponse = lire("GET", "/account/profile", JsonObject.serializer())
        val user = reponse["user"]?.let { json.decodeFromJsonElement(ProfilCompte.serializer(), it) } ?: ProfilCompte()
        // Clé absente d'un serveur antérieur ; null quand rien n'est en attente
        val attente = reponse["emailChange"]?.takeIf { it !is JsonNull }?.let { json.decodeFromJsonElement(ChangementAdresse.serializer(), it) }
        return user.copy(emailChange = attente, emailModifiable = "emailChange" in reponse)
    }

    override suspend fun changerAdresse(courriel: String, motDePasse: String, codeTotp: String?) {
        api.appelJson("POST", "/account/email", buildJsonObject {
            put("email", courriel.trim()); put("password", motDePasse)
            codeTotp?.trim()?.takeIf { it.isNotEmpty() }?.let { put("totp", it) }
        }.toString())
    }

    override suspend fun annulerChangementAdresse() {
        api.appelJson("DELETE", "/account/email", null)
    }

    override suspend fun modifierProfil(nom: String?, numeroOrdre: String?, ecole: String?, profession: String?): ProfilCompte =
            lire("POST", "/account/profile", ReponseProfil.serializer(),
                    json.encodeToString(CorpsProfil.serializer(), CorpsProfil(nom, numeroOrdre, ecole, profession))).user

    @Serializable
    private data class ReponseProfil(val user: ProfilCompte = ProfilCompte())

    @Serializable
    private data class CorpsProfil(
            val displayName: String? = null,
            val ordinalNumber: String? = null,
            val school: String? = null,
            val profession: String? = null
    )

    override suspend fun demandesOrganisation(): List<DemandeOrganisation> =
            lire("GET", "/workspace-requests", ReponseDemandes.serializer()).requests

    override suspend fun demanderOrganisation(type: String, nom: String, message: String?): DemandeOrganisation =
            lire("POST", "/workspace-requests", DemandeOrganisation.serializer(),
                    json.encodeToString(CorpsDemande.serializer(), CorpsDemande(type, nom.trim(), message?.trim()?.takeIf { it.isNotEmpty() })))

    override suspend fun retirerDemandeOrganisation(demandeId: String) {
        api.appelJson("DELETE", "/workspace-requests/${demandeId.encodeURLPathPart()}", null)
    }

    @Serializable
    private data class ReponseDemandes(val requests: List<DemandeOrganisation> = emptyList())

    @Serializable
    private data class CorpsDemande(val type: String, val name: String, val message: String? = null)

    @Serializable
    private data class ProfilSecurite(val role: String? = null, val user: CompteSecurite? = null, val session: SessionSecurite? = null)

    @Serializable
    private data class CompteSecurite(val role: String? = null, val totpEnabled: Boolean = false)

    @Serializable
    private data class SessionSecurite(val totpVerified: Boolean = false)

    @Serializable
    private data class CorpsMotDePasse(val password: String)

    @Serializable
    private data class CorpsCode(val code: String)

    @Serializable
    private data class ReponseTotp(val recoveryCodes: List<String> = emptyList())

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
    const val SITE_PAR_DEFAUT = "https://vetnutri.fr"

    fun conditions(site: String?, langue: String): String =
            racine(site) + if (langue == "fr") "/cgu.html" else "/terms.html"

    fun confidentialite(site: String?, langue: String): String =
            racine(site) + if (langue == "fr") "/confidentialite.html" else "/privacy.html"

    /** Téléchargement des applications (GitHub, App Store, Google Play), sans compte. */
    fun telechargement(site: String?): String = racine(site) + "/telecharger"

    /** Guide d'utilisation en PDF, copié de docs/guide_utilisateur par la tâche Gradle siteWeb. */
    fun guide(site: String?, langue: String): String =
            racine(site) + if (langue == "fr") "/guide-utilisateur.pdf" else "/user-guide.pdf"

    /** Adresse du site : celle du serveur configuré, sinon [SITE_PAR_DEFAUT]. */
    fun site(site: String?): String = racine(site)

    private fun racine(site: String?): String =
            site?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: SITE_PAR_DEFAUT
}
