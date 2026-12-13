package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationKeyword
import fr.vetbrain.vetnutri_mp.Data.Ration

/** Repository des consultations et de leurs mots-clés. Implémentation Room : [DatabaseConsultationRepository]. */
interface ConsultationRepository {
    suspend fun saveConsultation(consultation: ConsultationEv)
    suspend fun getConsultationsForAnimal(animalId: String): List<ConsultationEv>
    suspend fun getConsultationById(id: String): ConsultationEv?
    suspend fun deleteConsultation(consultation: ConsultationEv)
    suspend fun applyRecipeToRation(recipe: Ration, rationId: String)
    suspend fun getAllKeywords(): List<ConsultationKeyword>
    suspend fun saveKeyword(keyword: ConsultationKeyword)

    /** Fusionne les mots-clés livrés en double ; renvoie le nombre de consultations modifiées. */
    suspend fun mergeDuplicateKeywords(): Int
}
