package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.ConsultationRepository
import io.ktor.client.HttpClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Dépendances de la version web (pendant d'`AppContainer`, sans Room ni fichier) : client de
 * l'API, données de l'espace en mémoire et dépôts en ligne.
 *
 * @param adresseServeur origine du site : l'API est sur la même origine (`/api/v1`).
 * @param chargerInstantane lecture de l'instantané de la base partagée ; par défaut téléchargé en
 *   texte par le client (le navigateur fournit sa propre lecture, sans copie du texte entier).
 */
class ConteneurWeb(
        http: HttpClient,
        adresseServeur: String,
        chargerInstantane: (suspend (ClientApiEnLigne) -> SourceInstantane)? = null
) {
    val api = ClientApiEnLigne(http, adresseServeur)
    val magasin = MagasinEnLigne(api)

    private val verrouInstantane = Mutex()
    private var instantaneLu: SourceInstantane? = null
    private val lecture = chargerInstantane ?: { client -> InstantaneTexte(client.instantaneTexte()) }

    /** Instantané lu une fois par page (le navigateur le revalide par son ETag). */
    private suspend fun instantane(): SourceInstantane = verrouInstantane.withLock {
        instantaneLu ?: lecture(api).also { instantaneLu = it }
    }

    val aliments = FoodRepositoryEnLigne { instantane() }
    val animaux: AnimalRepository = AnimalRepositoryEnLigne(magasin, aliments)
    val consultations: ConsultationRepository = ConsultationRepositoryEnLigne(magasin)
}
