package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.DaosApplication
import fr.vetbrain.vetnutri_mp.DataBase.AlimentBiblioRefDao
import fr.vetbrain.vetnutri_mp.DataBase.AlimentBiblioRefEntity
import fr.vetbrain.vetnutri_mp.DataBase.AlimentRationEntity
import fr.vetbrain.vetnutri_mp.DataBase.AlimentRecetteEntity
import fr.vetbrain.vetnutri_mp.DataBase.AnimalDao
import fr.vetbrain.vetnutri_mp.DataBase.AnimalEntity
import fr.vetbrain.vetnutri_mp.DataBase.BiblioRefDao
import fr.vetbrain.vetnutri_mp.DataBase.BiblioRefEntity
import fr.vetbrain.vetnutri_mp.DataBase.ConsultationDao
import fr.vetbrain.vetnutri_mp.DataBase.ConsultationEntity
import fr.vetbrain.vetnutri_mp.DataBase.ConsultationKeywordEntity
import fr.vetbrain.vetnutri_mp.DataBase.ConsultationKeywordLink
import fr.vetbrain.vetnutri_mp.DataBase.CustomNutrientDao
import fr.vetbrain.vetnutri_mp.DataBase.CustomNutrientEntity
import fr.vetbrain.vetnutri_mp.DataBase.EnergyPerSpeciesDao
import fr.vetbrain.vetnutri_mp.DataBase.EnergyPerSpeciesEntity
import fr.vetbrain.vetnutri_mp.DataBase.EquationDao
import fr.vetbrain.vetnutri_mp.DataBase.EquationEntity
import fr.vetbrain.vetnutri_mp.DataBase.EspeceAlimentEntity
import fr.vetbrain.vetnutri_mp.DataBase.ExamGradeEntity
import fr.vetbrain.vetnutri_mp.DataBase.ExamGradingDao
import fr.vetbrain.vetnutri_mp.DataBase.ExamGradingRuleEntity
import fr.vetbrain.vetnutri_mp.DataBase.FoodDao
import fr.vetbrain.vetnutri_mp.DataBase.FoodEntity
import fr.vetbrain.vetnutri_mp.DataBase.HtmlSectionDao
import fr.vetbrain.vetnutri_mp.DataBase.HtmlSectionEntity
import fr.vetbrain.vetnutri_mp.DataBase.HtmlSectionLibraryEntity
import fr.vetbrain.vetnutri_mp.DataBase.IndicationAlimentEntity
import fr.vetbrain.vetnutri_mp.DataBase.MultiRationExplorationDao
import fr.vetbrain.vetnutri_mp.DataBase.MultiRationExplorationEntity
import fr.vetbrain.vetnutri_mp.DataBase.NutrientValueDao
import fr.vetbrain.vetnutri_mp.DataBase.NutrientValueEntity
import fr.vetbrain.vetnutri_mp.DataBase.RationEntity
import fr.vetbrain.vetnutri_mp.DataBase.RationSupplementalVariableEntity
import fr.vetbrain.vetnutri_mp.DataBase.RecetteEntity
import fr.vetbrain.vetnutri_mp.DataBase.RecipeDao
import fr.vetbrain.vetnutri_mp.DataBase.ReferenceEvCoefficientEntity
import fr.vetbrain.vetnutri_mp.DataBase.ReferenceEvDao
import fr.vetbrain.vetnutri_mp.DataBase.ReferenceEvEntity
import fr.vetbrain.vetnutri_mp.DataBase.ReferenceEvEquationEntity
import fr.vetbrain.vetnutri_mp.DataBase.ReferenceEvNutrientEntity
import fr.vetbrain.vetnutri_mp.DataBase.SupplementalVariableEntity
import fr.vetbrain.vetnutri_mp.DataBase.WeightEntity
import fr.vetbrain.vetnutri_mp.DataBase.WeightForecastLogDao
import fr.vetbrain.vetnutri_mp.DataBase.WeightForecastLogEntity
import fr.vetbrain.vetnutri_mp.EnLigne.CodecsEnLigne as T

private fun String?.contientSansCasse(requete: String): Boolean = this?.contains(requete, ignoreCase = true) == true

/**
 * DAO de l'application servis par [BaseEnLigne] (version web) : mêmes requêtes que les DAO Room,
 * exécutées sur les lignes de la base partagée et de l'espace. Les méthodes `@Transaction` gardent
 * leur corps par défaut (interfaces de `DataBase/CommonDao.kt`) ; les dépôts communs
 * (`Repository/Database*Repository`) s'en servent sans savoir où sont les données.
 *
 * Index uniques reproduits : une même fiche une seule fois par ration ou recette
 * (`ALIMENTS`, `ALIMENTS_RECETTES` : la nouvelle ligne remplace l'ancienne, comme `REPLACE`).
 */
class DaosEnLigne(private val base: BaseEnLigne) : DaosApplication {

    private val animal = object : AnimalDao {
        override suspend fun insert(animal: AnimalEntity) = base.ecrireLigne(T.ANIMALS, animal, remplacer = false)
        override suspend fun update(animal: AnimalEntity) = base.mettreAJour(T.ANIMALS, animal)
        override suspend fun delete(animal: AnimalEntity) = base.supprimer(T.ANIMALS, animal)
        override suspend fun getAllAnimals() = base.toutes(T.ANIMALS)
        override suspend fun getAnimalsCount() = base.toutes(T.ANIMALS).size
        override suspend fun getAnimalById(id: String) = base.parId(T.ANIMALS, id)
        override suspend fun insertWeight(weight: WeightEntity) = base.ecrireLigne(T.WEIGHT, weight)
        override suspend fun insertConsultation(consultation: ConsultationEntity) =
                base.ecrireLigne(T.CONSULTATIONS, consultation, remplacer = false)
        override suspend fun insertRation(ration: RationEntity) = base.ecrireLigne(T.RATIONS, ration, remplacer = false)
        override suspend fun insertAlimentRation(aliment: AlimentRationEntity) = ligneDeRation(aliment, remplacer = false)
        override suspend fun insertSupplementalVariable(supplementalVariable: SupplementalVariableEntity) =
                base.ecrireLigne(T.SUPPLEMENTAL_VARIABLES, supplementalVariable, remplacer = false)
        override suspend fun getWeightsForAnimal(animalId: String) = base.enfants(T.WEIGHT, animalId)
        override suspend fun deleteWeightsForAnimal(animalId: String) = base.supprimerEnfants(T.WEIGHT, animalId)
        override suspend fun getConsultationsForAnimal(animalId: String) = base.enfants(T.CONSULTATIONS, animalId)
        override suspend fun deleteConsultation(consultation: ConsultationEntity) = base.supprimer(T.CONSULTATIONS, consultation)
        override suspend fun deleteSupplementalVariablesForConsultation(consultationId: String) =
                base.supprimerEnfants(T.SUPPLEMENTAL_VARIABLES, consultationId)
        override suspend fun deleteRationsForConsultation(consultationId: String) = base.supprimerEnfants(T.RATIONS, consultationId)
    }

    /** Ligne de ration : une fiche n'apparaît qu'une fois par ration (index unique Room). */
    private suspend fun ligneDeRation(aliment: AlimentRationEntity, remplacer: Boolean) = base.ecrire {
        base.enfants(T.ALIMENTS, aliment.refRation)
                .filter { it.refAlimUnif == aliment.refAlimUnif && it.uuid != aliment.uuid }
                .forEach { if (remplacer) base.supprimer(T.ALIMENTS, it) else throw IllegalStateException("UNIQUE constraint failed: ALIMENTS") }
        base.ecrireLigne(T.ALIMENTS, aliment, remplacer)
    }

    private val consultation = object : ConsultationDao {
        override suspend fun insert(consultation: ConsultationEntity) = base.ecrireLigne(T.CONSULTATIONS, consultation)
        override suspend fun update(consultation: ConsultationEntity) = base.mettreAJour(T.CONSULTATIONS, consultation)
        override suspend fun delete(consultation: ConsultationEntity) = base.supprimer(T.CONSULTATIONS, consultation)
        override suspend fun getConsultationsForAnimal(animalId: String) = base.enfants(T.CONSULTATIONS, animalId)
        override suspend fun getConsultationById(id: String) = base.parId(T.CONSULTATIONS, id)
        override suspend fun getSupplementalVariablesForConsultation(consultationId: String) =
                base.enfants(T.SUPPLEMENTAL_VARIABLES, consultationId)
        override suspend fun getRationsForConsultation(consultationId: String) = base.enfants(T.RATIONS, consultationId)
        override suspend fun getAlimentsForRation(rationId: String) = base.enfants(T.ALIMENTS, rationId)
        override suspend fun getSupplementalVariablesForRation(rationId: String) =
                base.enfants(T.RATION_SUPPLEMENTAL_VARIABLES, rationId)
        override suspend fun insertRationSupplementalVariable(variable: RationSupplementalVariableEntity) =
                base.ecrireLigne(T.RATION_SUPPLEMENTAL_VARIABLES, variable)
        override suspend fun insertSupplementalVariable(supplementalVariable: SupplementalVariableEntity) =
                base.ecrireLigne(T.SUPPLEMENTAL_VARIABLES, supplementalVariable)
        override suspend fun insertRation(ration: RationEntity) = base.ecrireLigne(T.RATIONS, ration)
        override suspend fun insertAlimentRation(aliment: AlimentRationEntity) = ligneDeRation(aliment, remplacer = true)
        override suspend fun deleteRationsForConsultation(consultationId: String) = base.supprimerEnfants(T.RATIONS, consultationId)
        override suspend fun deleteSupplementalVariablesForConsultation(consultationId: String) =
                base.supprimerEnfants(T.SUPPLEMENTAL_VARIABLES, consultationId)
        override suspend fun getAllConsultationKeywords() = base.toutes(T.CONSULTATION_KEYWORDS).sortedBy { it.label }
        override suspend fun getConsultationKeywordByLabel(label: String) =
                base.toutes(T.CONSULTATION_KEYWORDS).firstOrNull { it.label == label }
        override suspend fun insertConsultationKeyword(keyword: ConsultationKeywordEntity) = base.ecrire {
            // Index unique sur le libellé : REPLACE retire l'homonyme.
            base.toutes(T.CONSULTATION_KEYWORDS).filter { it.label == keyword.label && it.uuid != keyword.uuid }
                    .forEach { base.supprimer(T.CONSULTATION_KEYWORDS, it) }
            base.ecrireLigne(T.CONSULTATION_KEYWORDS, keyword)
        }
        override suspend fun getConsultationKeywordLinks() = base.deLEspace(T.CONSULTATIONS)
                .mapNotNull { c -> c.keywordsJson?.takeIf { it.isNotEmpty() }?.let { ConsultationKeywordLink(c.uuid, it) } }
        override suspend fun getConsultationSummaries() = base.deLEspace(T.CONSULTATIONS)
                .map { c -> fr.vetbrain.vetnutri_mp.DataBase.ConsultationSummaryRow(c.uuid, c.idAnim, c.date, c.keywordsJson) }
        override suspend fun updateConsultationKeywords(consultationId: String, keywordsJson: String) {
            val c = base.parId(T.CONSULTATIONS, consultationId) ?: return
            base.ecrireLigne(T.CONSULTATIONS, c.copy(keywordsJson = keywordsJson))
        }
        override suspend fun deleteConsultationKeywords(uuids: List<String>) =
                base.supprimerSi(T.CONSULTATION_KEYWORDS) { it.uuid in uuids }
        override suspend fun renameConsultationKeyword(uuid: String, label: String) {
            val mots = base.toutes(T.CONSULTATION_KEYWORDS)
            if (mots.any { it.label == label && it.uuid != uuid }) return // UPDATE OR IGNORE
            val m = mots.firstOrNull { it.uuid == uuid } ?: return
            base.ecrireLigne(T.CONSULTATION_KEYWORDS, m.copy(label = label))
        }
    }

    private val examen = object : ExamGradingDao {
        override suspend fun getRule(examId: String, exerciseId: String) = base.parId(T.EXAM_GRADING_RULES, examId, exerciseId)
        override suspend fun upsertRule(rule: ExamGradingRuleEntity) = base.ecrireLigne(T.EXAM_GRADING_RULES, rule)
        override suspend fun getGrades(examId: String, exerciseId: String) =
                base.toutes(T.EXAM_GRADES).filter { it.examId == examId && it.exerciseId == exerciseId }
        override suspend fun upsertGrades(grades: List<ExamGradeEntity>) =
                base.ecrire { grades.forEach { base.ecrireLigne(T.EXAM_GRADES, it) } }
        override suspend fun deleteGrades(examId: String, exerciseId: String) =
                base.supprimerSi(T.EXAM_GRADES) { it.examId == examId && it.exerciseId == exerciseId }
    }

    private val recette = object : RecipeDao {
        override suspend fun insertRecipe(recipe: RecetteEntity) = base.ecrireLigne(T.RECETTES, recipe, remplacer = false)
        override suspend fun updateRecipe(recipe: RecetteEntity) = base.mettreAJour(T.RECETTES, recipe)
        override suspend fun deleteRecipe(recipe: RecetteEntity) = base.supprimer(T.RECETTES, recipe)
        override suspend fun insertAlimentRecette(aliment: AlimentRecetteEntity) = base.ecrire {
            base.enfants(T.ALIMENTS_RECETTES, aliment.refRecipe)
                    .filter { it.refAlimUnif == aliment.refAlimUnif && it.uuid != aliment.uuid }
                    .forEach { throw IllegalStateException("UNIQUE constraint failed: ALIMENTS_RECETTES ${it.uuid}") }
            base.ecrireLigne(T.ALIMENTS_RECETTES, aliment, remplacer = false)
        }
        override suspend fun updateAlimentRecette(aliment: AlimentRecetteEntity) = base.mettreAJour(T.ALIMENTS_RECETTES, aliment)
        override suspend fun deleteAlimentRecette(aliment: AlimentRecetteEntity) = base.supprimer(T.ALIMENTS_RECETTES, aliment)
        override suspend fun getAllRecipes() = base.toutes(T.RECETTES)
        override suspend fun getRecipeById(id: String) = base.parId(T.RECETTES, id)
        override suspend fun getAlimentsForRecipe(recipeId: String) = base.enfants(T.ALIMENTS_RECETTES, recipeId)
        override suspend fun deleteAlimentsForRecipe(recipeId: String) = base.supprimerEnfants(T.ALIMENTS_RECETTES, recipeId)
    }

    private val aliment = object : FoodDao {
        override suspend fun insert(food: FoodEntity) = base.ecrireLigne(T.FOOD, food)
        override suspend fun update(food: FoodEntity) = base.mettreAJour(T.FOOD, food)
        override suspend fun delete(food: FoodEntity) = base.supprimer(T.FOOD, food)
        override suspend fun findAll() = base.toutes(T.FOOD)
        override suspend fun getFoodById(id: String) = base.parId(T.FOOD, id)
        override suspend fun insertFood(food: FoodEntity) = base.ecrireLigne(T.FOOD, food)
        override suspend fun updateFood(food: FoodEntity) = base.mettreAJour(T.FOOD, food)
        override suspend fun deleteFood(uuid: String) = base.supprimerCle("FOOD", T.FOOD.cleDe(uuid))
        override suspend fun getFood(uuid: String) = base.parId(T.FOOD, uuid)
        override suspend fun getAllFoods() = base.toutes(T.FOOD)
        override suspend fun getFoodsPaginated(limit: Int, offset: Int) = base.toutes(T.FOOD).drop(offset).take(limit)
        override suspend fun getFoodsCount() = base.toutes(T.FOOD).size
        override suspend fun deleteAllFoods() = base.supprimerSi(T.FOOD) { true }
        override suspend fun getAllFoodIds() = base.toutes(T.FOOD).map { it.uuid }
        override suspend fun insertFoods(foods: List<FoodEntity>) = base.ecrire { foods.forEach { base.ecrireLigne(T.FOOD, it) } }
        override suspend fun updateFoods(foods: List<FoodEntity>) = base.ecrire { foods.forEach { base.mettreAJour(T.FOOD, it) } }
        override suspend fun getFoodsByIds(uuids: List<String>) = uuids.distinct().mapNotNull { base.parId(T.FOOD, it) }
        override suspend fun insertIndications(indications: List<IndicationAlimentEntity>) =
                base.ecrire { indications.forEach { base.ecrireLigne(T.INDICATIONS_ALIMENTS, it) } }
        override suspend fun deleteIndicationsForAliment(alimentUuid: String) = base.supprimerEnfants(T.INDICATIONS_ALIMENTS, alimentUuid)
        override suspend fun getIndicationsForAliment(alimentUuid: String) = base.enfants(T.INDICATIONS_ALIMENTS, alimentUuid)
        override suspend fun insertEspeces(especes: List<EspeceAlimentEntity>) =
                base.ecrire { especes.forEach { base.ecrireLigne(T.ESPECES_ALIMENTS, it) } }
        override suspend fun getEspecesForAliment(alimentUuid: String) = base.enfants(T.ESPECES_ALIMENTS, alimentUuid)
        override suspend fun deleteEspecesForAliment(alimentUuid: String) = base.supprimerEnfants(T.ESPECES_ALIMENTS, alimentUuid)
        override suspend fun searchFoodsByNameOrBrand(query: String, limit: Int) =
                base.toutes(T.FOOD).asSequence().filter { it.name.contientSansCasse(query) || it.brand.contientSansCasse(query) }
                        .take(limit).toList()
        override suspend fun getFoodsByGroup(group: Int, limit: Int) = base.toutes(T.FOOD).filter { it.groupAlim == group }.take(limit)
        override suspend fun getFoodsByType(type: Int, limit: Int) = base.toutes(T.FOOD).filter { it.typeAlim == type }.take(limit)
        override suspend fun getActiveFoods(limit: Int) = base.toutes(T.FOOD).filter { it.deprecated == 0 }.take(limit)
        override suspend fun searchFoodsFiltered(query: String, groupAlim: Int?, especeText: String?, limit: Int) =
                base.toutes(T.FOOD).asSequence().filter { f ->
                    (query.isEmpty() || f.nameDef.contientSansCasse(query) || f.name.contientSansCasse(query) ||
                            f.brand.contientSansCasse(query)) &&
                            (groupAlim == null || f.groupAlim == groupAlim) &&
                            (especeText == null || f.especesJson.contientSansCasse(especeText))
                }.take(limit).toList()
    }

    private val valeurs = object : NutrientValueDao {
        override suspend fun getNutrientValues(alimentUuid: String) = base.enfants(T.NUTRIENT_VALUES, alimentUuid)
        override suspend fun getNutrientValuesForAliments(alimentUuids: List<String>): List<NutrientValueEntity> {
            // Valeurs partagées lues à la demande : un seul appel pour tous les aliments demandés.
            base.catalogue.contenu().valeurs.pourAliments(alimentUuids)
            return alimentUuids.distinct().flatMap { base.enfants(T.NUTRIENT_VALUES, it) }
        }
        override suspend fun getNutrientValueForAliments(alimentUuids: List<String>, nutrientLabel: String): List<NutrientValueEntity> {
            val valeurs = base.catalogue.contenu().valeurs
            if (!valeurs.aLaDemande || alimentUuids.size <= ValeursNutritivesPartagees.SEUIL_COLONNE) {
                return getNutrientValuesForAliments(alimentUuids).filter { it.nutrientLabel == nutrientLabel }
            }
            // Longue liste (tri ou filtre par nutriment) : la colonne du nutriment pour la base
            // partagée, et les valeurs de l'espace et des groupes, déjà en mémoire.
            val demandes = alimentUuids.toSet()
            val locales = base.deLEspace(T.NUTRIENT_VALUES).filter { it.nutrientLabel == nutrientLabel && it.refAliment in demandes }
            val dejaLocales = locales.mapTo(HashSet()) { it.refAliment }
            return locales + valeurs.pourLibelle(alimentUuids, nutrientLabel).filter { it.refAliment !in dejaLocales }
        }
        override suspend fun insertNutrientValues(values: List<NutrientValueEntity>) =
                base.ecrire { values.forEach { base.ecrireLigne(T.NUTRIENT_VALUES, it) } }
        override suspend fun deleteNutrientValues(values: List<NutrientValueEntity>) =
                base.ecrire { values.forEach { base.supprimer(T.NUTRIENT_VALUES, it) } }
        override suspend fun deleteAllNutrientValuesForAliment(alimentUuid: String) =
                base.supprimerEnfants(T.NUTRIENT_VALUES, alimentUuid)
        override suspend fun deleteAllForAliments(alimentUuids: List<String>) =
                base.ecrire { alimentUuids.forEach { base.supprimerEnfants(T.NUTRIENT_VALUES, it) } }
        override suspend fun getDistinctNutrientLabels(): List<String> =
                (base.catalogue.contenu().valeurs.libelles + base.deLEspace(T.NUTRIENT_VALUES).map { it.nutrientLabel }).distinct()
    }

    private val energie = object : EnergyPerSpeciesDao {
        override suspend fun getForAliment(alimentUuid: String) = base.enfants(T.ENERGY_PER_SPECIES, alimentUuid)
        override suspend fun getForAliments(alimentUuids: List<String>) =
                alimentUuids.distinct().flatMap { base.enfants(T.ENERGY_PER_SPECIES, it) }
        override suspend fun insert(values: List<EnergyPerSpeciesEntity>) =
                base.ecrire { values.forEach { base.ecrireLigne(T.ENERGY_PER_SPECIES, it) } }
        override suspend fun deleteForAliment(alimentUuid: String) = base.supprimerEnfants(T.ENERGY_PER_SPECIES, alimentUuid)
    }

    private val biblio = object : BiblioRefDao {
        override suspend fun getAllBiblioRefs() = base.toutes(T.BIBLIO_REFS)
        override suspend fun getBiblioRefById(uuid: String) = base.parId(T.BIBLIO_REFS, uuid)
        override suspend fun getBiblioRefsByIds(uuids: List<String>) = uuids.distinct().mapNotNull { base.parId(T.BIBLIO_REFS, it) }
        override suspend fun insertBiblioRef(biblioRef: BiblioRefEntity) = base.ecrireLigne(T.BIBLIO_REFS, biblioRef)
        override suspend fun updateBiblioRef(biblioRef: BiblioRefEntity) = base.mettreAJour(T.BIBLIO_REFS, biblioRef)
        override suspend fun deleteBiblioRef(biblioRef: BiblioRefEntity) = base.supprimer(T.BIBLIO_REFS, biblioRef)
        override suspend fun deleteAllBiblioRefs() = base.supprimerSi(T.BIBLIO_REFS) { true }
        override suspend fun searchBiblioRefs(query: String) = base.toutes(T.BIBLIO_REFS).filter {
            it.firstAuthor.contientSansCasse(query) || it.completeRef.contientSansCasse(query) || it.comments.contientSansCasse(query)
        }
    }

    private val equation = object : EquationDao {
        override suspend fun getAllEquations() = base.toutes(T.EQUATIONS)
        override suspend fun getEquationById(uuid: String) = base.parId(T.EQUATIONS, uuid)
        override suspend fun insertEquation(equation: EquationEntity) = base.ecrireLigne(T.EQUATIONS, equation)
        override suspend fun updateEquation(equation: EquationEntity) = base.mettreAJour(T.EQUATIONS, equation)
        override suspend fun deleteEquation(equation: EquationEntity) = base.supprimer(T.EQUATIONS, equation)
        override suspend fun deleteEquation(uuid: String) = base.supprimerCle("EQUATIONS", T.EQUATIONS.cleDe(uuid))
        override suspend fun deleteAllEquations() = base.supprimerSi(T.EQUATIONS) { true }
        override suspend fun getEquationsByKind(kind: String) = base.toutes(T.EQUATIONS).filter { it.kind == kind }
        override suspend fun getEquationsBySpecie(specie: String) = base.toutes(T.EQUATIONS).filter { it.specie == specie }
    }

    private val nutrimentPerso = object : CustomNutrientDao {
        override suspend fun getAll() = base.toutes(T.CUSTOM_NUTRIENTS)
        override suspend fun insertOrReplace(entity: CustomNutrientEntity) = base.ecrireLigne(T.CUSTOM_NUTRIENTS, entity)
        override suspend fun insertOrReplaceAll(entities: List<CustomNutrientEntity>) =
                base.ecrire { entities.forEach { base.ecrireLigne(T.CUSTOM_NUTRIENTS, it) } }
        override suspend fun delete(entity: CustomNutrientEntity) = base.supprimer(T.CUSTOM_NUTRIENTS, entity)
        override suspend fun deleteAll() = base.supprimerSi(T.CUSTOM_NUTRIENTS) { true }
    }

    private val referentiel = object : ReferenceEvDao {
        override suspend fun getAllReferenceEv() = base.toutes(T.REFERENCE_EV)
        override suspend fun getReferenceEvById(uuid: String) = base.parId(T.REFERENCE_EV, uuid)
        override suspend fun insertReferenceEv(referenceEv: ReferenceEvEntity) = base.ecrireLigne(T.REFERENCE_EV, referenceEv)
        override suspend fun updateReferenceEv(referenceEv: ReferenceEvEntity) = base.mettreAJour(T.REFERENCE_EV, referenceEv)
        override suspend fun deleteReferenceEv(referenceEv: ReferenceEvEntity) = base.supprimer(T.REFERENCE_EV, referenceEv)
        override suspend fun deleteReferenceEvById(uuid: String) = base.supprimerCle("REFERENCE_EV", T.REFERENCE_EV.cleDe(uuid))
        override suspend fun deleteAllReferenceEv() = base.supprimerSi(T.REFERENCE_EV) { true }
        override suspend fun getReferenceEvByEspece(espece: String) = base.toutes(T.REFERENCE_EV).filter { it.espece == espece }
        override suspend fun getEquationsForReference(referenceEvId: String) = base.enfants(T.REFERENCE_EV_EQUATIONS, referenceEvId)
        override suspend fun getEquationForReferenceByType(referenceEvId: String, equationType: String) =
                base.parId(T.REFERENCE_EV_EQUATIONS, referenceEvId, equationType)
        override suspend fun insertEquationRelation(relation: ReferenceEvEquationEntity) =
                base.ecrireLigne(T.REFERENCE_EV_EQUATIONS, relation)
        override suspend fun insertEquationRelations(relations: List<ReferenceEvEquationEntity>) =
                base.ecrire { relations.forEach { base.ecrireLigne(T.REFERENCE_EV_EQUATIONS, it) } }
        override suspend fun deleteEquationsForReference(referenceEvId: String) =
                base.supprimerEnfants(T.REFERENCE_EV_EQUATIONS, referenceEvId)
        override suspend fun deleteEquationForReferenceByType(referenceEvId: String, equationType: String) =
                base.supprimerCle("REFERENCE_EV_EQUATIONS", T.REFERENCE_EV_EQUATIONS.cleDe(referenceEvId, equationType))
        override suspend fun getCoefficientsForReference(referenceEvId: String) =
                base.enfants(T.REFERENCE_EV_COEFFICIENTS, referenceEvId)
        override suspend fun getCoefficientsForReferenceByGroup(referenceEvId: String, groupType: String) =
                base.enfants(T.REFERENCE_EV_COEFFICIENTS, referenceEvId).filter { it.groupType == groupType }
        override suspend fun insertCoefficient(coefficient: ReferenceEvCoefficientEntity) =
                base.ecrireLigne(T.REFERENCE_EV_COEFFICIENTS, coefficient)
        override suspend fun insertCoefficients(coefficients: List<ReferenceEvCoefficientEntity>) =
                base.ecrire { coefficients.forEach { base.ecrireLigne(T.REFERENCE_EV_COEFFICIENTS, it) } }
        override suspend fun deleteCoefficientsForReference(referenceEvId: String) =
                base.supprimerEnfants(T.REFERENCE_EV_COEFFICIENTS, referenceEvId)
        override suspend fun deleteCoefficientsForReferenceByGroup(referenceEvId: String, groupType: String) =
                base.ecrire {
                    base.enfants(T.REFERENCE_EV_COEFFICIENTS, referenceEvId).filter { it.groupType == groupType }
                            .forEach { base.supprimer(T.REFERENCE_EV_COEFFICIENTS, it) }
                }
        override suspend fun getNutrientsForReference(referenceEvId: String) = base.enfants(T.REFERENCE_EV_NUTRIENTS, referenceEvId)
        override suspend fun getNutrientsForReferenceByLevel(referenceEvId: String, reflevel: String) =
                base.enfants(T.REFERENCE_EV_NUTRIENTS, referenceEvId).filter { it.reflevel == reflevel }
        override suspend fun getNutrientForReference(referenceEvId: String, nutrientCode: String, reflevel: String) =
                base.enfants(T.REFERENCE_EV_NUTRIENTS, referenceEvId).firstOrNull { it.nutrientCode == nutrientCode && it.reflevel == reflevel }
        override suspend fun insertNutrient(nutrient: ReferenceEvNutrientEntity) = base.ecrireLigne(T.REFERENCE_EV_NUTRIENTS, nutrient)
        override suspend fun insertNutrients(nutrients: List<ReferenceEvNutrientEntity>) =
                base.ecrire { nutrients.forEach { base.ecrireLigne(T.REFERENCE_EV_NUTRIENTS, it) } }
        override suspend fun deleteNutrientsForReference(referenceEvId: String) =
                base.supprimerEnfants(T.REFERENCE_EV_NUTRIENTS, referenceEvId)
        override suspend fun deleteNutrientsForReferenceByLevel(referenceEvId: String, reflevel: String) =
                base.ecrire {
                    base.enfants(T.REFERENCE_EV_NUTRIENTS, referenceEvId).filter { it.reflevel == reflevel }
                            .forEach { base.supprimer(T.REFERENCE_EV_NUTRIENTS, it) }
                }
        override suspend fun deleteNutrientForReference(referenceEvId: String, nutrientCode: String, reflevel: String) =
                base.ecrire {
                    base.enfants(T.REFERENCE_EV_NUTRIENTS, referenceEvId)
                            .filter { it.nutrientCode == nutrientCode && it.reflevel == reflevel }
                            .forEach { base.supprimer(T.REFERENCE_EV_NUTRIENTS, it) }
                }
        override suspend fun deleteAllEquationRelations() = base.supprimerSi(T.REFERENCE_EV_EQUATIONS) { true }
        override suspend fun deleteAllCoefficients() = base.supprimerSi(T.REFERENCE_EV_COEFFICIENTS) { true }
        override suspend fun deleteAllNutrients() = base.supprimerSi(T.REFERENCE_EV_NUTRIENTS) { true }
    }

    private val biblioAliment = object : AlimentBiblioRefDao {
        override suspend fun insertAll(entities: List<AlimentBiblioRefEntity>) =
                base.ecrire { entities.forEach { base.ecrireLigne(T.ALIMENT_BIBLIO_REFS, it) } }
        override suspend fun deleteForAliment(alimentUuid: String) = base.supprimerEnfants(T.ALIMENT_BIBLIO_REFS, alimentUuid)
        override suspend fun getBiblioRefUuids(alimentUuid: String) =
                base.enfants(T.ALIMENT_BIBLIO_REFS, alimentUuid).map { it.biblioRefUuid }
        override suspend fun getBiblioRefsForAliments(alimentUuids: List<String>) =
                alimentUuids.distinct().flatMap { base.enfants(T.ALIMENT_BIBLIO_REFS, it) }
    }

    private val sections = object : HtmlSectionDao {
        private suspend fun conseils() = base.toutes(T.HTML_SECTIONS).filter { it.category.contains("CONSEIL") && !it.isTemplate }
        override suspend fun insertSection(section: HtmlSectionEntity) = base.ecrireLigne(T.HTML_SECTIONS, section)
        override suspend fun updateSection(section: HtmlSectionEntity) = base.mettreAJour(T.HTML_SECTIONS, section)
        override suspend fun deleteSection(section: HtmlSectionEntity) = base.supprimer(T.HTML_SECTIONS, section)
        override suspend fun getAllSections() = base.toutes(T.HTML_SECTIONS)
        override suspend fun getSectionById(id: String) = base.parId(T.HTML_SECTIONS, id)
        override suspend fun getSectionsByCategory(category: String) = base.toutes(T.HTML_SECTIONS).filter { it.category == category }
        override suspend fun getTemplateSections() = base.toutes(T.HTML_SECTIONS).filter { it.isTemplate }
        override suspend fun searchSections(query: String) =
                base.toutes(T.HTML_SECTIONS).filter { it.title.contientSansCasse(query) || it.category.contientSansCasse(query) }
        override suspend fun deleteAllSections() = base.supprimerSi(T.HTML_SECTIONS) { true }
        override suspend fun insertLibrary(library: HtmlSectionLibraryEntity) = base.ecrireLigne(T.HTML_SECTION_LIBRARIES, library)
        override suspend fun updateLibrary(library: HtmlSectionLibraryEntity) = base.mettreAJour(T.HTML_SECTION_LIBRARIES, library)
        override suspend fun deleteLibrary(library: HtmlSectionLibraryEntity) = base.supprimer(T.HTML_SECTION_LIBRARIES, library)
        override suspend fun getAllLibraries() = base.toutes(T.HTML_SECTION_LIBRARIES)
        override suspend fun getLibraryById(id: String) = base.parId(T.HTML_SECTION_LIBRARIES, id)
        override suspend fun deleteAllLibraries() = base.supprimerSi(T.HTML_SECTION_LIBRARIES) { true }
        override suspend fun searchConseils(query: String, limit: Int) = conseils()
                .filter { it.title.contientSansCasse(query) || it.contentJson.contientSansCasse(query) }
                .sortedWith(compareByDescending<HtmlSectionEntity> { it.usageCount }.thenByDescending { it.updatedAt }).take(limit)
        override suspend fun getConseilsByCategory(category: String) =
                base.toutes(T.HTML_SECTIONS).filter { it.category == category && !it.isTemplate }
                        .sortedWith(compareByDescending<HtmlSectionEntity> { it.priority }.thenByDescending { it.usageCount })
        override suspend fun getConseilsRecents(limit: Int) =
                conseils().filter { it.lastUsed != null }.sortedByDescending { it.lastUsed }.take(limit)
        override suspend fun getConseilsByPriority(minPriority: Int) = conseils().filter { it.priority >= minPriority }
                .sortedWith(compareByDescending<HtmlSectionEntity> { it.priority }.thenByDescending { it.usageCount })
        override suspend fun getConseilsPopulaires(limit: Int) =
                conseils().filter { it.isActive }.sortedByDescending { it.usageCount }.take(limit)
        override suspend fun getConseilsCount() = conseils().count { it.isActive }
    }

    private val prevision = object : WeightForecastLogDao {
        override suspend fun insert(log: WeightForecastLogEntity) = base.ecrireLigne(T.WEIGHT_FORECAST_LOGS, log)
        override suspend fun getLastForAnimal(animalUuid: String) =
                base.toutes(T.WEIGHT_FORECAST_LOGS).filter { it.animalUuid == animalUuid }.maxByOrNull { it.createdAt }
        override suspend fun getAll() = base.toutes(T.WEIGHT_FORECAST_LOGS).sortedBy { it.createdAt }
    }

    private val exploration = object : MultiRationExplorationDao {
        override suspend fun getAll() = base.toutes(T.MULTI_RATION_EXPLORATIONS).sortedByDescending { it.updatedAt }
        override suspend fun getById(uuid: String) = base.parId(T.MULTI_RATION_EXPLORATIONS, uuid)
        override suspend fun upsert(exploration: MultiRationExplorationEntity) = base.ecrireLigne(T.MULTI_RATION_EXPLORATIONS, exploration)
        override suspend fun deleteById(uuid: String) = base.supprimerCle("MULTI_RATION_EXPLORATIONS", T.MULTI_RATION_EXPLORATIONS.cleDe(uuid))
    }

    override fun foodDao(): FoodDao = aliment
    override fun animalDao(): AnimalDao = animal
    override fun consultationDao(): ConsultationDao = consultation
    override fun recipeDao(): RecipeDao = recette
    override fun nutrientValueDao(): NutrientValueDao = valeurs
    override fun customNutrientDao(): CustomNutrientDao = nutrimentPerso
    override fun biblioRefDao(): BiblioRefDao = biblio
    override fun alimentBiblioRefDao(): AlimentBiblioRefDao = biblioAliment
    override fun equationDao(): EquationDao = equation
    override fun referenceEvDao(): ReferenceEvDao = referentiel
    override fun htmlSectionDao(): HtmlSectionDao = sections
    override fun examGradingDao(): ExamGradingDao = examen
    override fun energyPerSpeciesDao(): EnergyPerSpeciesDao = energie
    override fun multiRationExplorationDao(): MultiRationExplorationDao = exploration
    override fun weightForecastLogDao(): WeightForecastLogDao = prevision
}
