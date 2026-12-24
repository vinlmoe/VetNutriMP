package fr.vetbrain.vetnutri_mp.ViewModel

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import fr.vetbrain.vetnutri_mp.Data.AnimalApi
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.EquationApi
import fr.vetbrain.vetnutri_mp.Data.FichierJson
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.Repository.*
import fr.vetbrain.vetnutri_mp.Service.FileService
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

/**
 * Import d'un lot de copies JSON à la création d'une notation, de bout en bout : préparation,
 * import dans une vraie base Room (en mémoire), rattachement à l'examen et session d'import.
 */
class ImportLotJsonNotationTest {

    private val homeAvant = System.getProperty("user.home")
    private val home = Files.createTempDirectory("vetnutri-lot-json").toFile()
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()

    @AfterTest
    fun fermer() {
        // Base en mémoire laissée ouverte : les ViewModels et les dépôts lisent encore en arrière-plan,
        // et fermer la base pendant une lecture fait planter SQLite (SIGSEGV) avec toute la JVM.
        System.setProperty("user.home", homeAvant)
        home.deleteRecursively()
    }

    private fun copie(uuid: String, examen: String? = null, exercice: String? = null, etudiant: String? = null): String =
            Json { encodeDefaults = true }.encodeToString(ApiEnvelope.serializer(), ApiEnvelope(
                    version = "3", generatedAtEpochMs = 0,
                    animals = listOf(AnimalApi(uuid = uuid, name = "Copie $uuid", isDead = false, sexId = 0, specieId = "CHIEN",
                            ownerName = "", breed = "", summary = "", exam = examen != null,
                            examStudentNumber = examen, examExerciseId = exercice, examStudentId = etudiant))
            ))

    @Test
    fun lotJson_importeRattacheEtJournalise() = runBlocking {
        // Le cache des sessions d'import est écrit sous le dossier personnel : dossier jetable
        System.setProperty("user.home", home.absolutePath)
        val animaux = DatabaseAnimalRepository(db.animalDao(), db.foodDao(), db.nutrientValueDao())
        val aliments = DatabaseFoodRepository(db.foodDao(), db.nutrientValueDao(), db.customNutrientDao(), db.alimentBiblioRefDao(),
                db.biblioRefDao(), db.energyPerSpeciesDao())
        val exportImport = ExportImportRepository(
                animalRepository = animaux, foodRepository = aliments,
                equationRepository = DatabaseEquationRepository(db.equationDao(), db.biblioRefDao()),
                referenceRepository = DatabaseReferenceEvRepository(db.referenceEvDao(), db.equationDao(), db.biblioRefDao()),
                biblioRepository = DatabaseBiblioRefRepository(db.biblioRefDao()),
                consultationRepository = DatabaseConsultationRepository(db.consultationDao(), aliments),
                recipeRepository = DatabaseRecipeRepository(db.recipeDao(), db.foodDao()),
                conseilRepository = DatabaseConseilRepository(db.htmlSectionDao())
        )
        val vm = ExamGradingViewModel(DatabaseExamGradingRepository(db.examGradingDao()), exportImport, FileService())

        val fini = CompletableDeferred<Unit>()
        vm.importerLotJson(
                listOf(
                        FichierJson("22042.json", copie("c1")),                                  // sans examen : rattachée
                        FichierJson("deja.json", "{\"record\": ${copie("c2", "NUT", "EX", "22001")}}"), // jsonbin, déjà rattachée
                        FichierJson("autre.json", copie("c3", "AUTRE", "EX9", "7")),             // autre examen : laissée
                        FichierJson("faux.json", "pas du json")                                  // erreur
                ),
                examId = "NUT", exerciseId = "EX", rattacher = true
        ) { fini.complete(Unit) }
        withTimeout(30_000) { fini.await() }

        val c1 = assertNotNull(animaux.getAnimalById("c1"))
        assertEquals("NUT", c1.examStudentNumber)
        assertEquals("EX", c1.examExerciseId)
        assertEquals("22042", c1.examStudentId)
        assertEquals("22001", animaux.getAnimalById("c2")?.examStudentId)
        assertEquals("AUTRE", animaux.getAnimalById("c3")?.examStudentNumber)

        val session = assertNotNull(vm.lastImportSession.value)
        assertEquals(3, session.successCount)
        assertEquals(1, session.errorCount)
        assertEquals("faux.json", session.entries.single { !it.success }.binId)
        // La session est aussi conservée dans l'historique de l'examen
        assertEquals(1, vm.importSessionHistory.value.size)
    }

    @Test
    fun lotJson_neReecritPasUneEquationDeLEnseignant() = runBlocking {
        System.setProperty("user.home", home.absolutePath)
        val animaux = DatabaseAnimalRepository(db.animalDao(), db.foodDao(), db.nutrientValueDao())
        val aliments = DatabaseFoodRepository(db.foodDao(), db.nutrientValueDao(), db.customNutrientDao(), db.alimentBiblioRefDao(),
                db.biblioRefDao(), db.energyPerSpeciesDao())
        val equations = DatabaseEquationRepository(db.equationDao(), db.biblioRefDao())
        val exportImport = ExportImportRepository(
                animalRepository = animaux, foodRepository = aliments,
                equationRepository = equations,
                referenceRepository = DatabaseReferenceEvRepository(db.referenceEvDao(), db.equationDao(), db.biblioRefDao()),
                biblioRepository = DatabaseBiblioRefRepository(db.biblioRefDao()),
                consultationRepository = DatabaseConsultationRepository(db.consultationDao(), aliments),
                recipeRepository = DatabaseRecipeRepository(db.recipeDao(), db.foodDao()),
                conseilRepository = DatabaseConseilRepository(db.htmlSectionDao())
        )
        fun equation(uuid: String, script: String) = EquationApi(uuid = uuid, name = uuid, specie = "CHIEN",
                kind = "ENERGYNEED", nutrient = null, script = script, variables = emptyList(), ratio = false)
        fun enveloppe(animal: String, vararg eq: EquationApi) = Json { encodeDefaults = true }.encodeToString(
                ApiEnvelope.serializer(), ApiEnvelope(version = "3", generatedAtEpochMs = 0,
                animals = listOf(AnimalApi(uuid = animal, name = animal, isDead = false, sexId = 0, specieId = "CHIEN",
                        ownerName = "", breed = "", summary = "")),
                equations = eq.toList()))
        // Référence bibliographique par défaut du catalogue (citée par les équations importées)
        val parDefaut = fr.vetbrain.vetnutri_mp.Data.BiblioRef(uuid = "default-biblio")
        DatabaseBiblioRefRepository(db.biblioRefDao()).insertBiblioRef(parDefaut)
        // L'équation de l'enseignant
        equations.saveEquation(fr.vetbrain.vetnutri_mp.Data.Equation(uuid = "eq-bee", name = "BEE", equationScript = "130*BW^0.75", bib = parDefaut))
        assertEquals("130*BW^0.75", equations.getEquationById("eq-bee")?.equationScript)

        // Une copie reprend son identifiant avec un autre calcul, et apporte une équation inconnue
        val vm = ExamGradingViewModel(DatabaseExamGradingRepository(db.examGradingDao()), exportImport, FileService())
        val fini = CompletableDeferred<Unit>()
        vm.importerLotJson(
                listOf(FichierJson("pirate.json", enveloppe("c9", equation("eq-bee", "1"), equation("eq-neuve", "2*BW")))),
                examId = "NUT", exerciseId = "EX", rattacher = true
        ) { fini.complete(Unit) }
        withTimeout(30_000) { fini.await() }

        assertNotNull(animaux.getAnimalById("c9"))
        assertEquals("130*BW^0.75", equations.getEquationById("eq-bee")?.equationScript, "équation connue : citée, jamais réécrite")
        assertEquals("2*BW", equations.getEquationById("eq-neuve")?.equationScript)
    }
}
