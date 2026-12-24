package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.ApiException
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Nature d'une annonce ; libellé `annonce.nature.<nature>` (serveur : `Admin/SiteNotices::KINDS`). */
object NatureAnnonce {
    const val INFO = "info"
    const val MAINTENANCE = "maintenance"
    val TOUTES = listOf(INFO, MAINTENANCE)
}

/** Annonce du site : texte brut écrit par un administrateur, montré en bandeau pendant sa période. */
@Serializable
data class AnnonceSite(
        val id: String,
        val kind: String = NatureAnnonce.INFO,
        val fr: String = "",
        val en: String? = null,
        val zh: String? = null,
        val startsAt: String? = null,
        val endsAt: String? = null
) {
    /** Texte dans la [langue] de l'interface ; sans traduction, l'anglais puis le français. */
    fun texte(langue: String): String = when (langue) {
        "fr" -> fr
        "zh" -> zh ?: en ?: fr
        else -> en ?: fr
    }
}

@Serializable
internal data class ReponseAnnonces(val notices: List<AnnonceSite> = emptyList())

/** Annonces en cours ; route publique, lisible avant la connexion. */
interface ServiceAnnonces {
    suspend fun enCours(): List<AnnonceSite>
}

class ClientAnnonces(private val api: AppelApi) : ServiceAnnonces {
    override suspend fun enCours(): List<AnnonceSite> = try {
        json.decodeFromString(ReponseAnnonces.serializer(), api.appelJson("GET", "/notices", null)).notices
    } catch (e: ApiException) {
        // Serveur d'une version antérieure, sans annonces.
        if (e.status != 404) throw e
        emptyList()
    } catch (e: SyncException) {
        throw e
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        throw SyncException(translate("sync.erreur.reponse"), e)
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
