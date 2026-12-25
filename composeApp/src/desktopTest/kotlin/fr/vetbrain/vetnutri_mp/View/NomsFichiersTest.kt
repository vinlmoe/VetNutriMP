package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import kotlin.test.Test
import kotlin.test.assertEquals

/** Noms proposés pour les fichiers d'un animal : lisibles, sans caractère qui en ferait un dossier. */
class NomsFichiersTest {

    @Test
    fun nomDuFichierDUnAnimal() {
        assertEquals("250268_Medor-du-Val_export.json", nomFichierAnimal(AnimalEv(id = "250268", nom = "Médor-du-Val")))
        assertEquals("Rex_Max_export.json", nomFichierAnimal(AnimalEv(id = " ", nom = "Rex/Max")))
        assertEquals("animal_export.json", nomFichierAnimal(AnimalEv()))
    }

    @Test
    fun accentsRetiresCasseGardee() = assertEquals("Oeuf a la creme, Etable", Recherche.sansAccents("Œuf à la crème, Étable"))
}
