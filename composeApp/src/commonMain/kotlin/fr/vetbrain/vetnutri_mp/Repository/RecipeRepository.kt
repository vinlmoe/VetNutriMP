package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.Recette

/**
 * Repository des recettes persistantes (listes d'aliments réutilisables). Une recette est analogue
 * à une ration mais indépendante de toute consultation, et sans flags. Implémentation Room :
 * [DatabaseRecipeRepository].
 */
interface RecipeRepository {
    /** Importe une recette et remplace ses ingrédients dans une seule transaction. */
    suspend fun importRecipe(recipe: Recette)

    suspend fun createRecipe(name: String, espece: String?, description: String?): Ration

    suspend fun createRecipeWithUuid(
            uuid: String,
            name: String,
            espece: String?,
            description: String?,
            number: Int = 1
    ): Ration

    suspend fun getAllRecipes(): List<Ration>

    suspend fun getAllRecipesAsRecette(): List<Recette>

    suspend fun getRecipeById(uuid: String): Ration?

    suspend fun addAliments(recipeId: String, aliments: List<AlimentRation>)

    suspend fun replaceAliments(recipeId: String, aliments: List<AlimentRation>)

    suspend fun renameRecipe(recipeId: String, newName: String)

    /** Copie une recette et ses ingrédients sous un nouvel identifiant ; null si introuvable. */
    suspend fun cloneRecipe(recipeId: String): Ration?

    suspend fun deleteRecipe(recipeId: String)
}
