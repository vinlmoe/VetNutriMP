package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Data.Equation
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.UserErrors
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

/**
 * Un référentiel en lecture seule (base partagée ou groupe) ne doit être modifié par aucun onglet de
 * l'éditeur : le ViewModel ignore toute écriture, enregistrement silencieux compris.
 */
class NewReferenceEvLectureSeuleTest {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    @AfterTest
    fun fin() {
        AppDispatchers.resetDispatchers()
        thread.close()
    }

    private val ecritures = mutableListOf<String>()
    private var reponse: () -> Boolean = { true }
    private val reference = ReferenceEv(uuid = "ref-partagee", nom = "Référentiel partagé")

    private val repository = Proxy.newProxyInstance(
        ReferenceEvRepositoryInterface::class.java.classLoader,
        arrayOf(ReferenceEvRepositoryInterface::class.java)
    ) { _, methode, _ ->
        when (methode.name) {
            "getById", "getReferenceEvById" -> reference
            "getAll", "getAllReferenceEv" -> listOf(reference)
            "toString" -> "FauxDepot"
            "hashCode" -> 0
            "equals" -> false
            "update", "create" -> { ecritures += methode.name; reponse() }
            else -> {
                ecritures += methode.name
                if (methode.returnType == java.lang.Boolean.TYPE) true
                else if (methode.returnType == Integer.TYPE) 0
                else if (methode.returnType == String::class.java) "" else Unit
            }
        }
    } as ReferenceEvRepositoryInterface

    private suspend fun attendre() = repeat(200) { yield() }

    @Test
    fun aucuneEcritureEnLectureSeule() = runBlocking(thread) {
        AppDispatchers.setDispatchers(io = thread, default = thread, main = thread)
        val vm = NewReferenceEvViewModel(repository)
        vm.initForEdit(reference.uuid)
        attendre()
        vm.setLectureSeule(true)
        val coefficientsAvant = vm.getCoefficientGroup(0).size

        val equation = Equation(uuid = "eq", equationScript = "BW^0.75")
        vm.updateReferenceProperty("nom", "Modifié")
        vm.setEquationBW(equation)
        vm.setEquationBEE(equation)
        vm.setEquationDEcom(equation)
        vm.setEquationDEraw(equation)
        vm.setEquationBWSilently(equation)
        vm.setEquationBEESilently(equation)
        vm.setEquationDEcomSilently(equation)
        vm.setEquationDErawSilently(equation)
        vm.toggleComplementaryEquation(equation)
        vm.updateCoefficientGroupName(0, "Activité")
        vm.addCoefficient(0, "Sportif", 1.2)
        vm.saveReference()
        vm.saveReferenceSilently()
        attendre()

        assertEquals(emptyList(), ecritures)
        assertEquals("Référentiel partagé", vm.currentReference.value.nom)
        assertTrue(vm.currentReference.value.equationBW == null)
        assertEquals(coefficientsAvant, vm.getCoefficientGroup(0).size)

        // Hors lecture seule, l'enregistrement repasse par le dépôt
        vm.setLectureSeule(false)
        vm.setEquationBWSilently(equation)
        attendre()
        assertTrue(ecritures.isNotEmpty())
    }

    /** Flèche retour : l'éditeur ne se ferme que si l'enregistrement a eu lieu, sinon la saisie serait perdue. */
    @Test
    fun retourSeulementApresUnEnregistrementReussi() = runBlocking(thread) {
        AppDispatchers.setDispatchers(io = thread, default = thread, main = thread)
        UserErrors.dismiss()
        val vm = NewReferenceEvViewModel(repository)
        vm.initForEdit(reference.uuid)
        attendre()
        var retours = 0

        reponse = { error("disque plein") }
        vm.saveReferenceSilently { retours++ }
        attendre()
        assertEquals(0, retours)
        assertEquals(translate("enLigne.enregistrementImpossible", "disque plein"), UserErrors.current.value)

        reponse = { false }
        vm.saveReferenceSilently { retours++ }
        attendre()
        assertEquals(0, retours)

        reponse = { true }
        vm.saveReferenceSilently { retours++ }
        vm.saveReferenceSilently { retours++ } // second appui pendant l'enregistrement
        attendre()
        assertEquals(1, retours)

        ecritures.clear()
        vm.updateReferenceProperty("nom", "")
        vm.saveReferenceSilently { retours++ }
        attendre()
        assertEquals(1, retours, "sans nom, rien n'est enregistré : l'écran demande quoi faire")
        assertTrue(ecritures.isEmpty())
        UserErrors.dismiss()
    }
}
