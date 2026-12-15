package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Cas.AncreCas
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
 * Cas à envoyer pour avis ou correction : export JSON de l'animal ([exportJson]) **entier** (toutes
 * ses consultations, rations et pesées : le destinataire ouvre la même fiche que l'auteur),
 * propriétaire et identifiant externe retirés si [anonymiser]. La date de l'export est neutralisée :
 * deux préparations de la même fiche donnent le même texte (un cas vivant n'est renvoyé que s'il a
 * changé). Lève [IllegalArgumentException] sans animal unique.
 */
fun preparerCasAEnvoyer(exportJson: String, anonymiser: Boolean): String {
    val envelope = jsonCas.decodeFromString(ApiEnvelope.serializer(), exportJson)
    val animal = envelope.animals.singleOrNull() ?: throw IllegalArgumentException("Le cas doit contenir un seul animal.")
    // Un cas n'est pas une copie d'examen : les rattachements à un examen ne partent pas.
    val entier = animal.copy(exam = false, examStudentId = null, examStudentNumber = null, examExerciseId = null)
    // Anonymisation faite ici, sur l'objet : `anonymizeExportJson` rend le texte inchangé quand
    // elle ne sait pas le relire, ce qui enverrait le nom du propriétaire sans le dire.
    val envoye = if (anonymiser) entier.copy(externalId = "anonyme", ownerName = "anonyme") else entier
    return jsonCas.encodeToString(ApiEnvelope.serializer(), envelope.copy(generatedAtEpochMs = 0, animals = listOf(envoye)))
}

/** Numéro des identifiants d'une fiche de lecture d'un cas (le duplicata garde le n° 1). */
private const val NUMERO_LECTURE = 0

private val idImporte = Regex("^" + PREFIXE_COPIE_EN_LIGNE + ".{36}-\\d+-(.+)$")

/**
 * Identifiant d'un élément tel qu'il est dans le cas : celui de la fiche de l'auteur. Une fiche
 * importée (lecture ou duplicata) porte des identifiants préfixés ([prefixeCopieRemise]) ; les
 * commentaires s'accrochent toujours à l'identifiant d'origine, le même pour tous les lecteurs.
 */
fun identifiantDansLeCas(id: String): String = idImporte.matchEntire(id)?.groupValues?.get(1) ?: id

/**
 * Élément d'un cas auquel un commentaire peut s'accrocher, lu dans son contenu : la consultation
 * (date, objet) et, pour une ration ou une de ses lignes, la ration et l'aliment. Identifiants de
 * la fiche de l'auteur.
 */
data class ElementCas(
        val consultationId: String,
        val date: LocalDate?,
        val objet: String,
        val rationId: String? = null,
        val ration: String? = null,
        val aliment: String? = null
)

/**
 * Éléments d'un cas par accroche (type, identifiant) : nomme un commentaire dont l'élément n'est
 * pas à l'écran et dit quelle consultation et quelle ration afficher pour le voir. Vide si le
 * contenu ne se lit pas.
 */
fun elementsDuCas(contenu: String?): Map<Pair<String, String>, ElementCas> {
    contenu ?: return emptyMap()
    val envelope = try {
        jsonCas.decodeFromString(ApiEnvelope.serializer(), contenu)
    } catch (e: kotlinx.serialization.SerializationException) {
        return emptyMap()
    } catch (e: IllegalArgumentException) {
        return emptyMap()
    }
    val noms = envelope.foods.associate { it.uuid to it.name.orEmpty() }
    val elements = mutableMapOf<Pair<String, String>, ElementCas>()
    envelope.animals.forEach { animal ->
        animal.consultations.forEach { c ->
            val consultation = ElementCas(c.uuid, c.date, c.objective)
            elements[AncreCas.CONSULTATION to c.uuid] = consultation
            c.rations.forEach { r ->
                val ration = consultation.copy(rationId = r.uuid, ration = r.name)
                elements[AncreCas.RATION to r.uuid] = ration
                r.items.forEach { l -> elements[AncreCas.LIGNE to l.uuid] = ration.copy(aliment = noms[l.foodId].orEmpty()) }
            }
        }
    }
    return elements
}

/**
 * Cas reçu prêt à être importé dans la base du destinataire : mêmes garanties qu'une copie
 * d'examen ([preparerCopieRemise] : identifiants propres au cas, aucune fiche du destinataire
 * réécrite), sans rattachement à un examen. [lecture] faux : duplicata, fiche ordinaire et
 * modifiable. [lecture] vrai : fiche de lecture, ouverte en lecture seule dans la fiche animal
 * puis retirée ; ses identifiants diffèrent de ceux du duplicata, qu'elle ne remplace jamais.
 */
fun preparerCasRecu(
        casId: String,
        contenu: String,
        alimentsConnus: Set<String>,
        referencesConnues: Set<String>,
        lecture: Boolean = false
): CopieRemisePreparee {
    val prete = preparerCopieRemise(
            CopieRemise(id = casId, studentUserId = "", attempt = if (lecture) NUMERO_LECTURE else 1, copy = contenu),
            "", "", alimentsConnus, referencesConnues
    )
    val texte = prete.json ?: return prete
    val envelope = jsonCas.decodeFromString(ApiEnvelope.serializer(), texte)
    val animaux = envelope.animals.map {
        it.copy(exam = false, examStudentId = null, examStudentNumber = null, examExerciseId = null)
    }
    return prete.copy(json = jsonCas.encodeToString(ApiEnvelope.serializer(), envelope.copy(animals = animaux)))
}
