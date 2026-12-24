package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Enumer.*

/** Filtre par nutriment avec opérateur et valeur */
data class NutrientFilter(
        val nutrient: Nutrient? = null,
        val operator: NutrientOperator = NutrientOperator.GREATER_OR_EQUAL,
        val value: Double? = null
)

/** Opérateur pour les filtres de nutriments */
enum class NutrientOperator(val displayName: String) {
        GREATER_OR_EQUAL("≥"),
        LESS_OR_EQUAL("≤")
}

/** Critère de tri */
enum class SortCriteria {
        NAME,
        PROTEIN,
        FAT,
        CARBOHYDRATE,
        FIBER,
        ENERGY,
        CALCIUM,
        PHOSPHORUS;

        val displayName: String get() = translate("tri.critere.$name")
}

/** Ordre de tri */
enum class SortOrder {
        ASCENDING,
        DESCENDING;

        val displayName: String get() = translate("tri.ordre.$name")
}

/** État partagé pour les filtres de recherche d'aliments */
data class FoodSearchFilters(
        val searchQuery: String = "",
        val selectedFoodType: FoodKind? = null,
        val selectedFoodGroup: GroupAlim? = null,
        val selectedEspece: Espece? = null,
        val selectedIndications: Set<AlimIndic> = emptySet(),
        /** Indications que l'aliment ne doit pas porter. */
        val excludedIndications: Set<AlimIndic> = emptySet(),
        val dataB: String? = null,
        val includeDeprecated: Boolean = false,
        val aminoOnly: Boolean = false,
        val nutrientFilters: List<NutrientFilter> = emptyList(),
        val sortCriteria: SortCriteria? = null,
        val sortOrder: SortOrder = SortOrder.ASCENDING
)
