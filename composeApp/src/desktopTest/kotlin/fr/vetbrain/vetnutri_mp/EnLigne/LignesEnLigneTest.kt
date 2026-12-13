package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ParametresTypeTroupeau
import fr.vetbrain.vetnutri_mp.Data.PoidsChien.SelectionRationsPrevision
import fr.vetbrain.vetnutri_mp.Data.TypeAnimalTroupeau
import fr.vetbrain.vetnutri_mp.Data.WeightDate
import fr.vetbrain.vetnutri_mp.DataBase.AnimalEntity
import fr.vetbrain.vetnutri_mp.DataBase.ConsultationEntity
import fr.vetbrain.vetnutri_mp.DataBase.FoodEntity
import fr.vetbrain.vetnutri_mp.DataBase.Mappers.toAlimentEvLight
import fr.vetbrain.vetnutri_mp.DataBase.Mappers.toData
import fr.vetbrain.vetnutri_mp.DataBase.Mappers.toEntity
import fr.vetbrain.vetnutri_mp.DataBase.WeightEntity
import fr.vetbrain.vetnutri_mp.Enumer.ProfilEvolutif
import fr.vetbrain.vetnutri_mp.Enumer.TypeConsultation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Les conversions de la version web (lignes de l'API ↔ objets domaine) donnent exactement ce que
 * donnent les entités Room et `DataBase/Mappers` des applications installées : mêmes colonnes,
 * mêmes valeurs, dans les deux sens.
 */
class LignesEnLigneTest {

    private val json = Json { encodeDefaults = true }

    private fun animal() = AnimalEv(
            nom = "Troupeau du Bois", specieId = "BOVIN", race = "Charolaise", ownerName = "GAEC", sexId = 2,
            birthdate = LocalDate(2019, 3, 4), summary = "Résumé", jsonbinId = "bin", exam = true,
            examStudentId = "e1", examStudentNumber = "42", examExerciseId = "x",
            typesTroupeau = mutableListOf(TypeAnimalTroupeau(nom = "Vaches", nombre = 30, poids = 650.0, espece = "BOVIN"))
    )

    private fun consultation() = ConsultationEv(
            idAnim = "a-1", date = LocalDate(2026, 12, 13), objectConsult = "Bilan", observation = "Obs", cRendu = "CR",
            weight = 31.5, idealWeight = 29.0, water = 1.0, bodyFat = 2.0, methodAnalysis = "M", BCS = 6,
            k1Id = "K1", k1Value = 1.1, k3Id = "K3", k3Value = 0.9, nLittle = 3, pAdult = 20.0, coefGes = 1, coefLact = 2, MCS = 2,
            referenceGeneraleId = "ref", referencesMaladies = mutableListOf("m1", "m2"), keywordIds = mutableListOf("k"),
            coefficientAjustement = 0.95, prescriptionAnamnese = "A", prescriptionSelectedConseilIds = mutableListOf("c1"),
            prescriptionSelectedRationIds = mutableListOf("r1"), typeConsultation = TypeConsultation.EVOLUTIVE,
            profilEvolutif = ProfilEvolutif.entries.first(),
            parametresTroupeau = mutableListOf(ParametresTypeTroupeau(typeId = "t", nombre = 3, poids = 20.0, bcs = 5.0)),
            selectionPrevisionPoids = SelectionRationsPrevision(actuelles = listOf("r1"), debutSuivi = true)
    )

    private inline fun <reified T> ligne(entite: T): JsonObject = json.encodeToJsonElement(entite).jsonObject

    @Test
    fun animalCommeRoom() {
        val a = animal()
        assertEquals(ligne(a.toEntity()), LignesEnLigne.ligneAnimal(a))
        val row = ligne(a.toEntity())
        assertEquals(json.decodeFromJsonElement<AnimalEntity>(row).toData(), LignesEnLigne.animal(row))
        // Valeurs vides du serveur (colonnes nullables à null).
        val vide = LignesEnLigne.ligneAnimal(AnimalEv(uuid = "v"))
        assertEquals(json.decodeFromJsonElement<AnimalEntity>(vide).toData(), LignesEnLigne.animal(vide))
    }

    @Test
    fun consultationCommeRoom() {
        for (c in listOf(consultation(), ConsultationEv(idAnim = "a-1"))) {
            assertEquals(ligne(c.toEntity(includeRelations = false)), LignesEnLigne.ligneConsultation(c))
            val row = ligne(c.toEntity(includeRelations = false))
            assertEquals(json.decodeFromJsonElement<ConsultationEntity>(row).toData(), LignesEnLigne.consultation(row))
        }
    }

    @Test
    fun peseeCommeRoom() {
        val p = WeightDate(refAnimal = "a-1", date = LocalDate(2026, 1, 2), value = 12.0)
        assertEquals(ligne(p.toEntity()), LignesEnLigne.lignePoids(p))
        assertEquals(json.decodeFromJsonElement<WeightEntity>(ligne(p.toEntity())).toData(), LignesEnLigne.poids(LignesEnLigne.lignePoids(p)))
    }

    @Test
    fun alimentLegerCommeRoom() {
        val food = FoodEntity(
                uuid = "f", groupAlim = 2, typeAlim = 1, ingredients = "", price = 0.0, categPrice = "", brand = "Marque",
                gamme = "G", cont = "", unitPres = 0, quantityPres = 0.0, version = 1, date = "", nameDef = "Croquettes",
                consistent = 0, deprecated = 1, DataB = "VF24", especesJson = "CHIEN,CHAT", indicationsJson = "OBESITE"
        )
        val leger = food.toAlimentEvLight()
        val web = LignesEnLigne.alimentLeger(ligne(food))
        assertEquals(leger.nom, web.nom)
        assertEquals(leger.brand, web.brand)
        assertEquals(leger.group, web.group)
        assertEquals(leger.typeAliment, web.typeAliment)
        assertEquals(leger.gamme, web.gamme)
        assertEquals(leger.especes, web.especes)
        assertEquals(leger.indicat, web.indicat)
        assertEquals(leger.deprecated, web.deprecated)
        assertEquals(leger.dataB, web.dataB)
    }
}
