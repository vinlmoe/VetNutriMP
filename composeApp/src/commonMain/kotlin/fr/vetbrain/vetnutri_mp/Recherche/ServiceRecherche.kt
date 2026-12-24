package fr.vetbrain.vetnutri_mp.Recherche

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Recherche sur données anonymisées vue de l'application, pour l'espace ouvert (version web) ou
 * associé (application installée) : accord de l'espace (responsable) et opposition d'un client
 * pour son animal (« Exclure de la recherche »). Les deux sont tenus par le serveur, hors du
 * schéma Room et de la synchronisation. Conception : docs/RECHERCHE_DONNEES_ANONYMISEES.tex.
 */
/**
 * Version de la règle de confidentialité dont le texte est livré avec l'application
 * (`recherche.info`, `recherche.mention.texte`). C'est elle qu'on envoie avec l'accord : une
 * application ancienne face à un serveur dont la règle a changé reçoit 409 `policy_outdated` au
 * lieu d'enregistrer un accord pour un texte jamais affiché. À changer avec ces textes, en même
 * temps que `ResearchConsents::POLICY_VERSION` du serveur (vérifié par `RechercheTest`).
 */
const val VERSION_TEXTE_RECHERCHE = "2026-12"

interface ServiceRecherche {
    suspend fun accord(): AccordRecherche

    /** Donne ([accord] vrai, pour la version [versionRegle] affichée) ou retire l'accord de l'espace. */
    suspend fun definirAccord(accord: Boolean, versionRegle: String): AccordRecherche

    suspend fun exclusion(animalId: String): ExclusionRecherche

    suspend fun definirExclusion(animalId: String, exclu: Boolean): ExclusionRecherche
}

@Serializable
data class AccordRecherche(
        val workspaceId: String = "",
        /** Faux pour une école : jamais extraite. */
        val eligible: Boolean = true,
        /** Responsable de l'espace (titulaire pour un espace personnel). */
        val canDecide: Boolean = false,
        /** Accord en vigueur, donné pour la version actuelle de la règle. */
        val granted: Boolean = false,
        val policyVersion: String? = null,
        val currentPolicyVersion: String = "",
        /** Accord donné pour une version antérieure de la règle : à renouveler. */
        val outdated: Boolean = false,
        val decidedAt: String? = null,
        val decidedByMe: Boolean = false,
        val history: List<DecisionRecherche> = emptyList()
)

@Serializable
data class DecisionRecherche(
        val granted: Boolean,
        val policyVersion: String,
        val decidedAt: String? = null,
        val decidedByMe: Boolean = false
)

@Serializable
data class ExclusionRecherche(
        val animalId: String,
        val optedOut: Boolean = false,
        val decidedAt: String? = null,
        /** Faux pour le rôle lecture : l'opposition se lit mais ne se modifie pas. */
        val canChange: Boolean = true
)

/** [ServiceRecherche] par l'API (`/workspaces/{id}/research/…`), pour les deux clients (voir [AppelApi]). */
class ClientRecherche(private val api: AppelApi, private val espaceId: String) : ServiceRecherche {

    private val base get() = "/workspaces/${espaceId.encodeURLPathPart()}/research"

    private suspend fun <T> lire(methode: String, chemin: String, lecteur: KSerializer<T>, corps: String? = null): T {
        val texte = api.appelJson(methode, chemin, corps)
        return try {
            json.decodeFromString(lecteur, texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException(translate("sync.erreur.reponse"), e)
        }
    }

    override suspend fun accord(): AccordRecherche = lire("GET", "$base/consent", AccordRecherche.serializer())

    override suspend fun definirAccord(accord: Boolean, versionRegle: String): AccordRecherche =
            lire("PUT", "$base/consent", AccordRecherche.serializer(),
                    json.encodeToString(CorpsAccord.serializer(), CorpsAccord(accord, versionRegle)))

    override suspend fun exclusion(animalId: String): ExclusionRecherche =
            lire("GET", "$base/opt-outs/${animalId.encodeURLPathPart()}", ExclusionRecherche.serializer())

    override suspend fun definirExclusion(animalId: String, exclu: Boolean): ExclusionRecherche =
            lire(if (exclu) "PUT" else "DELETE", "$base/opt-outs/${animalId.encodeURLPathPart()}",
                    ExclusionRecherche.serializer(), if (exclu) "{}" else null)

    @Serializable
    private data class CorpsAccord(val granted: Boolean, val policyVersion: String)

    companion object {
        internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    }
}
