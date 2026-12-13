package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AlimentEvJson
import fr.vetbrain.vetnutri_mp.Data.AlimentEvLight
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.AnimalEvJson
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationKeyword
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.WeightDate
import fr.vetbrain.vetnutri_mp.Repository.AnimalImportResult
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.ConsultationRepository
import fr.vetbrain.vetnutri_mp.Repository.FoodImportResult
import fr.vetbrain.vetnutri_mp.Repository.FoodRepository
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Action que la version web ne propose pas encore (message destiné à l'utilisateur). */
class IndisponibleEnLigneException(message: String) : UnsupportedOperationException(message)

private fun JsonObject.texte(nom: String): String? = (this[nom] as? JsonPrimitive)?.contentOrNull

/**
 * Modification de [table] si [nouvelle] diffère de la ligne connue, relue par [canonique] (même
 * conversion des deux côtés : un `12` du serveur égale le `12.0` envoyé, sans envoi inutile).
 * Les colonnes dont le sens n'a pas changé gardent la valeur exacte du serveur (`"[]"` écrit par
 * une application installée n'est pas remplacé par une autre écriture de la liste vide).
 * [versionDeBase] : version sur laquelle la saisie a été faite (null : création).
 */
private fun MagasinEnLigne.modificationSiChangee(
        table: String,
        nouvelle: JsonObject,
        versionDeBase: Long?,
        canonique: (JsonObject) -> JsonObject
): ModificationEnLigne? {
    val connue = ligne(table, MagasinEnLigne.cleDeLigne(table, nouvelle))?.row
            ?: return ModificationEnLigne(table, nouvelle, versionDeBase)
    val relue = canonique(connue)
    if (relue == nouvelle) return null
    val envoyee = JsonObject(nouvelle.mapValues { (colonne, valeur) ->
        if (relue[colonne] == valeur) connue[colonne] ?: valeur else valeur
    })
    return ModificationEnLigne(table, envoyee, versionDeBase)
}

/** Ligne absente de l'espace et jamais vue supprimée : une création à envoyer. */
private fun MagasinEnLigne.estNouvelle(table: String, row: JsonObject): Boolean {
    val cle = MagasinEnLigne.cleDeLigne(table, row)
    return ligne(table, cle) == null && !estSupprimee(table, cle)
}

private fun suppression(table: String, uuid: String, versionDeBase: Long?) =
        ModificationEnLigne(table, buildJsonObject { put("uuid", uuid) }, versionDeBase, supprimer = true)

/**
 * Animaux de l'espace ouvert (version web) : lus en mémoire, enregistrés aussitôt sur le serveur.
 *
 * [saveAnimal] n'envoie que la ligne ANIMALS (sur la version lue, [AnimalEv.versionEnLigne]) et les
 * consultations et pesées **nouvelles** de l'agrégat. Les consultations et pesées déjà connues ne
 * partent jamais d'ici : l'agrégat a été lu à l'ouverture de la fiche et les renvoyer effacerait ce
 * qui a été écrit ailleurs depuis (les consultations s'enregistrent par [ConsultationRepositoryEnLigne]).
 */
class AnimalRepositoryEnLigne(
        private val magasin: MagasinEnLigne,
        private val aliments: FoodRepository? = null
) : AnimalRepository {

    private fun consultationsDe(id: String): List<ConsultationEv> =
            magasin.lignes("CONSULTATIONS").filter { it.texte("idAnim") == id }.map { row ->
                LignesEnLigne.consultation(row, versionDe("CONSULTATIONS", row))
            }

    private fun poidsDe(id: String): List<WeightDate> =
            magasin.lignes("WEIGHT").filter { it.texte("refAnimal") == id }.map { LignesEnLigne.poids(it) }.sortedBy { it.date }

    private fun versionDe(table: String, row: JsonObject): Long? =
            magasin.ligne(table, MagasinEnLigne.cleDeLigne(table, row))?.rowVersion

    override suspend fun saveAnimal(animal: AnimalEv) = withContext(AppDispatchers.IO) {
        val modifications = mutableListOf<ModificationEnLigne>()
        magasin.modificationSiChangee("ANIMALS", LignesEnLigne.ligneAnimal(animal), animal.versionEnLigne) {
            LignesEnLigne.ligneAnimal(LignesEnLigne.animal(it))
        }?.let { modifications += it }
        animal.consultations.forEach { c ->
            c.idAnim = animal.uuid
            val ligne = LignesEnLigne.ligneConsultation(c)
            if (magasin.estNouvelle("CONSULTATIONS", ligne)) modifications += ModificationEnLigne("CONSULTATIONS", ligne, null)
        }
        animal.weightHistory.forEach { p ->
            p.refAnimal = animal.uuid
            val ligne = LignesEnLigne.lignePoids(p)
            if (magasin.estNouvelle("WEIGHT", ligne)) modifications += ModificationEnLigne("WEIGHT", ligne, null)
        }
        magasin.enregistrer(modifications)
    }

    override suspend fun getAllAnimals(): List<AnimalEv> = withContext(AppDispatchers.IO) {
        magasin.lignes("ANIMALS").map { row ->
            LignesEnLigne.animal(row, poids = poidsDe(row.texte("uuid").orEmpty()), version = versionDe("ANIMALS", row))
        }
    }

    override suspend fun deleteAnimal(animal: AnimalEv) = withContext(AppDispatchers.IO) {
        // Le serveur supprime en cascade les consultations, pesées, rations… de l'animal.
        magasin.enregistrer(listOf(suppression("ANIMALS", animal.uuid,
                animal.versionEnLigne ?: magasin.ligne("ANIMALS", MagasinEnLigne.cleSimple(animal.uuid))?.rowVersion)))
    }

    override suspend fun updateAnimal(animal: AnimalEv) = saveAnimal(animal)

    override suspend fun getAnimalById(id: String): AnimalEv? = withContext(AppDispatchers.IO) {
        magasin.ligne("ANIMALS", MagasinEnLigne.cleSimple(id))?.let { l ->
            LignesEnLigne.animal(l.row, consultationsDe(id), poidsDe(id), l.rowVersion)
        }
    }

    override suspend fun importAnimals(animalsJson: List<AnimalEvJson>): AnimalImportResult {
        AppLog.w("AnimalRepositoryEnLigne", "Import de fichiers non proposé dans la version web.")
        return AnimalImportResult(0, 0, animalsJson.size, animalsJson.size, 0)
    }

    override fun getFoodRepository(): FoodRepository? = aliments

    override suspend fun getRacesBySpecies(specieId: String): List<String> = withContext(AppDispatchers.IO) {
        magasin.lignes("ANIMALS").filter { it.texte("specieId") == specieId }
                .mapNotNull { it.texte("race")?.trim()?.takeIf { r -> r.isNotEmpty() } }.distinct().sorted()
    }
}

/**
 * Consultations de l'espace ouvert (version web) ; les rations ne sont pas encore éditables. Une
 * consultation s'enregistre sur la version où elle a été lue ([ConsultationEv.versionEnLigne]).
 */
class ConsultationRepositoryEnLigne(private val magasin: MagasinEnLigne) : ConsultationRepository {

    private fun lue(row: JsonObject): ConsultationEv =
            LignesEnLigne.consultation(row, magasin.ligne("CONSULTATIONS", MagasinEnLigne.cleDeLigne("CONSULTATIONS", row))?.rowVersion)

    override suspend fun saveConsultation(consultation: ConsultationEv) = withContext(AppDispatchers.IO) {
        magasin.enregistrer(listOfNotNull(
                magasin.modificationSiChangee(
                        "CONSULTATIONS", LignesEnLigne.ligneConsultation(consultation), consultation.versionEnLigne
                ) { LignesEnLigne.ligneConsultation(LignesEnLigne.consultation(it)) }
        ))
    }

    override suspend fun getConsultationsForAnimal(animalId: String): List<ConsultationEv> = withContext(AppDispatchers.IO) {
        magasin.lignes("CONSULTATIONS").filter { it.texte("idAnim") == animalId }.map { lue(it) }
    }

    override suspend fun getConsultationById(id: String): ConsultationEv? = withContext(AppDispatchers.IO) {
        magasin.ligne("CONSULTATIONS", MagasinEnLigne.cleSimple(id))?.let { LignesEnLigne.consultation(it.row, it.rowVersion) }
    }

    override suspend fun deleteConsultation(consultation: ConsultationEv) = withContext(AppDispatchers.IO) {
        magasin.enregistrer(listOf(suppression("CONSULTATIONS", consultation.uuid,
                consultation.versionEnLigne ?: magasin.ligne("CONSULTATIONS", MagasinEnLigne.cleSimple(consultation.uuid))?.rowVersion)))
    }

    override suspend fun applyRecipeToRation(recipe: Ration, rationId: String) {
        throw IndisponibleEnLigneException("Les rations ne sont pas encore modifiables dans la version web.")
    }

    override suspend fun getAllKeywords(): List<ConsultationKeyword> = withContext(AppDispatchers.IO) {
        magasin.lignes("CONSULTATION_KEYWORDS").map { LignesEnLigne.motCle(it) }.sortedBy { it.label.lowercase() }
    }

    override suspend fun saveKeyword(keyword: ConsultationKeyword) = withContext(AppDispatchers.IO) {
        val cle = MagasinEnLigne.cleDeLigne("CONSULTATION_KEYWORDS", LignesEnLigne.ligneMotCle(keyword))
        val version = magasin.ligne("CONSULTATION_KEYWORDS", cle)?.rowVersion
        magasin.enregistrer(listOfNotNull(magasin.modificationSiChangee("CONSULTATION_KEYWORDS", LignesEnLigne.ligneMotCle(keyword), version) {
            LignesEnLigne.ligneMotCle(LignesEnLigne.motCle(it))
        }))
    }

    override suspend fun mergeDuplicateKeywords(): Int = 0
}

/** Valeur nutritionnelle d'un aliment de la base partagée, telle que l'instantané la donne. */
data class ValeurNutritionnelle(val libelle: String, val valeur: Double)

/**
 * Base partagée en lecture seule (version web) : aliments lus dans l'instantané du catalogue,
 * une fois par page. Toute écriture lève [IndisponibleEnLigneException].
 */
class FoodRepositoryEnLigne(private val source: suspend () -> SourceInstantane) : FoodRepository {

    private val verrou = Mutex()
    private var aliments: List<AlimentEv>? = null
    private val flux = MutableStateFlow<List<AlimentEv>>(emptyList())

    private suspend fun tous(): List<AlimentEv> = verrou.withLock {
        aliments ?: withContext(AppDispatchers.IO) {
            source().lignes("FOOD").map { LignesEnLigne.alimentLeger(it) }
        }.also {
            aliments = it
            flux.value = it
        }
    }

    private fun lectureSeule(): Nothing =
            throw IndisponibleEnLigneException("La base partagée est en lecture seule dans la version web.")

    /** Valeurs nutritionnelles d'un aliment (lignes NUTRIENT_VALUES de l'instantané). */
    suspend fun valeursNutritionnelles(uuid: String): List<ValeurNutritionnelle> = withContext(AppDispatchers.IO) {
        source().lignesContenant("NUTRIENT_VALUES", "\"refAliment\":\"$uuid\"")
                .filter { it.texte("refAliment") == uuid }
                .mapNotNull { row ->
                    val libelle = row.texte("nutrientLabel") ?: return@mapNotNull null
                    val valeur = row.texte("value")?.toDoubleOrNull() ?: return@mapNotNull null
                    ValeurNutritionnelle(libelle, valeur)
                }
                .sortedBy { it.libelle.lowercase() }
    }

    override suspend fun insert(food: AlimentEv) = lectureSeule()
    override suspend fun update(food: AlimentEv) = lectureSeule()
    override suspend fun delete(food: AlimentEv) = lectureSeule()
    override suspend fun getAllFoods(): List<AlimentEv> = tous()
    override suspend fun getFoodById(id: String): AlimentEv? = tous().firstOrNull { it.uuid == id }
    override fun observeAllFoods(): Flow<List<AlimentEv>> = flux.asStateFlow()

    override suspend fun getAllFoodsLight(): List<AlimentEvLight> = tous().map { a ->
        AlimentEvLight(
                uuid = a.uuid, nom = a.nom, brand = a.brand, group = a.group, typeAliment = a.typeAliment,
                gamme = a.gamme, especes = a.especes, indicat = a.indicat, deprecated = a.deprecated, dataB = a.dataB
        )
    }

    override suspend fun importFoods(
            foods: List<AlimentEvJson>,
            mergeNutrients: Boolean,
            importOnlyIfNewer: Boolean
    ): FoodImportResult = lectureSeule()

    override suspend fun insertFood(food: AlimentEv) = lectureSeule()
    override suspend fun getFood(uuid: String): AlimentEv? = getFoodById(uuid)
    override suspend fun deleteFood(uuid: String) = lectureSeule()
    override suspend fun updateFood(food: AlimentEv) = lectureSeule()
    override suspend fun clearAllFoods(): Int = lectureSeule()
    override suspend fun getFoodsCount(): Int = tous().size
    override suspend fun getDistinctNutrientLabels(): List<String> = emptyList()
}
