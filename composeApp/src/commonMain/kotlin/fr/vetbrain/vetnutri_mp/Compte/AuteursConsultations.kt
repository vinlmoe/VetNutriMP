package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Compte qui a écrit une ligne ; [displayName] null si le compte n'existe plus. */
@Serializable
data class AuteurLigne(val userId: String = "", val displayName: String? = null)

/** Qui a créé et modifié en dernier une consultation (enregistré par le serveur à chaque écriture). */
@Serializable
data class AuteursConsultation(
        val consultationId: String = "",
        val createdBy: AuteurLigne? = null,
        val createdAt: String? = null,
        val updatedBy: AuteurLigne? = null,
        val updatedAt: String? = null
)

/** Traçabilité des consultations d'un espace (compte connecté, espace ouvert ou associé). */
interface ServiceAuteurs {
    /** Auteurs des consultations de l'animal, par identifiant de consultation. */
    suspend fun auteursConsultations(animalId: String): Map<String, AuteursConsultation>
}

class ClientAuteurs(private val api: AppelApi, private val espaceId: String) : ServiceAuteurs {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Reponse(val consultations: List<AuteursConsultation> = emptyList())

    override suspend fun auteursConsultations(animalId: String): Map<String, AuteursConsultation> {
        val texte = api.appelJson(
                "GET", "/workspaces/${espaceId.encodeURLPathPart()}/consultations/authors?animalId=${animalId.encodeURLParameter()}", null
        )
        return try {
            json.decodeFromString(Reponse.serializer(), texte).consultations.associateBy { it.consultationId }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            throw SyncException(translate("sync.erreur.reponse"), e)
        }
    }
}
