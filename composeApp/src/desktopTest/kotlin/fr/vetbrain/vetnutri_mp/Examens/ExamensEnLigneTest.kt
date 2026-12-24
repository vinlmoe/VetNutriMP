package fr.vetbrain.vetnutri_mp.Examens

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import fr.vetbrain.vetnutri_mp.Data.AnimalApi
import fr.vetbrain.vetnutri_mp.Data.ApiEnvelope
import fr.vetbrain.vetnutri_mp.Data.BiblioRefApi
import fr.vetbrain.vetnutri_mp.Data.EquationApi
import fr.vetbrain.vetnutri_mp.Data.ReferenceCoefficientApi
import fr.vetbrain.vetnutri_mp.Data.ReferenceEvApi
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
        // Base en mémoire laissée ouverte : les ViewModels et les dépôts lisent encore en arrière-plan,
        // et fermer la base pendant une lecture fait planter SQLite (SIGSEGV) avec toute la JVM.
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

        // L'enseignant garde les copies dans une archive
        var archive: Pair<String, ByteArray>? = null
        val vmProf = ExamensEnLigneViewModel({ prof }, Dispatchers.Default) { contenu, nom -> archive = nom to contenu; true }
        vmProf.charger().join()
        vmProf.telechargerCopies(vmProf.ecran.value.examens.single()).join()
        assertNull(vmProf.ecran.value.erreur)
        assertEquals("copies_NUT1_EX1.zip", archive!!.first)
        assertEquals(2, lireZip(archive!!.second).size)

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
        notation.chercherExamenEnLigne(prof, "nut1", "ex1", espaceOuvertId = ecole.id)
        val trouve = withTimeout(30_000) { notation.examenEnLigne.first { it != null } }!!
        assertEquals(examen.id, trouve.examen.id)
        assertTrue(trouve.dansEspaceOuvert)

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
        // Identifiant de l'étudiant : son numéro déclaré, accolé au courriel de son compte
        assertEquals("22042 (eleve@test.invalid)", importe.examStudentId)
        assertNotNull(aliments.getFoodById(prefixeCopieRemise(remise1.id, 1) + "aliment-perso"))
        assertEquals(1, notation.lastImportSession.value?.successCount)

        // Avant la publication, l'étudiant ne voit pas de note
        prof.enregistrerNotes(ecole.id, examen.id, listOf(NoteAEnvoyer(remise1.id, 1, 14.0, 20.0,
                listOf(DetailNotePubliee("Énergie", 5.0, 5.0, true)))))
        assertNull(eleve.examensEtudiant().single().result)
        // Publication refusée tant que l'examen accepte des copies
        assertFailsWith<SyncException> { prof.publierNotes(ecole.id, examen.id, true) }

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

        // Une remise que le serveur n'a pas encore reçue ne peut pas être notée
        assertFailsWith<SyncException> { prof.enregistrerNotes(ecole.id, examen.id, listOf(NoteAEnvoyer(remise1.id, 3, 1.0, 20.0))) }
        // La note de la remise 1, renvoyée après la remise 2, reste celle de la remise 1
        assertEquals(1, prof.enregistrerNotes(ecole.id, examen.id, listOf(NoteAEnvoyer(remise1.id, 1, 14.0, 20.0,
                listOf(DetailNotePubliee("Énergie", 5.0, 5.0, true))))).outdated)

        // Publication après la clôture : l'étudiant voit sa note, marquée comme portant sur l'ancienne remise
        serveur.maintenant = Instant.parse("2026-12-13T19:00:00Z")
        prof.publierNotes(ecole.id, examen.id, true)
        val note = assertNotNull(eleve.examensEtudiant().single().result)
        assertEquals(14.0, note.score)
        assertEquals("Énergie", note.detail.single().label)
        assertTrue(note.outdated)
        assertEquals(0, prof.enregistrerNotes(ecole.id, examen.id, listOf(NoteAEnvoyer(remise1.id, 2, 16.0, 20.0))).outdated)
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
    fun examenReserveAUnGroupe() = runBlocking<Unit> {
        val prof = enseignant()
        val ecole = prof.creerEcole("École")
        // Serveur sans groupes (404) : l'écran s'ouvre, rien à proposer
        val vm = ExamensEnLigneViewModel({ prof }, Dispatchers.Default)
        vm.charger().join()
        assertNull(vm.ecran.value.erreur)
        assertEquals(emptyList(), vm.ecran.value.groupes)
        serveur.groupes = listOf(GroupeEtudiants("g1", "A3", 12), GroupeEtudiants("g2", "A4", 8))
        assertEquals(listOf("A3", "A4"), prof.groupes(ecole.id).map { it.name })

        val saisie = SaisieExamen("E", "X1", "Examen", opensAt = "2026-12-14T08:00:00Z", closesAt = "2026-12-14T18:00:00Z")
        val examen = prof.creerExamen(ecole.id, saisie.copy(groupIds = groupesAEnvoyer(null, true, setOf("g1"))))
        assertEquals(listOf("g1"), examen.groupIds)

        // Réservation non touchée : rien ne part, elle reste
        assertNull(groupesAEnvoyer(examen, true, setOf("g1")))
        val garde = prof.modifierExamen(ecole.id, examen.id, saisie.copy(title = "Autre", rowVersion = examen.rowVersion))
        assertEquals(listOf("g1"), garde.groupIds)
        assertEquals(listOf("g2"), groupesAEnvoyer(garde, true, setOf("g2")))
        // Ouvert à toute l'école : liste vide, seulement s'il était réservé
        assertEquals(emptyList(), groupesAEnvoyer(garde, false, setOf("g1")))
        assertNull(groupesAEnvoyer(null, false, emptySet()))
        val ouvert = prof.modifierExamen(ecole.id, examen.id, saisie.copy(rowVersion = garde.rowVersion, groupIds = emptyList()))
        assertFalse(ouvert.groupRestricted)
    }

    private fun lireZip(contenu: ByteArray): Map<String, String> = java.util.zip.ZipInputStream(contenu.inputStream()).use { zip ->
        generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
    }

    @Test
    fun archiveDesCopiesAuxNomsSursEtUniques() {
        fun copie(id: String, nom: String?, numero: String? = null, contenu: String? = "{}") =
                fr.vetbrain.vetnutri_mp.Examens.CopieRemise(id, "u$id", nom, "$id@test.invalid", numero, copy = contenu)
        val fichiers = lireZip(ArchiveCopies.creer(
                listOf(copie("1", "Zoé Dû", "42"), copie("2", "zoé dû", "42"), copie("3", "../../etc/passwd"), copie("4", "=1+1", contenu = null), copie("5", null)),
                listOf("Fichier", "Étudiant")
        ))
        assertEquals(setOf("copies.csv", "42_Zoé_Dû.json", "42_zoé_dû-2.json", "etc_passwd.json", "copie.json"), fichiers.keys)
        val lignes = fichiers.getValue("copies.csv").trim().lines()
        assertEquals(6, lignes.size)
        assertTrue(lignes[4].startsWith(";'=1+1;"), lignes[4])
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
        fun note(animalId: String, score: Double) = fr.vetbrain.vetnutri_mp.Data.ExamGrade(examId = "E", exerciseId = "X",
                studentId = animalId, animalId = animalId, animalName = "Rex", consultationId = "c", autoScore = score,
                manualScore = null, finalScore = score, detail = fr.vetbrain.vetnutri_mp.Data.ExamGradeDetail())
        val grades = listOf(
                // Note restée d'une remise précédente (copie retirée au rechargement)
                note(prefixeCopieRemise(id, 1) + "animal", 8.0),
                note(prefixeCopieRemise(id, 2) + "animal", 13.0),
                note("animal-importe-a-la-main", 10.0)
        )
        val notes = notesAPublier(grades, null) { it.toString() }
        assertEquals(listOf(id), notes.map { it.submissionId })
        // La remise réellement notée est envoyée ; la plus récente l'emporte
        assertEquals(2, notes.single().attempt)
        assertEquals(13.0, notes.single().score)
        assertEquals(20.0, notes.single().maxScore)
        // Seule une note d'une remise précédente : envoyée avec sa remise (le serveur la dit périmée)
        assertEquals(1, notesAPublier(grades.take(1), null) { it.toString() }.single().attempt)
        assertEquals(12, fr.vetbrain.vetnutri_mp.Data.tentativeDeLAnimal(prefixeCopieRemise(id, 12) + "x"))
        assertNull(fr.vetbrain.vetnutri_mp.Data.tentativeDeLAnimal("animal-importe-a-la-main"))
    }

    @Test
    fun identifiantEtudiantFondeSurLeCourrielDuCompte() {
        fun copie(numero: String?, nom: String?, courriel: String?) =
                CopieRemise(id = "r", studentUserId = "u", displayName = nom, email = courriel, studentNumber = numero)
        // Le numéro, déclaré librement, n'identifie jamais seul : deux étudiants au même numéro restent distincts
        assertEquals("2026-017 (a@ecole.invalid)", fr.vetbrain.vetnutri_mp.Data.identifiantEtudiant(copie("2026-017", "A", "a@ecole.invalid")))
        assertEquals("2026-017 (b@ecole.invalid)", fr.vetbrain.vetnutri_mp.Data.identifiantEtudiant(copie("2026-017", "B", "b@ecole.invalid")))
        assertEquals("a@ecole.invalid", fr.vetbrain.vetnutri_mp.Data.identifiantEtudiant(copie(null, "A", "a@ecole.invalid")))
        assertEquals("A", fr.vetbrain.vetnutri_mp.Data.identifiantEtudiant(copie("2026-017", "A", null)))
        assertEquals("r", fr.vetbrain.vetnutri_mp.Data.identifiantEtudiant(copie("2026-017", null, null)))
    }

    /** Copie dont la consultation utilise un référentiel personnel de l'étudiant (avec une équation et un K). */
    private fun exportAvecFiches(especeReferentiel: String = "CHIEN"): String {
        val base = json.decodeFromString(ApiEnvelope.serializer(), exportAnimal())
        val animal = base.animals.single()
        val consultation = animal.consultations.first().copy(
                referenceGeneraleId = "ref-perso", diseaseReferences = listOf("ref-ecole"),
                prescriptionSelectedConseilIds = listOf("conseil-ecole"))
        return json.encodeToString(ApiEnvelope.serializer(), base.copy(
                animals = listOf(animal.copy(consultations = listOf(consultation) + animal.consultations.drop(1))),
                equations = listOf(
                        EquationApi("eq-ecole", "BEE école (modifiée)", "CHIEN", "ENERGYNEED", null, "999", emptyList(), false),
                        EquationApi("eq-autre", "Équation non citée", "CHIEN", "ENERGYNEED", null, "1", emptyList(), false)
                ),
                biblioRefs = listOf(BiblioRefApi("biblio-ecole", "Pirate", 2026, "Réécrite")),
                conseils = listOf(fr.vetbrain.vetnutri_mp.Data.ConseilApi(id = "conseil-ecole", title = "Réécrit",
                        content = fr.vetbrain.vetnutri_mp.Data.RichTextContentApi(), category = "x", createdAt = 0, updatedAt = 0)),
                references = listOf(
                        ReferenceEvApi(uuid = "ref-perso", nom = "Mon référentiel", espece = especeReferentiel, stadePhysio = "ADULTE",
                                equationBEE = "eq-ecole",
                                coefficients = listOf(ReferenceCoefficientApi("k-perso", "k1", "Castré", 0.8, 1))),
                        ReferenceEvApi(uuid = "ref-ecole", nom = "Référentiel de l'école", espece = "CHIEN", stadePhysio = "ADULTE",
                                equationBEE = "eq-ecole")
                )
        ))
    }

    @Test
    fun copieRemiseNeReecritAucuneFicheDeLEnseignant() {
        val id = "remise-00000000000000000000000000009"
        val prete = fr.vetbrain.vetnutri_mp.Data.preparerCopieRemise(
                CopieRemise(id = id, studentUserId = "u", email = "e@ecole.invalid", attempt = 2, copy = exportAvecFiches()),
                "NUT", "EX", alimentsConnus = setOf("aliment-perso"), referencesConnues = setOf("ref-ecole"))
        val env = Json { ignoreUnknownKeys = true; explicitNulls = false }.decodeFromString(ApiEnvelope.serializer(), assertNotNull(prete.json))
        val p = prefixeCopieRemise(id, 2)
        // Référentiel inconnu : renommé, avec son K et son équation (copie renommée) ; référentiel connu retiré
        val ref = env.references.single()
        assertEquals(p + "ref-perso", ref.uuid)
        assertEquals(p + "eq-ecole", ref.equationBEE)
        assertEquals(listOf(p + "k-perso"), ref.coefficients.map { it.uuid })
        assertEquals(listOf(p + "eq-ecole"), env.equations.map { it.uuid })
        // Rien d'autre : ni références bibliographiques, ni conseils
        assertTrue(env.biblioRefs.isEmpty())
        assertTrue(env.conseils.isEmpty())
        val consultation = env.animals.single().consultations.first()
        assertEquals(p + "ref-perso", consultation.referenceGeneraleId)
        assertEquals(listOf("ref-ecole"), consultation.diseaseReferences)
        assertEquals("e@ecole.invalid", env.animals.single().examStudentId)
    }

    /** Enseignant : base Room en mémoire et notation (comme dans [parcoursCompletRemiseNotationPublication]). */
    private class BaseEnseignant(db: AppDatabase) {
        val animaux = DatabaseAnimalRepository(db.animalDao(), db.foodDao(), db.nutrientValueDao())
        val aliments = DatabaseFoodRepository(db.foodDao(), db.nutrientValueDao(), db.customNutrientDao(), db.alimentBiblioRefDao(),
                db.biblioRefDao(), db.energyPerSpeciesDao())
        val references = DatabaseReferenceEvRepository(db.referenceEvDao(), db.equationDao(), db.biblioRefDao())
        val equations = DatabaseEquationRepository(db.equationDao(), db.biblioRefDao())
        val exportImport = ExportImportRepository(
                animalRepository = animaux, foodRepository = aliments, equationRepository = equations,
                referenceRepository = references, biblioRepository = DatabaseBiblioRefRepository(db.biblioRefDao()),
                consultationRepository = DatabaseConsultationRepository(db.consultationDao(), aliments),
                recipeRepository = DatabaseRecipeRepository(db.recipeDao(), db.foodDao()),
                conseilRepository = DatabaseConseilRepository(db.htmlSectionDao())
        )
        val notation = ExamGradingViewModel(DatabaseExamGradingRepository(db.examGradingDao()), exportImport, FileService(),
                aliments, references, animaux)

        suspend fun charger(service: ServiceExamens) {
            val fini = CompletableDeferred<Unit>()
            notation.chargerCopiesEnLigne(service) { fini.complete(Unit) }
            withTimeout(30_000) { fini.await() }
        }
    }

    /** École, examen ouvert, étudiant inscrit qui rend [export] ; renvoie (enseignant, école). */
    private suspend fun examenAvecCopie(export: String): Pair<ServiceExamens, String> {
        val prof = enseignant()
        val ecole = prof.creerEcole("École")
        val cle = prof.creerCleEtudiants(ecole.id, 30, 10)
        val examen = prof.creerExamen(ecole.id, SaisieExamen("NUT1", "EX1", "Examen",
                opensAt = "2026-12-13T08:00:00Z", closesAt = "2026-12-13T18:00:00Z", status = EtatExamen.PUBLIE))
        val eleve = etudiant()
        eleve.rejoindreEcole(cle.key)
        eleve.rendreCopie(examen.id, fr.vetbrain.vetnutri_mp.Data.preparerCopieARendre(export, "consult-1", "NUT1", "EX1", null), null)
        return prof to ecole.id
    }

    @Test
    fun copieChargeeSansToucherAuxEquationsDeLEnseignant() = runBlocking<Unit> {
        System.setProperty("user.home", home.absolutePath)
        val (prof, ecoleId) = examenAvecCopie(exportAvecFiches())
        val base = BaseEnseignant(db)
        // Référence bibliographique par défaut du catalogue (citée par les équations importées)
        val parDefaut = fr.vetbrain.vetnutri_mp.Data.BiblioRef(uuid = "default-biblio")
        DatabaseBiblioRefRepository(db.biblioRefDao()).insertBiblioRef(parDefaut)
        base.equations.saveEquation(fr.vetbrain.vetnutri_mp.Data.Equation(uuid = "eq-ecole", name = "BEE école", equationScript = "130", bib = parDefaut))
        base.notation.choisirExamen("NUT1", "EX1")
        base.notation.chercherExamenEnLigne(prof, "NUT1", "EX1", ecoleId)
        withTimeout(30_000) { base.notation.examenEnLigne.first { it != null } }
        base.charger(prof)
        assertEquals(1, base.notation.lastImportSession.value?.successCount)
        // L'équation de l'enseignant est intacte ; celle de la copie est importée à part
        assertEquals("130", base.equations.getEquationById("eq-ecole")?.equationScript)
        val p = prefixeCopieRemise(serveur.remises.single().id, 1)
        assertEquals("999", base.equations.getEquationById(p + "eq-ecole")?.equationScript)
        assertNotNull(base.references.getReferenceEvById(p + "ref-perso"))
        assertEquals(p + "ref-perso", base.animaux.getAnimalById(p + "animal-etudiant")?.consultations?.first()?.referenceGeneraleId)
    }

    @Test
    fun copiePartielleRetireePuisReessayee() = runBlocking<Unit> {
        System.setProperty("user.home", home.absolutePath)
        // Référentiel illisible (espèce inconnue) : import partiel
        val (prof, ecoleId) = examenAvecCopie(exportAvecFiches(especeReferentiel = "LICORNE"))
        val base = BaseEnseignant(db)
        base.notation.choisirExamen("NUT1", "EX1")
        base.notation.chercherExamenEnLigne(prof, "NUT1", "EX1", ecoleId)
        withTimeout(30_000) { base.notation.examenEnLigne.first { it != null } }
        val animal = prefixeCopieRemise(serveur.remises.single().id, 1) + "animal-etudiant"
        repeat(2) {
            base.charger(prof)
            // Erreur signalée, animal retiré : la copie n'est jamais comptée « déjà chargée »
            assertEquals(1, base.notation.lastImportSession.value?.errorCount)
            assertNull(base.animaux.getAnimalById(animal))
        }
    }

    /**
     * Cas reçu pour avis, ouvert dans la fiche animal : la fiche de lecture est l'animal entier,
     * importé sous des identifiants propres au cas, puis retiré avec l'aliment importé pour elle.
     * Le duplicata (« Dupliquer dans ma base ») n'est ni remplacé ni retiré.
     */
    @Test
    fun ficheDeLectureDUnCasImporteePuisRetiree() = runBlocking<Unit> {
        val base = BaseEnseignant(db)
        val casId = "0f8fad5b-d9cb-469f-a165-70867728950e"
        suspend fun importer(contenu: String, lecture: Boolean): String {
            val fini = CompletableDeferred<Pair<String?, String?>>()
            base.notation.importerCasRecu(casId, contenu, lecture) { animalId, erreur -> fini.complete(animalId to erreur) }
            val (animalId, erreur) = withTimeout(30_000) { fini.await() }
            assertNull(erreur)
            return assertNotNull(animalId)
        }
        suspend fun retirer() {
            val fini = CompletableDeferred<Unit>()
            base.notation.retirerFichesDeLecture { fini.complete(Unit) }
            withTimeout(30_000) { fini.await() }
        }

        val lecture = importer(exportAnimal(), lecture = true)
        val fiche = assertNotNull(base.animaux.getAnimalById(lecture))
        assertEquals(2, fiche.consultations.size, "la fiche de lecture porte l'animal entier")
        assertEquals("animal-etudiant", fr.vetbrain.vetnutri_mp.Data.identifiantDansLeCas(fiche.uuid))
        assertEquals(setOf("consult-1", "consult-2"), fiche.consultations.map { fr.vetbrain.vetnutri_mp.Data.identifiantDansLeCas(it.uuid) }.toSet())
        // Aliment inconnu du destinataire : importé sous un identifiant propre au cas
        val alimentImporte = prefixeCopieRemise(casId, 0) + "aliment-perso"
        assertNotNull(base.aliments.getFoodById(alimentImporte))

        // Cas vivant rouvert après un changement : la fiche de lecture est remplacée, pas doublée
        val relue = importer(exportAnimal(nomRation = "Ration corrigée"), lecture = true)
        assertEquals(lecture, relue)
        val consultation = DatabaseConsultationRepository(db.consultationDao(), base.aliments)
                .getConsultationById(prefixeCopieRemise(casId, 0) + "consult-1")
        assertEquals("Ration corrigée", assertNotNull(consultation).rations.single().name)
        assertEquals(alimentImporte, consultation.rations.single().alimentMutableList.single().aliment?.uuid)
        assertEquals(1, base.animaux.getAllAnimals().size)

        val duplicata = importer(exportAnimal(), lecture = false)
        assertTrue(duplicata != lecture)

        retirer()
        assertNull(base.animaux.getAnimalById(lecture), "la fiche de lecture quitte la base")
        assertNull(base.aliments.getFoodById(alimentImporte), "l'aliment importé pour elle aussi")
        assertNotNull(base.animaux.getAnimalById(duplicata), "le duplicata reste")
        assertEquals(1, base.animaux.getAllAnimals().size)
    }

    @Test
    fun copiesNonChargeesHorsDeLEspaceDeLEcole() = runBlocking<Unit> {
        System.setProperty("user.home", home.absolutePath)
        val (prof, _) = examenAvecCopie(exportAnimal())
        val base = BaseEnseignant(db)
        base.notation.choisirExamen("NUT1", "EX1")
        // Espace ouvert : un cabinet (ou l'espace personnel), pas l'école de l'examen
        base.notation.chercherExamenEnLigne(prof, "NUT1", "EX1", espaceOuvertId = "cabinet-ouvert")
        val trouve = withTimeout(30_000) { base.notation.examenEnLigne.first { it != null } }!!
        assertFalse(trouve.dansEspaceOuvert)
        base.notation.chargerCopiesEnLigne(prof)
        base.notation.publierNotesEnLigne(prof, true) { it.toString() }
        assertTrue(base.animaux.getAllAnimals().isEmpty())
        assertEquals(fr.vetbrain.vetnutri_mp.Localization.translate("notation.enLigne.autreEspace", "École"), base.notation.message.value)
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
