package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ParametresTypeTroupeau
import fr.vetbrain.vetnutri_mp.Data.PoidsChien.SelectionRationsPrevision
import fr.vetbrain.vetnutri_mp.Data.TypeAnimalTroupeau
import fr.vetbrain.vetnutri_mp.Data.WeightDate
import fr.vetbrain.vetnutri_mp.DataBase.EspeceAlimentEntity
import fr.vetbrain.vetnutri_mp.DataBase.FoodEntity
import fr.vetbrain.vetnutri_mp.DataBase.Mappers.toEntity
import fr.vetbrain.vetnutri_mp.DataBase.NutrientValueEntity
import fr.vetbrain.vetnutri_mp.Enumer.ProfilEvolutif
import fr.vetbrain.vetnutri_mp.Enumer.TypeConsultation
import fr.vetbrain.vetnutri_mp.Sync.BaseDeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Les lignes échangées par la version web ([CodecLigne]) sont exactement celles que la
 * synchronisation des applications installées lit dans Room (`RoomSyncLocalStore`) : mêmes
 * colonnes, mêmes valeurs (booléens en 0/1), et la conversion inverse redonne l'entité.
 */
class CodecLigneTest {

    private fun animal() = AnimalEv(
            nom = "Troupeau du Bois", specieId = "BOVIN", race = "Charolaise", ownerName = "GAEC", sexId = 2,
            birthdate = LocalDate(2019, 3, 4), summary = "Résumé", jsonbinId = "bin", exam = true,
            examStudentId = "e1", examStudentNumber = "42", examExerciseId = "x",
            typesTroupeau = mutableListOf(TypeAnimalTroupeau(nom = "Vaches", nombre = 30, poids = 650.0, espece = "BOVIN"))
    )

    private fun consultation(animal: String) = ConsultationEv(
            idAnim = animal, date = LocalDate(2026, 12, 13), objectConsult = "Bilan", observation = "Obs", cRendu = "CR",
            weight = 31.5, idealWeight = 29.0, water = 1.0, bodyFat = 2.0, methodAnalysis = "M", BCS = 6,
            k1Id = "K1", k1Value = 1.1, k3Id = "K3", k3Value = 0.9, nLittle = 3, pAdult = 20.0, coefGes = 1, coefLact = 2, MCS = 2,
            referenceGeneraleId = "ref", referencesMaladies = mutableListOf("m1", "m2"), keywordIds = mutableListOf("k"),
            coefficientAjustement = 0.95, prescriptionAnamnese = "A", prescriptionSelectedConseilIds = mutableListOf("c1"),
            prescriptionSelectedRationIds = mutableListOf("r1"), typeConsultation = TypeConsultation.EVOLUTIVE,
            profilEvolutif = ProfilEvolutif.entries.first(),
            parametresTroupeau = mutableListOf(ParametresTypeTroupeau(typeId = "t", nombre = 3, poids = 20.0, bcs = 5.0)),
            selectionPrevisionPoids = SelectionRationsPrevision(actuelles = listOf("r1"), debutSuivi = true)
    )

    /** Colonnes comparées sans tenir compte du type JSON des nombres (1 / 1.0 en SQLite). */
    private fun normaliser(o: JsonObject): Map<String, String?> =
            o.mapValues { (_, v) -> (v as? JsonPrimitive)?.let { if (it.isString) it.content else it.content.removeSuffix(".0") } }

    @Test
    fun lignesCommeRoom() = runBlocking {
        BaseDeTest().use { b ->
            val a = animal()
            val c = consultation(a.uuid)
            val p = WeightDate(refAnimal = a.uuid, date = LocalDate(2026, 1, 2), value = 12.0)
            val dao = b.db.animalDao()
            dao.insert(a.toEntity())
            dao.insertConsultation(c.toEntity(includeRelations = false))
            dao.insertWeight(p.toEntity())
            val food = FoodEntity(
                    uuid = "f", groupAlim = 2, typeAlim = 1, ingredients = "", price = 0.0, categPrice = "", brand = "Marque",
                    gamme = "G", cont = "", unitPres = 0, quantityPres = 0.0, version = 1, date = "", nameDef = "Croquettes",
                    consistent = 0, deprecated = 1, DataB = "VF24", especesJson = "CHIEN,CHAT", indicationsJson = "OBESITE"
            )
            b.db.foodDao().insert(food)
            val valeur = NutrientValueEntity(refAliment = "f", nutrientLabel = "Calcium", value = 1.5)
            b.db.nutrientValueDao().insertNutrientValues(listOf(valeur))

            val cas = listOf(
                    Triple(CodecsEnLigne.ANIMALS, a.toEntity(), MagasinEnLigne.cleSimple(a.uuid)),
                    Triple(CodecsEnLigne.CONSULTATIONS, c.toEntity(includeRelations = false), MagasinEnLigne.cleSimple(c.uuid)),
                    Triple(CodecsEnLigne.WEIGHT, p.toEntity(), MagasinEnLigne.cleSimple(p.uuid)),
                    Triple(CodecsEnLigne.FOOD, food, MagasinEnLigne.cleSimple("f"))
            )
            for ((codec, entite, cle) in cas) {
                @Suppress("UNCHECKED_CAST")
                val k = codec as CodecLigne<Any>
                val room = b.store.lireLigne(codec.table, cle)!!
                assertEquals(normaliser(room), normaliser(k.ligne(entite)), codec.table)
                assertEquals(entite, k.entite(room), codec.table)
                assertEquals(cle, k.cle(entite), codec.table)
            }
            val roomValeur = b.store.lireEnfants("NUTRIENT_VALUES", "refAliment", "f").single()
            assertEquals(valeur, CodecsEnLigne.NUTRIENT_VALUES.entite(roomValeur))

            // ESPECES_ALIMENTS : `id` propre à l'appareil, échangé à null mais toujours présent
            // (le serveur refuse une ligne sans la colonne : « Colonne manquante »).
            val espece = EspeceAlimentEntity(refAliment = "f", espece = "CHIEN")
            b.db.foodDao().insertEspeces(listOf(espece))
            val roomEspece = b.store.lireEnfants("ESPECES_ALIMENTS", "refAliment", "f").single()
            val ligneEspece = CodecsEnLigne.ESPECES_ALIMENTS.ligne(espece)
            assertEquals(roomEspece.keys, ligneEspece.keys)
            assertEquals(JsonNull, ligneEspece["id"])
            assertEquals(normaliser(roomEspece), normaliser(ligneEspece))
        }
    }

    @Test
    fun valeursVidesDuServeur() {
        // Colonnes absentes ou nulles : valeurs par défaut de l'entité (comme une ligne Room vide).
        val vide = CodecsEnLigne.ANIMALS.entite(JsonObject(mapOf("uuid" to JsonPrimitive("v"))))
        assertEquals("v", vide.uuid)
        val relu = CodecsEnLigne.ANIMALS.entite(CodecsEnLigne.ANIMALS.ligne(vide))
        assertEquals(vide, relu)
        // Booléen envoyé en texte ou en nombre.
        val food = CodecsEnLigne.FOOD.entite(JsonObject(mapOf("uuid" to JsonPrimitive("f"), "deprecated" to JsonPrimitive("1"))))
        assertEquals(1, food.deprecated)
    }
}
