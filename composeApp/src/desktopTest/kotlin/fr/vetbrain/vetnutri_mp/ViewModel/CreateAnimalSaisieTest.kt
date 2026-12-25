package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Data.TypeAnimalTroupeau
import fr.vetbrain.vetnutri_mp.Repository.InMemoryAnimalRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate

/** Création d'un animal : nom obligatoire, date de naissance facultative, jamais inventée. */
@OptIn(ExperimentalCoroutinesApi::class)
class CreateAnimalSaisieTest {
    private val depot = InMemoryAnimalRepository()

    @BeforeTest fun preparer() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun terminer() = Dispatchers.resetMain()

    private fun CreateAnimalViewModel.nommer(nom: String) = updateAnimal(animal.value.copy(nom = nom))

    @Test
    fun sansDate_enregistreSansEnInventerUne() = runTest {
        val vm = CreateAnimalViewModel(depot)
        assertEquals("", vm.texteDateNaissance.value)
        vm.nommer("Filou")
        vm.saveAnimal()
        assertTrue(vm.saveSuccess.value)
        assertNull(depot.getAllAnimals().single().birthdate)
    }

    @Test
    fun sexeNonChoisi_resteNonPrecise() = runTest {
        val vm = CreateAnimalViewModel(depot)
        assertNull(vm.animal.value.sexe())
        vm.nommer("Filou")
        vm.saveAnimal()
        assertNull(depot.getAllAnimals().single().sexe())
        vm.resetAnimal()
        assertNull(vm.animal.value.sexe())
    }

    @Test
    fun sansNom_refuseJusquALaSaisie() = runTest {
        val vm = CreateAnimalViewModel(depot)
        vm.nommer("  ")
        vm.saveAnimal()
        assertTrue(vm.nomManquant.value)
        assertEquals(0, depot.getAllAnimals().size)
        vm.nommer("Filou")
        assertFalse(vm.nomManquant.value)
        vm.saveAnimal()
        assertEquals(1, depot.getAllAnimals().size)
    }

    @Test
    fun dateIllisible_bloqueEtNeGardePasLAncienne() = runTest {
        val vm = CreateAnimalViewModel(depot)
        vm.nommer("Filou")
        vm.saisirDateNaissance("05/03/2020")
        vm.saisirDateNaissance("45/13/2020")
        assertTrue(vm.dateInvalide.value)
        assertNull(vm.animal.value.birthdate)
        vm.saveAnimal()
        assertEquals(0, depot.getAllAnimals().size)
        // Champ vidé : la date redevient simplement absente
        vm.saisirDateNaissance("")
        assertFalse(vm.dateInvalide.value)
        vm.saisirDateNaissance("05/03/2020")
        vm.saveAnimal()
        assertEquals(LocalDate(2020, 3, 5), depot.getAllAnimals().single().birthdate)
    }

    @Test
    fun troupeau_laDateMasqueeNeBloquePas_etNouveauFormulairePropre() = runTest {
        val vm = CreateAnimalViewModel(depot)
        vm.saisirDateNaissance("abc")
        vm.updateAnimal(vm.animal.value.copy(nom = "Étable", typesTroupeau = mutableListOf<TypeAnimalTroupeau>()))
        vm.saveAnimal()
        assertEquals(1, depot.getAllAnimals().size)
        vm.resetAnimal()
        assertEquals("", vm.texteDateNaissance.value)
        assertFalse(vm.dateInvalide.value)
        assertFalse(vm.nomManquant.value)
    }
}
