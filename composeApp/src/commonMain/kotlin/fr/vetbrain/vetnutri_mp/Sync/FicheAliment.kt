package fr.vetbrain.vetnutri_mp.Sync

import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.LignesFiche
import fr.vetbrain.vetnutri_mp.DataBase.AlimentBiblioRefEntity
import fr.vetbrain.vetnutri_mp.DataBase.EnergyPerSpeciesEntity
import fr.vetbrain.vetnutri_mp.DataBase.EspeceAlimentEntity
import fr.vetbrain.vetnutri_mp.DataBase.Mappers.toFoodEntity
import fr.vetbrain.vetnutri_mp.DataBase.Mappers.toNutrientValueEntities
import fr.vetbrain.vetnutri_mp.EnLigne.CodecsEnLigne

/**
 * Lignes de fiche (format de la synchronisation) d'un aliment tel que l'écran d'édition
 * l'enregistrerait : mêmes conversions que `DatabaseFoodRepository.updateFood` (ligne FOOD,
 * espèces, valeurs nutritionnelles, références bibliographiques, énergie par espèce). Sert à
 * comparer l'aliment ouvert et l'aliment saisi pour une demande de révision : les deux passent
 * par la même conversion, seules les corrections saisies ressortent. Les indications
 * (INDICATIONS_ALIMENTS), que l'écran n'écrit pas, n'y figurent pas.
 */
object FicheAliment {
    const val TABLE = "FOOD"

    /**
     * Espèces d'une demande de révision : une espèce gardée reste écrite comme dans la fiche
     * ouverte (« CHIEN » et non son identifiant « 0 »), sinon elle ressort comme un retrait suivi
     * d'un ajout ; une espèce ajoutée s'écrit par son identifiant, comme à l'enregistrement.
     */
    fun especesPourRevision(ouvertes: List<String>, choisies: List<fr.vetbrain.vetnutri_mp.Enumer.Espece>): List<String> =
            choisies.map { espece ->
                ouvertes.firstOrNull { fr.vetbrain.vetnutri_mp.Enumer.Espece.getFromString(it) == espece } ?: espece.id
            }

    fun lignes(aliment: AlimentEv): LignesFiche {
        val id = aliment.uuid
        return mapOf(
                TABLE to listOf(CodecsEnLigne.FOOD.ligne(aliment.toFoodEntity())),
                "ESPECES_ALIMENTS" to aliment.especes.distinct().map {
                    CodecsEnLigne.ESPECES_ALIMENTS.ligne(EspeceAlimentEntity(refAliment = id, espece = it))
                },
                "NUTRIENT_VALUES" to aliment.valMap.toNutrientValueEntities(id).map { CodecsEnLigne.NUTRIENT_VALUES.ligne(it) },
                "ALIMENT_BIBLIO_REFS" to aliment.biblioRefs.map { it.uuid }.distinct().map {
                    CodecsEnLigne.ALIMENT_BIBLIO_REFS.ligne(AlimentBiblioRefEntity(alimentUuid = id, biblioRefUuid = it))
                },
                "ENERGY_PER_SPECIES" to aliment.energieParEspece.filter { (_, v) -> v > 0.0 }.map { (espece, v) ->
                    CodecsEnLigne.ENERGY_PER_SPECIES.ligne(EnergyPerSpeciesEntity(id, espece, v))
                }
        )
    }
}
