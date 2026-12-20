package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AlimentEvJson
import fr.vetbrain.vetnutri_mp.Data.AlimentEvLight
import fr.vetbrain.vetnutri_mp.Data.NutrientQuantity
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.Nutrient
import kotlinx.coroutines.flow.Flow

/** Résultat de l'importation d'aliments contenant des statistiques détaillées */
data class FoodImportResult(
        val importedCount: Int,
        val updatedCount: Int,
        val deletedCount: Int,
        val errorCount: Int,
        val totalCount: Int,
        val nonResolvedNutrientsCount: Int,
        val nonResolvedNutrients: List<String> = emptyList()
)

/** Interface définissant les opérations de base pour la gestion des aliments. */
interface FoodRepository {
    suspend fun insert(food: AlimentEv)
    suspend fun update(food: AlimentEv)
    suspend fun delete(food: AlimentEv)
    suspend fun getAllFoods(): List<AlimentEv>
    suspend fun getFoodById(id: String): AlimentEv?
    fun observeAllFoods(): Flow<List<AlimentEv>>

    /**
     * Récupère une liste légère de tous les aliments sans les valeurs nutritionnelles. Cette
     * méthode est optimisée pour les performances lorsque seules les informations de base des
     * aliments sont nécessaires.
     *
     * @return Une liste d'objets AlimentEvLight contenant les informations de base des aliments
     */
    suspend fun getAllFoodsLight(): List<AlimentEvLight>

    /**
     * Importe une liste d'aliments et les insère dans la base de données
     * @param foods Liste des aliments à importer
     * @return Résultat détaillé de l'importation
     */
    suspend fun importFoods(
            foods: List<AlimentEvJson>,
            mergeNutrients: Boolean = false,
            importOnlyIfNewer: Boolean = false
    ): FoodImportResult

    /**
     * Insère un aliment avec ses propriétés associées (espèces, indications, valeurs de nutriments)
     * @param food Aliment à insérer
     */
    suspend fun insertFood(food: AlimentEv)

    /**
     * Récupère un aliment avec toutes ses propriétés associées par UUID
     * @param uuid UUID de l'aliment à récupérer
     * @return L'aliment complet ou null si non trouvé
     */
    suspend fun getFood(uuid: String): AlimentEv?

    /**
     * Supprime un aliment et toutes ses propriétés associées
     * @param uuid UUID de l'aliment à supprimer
     */
    suspend fun deleteFood(uuid: String)

    /**
     * Met à jour un aliment et toutes ses propriétés associées
     * @param food Aliment à mettre à jour
     */
    suspend fun updateFood(food: AlimentEv)

    /**
     * Supprime tous les aliments de la base de données
     * @return Le nombre d'aliments supprimés
     */
    suspend fun clearAllFoods(): Int

    /**
     * Identifiants de tous les aliments. Par défaut par [getAllFoods] ; l'implémentation Room ne
     * lit que la colonne (un import n'a pas à charger 11 000 aliments et leurs valeurs pour
     * savoir lesquels existent).
     */
    suspend fun getAllFoodIds(): Set<String> = getAllFoods().map { it.uuid }.toSet()

    /** Retourne le nombre d'aliments sans charger leur contenu. */
    suspend fun getFoodsCount(): Int

    /** Retourne les labels de nutriments distincts présents dans la base (sans charger les valeurs). */
    suspend fun getDistinctNutrientLabels(): List<String>

    /**
     * Récupère plusieurs aliments en une seule opération batch par leurs UUID.
     * Par défaut, délègue à getFood() individuellement ; les implémentations peuvent surcharger
     * avec une requête batch pour de meilleures performances.
     */
    suspend fun getFoodsByUuids(uuids: List<String>): Map<String, AlimentEv> {
        return uuids.mapNotNull { uuid -> getFood(uuid)?.let { uuid to it } }.toMap()
    }

    /**
     * Importe des aliments du domaine (aliments et nutriments). Par défaut, les convertit en
     * [AlimentEvJson] et délègue à [importFoods] ; l'implémentation Room fait un import par lots.
     */
    /**
     * Vrai si [importFoodsDomain] importe par lots (implémentation Room) : l'import d'une
     * sauvegarde l'appelle alors en une fois au lieu d'insérer les aliments un par un.
     */
    val importParLots: Boolean
        get() = false

    /** Recharge les aliments (après un import en lot) ; rien à faire par défaut. */
    suspend fun forceRefresh() {}

    suspend fun importFoodsDomain(
            aliments: List<AlimentEv>,
            mergeNutrients: Boolean = false,
            importOnlyIfNewer: Boolean = false
    ): FoodImportResult =
            importFoods(
                    aliments.map { it.toAlimentEvJson() },
                    mergeNutrients = mergeNutrients,
                    importOnlyIfNewer = importOnlyIfNewer
            )

    /**
     * Charge les valeurs des nutriments demandés pour une liste d'aliments (clé : UUID de
     * l'aliment). Par défaut : aucune valeur.
     */
    suspend fun loadNutrientsForFoods(
            foodUuids: List<String>,
            nutrients: List<Nutrient>
    ): Map<String, Map<Nutrient, Double>> = emptyMap()

    /**
     * Début d'une série d'écritures : l'implémentation peut différer la notification des
     * observateurs jusqu'à [endBatch]. Par défaut, sans effet.
     */
    fun beginBatch() {}

    /** Fin d'une série d'écritures commencée par [beginBatch]. Par défaut, sans effet. */
    fun endBatch() {}
}

/** Conversion d'un aliment du domaine vers son format JSON d'import. */
internal fun AlimentEv.toAlimentEvJson(): AlimentEvJson {
    return AlimentEvJson(
        UUID = uuid,
        nom = nom ?: "",
        group = group?.name ?: "",
        foodKind = typeAliment?.name ?: "",
        ingredients = ingredients ?: "",
        prix = price ?: 0.0,
        categoriePrix = categPrice ?: "i",
        marque = brand ?: "",
        indication = indicat.map { it.name },
        // Champ hérité : espèce principale = première espèce reconnue de la liste
        // (à l'import, la liste Especes prime ; 0 = chien si aucune n'est reconnue).
        espece = especes.firstNotNullOfOrNull { Espece.getFromString(it) }?.categorie ?: 0,
        Especes = especes,
        gamme = gamme ?: "",
        dateMaj = lastUpdateDate ?: "",
        imageRef = imageRef ?: "",
        presentation = cont?.name ?: "",
        quantInt = quantInt ?: 0.0,
        cont = cont?.name ?: "NO",
        deprecated = deprecated,
        DataB = dataB ?: "6",
        valMap = valMap.mapKeys { it.key.label }.mapValues { (_, quantity) ->
            NutrientQuantity(
                value = quantity.value,
                nut = quantity.unit
            )
        },
        energieParEspece = energieParEspece
    )
}
