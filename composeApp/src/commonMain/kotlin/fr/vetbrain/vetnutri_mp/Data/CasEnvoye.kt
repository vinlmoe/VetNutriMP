package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Cas.AncreCas
import fr.vetbrain.vetnutri_mp.Examens.CopieRemise
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation

private val jsonCas = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    // Comme les copies d'examen : un champ nul peut être absent
    explicitNulls = false
}

/**
 * Cas à envoyer pour avis ou correction : export JSON de l'animal ([exportJson]) **entier** (toutes
 * ses consultations, rations et pesées : le destinataire ouvre la même fiche que l'auteur),
 * anonymisé si [anonymiser] ([anonymiserAnimal]). La date de l'export est neutralisée :
 * deux préparations de la même fiche donnent le même texte (un cas vivant n'est renvoyé que s'il a
 * changé). Lève [IllegalArgumentException] sans animal unique.
 */
fun preparerCasAEnvoyer(
        exportJson: String,
        anonymiser: Boolean,
        /** Qui a créé et modifié chaque consultation (fiche de l'auteur), lu par le destinataire ([auteursDuCas]). */
        auteurs: Map<String, fr.vetbrain.vetnutri_mp.Compte.AuteursConsultation> = emptyMap()
): String {
    val envelope = jsonCas.decodeFromString(ApiEnvelope.serializer(), exportJson)
    val animal = envelope.animals.singleOrNull() ?: throw IllegalArgumentException("Le cas doit contenir un seul animal.")
    // Un cas n'est pas une copie d'examen : les rattachements à un examen ne partent pas.
    val entier = animal.copy(exam = false, examStudentId = null, examStudentNumber = null, examExerciseId = null)
    // Anonymisation faite ici, sur l'objet : `anonymizeExportJson` rend le texte inchangé quand
    // elle ne sait pas le relire, ce qui enverrait le nom du propriétaire sans le dire.
    val envoye = if (anonymiser) anonymiserAnimal(entier) else entier
    val texte = jsonCas.encodeToString(ApiEnvelope.serializer(), envelope.copy(generatedAtEpochMs = 0, animals = listOf(envoye)))
    // Auteurs des consultations du cas seulement, rangés (un contenu inchangé reste identique) ;
    // clé hors de l'export : l'import l'ignore, un client plus ancien aussi
    val consultations = envoye.consultations.map { it.uuid }.toSet()
    val retenus = auteurs.filterKeys { it in consultations }.entries.sortedBy { it.key }.map { it.value }
            .map { it.copy(createdBy = it.createdBy?.copy(userId = ""), updatedBy = it.updatedBy?.copy(userId = "")) }
    if (retenus.isEmpty()) return texte
    val objet = jsonCas.parseToJsonElement(texte).jsonObject
    return JsonObject(objet + (CLE_AUTEURS_CAS to jsonCas.encodeToJsonElement(
            kotlinx.serialization.builtins.ListSerializer(fr.vetbrain.vetnutri_mp.Compte.AuteursConsultation.serializer()), retenus
    ))).toString()
}

/** Clé du contenu d'un cas qui porte les auteurs des consultations. */
private const val CLE_AUTEURS_CAS = "caseAuthors"

/**
 * Auteurs des consultations d'un cas (identifiants de la fiche de l'auteur, voir [identifiantDansLeCas]) :
 * le destinataire voit qui a fait chaque consultation. Vide pour un cas envoyé sans eux.
 */
fun auteursDuCas(contenu: String?): Map<String, fr.vetbrain.vetnutri_mp.Compte.AuteursConsultation> {
    if (contenu.isNullOrBlank()) return emptyMap()
    return try {
        val liste = jsonCas.parseToJsonElement(contenu).jsonObject[CLE_AUTEURS_CAS] ?: return emptyMap()
        jsonCas.decodeFromJsonElement(
                kotlinx.serialization.builtins.ListSerializer(fr.vetbrain.vetnutri_mp.Compte.AuteursConsultation.serializer()), liste
        ).associateBy { it.consultationId }
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        AppLog.d("Cas", "auteurs du cas illisibles : ${e.message}")
        emptyMap()
    }
}

/**
 * Numéro des identifiants d'une fiche importée d'un cas : pair pour une fiche de lecture, impair pour
 * un duplicata, et propre à chaque lecteur ([lecteur] : compte et espace). Les identifiants sont
 * uniques sur tout le serveur : deux destinataires du même cas (ou un même compte dans deux
 * espaces) qui prendraient le même numéro se verraient refuser l'import (« identifiant pas
 * disponible »). Sans lecteur connu (anciennes fiches, application sans compte) : 0 et 1.
 */
fun numeroDansLeCas(lecture: Boolean, lecteur: String?): Int {
    val base = lecteur?.takeIf { it.isNotBlank() }?.let { numeroDuLecteur(it) } ?: 0
    return 2 * base + if (lecture) 0 else 1
}

/** Empreinte stable (FNV-1a, la même sur toutes les plateformes) du lecteur : 1 à 100 000 000. */
private fun numeroDuLecteur(lecteur: String): Int {
    var h = 0x811c9dc5.toInt()
    lecteur.encodeToByteArray().forEach { o ->
        h = h xor (o.toInt() and 0xff)
        h *= 0x01000193
    }
    return ((h.toLong() and 0xffffffffL) % 100_000_000L).toInt() + 1
}

/** Numéro d'une fiche importée d'un cas (null pour une autre fiche). */
fun numeroDeLaFicheDeCas(animalId: String?): Int? {
    val id = animalId ?: return null
    remiseDeLAnimal(id) ?: return null
    val debut = PREFIXE_COPIE_EN_LIGNE.length + 36 + 1
    val fin = id.indexOf('-', debut)
    if (fin <= debut) return null
    return id.substring(debut, fin).toIntOrNull()
}

/**
 * Fiches de lecture ([animalIds]) des cas [casIds] encore dans la base, importées par [lecteur] :
 * une lecture ne garde rien, elles se retirent. Jamais un duplicata, une copie d'examen (son numéro de
 * remise n'est pas un cas connu) ni la fiche de lecture d'un collègue du même espace (autre numéro).
 */
fun fichesDeLectureRestees(animalIds: Collection<String>, casIds: Set<String>, lecteur: String?): List<String> {
    val miens = setOf(numeroDansLeCas(true, lecteur), numeroDansLeCas(true, null))
    return animalIds.filter { id -> remiseDeLAnimal(id) in casIds && numeroDeLaFicheDeCas(id) in miens }
}

/** Vrai pour la fiche de lecture d'un cas reçu, retirée quand on la quitte. */
fun estFicheDeLecture(animalId: String?): Boolean = numeroDeLaFicheDeCas(animalId)?.let { it % 2 == 0 } == true

/** Vrai pour le duplicata d'un cas reçu (numéro impair), faux pour une fiche de lecture. */
fun estDuplicataDeCas(animalId: String?): Boolean = numeroDeLaFicheDeCas(animalId)?.let { it % 2 == 1 } == true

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
        lecture: Boolean = false,
        /** Titre du cas : nom du duplicata d'un animal anonymisé (sinon tous s'appelleraient « Animal anonyme »). */
        titreDuCas: String? = null,
        /** Compte et espace qui importent la fiche ([numeroDansLeCas]). */
        lecteur: String? = null
): CopieRemisePreparee {
    val prete = preparerCopieRemise(
            CopieRemise(id = casId, studentUserId = "", attempt = numeroDansLeCas(lecture, lecteur), copy = contenu),
            "", "", alimentsConnus, referencesConnues
    )
    val texte = prete.json ?: return prete
    val envelope = jsonCas.decodeFromString(ApiEnvelope.serializer(), texte)
    val animaux = envelope.animals.map {
        val nom = titreDuCas?.trim()?.takeIf { t -> !lecture && t.isNotEmpty() && it.name == NOM_ANIMAL_ANONYME } ?: it.name
        it.copy(name = nom, exam = false, examStudentId = null, examStudentNumber = null, examExerciseId = null)
    }
    return prete.copy(json = jsonCas.encodeToString(ApiEnvelope.serializer(), envelope.copy(animals = animaux)))
}

/** Nom donné à l'animal d'un cas anonymisé. */
const val NOM_ANIMAL_ANONYME = "Animal anonyme"

/**
 * Animal d'un cas anonymisé : nom de l'animal, propriétaire et identifiant externe retirés, jour de
 * naissance ramené au premier du mois (l'âge au mois près reste juste, utile en croissance), et ces
 * noms effacés de **tous** les textes de la fiche (résumé, consultations, anamnèse, prescription,
 * rations, pesées…), parcourus dans le JSON : un champ texte ajouté plus tard est couvert sans y
 * penser. Seuls les identifiants, dates et codes ([cleNonTexte]) ne sont pas lus. Le reste des
 * textes part tel qu'il est écrit : le dialogue d'envoi le dit.
 */
fun anonymiserAnimal(animal: AnimalApi): AnimalApi {
    val noms = listOf(animal.name, animal.ownerName, animal.externalId.orEmpty())
    val base = animal.copy(
            name = NOM_ANIMAL_ANONYME,
            ownerName = "anonyme",
            externalId = "anonyme",
            birthdate = animal.birthdate?.let { LocalDate(it.year, it.month, 1) }
    )
    val arbre = jsonCas.encodeToJsonElement(AnimalApi.serializer(), base)
    return jsonCas.decodeFromJsonElement(AnimalApi.serializer(), effacerNomsJson(arbre, noms, null))
}

/**
 * Clé d'un champ qui n'est pas un texte libre : identifiant, date, code. Le nom, le propriétaire et
 * l'identifiant externe ne sont écartés qu'à la racine de l'animal ([racine] : ils viennent d'y
 * être remplacés) : ailleurs, « name » est le nom d'une ration ou d'un groupe, où le nom du
 * propriétaire se retrouve souvent (« Ration Rex – Mme Dupont »).
 */
private fun cleNonTexte(cle: String, racine: Boolean): Boolean =
        cle == "uuid" || (racine && (cle == "name" || cle == "ownerName" || cle == "externalId")) ||
                cle.endsWith("Id") || cle.endsWith("Ids") || cle.endsWith("date", ignoreCase = true) || cle.endsWith("At")

private fun effacerNomsJson(e: JsonElement, noms: List<String>, cle: String?, racine: Boolean = true): JsonElement = when (e) {
    is JsonObject -> JsonObject(e.mapValues { (k, v) ->
        if (v is JsonPrimitive) effacerNomsJson(v, noms, k, racine) else effacerNomsJson(v, noms, k, false)
    })
    is JsonArray -> JsonArray(e.map { effacerNomsJson(it, noms, cle, racine) })
    is JsonPrimitive -> if (e.isString && (cle == null || !cleNonTexte(cle, racine))) JsonPrimitive(effacerNoms(e.content, noms)) else e
    else -> e
}

/** Civilités et formes de société laissées dans les textes (pas des noms). */
private val CIVILITES = setOf("mme", "mlle", "mr", "mrs", "dr", "madame", "monsieur", "mademoiselle", "docteur", "earl", "gaec", "scea")

/**
 * [texte] sans les [noms] donnés ni leurs mots de trois lettres ou plus (« Dupont » pour « Jean
 * Dupont »), en mots entiers, sans tenir compte de la casse : remplacés par « […] ».
 */
fun effacerNoms(texte: String, noms: List<String>): String {
    val mots = noms.flatMap { n -> listOf(n.trim()) + n.split(Regex("[\\s,;/'’-]+")) }
            .map { it.trim() }.filter { it.length >= 3 && it.lowercase().trimEnd('.') !in CIVILITES }.distinct().sortedByDescending { it.length }
    if (texte.isEmpty() || mots.isEmpty()) return texte
    val motif = Regex("(?<![\\p{L}\\p{N}])(" + mots.joinToString("|") { Regex.escape(it) } + ")(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
    return motif.replace(texte, "[…]")
}
