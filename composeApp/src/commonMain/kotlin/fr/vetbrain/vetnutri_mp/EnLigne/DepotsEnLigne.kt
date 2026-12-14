package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AlimentEvJson
import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.AnimalEvJson
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationKeyword
import fr.vetbrain.vetnutri_mp.Data.Equation
import fr.vetbrain.vetnutri_mp.Data.ExamGrade
import fr.vetbrain.vetnutri_mp.Data.ExamGradingRuleSet
import fr.vetbrain.vetnutri_mp.Data.ExplorationEnregistree
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.Recette
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.DataBase.Mappers.toEntity
import fr.vetbrain.vetnutri_mp.Export.HtmlSection
import fr.vetbrain.vetnutri_mp.Repository.AnimalImportResult
import fr.vetbrain.vetnutri_mp.Repository.AnimalRepository
import fr.vetbrain.vetnutri_mp.Repository.BiblioRefRepository
import fr.vetbrain.vetnutri_mp.Repository.CalculPrevisionJournalise
import fr.vetbrain.vetnutri_mp.Repository.ConseilRepository
import fr.vetbrain.vetnutri_mp.Repository.ConsultationRepository
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Repository.ExamGradingRepository
import fr.vetbrain.vetnutri_mp.Repository.FoodImportResult
import fr.vetbrain.vetnutri_mp.Repository.FoodRepository
import fr.vetbrain.vetnutri_mp.Repository.MultiRationExplorationRepository
import fr.vetbrain.vetnutri_mp.Repository.PrevisionPoidsRepository
import fr.vetbrain.vetnutri_mp.Repository.RecipeRepository
import fr.vetbrain.vetnutri_mp.Repository.ReferenceEvRepositoryInterface
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import kotlinx.coroutines.withContext

/**
 * Dépôts de la version web : les dépôts communs (`Repository/Database*Repository`) sur
 * [DaosEnLigne], enveloppés pour que chaque opération d'écriture parte en un seul envoi
 * ([BaseEnLigne.ecrire]) et sur la version où la saisie a été faite.
 */

/** Tables que l'enregistrement d'un animal ne crée que (lignes d'une consultation déjà connue : jamais renvoyées). */
private val LIGNES_DE_CONSULTATION = setOf(
        "CONSULTATIONS", "RATIONS", "ALIMENTS", "SUPPLEMENTAL_VARIABLES", "RATION_SUPPLEMENTAL_VARIABLES"
)

/** Lignes rattachées à une consultation dont la version est gardée à l'ouverture. */
private val LIGNES_RATTACHEES_CONSULTATION = setOf("RATIONS", "ALIMENTS", "SUPPLEMENTAL_VARIABLES", "RATION_SUPPLEMENTAL_VARIABLES")

/** Lignes rattachées à un animal dont la version est gardée à l'ouverture (les consultations ont la leur). */
private val LIGNES_RATTACHEES_ANIMAL = setOf("WEIGHT")

private fun versionsAnimal(animal: AnimalEv): Map<String, Map<String, Long?>> =
        animal.versionEnLigne?.let { mapOf("ANIMALS" to mapOf(MagasinEnLigne.cleSimple(animal.uuid) to it)) }.orEmpty() +
                animal.versionsLignesEnLigne.orEmpty()

private fun versionsConsultation(c: ConsultationEv): Map<String, Map<String, Long?>> =
        c.versionEnLigne?.let { mapOf("CONSULTATIONS" to mapOf(MagasinEnLigne.cleSimple(c.uuid) to it)) }.orEmpty() +
                c.versionsLignesEnLigne.orEmpty()

/** Version de la consultation et de ses lignes rattachées, telles que connues maintenant (ouverture). */
private fun BaseEnLigne.noterVersions(c: ConsultationEv): ConsultationEv = c.also {
    it.versionEnLigne = magasin.ligne("CONSULTATIONS", MagasinEnLigne.cleSimple(it.uuid))?.rowVersion
    it.versionsLignesEnLigne = if (it.versionEnLigne == null) null
    else versionsDesLignes("CONSULTATIONS", it.uuid, LIGNES_RATTACHEES_CONSULTATION)
}

/**
 * Animaux : l'identité part sur la version lue à l'ouverture ([AnimalEv.versionEnLigne]) ; les
 * consultations et pesées **nouvelles** de l'agrégat sont créées ; les consultations déjà connues
 * ne partent jamais d'ici (elles s'enregistrent par [ConsultationRepositoryEnLigne] : l'agrégat lu
 * à l'ouverture effacerait ce qui a été écrit ailleurs depuis). Pesées : créées, modifiées ou
 * supprimées comme dans l'agrégat (une pesée ajoutée ailleurs, jamais lue ici, est gardée).
 */
class AnimalRepositoryEnLigne(
        private val interne: AnimalRepository,
        private val base: BaseEnLigne,
        private val daos: DaosEnLigne
) : AnimalRepository by interne {

    private val filtre: (String, NatureModification) -> Boolean = { table, nature ->
        table !in LIGNES_DE_CONSULTATION || nature == NatureModification.CREATION
    }

    private fun versionDe(table: String, uuid: String): Long? = base.magasin.ligne(table, MagasinEnLigne.cleSimple(uuid))?.rowVersion

    private fun avecVersions(animal: AnimalEv): AnimalEv = animal.also { a ->
        a.versionEnLigne = versionDe("ANIMALS", a.uuid)
        a.versionsLignesEnLigne = if (a.versionEnLigne == null) null
        else base.versionsDesLignes("ANIMALS", a.uuid, LIGNES_RATTACHEES_ANIMAL)
        a.consultations.forEach { base.noterVersions(it) }
    }

    override suspend fun saveAnimal(animal: AnimalEv) = withContext(AppDispatchers.IO) {
        base.ecrire(versionsAnimal(animal), filtre) {
            if (daos.animalDao().getAnimalById(animal.uuid) == null) {
                interne.saveAnimal(animal)
            } else {
                interne.updateAnimal(animal)
                for (c in animal.consultations) {
                    c.idAnim = animal.uuid
                    if (daos.consultationDao().getConsultationById(c.uuid) == null) {
                        daos.animalDao().insertConsultation(c.toEntity(includeRelations = false))
                    }
                }
            }
        }
    }

    override suspend fun updateAnimal(animal: AnimalEv) = saveAnimal(animal)

    override suspend fun deleteAnimal(animal: AnimalEv) = withContext(AppDispatchers.IO) {
        base.ecrire(versionsAnimal(animal)) { interne.deleteAnimal(animal) }
    }

    override suspend fun getAllAnimals(): List<AnimalEv> = interne.getAllAnimals().map { avecVersions(it) }

    override suspend fun getAnimalById(id: String): AnimalEv? = interne.getAnimalById(id)?.let { avecVersions(it) }

    override suspend fun importAnimals(animalsJson: List<AnimalEvJson>): AnimalImportResult =
            base.ecrire { interne.importAnimals(animalsJson) }
}

/**
 * Consultations : enregistrées sur la version où elles ont été lues ([ConsultationEv.versionEnLigne])
 * et, pour les rations, lignes de ration et variables, sur celles lues à l'ouverture
 * ([ConsultationEv.versionsLignesEnLigne]) : une ligne ajoutée ailleurs depuis n'est pas supprimée,
 * une ligne modifiée ailleurs fait refuser tout l'enregistrement (conflit).
 */
class ConsultationRepositoryEnLigne(
        private val interne: ConsultationRepository,
        private val base: BaseEnLigne
) : ConsultationRepository by interne {

    private fun avecVersion(c: ConsultationEv): ConsultationEv = base.noterVersions(c)

    override suspend fun saveConsultation(consultation: ConsultationEv) =
            base.ecrire(versionsConsultation(consultation)) { interne.saveConsultation(consultation) }

    override suspend fun getConsultationsForAnimal(animalId: String): List<ConsultationEv> =
            interne.getConsultationsForAnimal(animalId).map { avecVersion(it) }

    override suspend fun getConsultationById(id: String): ConsultationEv? = interne.getConsultationById(id)?.let { avecVersion(it) }

    override suspend fun deleteConsultation(consultation: ConsultationEv) =
            base.ecrire(versionsConsultation(consultation)) { interne.deleteConsultation(consultation) }

    override suspend fun applyRecipeToRation(recipe: Ration, rationId: String) =
            base.ecrire { interne.applyRecipeToRation(recipe, rationId) }

    override suspend fun saveKeyword(keyword: ConsultationKeyword) = base.ecrire { interne.saveKeyword(keyword) }

    override suspend fun mergeDuplicateKeywords(): Int = base.ecrire { interne.mergeDuplicateKeywords() }
}

class FoodRepositoryEnLigne(private val interne: FoodRepository, private val base: BaseEnLigne) : FoodRepository by interne {
    override suspend fun insert(food: AlimentEv) = base.ecrire { interne.insert(food) }
    override suspend fun update(food: AlimentEv) = base.ecrire { interne.update(food) }
    override suspend fun delete(food: AlimentEv) = base.ecrire { interne.delete(food) }
    override suspend fun importFoods(foods: List<AlimentEvJson>, mergeNutrients: Boolean, importOnlyIfNewer: Boolean): FoodImportResult =
            base.ecrire { interne.importFoods(foods, mergeNutrients, importOnlyIfNewer) }
    override suspend fun insertFood(food: AlimentEv) = base.ecrire { interne.insertFood(food) }
    override suspend fun deleteFood(uuid: String) = base.ecrire { interne.deleteFood(uuid) }
    override suspend fun updateFood(food: AlimentEv) = base.ecrire { interne.updateFood(food) }
    override suspend fun clearAllFoods(): Int = base.ecrire { interne.clearAllFoods() }
    override suspend fun importFoodsDomain(aliments: List<AlimentEv>, mergeNutrients: Boolean, importOnlyIfNewer: Boolean): FoodImportResult =
            base.ecrire { interne.importFoodsDomain(aliments, mergeNutrients, importOnlyIfNewer) }
}

class ReferenceRepositoryEnLigne(
        private val interne: ReferenceEvRepositoryInterface,
        private val base: BaseEnLigne
) : ReferenceEvRepositoryInterface by interne {
    override suspend fun saveReferenceEv(referenceEv: ReferenceEv): String = base.ecrire { interne.saveReferenceEv(referenceEv) }
    override suspend fun updateReferenceEv(referenceEv: ReferenceEv) = base.ecrire { interne.updateReferenceEv(referenceEv) }
    override suspend fun deleteReferenceEv(id: String) = base.ecrire { interne.deleteReferenceEv(id) }
    override suspend fun saveReferenceEvForImport(referenceEv: ReferenceEv): String =
            base.ecrire { interne.saveReferenceEvForImport(referenceEv) }
    override suspend fun create(reference: ReferenceEv): Boolean = base.ecrire { interne.create(reference) }
    override suspend fun update(reference: ReferenceEv): Boolean = base.ecrire { interne.update(reference) }
    override suspend fun delete(id: String): Boolean = base.ecrire { interne.delete(id) }
    override suspend fun clearAllReferences(): Int = base.ecrire { interne.clearAllReferences() }
    override suspend fun updateEquationBW(referenceId: String, equation: Equation) = base.ecrire { interne.updateEquationBW(referenceId, equation) }
    override suspend fun updateEquationBEE(referenceId: String, equation: Equation) = base.ecrire { interne.updateEquationBEE(referenceId, equation) }
    override suspend fun updateEquationDEcom(referenceId: String, equation: Equation) =
            base.ecrire { interne.updateEquationDEcom(referenceId, equation) }
    override suspend fun updateEquationDEraw(referenceId: String, equation: Equation) =
            base.ecrire { interne.updateEquationDEraw(referenceId, equation) }
    override suspend fun updateEquationME(referenceId: String, equation: Equation) = base.ecrire { interne.updateEquationME(referenceId, equation) }
}

class EquationRepositoryEnLigne(private val interne: EquationRepository, private val base: BaseEnLigne) : EquationRepository by interne {
    override suspend fun saveEquation(equation: Equation) = base.ecrire { interne.saveEquation(equation) }
    override suspend fun updateEquation(equation: Equation) = base.ecrire { interne.updateEquation(equation) }
    override suspend fun deleteEquation(uuid: String) = base.ecrire { interne.deleteEquation(uuid) }
    override suspend fun clearAllEquations(): Int = base.ecrire { interne.clearAllEquations() }
}

class BiblioRefRepositoryEnLigne(private val interne: BiblioRefRepository, private val base: BaseEnLigne) : BiblioRefRepository by interne {
    override suspend fun insertBiblioRef(biblioRef: BiblioRef) = base.ecrire { interne.insertBiblioRef(biblioRef) }
    override suspend fun updateBiblioRef(biblioRef: BiblioRef) = base.ecrire { interne.updateBiblioRef(biblioRef) }
    override suspend fun deleteBiblioRef(biblioRef: BiblioRef) = base.ecrire { interne.deleteBiblioRef(biblioRef) }
    override suspend fun clearAllBiblioRefs(): Int = base.ecrire { interne.clearAllBiblioRefs() }
}

class RecipeRepositoryEnLigne(private val interne: RecipeRepository, private val base: BaseEnLigne) : RecipeRepository by interne {
    override suspend fun importRecipe(recipe: Recette) = base.ecrire { interne.importRecipe(recipe) }
    override suspend fun createRecipe(name: String, espece: String?, description: String?): Ration =
            base.ecrire { interne.createRecipe(name, espece, description) }
    override suspend fun createRecipeWithUuid(uuid: String, name: String, espece: String?, description: String?, number: Int): Ration =
            base.ecrire { interne.createRecipeWithUuid(uuid, name, espece, description, number) }
    override suspend fun addAliments(recipeId: String, aliments: List<AlimentRation>) = base.ecrire { interne.addAliments(recipeId, aliments) }
    override suspend fun replaceAliments(recipeId: String, aliments: List<AlimentRation>) =
            base.ecrire { interne.replaceAliments(recipeId, aliments) }
    override suspend fun renameRecipe(recipeId: String, newName: String) = base.ecrire { interne.renameRecipe(recipeId, newName) }
    override suspend fun cloneRecipe(recipeId: String): Ration? = base.ecrire { interne.cloneRecipe(recipeId) }
    override suspend fun deleteRecipe(recipeId: String) = base.ecrire { interne.deleteRecipe(recipeId) }
}

class ConseilRepositoryEnLigne(private val interne: ConseilRepository, private val base: BaseEnLigne) : ConseilRepository by interne {
    override suspend fun incrementerUsage(conseilId: String): Result<Unit> = base.ecrire { interne.incrementerUsage(conseilId) }
    override suspend fun creerConseilDepuisTemplate(templateId: String, titre: String, modifications: Map<String, String>): Result<HtmlSection> =
            base.ecrire { interne.creerConseilDepuisTemplate(templateId, titre, modifications) }
    override suspend fun saveConseil(conseil: HtmlSection): Result<Unit> = base.ecrire { interne.saveConseil(conseil) }
    override suspend fun sauvegarderCommeTemplate(conseilId: String, nomTemplate: String): Result<HtmlSection> =
            base.ecrire { interne.sauvegarderCommeTemplate(conseilId, nomTemplate) }
    override suspend fun sauvegarderConseil(conseil: HtmlSection): Result<Unit> = base.ecrire { interne.sauvegarderConseil(conseil) }
    override suspend fun mettreAJourConseil(conseil: HtmlSection): Result<Unit> = base.ecrire { interne.mettreAJourConseil(conseil) }
    override suspend fun supprimerConseil(conseilId: String): Result<Unit> = base.ecrire { interne.supprimerConseil(conseilId) }
}

class ExamGradingRepositoryEnLigne(private val interne: ExamGradingRepository, private val base: BaseEnLigne) : ExamGradingRepository by interne {
    override suspend fun saveRule(rule: ExamGradingRuleSet) = base.ecrire { interne.saveRule(rule) }
    override suspend fun saveGrades(grades: List<ExamGrade>) = base.ecrire { interne.saveGrades(grades) }
    override suspend fun clearGrades(examId: String, exerciseId: String) = base.ecrire { interne.clearGrades(examId, exerciseId) }
}

class ExplorationRepositoryEnLigne(
        private val interne: MultiRationExplorationRepository,
        private val base: BaseEnLigne
) : MultiRationExplorationRepository by interne {
    override suspend fun saveExploration(exploration: ExplorationEnregistree) = base.ecrire { interne.saveExploration(exploration) }
    override suspend fun deleteExploration(uuid: String) = base.ecrire { interne.deleteExploration(uuid) }
}

class PrevisionPoidsRepositoryEnLigne(private val interne: PrevisionPoidsRepository, private val base: BaseEnLigne) :
        PrevisionPoidsRepository by interne {
    override suspend fun journaliser(calcul: CalculPrevisionJournalise) = base.ecrire { interne.journaliser(calcul) }
}
