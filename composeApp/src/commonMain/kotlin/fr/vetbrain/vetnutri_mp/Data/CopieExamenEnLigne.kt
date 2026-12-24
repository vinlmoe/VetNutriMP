package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Localization.translate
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
 * Numéro de la remise (attempt) d'où vient un animal importé d'une copie en ligne : celle que
 * l'enseignant a chargée, donc notée (null pour un autre animal).
 */
fun tentativeDeLAnimal(animalId: String?): Int? {
    val id = animalId ?: return null
    remiseDeLAnimal(id) ?: return null
    val debut = PREFIXE_COPIE_EN_LIGNE.length + LONGUEUR_ID_REMISE + 1
    val fin = id.indexOf('-', debut)
    if (fin <= debut) return null
    return id.substring(debut, fin).toIntOrNull()?.takeIf { it >= 1 }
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
    val animal = envelope.animals.singleOrNull() ?: throw IllegalArgumentException(translate("examens.copie.unSeulAnimal"))
    val consultation = animal.consultations.firstOrNull { it.uuid == consultationId }
            ?: throw IllegalArgumentException(translate("examens.copie.consultationIntrouvable"))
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
 * Identifiant de l'étudiant d'une copie remise (examStudentId de l'animal importé, identifiant de
 * la copie dans la notation et ses exports). Il repose sur le courriel du compte, propre à chaque
 * étudiant et vérifié à l'inscription : le numéro d'étudiant, que l'étudiant déclare librement
 * (deux étudiants peuvent déclarer le même), n'est qu'un complément affiché devant lui
 * (« numéro (courriel) »). Sans courriel : le nom, sinon l'identifiant de la remise (jamais le
 * numéro seul).
 */
fun identifiantEtudiant(copie: CopieRemise): String {
    val courriel = copie.email?.trim()?.takeIf { it.isNotEmpty() }
    val numero = copie.studentNumber?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        courriel != null && numero != null -> "$numero ($courriel)"
        courriel != null -> courriel
        else -> copie.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: copie.id
    }
}

/**
 * Prépare une copie remise pour l'import dans la base de l'enseignant (espace de l'école). La
 * copie est un contenu libre de l'étudiant : rien de ce qu'elle contient ne doit réécrire une
 * fiche de l'enseignant ni réutiliser un identifiant pris ailleurs (clés globales côté serveur).
 *  - animal, pesées, consultation, rations et lignes reçoivent des identifiants propres à la
 *    remise ([prefixeCopieRemise]) : les identifiants de l'espace de l'étudiant ne sont jamais
 *    réutilisés (ils y sont déjà pris) et deux copies ne s'écrasent pas ;
 *  - aliments et référentiels déjà connus de l'enseignant ([alimentsConnus], [referencesConnues] :
 *    base partagée, école) sont retirés de la copie (cités, pas réécrits) ; un aliment ou un
 *    référentiel inconnu (fiche personnelle de l'étudiant, d'un groupe…) est importé sous un
 *    identifiant propre à la remise, avec ses coefficients K, et la consultation (référentiel
 *    général, maladies, groupes d'un troupeau) suit ces nouveaux identifiants ;
 *  - équations : seules celles des référentiels importés sont gardées, sous un identifiant propre
 *    à la remise (celles des référentiels connus sont déjà chez l'enseignant) ; références
 *    bibliographiques, conseils, recettes, rations isolées et mots-clés de consultation sont
 *    retirés (propres à l'espace de l'étudiant, inutiles à la notation) ;
 *  - animal rattaché à l'examen : [examCode], [exerciseCode], identifiant de l'étudiant
 *    ([identifiantEtudiant]).
 */
fun preparerCopieRemise(
        copie: CopieRemise,
        examCode: String,
        exerciseCode: String,
        alimentsConnus: Set<String>,
        referencesConnues: Set<String>
): CopieRemisePreparee {
    val texte = copie.copy ?: return CopieRemisePreparee(erreur = translate("copie.absente"))
    val envelope = try {
        jsonCopiesEnLigne.decodeFromString(ApiEnvelope.serializer(), texte)
    } catch (e: kotlinx.serialization.SerializationException) {
        return CopieRemisePreparee(erreur = translate("copie.illisible"))
    } catch (e: IllegalArgumentException) {
        return CopieRemisePreparee(erreur = translate("copie.illisible"))
    }
    val animal = envelope.animals.singleOrNull() ?: return CopieRemisePreparee(erreur = translate("copie.unSeulAnimal"))
    val prefixe = prefixeCopieRemise(copie.id, copie.attempt)
    val ids = mutableMapOf<String, String>()
    fun id(original: String): String = ids.getOrPut(original) {
        prefixe + if (idSimple.matches(original)) original else "n${ids.size}"
    }
    val aliments = envelope.foods.filter { it.uuid !in alimentsConnus }
    val alimentsRenommes = aliments.associate { it.uuid to id(it.uuid) }
    fun aliment(original: String) = alimentsRenommes[original] ?: original

    // Référentiels inconnus de l'enseignant : renommés, avec leurs coefficients et leurs équations
    val referencesImportees = envelope.references.filter { it.uuid !in referencesConnues }
    val equationsCitees = referencesImportees.flatMap { r ->
        listOfNotNull(r.equationBW, r.equationBEE, r.equationDEcom, r.equationDEraw, r.equationME) + r.equationsNut
    }.toSet()
    val equations = envelope.equations.filter { it.uuid in equationsCitees }
    val equationsRenommees = equations.associate { it.uuid to id(it.uuid) }
    fun equation(original: String?) = original?.let { equationsRenommees[it] ?: it }
    val referencesRenommees = referencesImportees.associate { it.uuid to id(it.uuid) }
    fun reference(original: String?) = original?.let { referencesRenommees[it] ?: it }
    val coefficientsRenommes = referencesImportees.flatMap { it.coefficients }.associate { it.uuid to id(it.uuid) }
    fun coefficient(original: String?) = original?.let { coefficientsRenommes[it] ?: it }
    val references = referencesImportees.map { r ->
        r.copy(
                uuid = reference(r.uuid)!!,
                equationBW = equation(r.equationBW),
                equationBEE = equation(r.equationBEE),
                equationDEcom = equation(r.equationDEcom),
                equationDEraw = equation(r.equationDEraw),
                equationME = equation(r.equationME),
                equationsNut = r.equationsNut.map { equation(it)!! },
                coefficients = r.coefficients.map { k -> k.copy(uuid = coefficient(k.uuid)!!) }
        )
    }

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
                referenceGeneraleId = reference(c.referenceGeneraleId),
                diseaseReferences = c.diseaseReferences.map { reference(it)!! },
                herdParameters = c.herdParameters.map { g -> g.copy(referenceId = reference(g.referenceId)) },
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
            equations = equations.map { e -> e.copy(uuid = equation(e.uuid)!!) },
            biblioRefs = emptyList(),
            references = references,
            conseils = emptyList(),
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
 * ([remiseDeLAnimal]), avec la remise réellement notée ([tentativeDeLAnimal] : le serveur garde
 * une note d'une remise précédente signalée « périmée ») ; pour une même remise, la note de la
 * remise la plus récente l'emporte. Détail par critère du barème actif ([criteresBareme]) avec
 * les points obtenus. [libelle] nomme un critère (langue de l'interface).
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
        val tentative = tentativeDeLAnimal(g.animalId) ?: return@mapNotNull null
        val detail = if (rule == null) emptyList() else criteres.map { c ->
            val ok = critereValide(c, g.detail, rule)
            DetailNotePubliee(libelle(c), if (ok) c.points else 0.0, c.points, ok)
        }
        NoteAEnvoyer(submissionId = remise, attempt = tentative, score = g.finalScore, maxScore = noteMax, detail = detail)
    }.sortedByDescending { it.attempt }.distinctBy { it.submissionId }
}
