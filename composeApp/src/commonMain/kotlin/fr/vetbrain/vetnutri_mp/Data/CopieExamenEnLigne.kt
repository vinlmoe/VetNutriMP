package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Examens.CopieRemise
import fr.vetbrain.vetnutri_mp.Examens.DetailNotePubliee
import fr.vetbrain.vetnutri_mp.Examens.NoteAEnvoyer

/*
 * Outils purs de la notation d'examen en ligne (docs/NOTATION_EXAMEN_EN_LIGNE.tex) :
 *  - côté étudiant, la copie figée à rendre (export JSON de l'animal réduit à la consultation
 *    choisie, rattachée à l'examen) ;
 *  - côté enseignant, la copie remise prête à importer dans la notation (identifiants propres à
 *    la remise, fiches déjà connues retirées) et les notes à publier.
 */

private val jsonCopiesEnLigne = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

/** Préfixe des identifiants des lignes importées d'une copie remise en ligne. */
const val PREFIXE_COPIE_EN_LIGNE = "copie-"

private const val LONGUEUR_ID_REMISE = 36
private val idSimple = Regex("^[A-Za-z0-9_-]{1,64}$")

/**
 * Préfixe des identifiants d'une remise : « copie-<remise>-<n° de remise>- ». Une nouvelle remise
 * de l'étudiant donne d'autres identifiants (l'ancienne copie importée est retirée, jamais
 * réécrite) ; deux remises différentes ne peuvent pas se rencontrer.
 */
fun prefixeCopieRemise(submissionId: String, attempt: Int): String = "$PREFIXE_COPIE_EN_LIGNE$submissionId-$attempt-"

/** Remise d'où vient un animal importé d'une copie en ligne (null pour un autre animal). */
fun remiseDeLAnimal(animalId: String?): String? {
    val id = animalId ?: return null
    val fin = PREFIXE_COPIE_EN_LIGNE.length + LONGUEUR_ID_REMISE
    if (!id.startsWith(PREFIXE_COPIE_EN_LIGNE) || id.length <= fin || id[fin] != '-') return null
    return id.substring(PREFIXE_COPIE_EN_LIGNE.length, fin)
}

/**
 * Copie à rendre : export JSON de l'animal ([exportJson], comme l'export d'un animal), réduit à
 * la consultation [consultationId] (et à ses rations) et rattachée à l'examen (identifiants
 * d'examen et d'exercice, numéro d'étudiant). Lève [IllegalArgumentException] sans animal ou
 * sans la consultation.
 */
fun preparerCopieARendre(
        exportJson: String,
        consultationId: String,
        examCode: String,
        exerciseCode: String,
        numeroEtudiant: String?
): String {
    val envelope = jsonCopiesEnLigne.decodeFromString(ApiEnvelope.serializer(), exportJson)
    val animal = envelope.animals.singleOrNull() ?: throw IllegalArgumentException("La copie doit contenir un seul animal.")
    val consultation = animal.consultations.firstOrNull { it.uuid == consultationId }
            ?: throw IllegalArgumentException("Consultation introuvable dans la fiche de l'animal.")
    val rendu = animal.copy(
            exam = true,
            examStudentNumber = examCode.trim(),
            examExerciseId = exerciseCode.trim(),
            examStudentId = numeroEtudiant?.trim()?.takeIf { it.isNotEmpty() } ?: animal.examStudentId,
            consultations = listOf(consultation)
    )
    return jsonCopiesEnLigne.encodeToString(ApiEnvelope.serializer(), envelope.copy(animals = listOf(rendu)))
}

/** Copie remise prête à importer : JSON, identifiant de l'animal importé, ou erreur de lecture. */
data class CopieRemisePreparee(val json: String? = null, val animalId: String? = null, val erreur: String? = null)

/**
 * Identifiant affiché de l'étudiant d'une copie remise : son numéro, sinon son nom, sinon son
 * courriel, sinon l'identifiant de la remise.
 */
fun identifiantEtudiant(copie: CopieRemise): String =
        copie.studentNumber?.trim()?.takeIf { it.isNotEmpty() }
                ?: copie.displayName?.trim()?.takeIf { it.isNotEmpty() }
                ?: copie.email?.trim()?.takeIf { it.isNotEmpty() }
                ?: copie.id

/**
 * Prépare une copie remise pour l'import dans la base de l'enseignant (espace de l'école) :
 *  - animal, pesées, consultation, rations et lignes reçoivent des identifiants propres à la
 *    remise ([prefixeCopieRemise]) : les identifiants de l'espace de l'étudiant ne sont jamais
 *    réutilisés (ils y sont déjà pris) et deux copies ne s'écrasent pas ;
 *  - aliments et référentiels déjà connus de l'enseignant ([alimentsConnus], [referencesConnues] :
 *    base partagée, école) sont retirés de la copie (cités, pas réécrits) ; un aliment inconnu
 *    (aliment personnel de l'étudiant) est importé sous un identifiant propre à la remise ;
 *  - mots-clés de consultation retirés (propres à l'espace de l'étudiant, inutiles à la notation) ;
 *  - animal rattaché à l'examen : [examCode], [exerciseCode], numéro ou nom de l'étudiant.
 */
fun preparerCopieRemise(
        copie: CopieRemise,
        examCode: String,
        exerciseCode: String,
        alimentsConnus: Set<String>,
        referencesConnues: Set<String>
): CopieRemisePreparee {
    val texte = copie.copy ?: return CopieRemisePreparee(erreur = "copie absente")
    val envelope = try {
        jsonCopiesEnLigne.decodeFromString(ApiEnvelope.serializer(), texte)
    } catch (e: kotlinx.serialization.SerializationException) {
        return CopieRemisePreparee(erreur = e.message ?: "JSON invalide")
    } catch (e: IllegalArgumentException) {
        return CopieRemisePreparee(erreur = e.message ?: "JSON invalide")
    }
    val animal = envelope.animals.singleOrNull() ?: return CopieRemisePreparee(erreur = "la copie doit contenir un seul animal")
    val prefixe = prefixeCopieRemise(copie.id, copie.attempt)
    val ids = mutableMapOf<String, String>()
    fun id(original: String): String = ids.getOrPut(original) {
        prefixe + if (idSimple.matches(original)) original else "n${ids.size}"
    }
    val aliments = envelope.foods.filter { it.uuid !in alimentsConnus }
    val alimentsRenommes = aliments.associate { it.uuid to id(it.uuid) }
    fun aliment(original: String) = alimentsRenommes[original] ?: original

    val consultations = animal.consultations.map { c ->
        val rations = c.rations.map { r ->
            r.copy(
                    uuid = id(r.uuid),
                    consultationId = id(c.uuid),
                    parentRationId = r.parentRationId?.let { id(it) },
                    items = r.items.map { item -> item.copy(uuid = id(item.uuid), foodId = aliment(item.foodId)) }
            )
        }
        c.copy(
                uuid = id(c.uuid),
                keywords = emptyList(),
                rations = rations,
                prescriptionSelectedRationIds = c.prescriptionSelectedRationIds.map { id(it) },
                weightForecastSelection = c.weightForecastSelection?.let { s ->
                    s.copy(actuelles = s.actuelles.map { id(it) }, proposees = s.proposees.map { id(it) })
                }
        )
    }
    val animalImporte = animal.copy(
            uuid = id(animal.uuid),
            exam = true,
            examStudentNumber = examCode.trim(),
            examExerciseId = exerciseCode.trim(),
            examStudentId = identifiantEtudiant(copie),
            weights = animal.weights.map { it.copy(uuid = id(it.uuid)) },
            consultations = consultations
    )
    val importee = envelope.copy(
            animals = listOf(animalImporte),
            foods = aliments.map { f -> f.copy(uuid = aliment(f.uuid), rationId = f.rationId?.let { ids[it] ?: it }) },
            rations = emptyList(),
            recipes = emptyList(),
            references = envelope.references.filter { it.uuid !in referencesConnues },
            consultationKeywords = emptyList()
    )
    return CopieRemisePreparee(
            json = jsonCopiesEnLigne.encodeToString(ApiEnvelope.serializer(), importee),
            animalId = animalImporte.uuid
    )
}

/** Aliments et référentiels cités par une copie (pour savoir lesquels l'enseignant connaît déjà). */
fun fichesCiteesParCopie(texte: String?): Pair<Set<String>, Set<String>> {
    texte ?: return emptySet<String>() to emptySet()
    val envelope = try {
        jsonCopiesEnLigne.decodeFromString(ApiEnvelope.serializer(), texte)
    } catch (e: kotlinx.serialization.SerializationException) {
        fr.vetbrain.vetnutri_mp.Utils.AppLog.d("CopieExamenEnLigne", "Copie illisible : ${e.message}")
        return emptySet<String>() to emptySet()
    } catch (e: IllegalArgumentException) {
        fr.vetbrain.vetnutri_mp.Utils.AppLog.d("CopieExamenEnLigne", "Copie illisible : ${e.message}")
        return emptySet<String>() to emptySet()
    }
    return envelope.foods.map { it.uuid }.toSet() to envelope.references.map { it.uuid }.toSet()
}

/**
 * Notes à publier : une par note calculée dont l'animal vient d'une copie remise en ligne
 * ([remiseDeLAnimal]) ; détail par critère du barème actif ([criteresBareme]) avec les points
 * obtenus. [libelle] nomme un critère (langue de l'interface).
 */
fun notesAPublier(
        grades: List<ExamGrade>,
        rule: ExamGradingRuleSet?,
        libelle: (CritereBareme) -> String
): List<NoteAEnvoyer> {
    val criteres = rule?.let { criteresBareme(it) }.orEmpty()
    val noteMax = rule?.autoScoreMax ?: 20.0
    return grades.mapNotNull { g ->
        val remise = remiseDeLAnimal(g.animalId) ?: return@mapNotNull null
        val detail = if (rule == null) emptyList() else criteres.map { c ->
            val ok = critereValide(c, g.detail, rule)
            DetailNotePubliee(libelle(c), if (ok) c.points else 0.0, c.points, ok)
        }
        NoteAEnvoyer(submissionId = remise, score = g.finalScore, maxScore = noteMax, detail = detail)
    }.distinctBy { it.submissionId }
}
