package fr.vetbrain.vetnutri_mp.Compte

import fr.vetbrain.vetnutri_mp.Examens.AppelApi
import fr.vetbrain.vetnutri_mp.Export.CliniqueInfo
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Coordonnées d'un espace (clinique, école, espace personnel), montrées en tête des comptes rendus
 * et des ordonnances à la place de celles des préférences : elles changent avec l'espace ouvert et
 * sont communes à ses membres. Gardées par le serveur (`workspaces.coordonnees`, chiffrées),
 * modifiées par un responsable.
 */
data class CoordonneesEspace(
        val adresse: String = "",
        val codePostal: String = "",
        val ville: String = "",
        val telephone: String = "",
        val email: String = ""
) {
    val vides: Boolean get() = listOf(adresse, codePostal, ville, telephone, email).all { it.isBlank() }

    companion object {
        val CLES = listOf("adresse", "codePostal", "ville", "telephone", "email")

        /** Lues dans l'objet libre du serveur (autres clés ignorées). */
        fun depuis(objet: JsonObject?): CoordonneesEspace {
            fun champ(cle: String) = (objet?.get(cle) as? JsonPrimitive)?.contentOrNull.orEmpty()
            return CoordonneesEspace(champ("adresse"), champ("codePostal"), champ("ville"), champ("telephone"), champ("email"))
        }
    }

    /** Objet à envoyer : les clés connues remplacées, les autres gardées telles quelles. */
    fun dans(objet: JsonObject?): JsonObject = buildJsonObject {
        objet?.forEach { (cle, valeur) -> if (cle !in CLES) put(cle, valeur) }
        put("adresse", adresse.trim()); put("codePostal", codePostal.trim()); put("ville", ville.trim())
        put("telephone", telephone.trim()); put("email", email.trim())
    }
}

/** Logo d'un espace : PNG ou JPEG en base64 (300 Ko au plus, vérifié par le serveur). */
@Serializable
data class LogoEspace(val mime: String = "", val data: String = "", val updatedAt: String? = null) {
    fun dataUri(): String? = if (mime in setOf("image/png", "image/jpeg") && data.isNotBlank()) "data:$mime;base64,$data" else null
}

data class IdentiteEspace(val nom: String, val coordonnees: CoordonneesEspace, val logo: LogoEspace?, val brut: JsonObject? = null) {
    /** En-tête des documents ; null s'il n'y a rien à montrer (ni coordonnées ni logo). */
    fun pourDocuments(): CliniqueInfo? {
        val logo = logo?.dataUri()
        if (coordonnees.vides && logo == null) return null
        return CliniqueInfo(nom, coordonnees.adresse, coordonnees.codePostal, coordonnees.ville, coordonnees.telephone, coordonnees.email, logo)
    }
}

interface ServiceIdentiteEspace {
    suspend fun identite(espaceId: String): IdentiteEspace
    suspend fun modifierCoordonnees(espaceId: String, coordonnees: CoordonneesEspace, brut: JsonObject?): IdentiteEspace
    suspend fun poserLogo(espaceId: String, base64: String): LogoEspace
    suspend fun retirerLogo(espaceId: String)
}

/** [ServiceIdentiteEspace] sur l'API du serveur (`/workspaces/{id}` et `/workspaces/{id}/logo`). */
class ClientIdentiteEspace(private val api: AppelApi) : ServiceIdentiteEspace {
    private val json = Json { ignoreUnknownKeys = true }

    private fun s(valeur: String) = valeur.encodeURLPathPart()

    private suspend fun objet(methode: String, chemin: String, corps: String? = null): JsonObject = try {
        json.parseToJsonElement(api.appelJson(methode, chemin, corps)).jsonObject
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        if (e is fr.vetbrain.vetnutri_mp.Sync.ApiException) throw e
        throw SyncException(translate("sync.erreur.reponse"), e)
    }

    private fun lireEspace(o: JsonObject, logo: LogoEspace?): IdentiteEspace {
        val brut = o["coordonnees"] as? JsonObject
        return IdentiteEspace(o["name"]?.jsonPrimitive?.contentOrNull.orEmpty(), CoordonneesEspace.depuis(brut), logo, brut)
    }

    private suspend fun logo(espaceId: String): LogoEspace? = try {
        (objet("GET", "/workspaces/${s(espaceId)}/logo")["logo"] as? JsonObject)?.let { json.decodeFromJsonElement(LogoEspace.serializer(), it) }
    } catch (e: fr.vetbrain.vetnutri_mp.Sync.ApiException) {
        // Serveur sans logo d'espace
        if (e.status == 404) null else throw e
    }

    override suspend fun identite(espaceId: String): IdentiteEspace =
            lireEspace(objet("GET", "/workspaces/${s(espaceId)}"), logo(espaceId))

    override suspend fun modifierCoordonnees(espaceId: String, coordonnees: CoordonneesEspace, brut: JsonObject?): IdentiteEspace {
        val corps = buildJsonObject { put("coordonnees", coordonnees.dans(brut)) }.toString()
        return lireEspace(objet("PATCH", "/workspaces/${s(espaceId)}", corps), logo(espaceId))
    }

    override suspend fun poserLogo(espaceId: String, base64: String): LogoEspace {
        val corps = buildJsonObject { put("data", base64) }.toString()
        return json.decodeFromJsonElement(LogoEspace.serializer(), objet("PUT", "/workspaces/${s(espaceId)}/logo", corps)["logo"]!!.jsonObject)
    }

    override suspend fun retirerLogo(espaceId: String) {
        api.appelJson("DELETE", "/workspaces/${s(espaceId)}/logo", null)
    }
}
