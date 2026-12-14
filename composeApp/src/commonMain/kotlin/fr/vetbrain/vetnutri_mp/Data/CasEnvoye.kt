package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Examens.CopieRemise
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json

private val jsonCas = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    // Comme les copies d'examen : un champ nul peut être absent
    explicitNulls = false
}

/**
 * Cas à envoyer pour avis ou correction : export JSON de l'animal ([exportJson]) réduit à la
 * consultation [consultationId] et à ses rations, propriétaire et identifiant externe retirés si
 * [anonymiser]. Lève [IllegalArgumentException] sans animal ou sans la consultation.
 */
fun preparerCasAEnvoyer(exportJson: String, consultationId: String, anonymiser: Boolean): String {
    val envelope = jsonCas.decodeFromString(ApiEnvelope.serializer(), exportJson)
    val animal = envelope.animals.singleOrNull() ?: throw IllegalArgumentException("Le cas doit contenir un seul animal.")
    val consultation = animal.consultations.firstOrNull { it.uuid == consultationId }
            ?: throw IllegalArgumentException("Consultation introuvable dans la fiche de l'animal.")
    // Un cas n'est pas une copie d'examen : les rattachements à un examen ne partent pas.
    val reduit = animal.copy(
            exam = false, examStudentId = null, examStudentNumber = null, examExerciseId = null,
            consultations = listOf(consultation)
    )
    // Anonymisation faite ici, sur l'objet : `anonymizeExportJson` rend le texte inchangé quand
    // elle ne sait pas le relire, ce qui enverrait le nom du propriétaire sans le dire.
    val envoye = if (anonymiser) reduit.copy(externalId = "anonyme", ownerName = "anonyme") else reduit
    return jsonCas.encodeToString(ApiEnvelope.serializer(), envelope.copy(animals = listOf(envoye)))
}

/** Ligne d'une ration d'un cas, pour l'affichage et l'accroche d'un commentaire. */
data class LigneCas(val id: String, val aliment: String, val quantite: Double)

data class RationCas(val id: String, val nom: String, val actuelle: Boolean, val lignes: List<LigneCas>)

data class ConsultationCas(
        val id: String,
        val date: LocalDate?,
        val objet: String,
        val observation: String,
        val poidsKg: Double?,
        val rations: List<RationCas>
)

/** Ce qu'un cas montre sans l'importer : animal, consultation, rations et leurs lignes. */
data class ResumeCas(val animal: String, val espece: String, val race: String, val consultations: List<ConsultationCas>)

/** Lit le contenu figé d'un cas ; null s'il n'est pas un export d'un seul animal. */
fun resumeCas(contenu: String?): ResumeCas? {
    contenu ?: return null
    val envelope = try {
        jsonCas.decodeFromString(ApiEnvelope.serializer(), contenu)
    } catch (e: kotlinx.serialization.SerializationException) {
        return null
    } catch (e: IllegalArgumentException) {
        return null
    }
    val animal = envelope.animals.singleOrNull() ?: return null
    val noms = envelope.foods.associate { it.uuid to it.name.orEmpty() }
    return ResumeCas(
            animal = animal.name,
            espece = animal.specieId,
            race = animal.breed,
            consultations = animal.consultations.map { c ->
                ConsultationCas(
                        id = c.uuid, date = c.date, objet = c.objective, observation = c.observation, poidsKg = c.weightKg,
                        rations = c.rations.sortedBy { it.number }.map { r ->
                            RationCas(
                                    id = r.uuid, nom = r.name, actuelle = r.isCurrent,
                                    lignes = r.items.map { l ->
                                        LigneCas(l.uuid, noms[l.foodId]?.takeIf { it.isNotBlank() } ?: l.foodId, l.quantity)
                                    }
                            )
                        }
                )
            }
    )
}

/**
 * Cas reçu prêt à être dupliqué dans la base du destinataire : mêmes garanties qu'une copie
 * d'examen ([preparerCopieRemise] : identifiants propres au cas, aucune fiche du destinataire
 * réécrite), sans rattachement à un examen. Le duplicata est une fiche ordinaire, modifiable.
 */
fun preparerCasRecu(casId: String, contenu: String, alimentsConnus: Set<String>, referencesConnues: Set<String>): CopieRemisePreparee {
    val prete = preparerCopieRemise(
            CopieRemise(id = casId, studentUserId = "", attempt = 1, copy = contenu), "", "", alimentsConnus, referencesConnues
    )
    val texte = prete.json ?: return prete
    val envelope = jsonCas.decodeFromString(ApiEnvelope.serializer(), texte)
    val animaux = envelope.animals.map {
        it.copy(exam = false, examStudentId = null, examStudentNumber = null, examExerciseId = null)
    }
    return prete.copy(json = jsonCas.encodeToString(ApiEnvelope.serializer(), envelope.copy(animals = animaux)))
}
