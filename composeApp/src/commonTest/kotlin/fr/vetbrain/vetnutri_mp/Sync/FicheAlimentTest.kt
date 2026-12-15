package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.ComparaisonFiche
import fr.vetbrain.vetnutri_mp.Data.NatureChangement
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive

/** Lignes de fiche d'un aliment saisi : seules les corrections ressortent de la comparaison. */
class FicheAlimentTest {

    private fun aliment(): AlimentEv = AlimentEv().copy(uuid = "f-1", nom = "Croquettes", brand = "Marque", especes = mutableListOf("chien")).also {
        it.setNutrient(NutrientMain.PROTEINE, 25.0)
        it.setNutrient(NutrientMain.LIPIDE, 12.0)
    }

    @Test
    fun lAlimentNonModifieNeDonneAucunEcart() {
        val lignes = FicheAliment.lignes(aliment())
        assertEquals("f-1", lignes["FOOD"]!!.single()["uuid"]!!.jsonPrimitive.content)
        assertEquals(2, lignes["NUTRIENT_VALUES"]!!.size)
        assertEquals(1, lignes["ESPECES_ALIMENTS"]!!.size)
        assertTrue(ComparaisonFiche.comparer("FOOD", lignes, FicheAliment.lignes(aliment())).isEmpty())
    }

    @Test
    fun lesCorrectionsSaisiesRessortentSeules() {
        val saisi = aliment().copy(brand = "Autre marque", especes = mutableListOf("chien", "chat")).also {
            it.setNutrient(NutrientMain.PROTEINE, 27.5)
        }
        val ecarts = ComparaisonFiche.comparer("FOOD", FicheAliment.lignes(aliment()), FicheAliment.lignes(saisi))
        assertEquals(4, ecarts.size, ecarts.toString())
        // La ligne FOOD porte aussi la liste des espèces (especesJson), comme à l'enregistrement
        assertEquals(setOf("brand", "especesJson"), ecarts.filter { it.table == "FOOD" }.map { it.colonne }.toSet())
        val proteines = ecarts.single { it.table == "NUTRIENT_VALUES" }
        assertEquals(25.0, proteines.avant!!.jsonPrimitive.double)
        assertEquals(27.5, proteines.apres!!.jsonPrimitive.double)
        assertEquals(NatureChangement.AJOUTEE, ecarts.single { it.table == "ESPECES_ALIMENTS" }.nature)
    }

    @Test
    fun retirerDuMarcheNeToucheNiLesEspecesNiLeReste() {
        // Fiche partagée écrite « CHIEN » ; l'écran connaît l'espèce par son identifiant « 0 ».
        for (ecrite in listOf("CHIEN", "CHAT", "chien", "0", "DOG")) {
            val ouvert = aliment().copy(especes = mutableListOf(ecrite))
            val choisie = Espece.getFromString(ecrite)!!
            val saisi = ouvert.copy(
                    deprecated = true,
                    especes = FicheAliment.especesPourRevision(ouvert.especes, listOf(choisie)).toMutableList(),
            ).also { a -> ouvert.valMap.forEach { (n, v) -> a.valMap[n] = v } }
            val ecarts = ComparaisonFiche.comparer("FOOD", FicheAliment.lignes(ouvert), FicheAliment.lignes(saisi))
            assertEquals(listOf("deprecated"), ecarts.map { it.colonne }, "$ecrite : $ecarts")
        }
        // Une espèce ajoutée s'écrit par son identifiant, la première reste telle quelle
        assertEquals(listOf("CHIEN", "1"), FicheAliment.especesPourRevision(listOf("CHIEN"), listOf(Espece.CHIEN, Espece.CHAT)))
    }
}
