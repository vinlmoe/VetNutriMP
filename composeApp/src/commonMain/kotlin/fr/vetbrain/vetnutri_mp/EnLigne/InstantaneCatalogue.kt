package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Instantané de la base partagée (`GET /api/v1/catalog/snapshot`), lu table par table.
 *
 * Le format écrit une ligne de table par ligne de texte, sous l'en-tête `"TABLE": [` (voir
 * `server/README.md`, « Instantané ») : on ne décode que les tables demandées, sans charger les
 * 50 Mo de JSON en objets.
 */
interface SourceInstantane {
    /** Lignes de [table] (vide si la table est absente). */
    suspend fun lignes(table: String): List<JsonObject>

    /** Lignes de [table] dont le texte contient [motif] (par exemple `"refAliment":"<uuid>"`). */
    suspend fun lignesContenant(table: String, motif: String): List<JsonObject>
}

/** Découpage du texte de l'instantané (commun au navigateur et aux tests). */
object DecoupageInstantane {
    private val json = Json { ignoreUnknownKeys = true }

    /** Bornes [début, fin[ du texte des lignes de [table] dans [texte], ou null. */
    fun bornes(texte: String, table: String): Pair<Int, Int>? {
        val entete = "\"$table\": ["
        var debut = texte.indexOf("\n$entete")
        if (debut < 0) return null
        debut += entete.length + 1
        if (texte.startsWith("]", debut)) return debut to debut
        val fin = texte.indexOf("\n]", debut)
        return if (fin < 0) null else debut to fin
    }

    /** Décode des lignes de texte (`{…},`) en objets JSON ; une ligne illisible est ignorée. */
    fun decoder(lignes: Sequence<String>): List<JsonObject> = lignes.mapNotNull { brute ->
        val ligne = brute.trim().removeSuffix(",")
        if (!ligne.startsWith("{")) return@mapNotNull null
        try {
            json.parseToJsonElement(ligne).jsonObject.let { JsonObject(it - "_server") }
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.d("DecoupageInstantane", "Ligne illisible : ${e.message}")
            null
        }
    }.toList()
}

/** Instantané déjà lu en texte (tests, ou téléchargé par [ClientApiEnLigne.instantaneTexte]). */
class InstantaneTexte(private val texte: String) : SourceInstantane {
    override suspend fun lignes(table: String): List<JsonObject> {
        val (debut, fin) = DecoupageInstantane.bornes(texte, table) ?: return emptyList()
        return DecoupageInstantane.decoder(texte.substring(debut, fin).lineSequence())
    }

    override suspend fun lignesContenant(table: String, motif: String): List<JsonObject> {
        val (debut, fin) = DecoupageInstantane.bornes(texte, table) ?: return emptyList()
        return DecoupageInstantane.decoder(texte.substring(debut, fin).lineSequence().filter { motif in it })
    }
}
