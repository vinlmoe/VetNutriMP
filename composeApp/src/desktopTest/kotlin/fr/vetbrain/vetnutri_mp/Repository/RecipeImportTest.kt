package fr.vetbrain.vetnutri_mp.Repository

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import fr.vetbrain.vetnutri_mp.Data.*
import fr.vetbrain.vetnutri_mp.DataBase.AppDatabase
import fr.vetbrain.vetnutri_mp.Utils.LignesJournal
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class RecipeImportTest {
    @Test
    fun repeatedImportUpdatesRecipeAndReplacesIngredients() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver()).build()
        try {
            val recipes = DatabaseRecipeRepository(db.recipeDao(), db.foodDao())
            val foods = DatabaseFoodRepository(
                foodDao = db.foodDao(), nutrientValueDao = db.nutrientValueDao(),
                customNutrientDao = db.customNutrientDao(),
                alimentBiblioRefDao = db.alimentBiblioRefDao(),
                biblioRefDao = db.biblioRefDao(), energyPerSpeciesDao = db.energyPerSpeciesDao()
            )
            foods.insertFood(AlimentEv(uuid = "food", nom = "Test"))
            val importer = ExportImportRepository(InMemoryAnimalRepository(), recipeRepository = recipes)
            val recipe = RecipeApi("recipe", "Original", aliments = listOf(
                RecipeIngredientApi("ingredient", "food", 50.0)
            ))
            fun envelope(value: RecipeApi) = ApiEnvelope("test", 0, emptyList(), recipes = listOf(value))
            repeat(2) {
                assertEquals(1, importer.importAll(envelope(recipe)).requireComplete().recipes)
                assertEquals(1, db.recipeDao().getAllRecipes().size)
                assertEquals(1, db.recipeDao().getAlimentsForRecipe("recipe").size)
            }
            val updated = recipe.copy(name = "Updated", number = 3, aliments = listOf(
                RecipeIngredientApi("ingredient", "food", 75.0, 2)
            ))
            importer.importAll(envelope(updated)).requireComplete()
            assertEquals("Updated", db.recipeDao().getRecipeById("recipe")?.name)
            assertEquals(3, db.recipeDao().getRecipeById("recipe")?.number)
            val ingredient = db.recipeDao().getAlimentsForRecipe("recipe").single()
            assertEquals(75.0, ingredient.quantity)
            assertEquals(2, ingredient.refTarget)

            // A failed ingredient write must restore both the recipe and its ingredients.
            val invalid = updated.copy(name = "Invalid", aliments = listOf(
                RecipeIngredientApi("missing", "unknown-food", 10.0)
            ))
            val journal = mutableListOf<String>()
            assertEquals(1, importer.importAll(envelope(invalid), ExportImportRepository.ImportProgressListener({}, { journal.add(it) })).errorCount)
            // L'élément refusé est nommé : c'est ce que montre le résultat de l'import
            assertTrue("Invalid" in journal.filter(LignesJournal::estErreur).map(LignesJournal::texte).single())
            assertEquals("Updated", db.recipeDao().getRecipeById("recipe")?.name)
            assertEquals(ingredient, db.recipeDao().getAlimentsForRecipe("recipe").single())

            importer.importAll(envelope(updated.copy(aliments = emptyList()))).requireComplete()
            assertTrue(db.recipeDao().getAlimentsForRecipe("recipe").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun alimentAbsentCiteParDeuxRecettes_creeUneSeuleFois() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>()
            .setDriver(BundledSQLiteDriver()).build()
        try {
            val foods = DatabaseFoodRepository(foodDao = db.foodDao(), nutrientValueDao = db.nutrientValueDao())
            val importer = ExportImportRepository(
                InMemoryAnimalRepository(), foodRepository = foods,
                recipeRepository = DatabaseRecipeRepository(db.recipeDao(), db.foodDao())
            )
            val recettes = listOf("r1", "r2").map { id ->
                RecipeApi(id, "Recette $id", aliments = listOf(RecipeIngredientApi("ing-$id", "absent", 10.0)))
            }

            val compte = importer.importAll(ApiEnvelope("test", 0, emptyList(), recipes = recettes)).requireComplete()

            assertEquals(2, compte.recipes)
            assertEquals(1, compte.foods)
            assertEquals(listOf("absent"), foods.getAllFoods().map { it.uuid })
            // Identifiants d'ingrédients conservés
            assertEquals("ing-r1", db.recipeDao().getAlimentsForRecipe("r1").single().uuid)
        } finally {
            db.close()
        }
    }
}
