package fr.vetbrain.vetnutri_mp.Data

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

private val jsonIdentifiants = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

/** Plus court que tout identifiant généré : « 2 » ou « 0 » se retrouvent dans d'autres champs. */
private const val LONGUEUR_MINIMALE = 8

/** Vrai si [texte] est un export de l'application ([ApiEnvelope]), et non l'ancien fichier d'animaux. */
fun estExportDeLApplication(texte: String): Boolean {
    val racine = try {
        jsonIdentifiants.parseToJsonElement(texte) as? JsonObject
    } catch (e: SerializationException) {
        null
    }
    return racine != null && racine["animals"] is JsonArray && "generatedAtEpochMs" in racine
}

/**
 * Le même contenu, où chaque fiche qui n'est pas dans la base ([connues]) reçoit, avec toutes ses
 * lignes (pesées, consultations, rations, coefficients…), l'identifiant « [prefixe] + ancien ».
 *
 * Sur le site, un identifiant appartient à l'espace qui l'a créé : le fichier exporté d'un autre
 * compte ou d'un autre espace ne s'importe que sous de nouveaux identifiants. Le préfixe est propre
 * à l'espace d'arrivée : réimporter le fichier met la même fiche à jour, sans doublon. Les renvois
 * (aliment d'une ration, référentiel d'une consultation, rations choisies pour l'ordonnance…)
 * suivent, où qu'ils soient dans le fichier.
 */
fun ApiEnvelope.sousNouveauxIdentifiants(prefixe: String, connues: Set<String>): ApiEnvelope {
    val racine = jsonIdentifiants.encodeToJsonElement(ApiEnvelope.serializer(), this).jsonObject
    val nouveaux = HashMap<String, String>()
    fun relever(e: JsonElement) {
        when (e) {
            is JsonObject -> e.forEach { (cle, valeur) ->
                if (cle == "uuid" && valeur is JsonPrimitive && valeur.isString && valeur.content.length >= LONGUEUR_MINIMALE) {
                    nouveaux[valeur.content] = prefixe + valeur.content
                } else relever(valeur)
            }
            is JsonArray -> e.forEach(::relever)
            else -> Unit
        }
    }
    for (fiches in racine.values) {
        if (fiches !is JsonArray) continue
        for (fiche in fiches) {
            val id = ((fiche as? JsonObject)?.get("uuid") as? JsonPrimitive)?.content
            if (id != null && id !in connues) relever(fiche)
        }
    }
    connues.forEach(nouveaux::remove)
    if (nouveaux.isEmpty()) return this
    fun remplacer(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { remplacer(it.value) })
        is JsonArray -> JsonArray(e.map(::remplacer))
        is JsonPrimitive -> if (e.isString) nouveaux[e.content]?.let { JsonPrimitive(it) } ?: e else e
    }
    return jsonIdentifiants.decodeFromJsonElement(ApiEnvelope.serializer(), remplacer(racine))
}
