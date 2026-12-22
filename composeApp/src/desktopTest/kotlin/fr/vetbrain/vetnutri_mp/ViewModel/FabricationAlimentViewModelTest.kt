package fr.vetbrain.vetnutri_mp.ViewModel

import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Data.Equation
import fr.vetbrain.vetnutri_mp.Data.FiabiliteCinetique
import fr.vetbrain.vetnutri_mp.Data.ModeFormule
import fr.vetbrain.vetnutri_mp.Data.ParametreCinetique
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.ProcedeType
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Enumer.NutrientVitam
import fr.vetbrain.vetnutri_mp.Enumer.Reflevel
import fr.vetbrain.vetnutri_mp.Enumer.UnitReqEnum
import fr.vetbrain.vetnutri_mp.Repository.InMemoryMultiRationExplorationRepository
import fr.vetbrain.vetnutri_mp.RoomRepositories
import fr.vetbrain.vetnutri_mp.Sync.BaseDeTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout

/** Fabrication d'un aliment complet, de la saisie à la fiche enregistrée, sur une base Room. */
@OptIn(ExperimentalCoroutinesApi::class)
class FabricationAlimentViewModelTest {
    private val base = BaseDeTest()
    private val depots = RoomRepositories(base.db)
    private val explorations = InMemoryMultiRationExplorationRepository()

    @BeforeTest fun preparer() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun terminer() {
        Dispatchers.resetMain()
        base.close()
    }

    private fun viewModel() = FabricationAlimentViewModel(
            foodRepository = depots.foodRepository, referenceEvRepository = depots.referenceRepository,
            equationRepository = depots.equationRepository, explorationRepository = explorations,
            biblioRefRepository = depots.biblioRefRepository
    )

    private fun aliment(id: String, vararg v: Pair<Nutrient, Double>) = AlimentEv(uuid = id, nom = id).apply { v.forEach { (n, x) -> setNutrient(n, x) } }

    private val viande = aliment("volaille", NutrientMain.HUMIDITE to 5.0, NutrientMain.PROTEINE to 65.0, NutrientMain.LIPIDE to 13.0,
            NutrientVitam.VITB1 to 0.2, NutrientMain.ENERGIE to 380.0)
    private val riz = aliment("riz", NutrientMain.HUMIDITE to 12.0, NutrientMain.PROTEINE to 7.0, NutrientMain.LIPIDE to 1.0,
            NutrientVitam.VITB1 to 0.1, NutrientMain.ENERGIE to 350.0)
    private val premix = aliment("premix", NutrientMain.HUMIDITE to 0.0, NutrientMain.PROTEINE to 0.0, NutrientMain.LIPIDE to 0.0,
            NutrientVitam.VITB1 to 500.0, NutrientMain.ENERGIE to 0.0)

    private suspend fun installer() {
        listOf(viande, riz, premix).forEach { depots.foodRepository.insertFood(it) }
        val source = BiblioRef(uuid = "ref-seuils", firstAuthor = "Seuils de test", year = 2026)
        depots.biblioRefRepository.insertBiblioRef(source)
        val reference = ReferenceEv(uuid = "ref-chien", nom = "Adulte test", espece = Espece.CHIEN).apply {
            equationBW = Equation(uuid = "eq-bw", equationScript = "BW ^ 0.75", bib = source)
            equationBEE = Equation(uuid = "eq-bee", equationScript = "100 * BW ^ 0.75", bib = source)
            definirNutriment(45.0, NutrientMain.PROTEINE, Reflevel.MIN, UnitReqEnum.PERKCAL, source)
            definirNutriment(0.56, NutrientVitam.VITB1, Reflevel.OPTIMIN, UnitReqEnum.PERKCAL, source)
        }
        depots.equationRepository.saveEquation(reference.equationBW!!)
        depots.equationRepository.saveEquation(reference.equationBEE!!)
        depots.referenceRepository.saveReferenceEv(reference)
    }

    private suspend fun <T : Any> attendre(flux: kotlinx.coroutines.flow.Flow<T?>): T = withTimeout(20_000) { flux.first { it != null }!! }

    private suspend fun FabricationAlimentViewModel.preparer() {
        ouvrir(parametres.value.animaux)
        withTimeout(20_000) { references.first { it.isNotEmpty() } }
        modifierAnimaux { it.copy(espece = Espece.CHIEN, referenceIds = setOf("ref-chien")) }
        listOf(viande, riz, premix).forEach { ajouterMatiere(it) }
        modifierMatiere("volaille") { it.copy(max = 60.0, prix = 1.2) }
        modifierMatiere("riz") { it.copy(prix = 0.4) }
        modifierMatiere("premix") { it.copy(max = 3.0, prix = 5.0) }
        modifier { it.copy(mode = ModeFormule.MOINDRE_COUT) }
        choisirProcede(ProcedeType.CROQUETTES)
    }

    @Test
    fun deLaSaisieALaFiche_avecSesPublications() = runBlocking {
        installer()
        val vm = viewModel()
        vm.preparer()
        assertEquals(emptyList(), vm.problemes())
        vm.lancerCalcul()
        val r = attendre(vm.resultat)
        assertNull(vm.erreur.value)
        // La thiamine baisse à la cuisson, et la formule en tient compte
        assertTrue(r.teneurs.first { it.nutriment == NutrientVitam.VITB1 }.retention < 0.95)

        vm.enregistrerAliment("Croquettes maison", avecPartielles = true, citerPublications = true)
        val fiche = attendre(vm.alimentEnregistre)
        val relue = assertNotNull(depots.foodRepository.getFoodsByUuids(listOf(fiche.uuid))[fiche.uuid])
        assertEquals("Croquettes maison", relue.nom)
        val bibliographie = depots.biblioRefRepository.getAllBiblioRefs().first()
        assertTrue(bibliographie.any { it.firstAuthor.startsWith("DeNoya") && it.year == 2014 })
        // Une seconde copie ne double rien
        vm.effacerMessage()
        vm.copierPublications()
        attendre(vm.message)
        assertEquals(bibliographie.size, depots.biblioRefRepository.getAllBiblioRefs().first().size)
        val csv = vm.csvFabrication()
        assertTrue("Croquettes" !in csv && "DeNoya" in csv && "https://asas.confex.com" in csv, csv.takeLast(600))
    }

    @Test
    fun valeurSaisie_perdSaSourceEtCiteUneReference() = runBlocking {
        installer()
        val dosage = BiblioRef(uuid = "ref-labo", firstAuthor = "Labo", year = 2026, completeRef = "Rapport de dosage")
        depots.biblioRefRepository.insertBiblioRef(dosage)
        val vm = viewModel()
        vm.preparer()
        val b1 = NutrientVitam.VITB1.label
        fun d(p: ParametresFabrication = vm.parametres.value, biblio: List<BiblioRef> = listOf(dosage)) =
                vm.traces(p, biblio).first { it.nutriment == b1 && it.parametre == ParametreCinetique.D }
        val defaut = vm.parametres.value.cinetiques.first { it.nutriment == b1 }

        vm.modifierCinetique(b1) { it.copy(dReference = 120.0) }
        assertEquals(FiabiliteCinetique.SAISIE, vm.parametres.value.cinetiques.first { it.nutriment == b1 }.fiabilite)
        assertTrue(d().sansSource)
        vm.modifierCinetique(b1) { it.copy(biblioRefId = "ref-labo", note = "lot 12") }
        assertFalse(d().sansSource)

        // Enregistrée puis rechargée, la fabrication garde la référence citée
        vm.enregistrerFabrication("Essai")
        attendre(vm.fabricationCourante)
        vm.nouvelleFabrication()
        val uuid = withTimeout(20_000) { vm.fabrications.first { it.isNotEmpty() } }.single().uuid
        vm.chargerFabrication(uuid)
        val rechargee = withTimeout(20_000) { vm.parametres.first { it.matieres.size == 3 } }
        assertEquals("Rapport de dosage", d(rechargee).citation?.completeRef)
        assertEquals("lot 12", d(rechargee).note)

        // La valeur proposée retrouve sa publication
        vm.modifierCinetique(b1) { it.copy(dReference = defaut.dReference) }
        assertEquals(defaut.fiabilite, vm.parametres.value.cinetiques.first { it.nutriment == b1 }.fiabilite)
        assertTrue(d().appuis.isNotEmpty())
    }
}
