package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationKeyword
import fr.vetbrain.vetnutri_mp.Data.PoidsChien.SelectionRationsPrevision
import fr.vetbrain.vetnutri_mp.Enumer.ProfilEvolutif
import fr.vetbrain.vetnutri_mp.Data.TroupeauJson
import fr.vetbrain.vetnutri_mp.Enumer.TypeConsultation
import fr.vetbrain.vetnutri_mp.Data.WeightDate
import fr.vetbrain.vetnutri_mp.Enumer.AlimIndic
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.FoodKind
import fr.vetbrain.vetnutri_mp.Enumer.GroupAlim
import fr.vetbrain.vetnutri_mp.Export.HtmlSection
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlinx.datetime.LocalDate
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * Conversions entre les lignes de l'API (colonnes Room du schéma 43, `server/README.md`, « Format
 * d'une ligne ») et les objets domaine, pour la version web qui n'a pas Room. Mêmes règles que
 * `DataBase/Mappers` des applications installées (valeurs vides, zéros lus comme absents…) :
 * `LignesEnLigneTest` compare les deux sur le même contenu.
 */
object LignesEnLigne {

    private val jsonPrescription = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    // --- Lecture des colonnes ----------------------------------------------------------------

    private fun JsonObject.texte(nom: String): String? =
            (this[nom] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun JsonObject.reel(nom: String): Double = (this[nom] as? JsonPrimitive)?.doubleOrNull ?: 0.0

    private fun JsonObject.entier(nom: String): Int =
            (this[nom] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } ?: 0

    private fun JsonObject.booleen(nom: String): Boolean {
        val p = this[nom] as? JsonPrimitive ?: return false
        return p.booleanOrNull ?: (p.intOrNull == 1)
    }

    private fun date(texte: String?): LocalDate? = texte?.takeIf { it.isNotBlank() }?.let {
        try {
            LocalDate.parse(it)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            null
        }
    }

    private fun liste(texte: String?): MutableList<String> =
            if (texte.isNullOrBlank()) mutableListOf() else texte.split(",").toMutableList()

    private fun listeJson(texte: String?): MutableList<String> = try {
        if (texte.isNullOrBlank()) mutableListOf()
        else jsonPrescription.decodeFromString(ListSerializer(String.serializer()), texte).toMutableList()
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        mutableListOf()
    }

    // --- ANIMALS -----------------------------------------------------------------------------

    /** [version] : version de la ligne sur le serveur ([AnimalEv.versionEnLigne]). */
    fun animal(
            row: JsonObject,
            consultations: List<ConsultationEv> = emptyList(),
            poids: List<WeightDate> = emptyList(),
            version: Long? = null
    ) =
            AnimalEv(
                    uuid = row.texte("uuid").orEmpty(),
                    nom = row.texte("nom").orEmpty(),
                    dead = row.booleen("dead"),
                    id = row.texte("id")?.takeIf { it.isNotEmpty() },
                    sexId = row.entier("sexId"),
                    specieId = row.texte("specieId").orEmpty(),
                    ownerName = row.texte("ownerName").orEmpty(),
                    birthdate = date(row.texte("birthdate")),
                    race = row.texte("race").orEmpty(),
                    summary = row.texte("summary").orEmpty(),
                    jsonbinId = row.texte("jsonbinId"),
                    exam = row.booleen("exam"),
                    examStudentId = row.texte("examStudentId"),
                    examStudentNumber = row.texte("examStudentNumber"),
                    examExerciseId = row.texte("examExerciseId"),
                    consultations = consultations.toMutableList(),
                    weightHistory = poids.toMutableList(),
                    typesTroupeau = TroupeauJson.typesDepuisJson(row.texte("herdTypesJson")),
                    versionEnLigne = version
            )

    fun ligneAnimal(a: AnimalEv): JsonObject = buildJsonObject {
        put("uuid", a.uuid)
        put("nom", a.nom)
        put("dead", a.dead)
        put("id", a.id ?: "")
        put("sexId", a.sexId)
        put("specieId", a.specieId)
        put("ownerName", a.ownerName)
        put("birthdate", a.birthdate?.toString() ?: "")
        put("race", a.race)
        put("summary", a.summary)
        put("jsonbinId", a.jsonbinId)
        put("exam", a.exam)
        put("examStudentId", a.examStudentId)
        put("examStudentNumber", a.examStudentNumber)
        put("examExerciseId", a.examExerciseId)
        put("herdTypesJson", TroupeauJson.typesVersJson(a.typesTroupeau))
    }

    // --- WEIGHT ------------------------------------------------------------------------------

    fun poids(row: JsonObject) = WeightDate(
            uuid = row.texte("uuid").orEmpty(),
            refAnimal = row.texte("refAnimal").orEmpty(),
            date = date(row.texte("date")) ?: LocalDate(2000, 1, 1),
            value = row.reel("value")
    )

    fun lignePoids(p: WeightDate): JsonObject = buildJsonObject {
        put("uuid", p.uuid)
        put("refAnimal", p.refAnimal)
        put("date", p.date.toString())
        put("value", p.value)
    }

    // --- CONSULTATIONS -----------------------------------------------------------------------

    /** [version] : version de la ligne sur le serveur ([ConsultationEv.versionEnLigne]). */
    fun consultation(row: JsonObject, version: Long? = null): ConsultationEv {
        fun reelOuNull(nom: String) = row.reel(nom).takeIf { it != 0.0 }
        fun entierOuNull(nom: String) = row.entier(nom).takeIf { it != 0 }
        fun idOuNull(nom: String) = row.texte(nom)?.takeIf { it.isNotBlank() }
        val sections: MutableList<HtmlSection> = try {
            row.texte("prescriptionLocalHtmlSectionsJson")?.takeIf { it.isNotBlank() }
                    ?.let { jsonPrescription.decodeFromString(ListSerializer(HtmlSection.serializer()), it).toMutableList() }
                    ?: mutableListOf()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            mutableListOf()
        }
        return ConsultationEv(
                uuid = row.texte("uuid").orEmpty(),
                idAnim = row.texte("idAnim").orEmpty(),
                date = date(row.texte("date")),
                objectConsult = row.texte("objectConsult").orEmpty(),
                observation = row.texte("observation").orEmpty(),
                cRendu = row.texte("cRendu").orEmpty(),
                weight = reelOuNull("weight"),
                idealWeight = reelOuNull("idealWeight"),
                water = reelOuNull("water"),
                bodyFat = reelOuNull("bodyFat"),
                methodAnalysis = row.texte("methodAnalysis").orEmpty(),
                BCS = entierOuNull("BCS"),
                k1Id = idOuNull("k1Id"), k1Value = reelOuNull("k1Value"),
                k2Id = idOuNull("k2Id"), k2Value = reelOuNull("k2Value"),
                k3Id = idOuNull("k3Id"), k3Value = reelOuNull("k3Value"),
                k4Id = idOuNull("k4Id"), k4Value = reelOuNull("k4Value"),
                k5Id = idOuNull("k5Id"), k5Value = reelOuNull("k5Value"),
                nLittle = entierOuNull("nLittle"),
                pAdult = reelOuNull("pAdult"),
                coefGes = entierOuNull("coefGes"),
                coefLact = entierOuNull("coefLact"),
                MCS = entierOuNull("MCS"),
                referenceGeneraleId = row.texte("referenceGeneraleId"),
                referencesMaladies = liste(row.texte("referencesMaladiesJson")),
                keywordIds = liste(row.texte("keywordsJson")),
                coefficientAjustement = (row["coefficientAjustement"] as? JsonPrimitive)?.doubleOrNull ?: 1.0,
                prescriptionAnamnese = row.texte("prescriptionAnamnese").orEmpty(),
                prescriptionExamenClinique = row.texte("prescriptionExamenClinique").orEmpty(),
                prescriptionFacteurNutritionnelClef = row.texte("prescriptionFacteurNutritionnelClef").orEmpty(),
                prescriptionAdditionalText = row.texte("prescriptionAdditionalText").orEmpty(),
                prescriptionSelectedConseilIds = listeJson(row.texte("prescriptionSelectedConseilIdsJson")),
                prescriptionLocalHtmlSections = sections,
                prescriptionSelectedRationIds = listeJson(row.texte("prescriptionSelectedRationIdsJson")),
                typeConsultation = TypeConsultation.fromName(row.texte("typeConsultation")),
                profilEvolutif = ProfilEvolutif.fromName(row.texte("profilEvolutif")),
                parametresTroupeau = TroupeauJson.parametresDepuisJson(row.texte("herdParamsJson")),
                selectionPrevisionPoids = selectionPrevision(row.texte("weightForecastJson")),
                versionEnLigne = version
        )
    }

    private fun selectionPrevision(texte: String?): SelectionRationsPrevision? {
        if (texte.isNullOrBlank()) return null
        return try {
            jsonPrescription.decodeFromString(SelectionRationsPrevision.serializer(), texte)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("LignesEnLigne", "Sélection de prévision du poids illisible : ${e.message}")
            null
        }
    }

    fun ligneConsultation(c: ConsultationEv): JsonObject = buildJsonObject {
        put("uuid", c.uuid)
        put("idAnim", c.idAnim)
        put("date", c.date?.toString() ?: "")
        put("objectConsult", c.objectConsult)
        put("observation", c.observation)
        put("cRendu", c.cRendu)
        put("weight", c.weight ?: 0.0)
        put("idealWeight", c.idealWeight ?: 0.0)
        put("water", c.water ?: 0.0)
        put("bodyFat", c.bodyFat ?: 0.0)
        put("methodAnalysis", c.methodAnalysis)
        put("BCS", c.BCS ?: 0)
        put("k1Id", c.k1Id ?: ""); put("k1Value", c.k1Value ?: 0.0)
        put("k2Id", c.k2Id ?: ""); put("k2Value", c.k2Value ?: 0.0)
        put("k3Id", c.k3Id ?: ""); put("k3Value", c.k3Value ?: 0.0)
        put("k4Id", c.k4Id ?: ""); put("k4Value", c.k4Value ?: 0.0)
        put("k5Id", c.k5Id ?: ""); put("k5Value", c.k5Value ?: 0.0)
        put("nLittle", c.nLittle ?: 0)
        put("pAdult", c.pAdult ?: 0.0)
        put("coefGes", c.coefGes ?: 0)
        put("coefLact", c.coefLact ?: 0)
        put("MCS", c.MCS ?: 0)
        put("referenceGeneraleId", c.referenceGeneraleId)
        put("referencesMaladiesJson", c.referencesMaladies.joinToString(","))
        put("keywordsJson", c.keywordIds.joinToString(","))
        put("coefficientAjustement", c.coefficientAjustement)
        put("prescriptionAnamnese", c.prescriptionAnamnese)
        put("prescriptionExamenClinique", c.prescriptionExamenClinique)
        put("prescriptionFacteurNutritionnelClef", c.prescriptionFacteurNutritionnelClef)
        put("prescriptionAdditionalText", c.prescriptionAdditionalText)
        put("prescriptionSelectedConseilIdsJson",
                jsonPrescription.encodeToString(ListSerializer(String.serializer()), c.prescriptionSelectedConseilIds))
        put("prescriptionLocalHtmlSectionsJson",
                jsonPrescription.encodeToString(ListSerializer(HtmlSection.serializer()), c.prescriptionLocalHtmlSections))
        put("prescriptionSelectedRationIdsJson",
                jsonPrescription.encodeToString(ListSerializer(String.serializer()), c.prescriptionSelectedRationIds))
        put("typeConsultation", c.typeConsultation.name)
        put("profilEvolutif", c.profilEvolutif?.name)
        put("herdParamsJson", TroupeauJson.parametresVersJson(c.parametresTroupeau))
        put("weightForecastJson", c.selectionPrevisionPoids?.let {
            jsonPrescription.encodeToString(SelectionRationsPrevision.serializer(), it)
        })
    }

    // --- CONSULTATION_KEYWORDS ---------------------------------------------------------------

    fun motCle(row: JsonObject) = ConsultationKeyword(uuid = row.texte("uuid").orEmpty(), label = row.texte("label").orEmpty())

    fun ligneMotCle(m: ConsultationKeyword): JsonObject = buildJsonObject {
        put("uuid", m.uuid)
        put("label", m.label)
    }

    // --- FOOD (base partagée, lecture seule) -------------------------------------------------

    /** Aliment sans valeurs nutritionnelles (liste et recherche), comme `getAllFoodsLight`. */
    fun alimentLeger(row: JsonObject): AlimentEv {
        val especes = mutableListOf<String>()
        row.texte("especesJson")?.takeIf { it.isNotEmpty() }?.split(",")?.forEach { texte ->
            val espece = try {
                Espece.getFromString(texte)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                null
            }
            if (espece != null) especes += espece.name
            else texte.replace("[", "").replace("]", "").replace("\"", "").trim().takeIf { it.isNotEmpty() }?.let { especes += it }
        }
        val indications = mutableListOf<AlimIndic>()
        row.texte("indicationsJson")?.takeIf { it.isNotEmpty() }?.split(",")?.forEach { texte ->
            try {
                val indication = AlimIndic.getFromString(texte)
                if (indication != AlimIndic.AUTRE || texte.trim().uppercase() == "AUTRE") indications += indication
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.d("LignesEnLigne", "Indication illisible : ${e.message}")
            }
        }
        return AlimentEv(
                uuid = row.texte("uuid").orEmpty(),
                nom = row.texte("nameDef").orEmpty(),
                brand = row.texte("brand").orEmpty(),
                group = GroupAlim.entries.getOrNull(row.entier("groupAlim")),
                typeAliment = FoodKind.entries.getOrNull(row.entier("typeAlim")),
                gamme = row.texte("gamme").orEmpty(),
                deprecated = row.entier("deprecated") == 1 || row.booleen("deprecated"),
                dataB = row.texte("DataB"),
                especes = especes,
                indicat = indications,
                valMap = mutableMapOf()
        )
    }
}
