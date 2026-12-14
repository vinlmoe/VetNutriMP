package fr.vetbrain.vetnutri_mp.Examens

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import fr.vetbrain.vetnutri_mp.Data.AnimalApi
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.ConsultationApi
import fr.vetbrain.vetnutri_mp.Data.FoodApi
import fr.vetbrain.vetnutri_mp.Data.RationApi
import fr.vetbrain.vetnutri_mp.Data.RationItemApi
import fr.vetbrain.vetnutri_mp.Data.WeightEntryApi
import fr.vetbrain.vetnutri_mp.Data.notesAPublier
import fr.vetbrain.vetnutri_mp.Data.prefixeCopieRemise
import fr.vetbrain.vetnutri_mp.Data.remiseDeLAnimal
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.EnLigne.ClientApiEnLigne
import fr.vetbrain.vetnutri_mp.Repository.DatabaseAnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseBiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseConseilRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseConsultationRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseEquationRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseExamGradingRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseFoodRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseRecipeRepository
import fr.vetbrain.vetnutri_mp.Repository.DatabaseReferenceEvRepository
import fr.vetbrain.vetnutri_mp.Repository.ExportImportRepository
import fr.vetbrain.vetnutri_mp.Service.FileService
import fr.vetbrain.vetnutri_mp.Sync.MemoireSessionStore
import fr.vetbrain.vetnutri_mp.Sync.SyncApiClient
import fr.vetbrain.vetnutri_mp.Sync.SyncException
import fr.vetbrain.vetnutri_mp.ViewModel.ExamGradingViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.ExamensEnLigneViewModel
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json

/**
 * Notation d'examen en ligne, de bout en bout contre un faux serveur : l'enseignant (application
 * installée, [SyncApiClient]) crée l'école, la clé « etudiant » et l'examen ; l'étudiant (version
 * web, [ClientApiEnLigne]) s'inscrit, rend sa copie depuis le dialogue (puis la remplace) ;
 * l'enseignant charge les copies remises dans sa base (Room en mémoire), note et publie ;
 * l'étudiant ne voit sa note qu'après la publication.
 */
class ExamensEnLigneTest {

    private val serveur = FauxServeurExamens()
    private val homeAvant = System.getProperty("user.home")
    private val home = Files.createTempDirectory("vetnutri-examens").toFile()
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @AfterTest
    fun fermer() {
        db.close()
        System.setProperty("user.home", homeAvant)
        home.deleteRecursively()
    }

    private suspend fun enseignant(): ServiceExamens {
        val api = SyncApiClient(serveur.client(), "http://127.0.0.1:8080", MemoireSessionStore())
        api.connecter("prof@test.invalid", "secret")
        return ClientExamens(api)
    }

    private suspend fun etudiant(email: String = "eleve@test.invalid"): ServiceExamens {
        val api = ClientApiEnLigne(serveur.client(), "http://127.0.0.1:8080")
        api.connecter(email, "secret")
        return ClientExamens(api)
    }

    /** Export JSON de l'animal de l'étudiant : deux consultations, un aliment personnel. */
    private fun exportAnimal(nomRation: String = "Ration A"): String = json.encodeToString(ApiEnvelope.serializer(), ApiEnvelope(
            version = "3", generatedAtEpochMs = 0,
            animals = listOf(AnimalApi(
                    uuid = "animal-etudiant", name = "Rex", isDead = false, sexId = 1, specieId = "CHIEN",
                    ownerName = "", breed = "", summary = "",
                    weights = listOf(WeightEntryApi("pesee-1", LocalDate(2026, 12, 1), 12.5)),
                    consultations = listOf(
                            ConsultationApi(uuid = "consult-1", date = LocalDate(2026, 12, 1), rations = listOf(
                                    RationApi(uuid = "ration-1", consultationId = "consult-1", name = nomRation, coef = 1.0,
                                            isCurrent = true, number = 1, specie = "CHIEN", isRecipe = false, description = "",
                                            items = listOf(RationItemApi("ligne-1", "aliment-perso", 120.0, 1.0)))
                            )),
                            ConsultationApi(uuid = "consult-2", date = LocalDate(2026, 12, 5))
                    )
            )),
            foods = listOf(FoodApi(uuid = "aliment-perso", name = "Pâtée maison"))
    ))

    @Test
    fun parcoursCompletRemiseNotationPublication() = runBlocking<Unit> {
        System.setProperty("user.home", home.absolutePath)
        val prof = enseignant()
        val ecole = prof.creerEcole("École vétérinaire")
        val cle = prof.creerCleEtudiants(ecole.id, 30, 100)
        val examen = prof.creerExamen(ecole.id, SaisieExamen(
                examCode = "NUT1", exerciseCode = "EX1", title = "Ration d'entretien",
                opensAt = "2026-12-13T08:00:00Z", closesAt = "2026-12-13T18:00:00Z", status = EtatExamen.PUBLIE
        ))
        assertTrue(examen.open)

        // L'étudiant s'inscrit avec la clé : il n'est pas membre de l'école
        val eleve = etudiant()
        assertEquals("École vétérinaire", eleve.rejoindreEcole(cle.key))
        assertTrue(eleve.ecolesEnseignant().isEmpty())
        eleve.definirNumeroEtudiant(ecole.id, "22042")

        // Remise depuis le dialogue « Rendre ma copie » : seule la consultation choisie part
        val vm = ExamensEnLigneViewModel({ eleve }, Dispatchers.Default)
        vm.chargerEtudiant().join()
        assertEquals(listOf(examen.id), vm.ecran.value.examensOuverts.map { it.id })
        vm.rendreCopie(examen.id, "consult-1", "22042") { exportAnimal() }.join()
        assertNull(vm.ecran.value.erreur)
        assertEquals(1, vm.ecran.value.remiseFaite?.submission?.attempt)
        val rendue = json.decodeFromString(ApiEnvelope.serializer(), assertNotNull(serveur.copieDe("eleve@test.invalid")))
        val animalRendu = rendue.animals.single()
        assertEquals(listOf("consult-1"), animalRendu.consultations.map { it.uuid })
        assertEquals("NUT1", animalRendu.examStudentNumber)
        assertEquals("EX1", animalRendu.examExerciseId)
        assertEquals("22042", animalRendu.examStudentId)

        // L'enseignant charge les copies dans sa base : identifiants propres à la remise
        val animaux = DatabaseAnimalRepository(db.animalDao(), db.foodDao(), db.nutrientValueDao())
        val aliments = DatabaseFoodRepository(db.foodDao(), db.nutrientValueDao(), db.customNutrientDao(), db.alimentBiblioRefDao(),
                db.biblioRefDao(), db.energyPerSpeciesDao())
        val references = DatabaseReferenceEvRepository(db.referenceEvDao(), db.equationDao(), db.biblioRefDao())
        val exportImport = ExportImportRepository(
                animalRepository = animaux, foodRepository = aliments,
                equationRepository = DatabaseEquationRepository(db.equationDao(), db.biblioRefDao()),
                referenceRepository = references,
                biblioRepository = DatabaseBiblioRefRepository(db.biblioRefDao()),
                consultationRepository = DatabaseConsultationRepository(db.consultationDao(), aliments),
                recipeRepository = DatabaseRecipeRepository(db.recipeDao(), db.foodDao()),
                conseilRepository = DatabaseConseilRepository(db.htmlSectionDao())
        )
        val notation = ExamGradingViewModel(DatabaseExamGradingRepository(db.examGradingDao()), exportImport, FileService(),
                aliments, references, animaux)
        notation.choisirExamen("nut1", "ex1")
        notation.chercherExamenEnLigne(prof, "nut1", "ex1")
        val trouve = withTimeout(30_000) { notation.examenEnLigne.first { it != null } }!!
        assertEquals(examen.id, trouve.examen.id)

        suspend fun charger() {
            val fini = CompletableDeferred<Unit>()
            notation.chargerCopiesEnLigne(prof) { fini.complete(Unit) }
            withTimeout(30_000) { fini.await() }
        }
        charger()
        val remise1 = serveur.remises.single()
        val idAnimal1 = prefixeCopieRemise(remise1.id, 1) + "animal-etudiant"
        val importe = assertNotNull(animaux.getAnimalById(idAnimal1))
        assertEquals(remise1.id, remiseDeLAnimal(importe.uuid))
        assertEquals("nut1", importe.examStudentNumber)
        assertEquals("22042", importe.examStudentId)
        assertNotNull(aliments.getFoodById(prefixeCopieRemise(remise1.id, 1) + "aliment-perso"))
        assertEquals(1, notation.lastImportSession.value?.successCount)

        // Avant la publication, l'étudiant ne voit pas de note
        prof.enregistrerNotes(ecole.id, examen.id, listOf(NoteAEnvoyer(remise1.id, 14.0, 20.0,
                listOf(DetailNotePubliee("Énergie", 5.0, 5.0, true)))))
        assertNull(eleve.examensEtudiant().single().result)

        // Nouvelle remise avant la clôture : elle remplace la précédente (remise 2)
        vm.rendreCopie(examen.id, "consult-1", null) { exportAnimal("Ration B") }.join()
        assertEquals(2, vm.ecran.value.remiseFaite?.submission?.attempt)
        assertEquals(1, serveur.remises.size)

        // Rechargement : l'ancienne copie est retirée, la nouvelle importée ; un second
        // rechargement ne réécrit rien
        charger()
        assertNull(animaux.getAnimalById(idAnimal1))
        val idAnimal2 = prefixeCopieRemise(remise1.id, 2) + "animal-etudiant"
        assertNotNull(animaux.getAnimalById(idAnimal2))
        charger()
        assertEquals(1, animaux.getAllAnimals().count { remiseDeLAnimal(it.uuid) == remise1.id })

        // Publication : l'étudiant voit sa note, marquée comme portant sur l'ancienne remise
        prof.publierNotes(ecole.id, examen.id, true)
        val note = assertNotNull(eleve.examensEtudiant().single().result)
        assertEquals(14.0, note.score)
        assertEquals("Énergie", note.detail.single().label)
        assertTrue(note.outdated)
        prof.enregistrerNotes(ecole.id, examen.id, listOf(NoteAEnvoyer(remise1.id, 16.0, 20.0)))
        assertFalse(assertNotNull(eleve.examensEtudiant().single().result).outdated)

        // Dépublication : la note n'est plus visible
        prof.publierNotes(ecole.id, examen.id, false)
        assertNull(eleve.examensEtudiant().single().result)
        // L'enseignant voit l'étudiant inscrit et son numéro
        assertEquals("22042", prof.etudiants(ecole.id).single().studentNumber)
    }

    @Test
    fun remiseRefuseeHorsPeriodeEtExamenBrouillonInvisible() = runBlocking<Unit> {
        val prof = enseignant()
        val ecole = prof.creerEcole("École")
        val cle = prof.creerCleEtudiants(ecole.id, 30, 10)
        val brouillon = prof.creerExamen(ecole.id, SaisieExamen("E", "X0", "Brouillon",
                opensAt = "2026-12-13T08:00:00Z", closesAt = "2026-12-13T18:00:00Z"))
        val examen = prof.creerExamen(ecole.id, SaisieExamen("E", "X1", "Examen",
                opensAt = "2026-12-14T08:00:00Z", closesAt = "2026-12-14T18:00:00Z", status = EtatExamen.PUBLIE))
        val eleve = etudiant()
        eleve.rejoindreEcole(cle.key)
        assertEquals(listOf(examen.id), eleve.examensEtudiant().map { it.id })
        assertFalse(brouillon.id in eleve.examensEtudiant().map { it.id })

        val copie = fr.vetbrain.vetnutri_mp.Data.preparerCopieARendre(exportAnimal(), "consult-1", "E", "X1", null)
        // Pas encore ouvert
        assertFailsWith<SyncException> { eleve.rendreCopie(examen.id, copie, null) }
        // Ouvert : accepté
        serveur.maintenant = Instant.parse("2026-12-14T09:00:00Z")
        assertEquals(1, eleve.rendreCopie(examen.id, copie, null).submission?.attempt)
        // Clos manuellement par l'enseignant : refusé
        prof.modifierExamen(ecole.id, examen.id, SaisieExamen("E", "X1", "Examen",
                opensAt = examen.opensAt, closesAt = examen.closesAt, status = EtatExamen.CLOS, rowVersion = examen.rowVersion))
        assertFailsWith<SyncException> { eleve.rendreCopie(examen.id, copie, null) }
        // Modification sur une version périmée : conflit
        assertFailsWith<SyncException> {
            prof.modifierExamen(ecole.id, examen.id, SaisieExamen("E", "X1", "Examen",
                    opensAt = examen.opensAt, closesAt = examen.closesAt, rowVersion = examen.rowVersion))
        }

        // Un autre étudiant, non inscrit, ne voit rien ; l'étudiant n'accède pas aux examens de l'école
        val autre = etudiant("autre@test.invalid")
        assertTrue(autre.examensEtudiant().isEmpty())
        assertFailsWith<SyncException> { eleve.examens(ecole.id) }
        assertFailsWith<SyncException> { eleve.copiesRemises(ecole.id, examen.id, true) }
    }

    @Test
    fun ecranSansCompteIndisponible() = runBlocking<Unit> {
        val vm = ExamensEnLigneViewModel({ null }, Dispatchers.Default)
        vm.charger().join()
        assertEquals(false, vm.ecran.value.disponible)
    }

    @Test
    fun notesAPublierNeRetientQueLesCopiesEnLigne() {
        val id = "remise-00000000000000000000000000001"
        val grades = listOf(
                fr.vetbrain.vetnutri_mp.Data.ExamGrade(examId = "E", exerciseId = "X", studentId = "a", animalId = prefixeCopieRemise(id, 2) + "animal",
                        animalName = "Rex", consultationId = "c", autoScore = 12.0, manualScore = 13.0, finalScore = 13.0,
                        detail = fr.vetbrain.vetnutri_mp.Data.ExamGradeDetail()),
                fr.vetbrain.vetnutri_mp.Data.ExamGrade(examId = "E", exerciseId = "X", studentId = "b", animalId = "animal-importe-a-la-main",
                        animalName = "Max", consultationId = "c", autoScore = 10.0, manualScore = null, finalScore = 10.0,
                        detail = fr.vetbrain.vetnutri_mp.Data.ExamGradeDetail())
        )
        val notes = notesAPublier(grades, null) { it.toString() }
        assertEquals(listOf(id), notes.map { it.submissionId })
        assertEquals(13.0, notes.single().score)
        assertEquals(20.0, notes.single().maxScore)
    }

    @Test
    fun copieRemiseReidentifieeEtFichesConnuesRetirees() {
        val id = "remise-00000000000000000000000000007"
        val export = exportAnimal()
        val prete = fr.vetbrain.vetnutri_mp.Data.preparerCopieRemise(
                CopieRemise(id = id, studentUserId = "u", displayName = "Élève", attempt = 3, copy = export),
                "NUT", "EX", alimentsConnus = setOf("aliment-perso"), referencesConnues = emptySet())
        val env = json.decodeFromString(ApiEnvelope.serializer(), assertNotNull(prete.json))
        val p = prefixeCopieRemise(id, 3)
        val animal = env.animals.single()
        assertEquals(p + "animal-etudiant", prete.animalId)
        assertEquals(listOf(p + "pesee-1"), animal.weights.map { it.uuid })
        assertEquals(listOf(p + "consult-1", p + "consult-2"), animal.consultations.map { it.uuid })
        val ration = animal.consultations.first().rations.single()
        assertEquals(p + "consult-1", ration.consultationId)
        // Aliment déjà connu de l'enseignant : cité tel quel, pas réimporté
        assertEquals("aliment-perso", ration.items.single().foodId)
        assertTrue(env.foods.isEmpty())
        assertEquals("Élève", animal.examStudentId)
        assertEquals(id, remiseDeLAnimal(animal.uuid))
        assertNull(remiseDeLAnimal("copie-court"))
        assertNotNull(fr.vetbrain.vetnutri_mp.Data.preparerCopieRemise(CopieRemise(id = id, studentUserId = "u", copy = "{}"),
                "NUT", "EX", emptySet(), emptySet()).erreur)
    }

    @Test
    fun datesSaisiesEnHeureLocale() {
        val paris = kotlinx.datetime.TimeZone.of("Europe/Paris")
        assertEquals("2026-12-13T07:30:00Z", DatesExamens.versIso("2026-12-13 08:30", paris))
        assertEquals("2026-12-13 08:30", DatesExamens.versLocal("2026-12-13T07:30:00Z", paris))
        assertNull(DatesExamens.versIso("13/12/2026", paris))
    }
}
