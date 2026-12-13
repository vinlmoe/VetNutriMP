package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Data.Equation
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv

/**
 * Interface du repository des références nutritionnelles (`ReferenceEv`).
 *
 * Les ViewModels, vues et services ne dépendent que de cette interface ; l'implémentation Room est
 * [DatabaseReferenceEvRepository].
 */
interface ReferenceEvRepositoryInterface {
    suspend fun getAllReferenceEv(): List<ReferenceEv>
    suspend fun getReferenceEvById(id: String): ReferenceEv?

    /** Enregistre une nouvelle référence et renvoie son identifiant. */
    suspend fun saveReferenceEv(referenceEv: ReferenceEv): String
    suspend fun updateReferenceEv(referenceEv: ReferenceEv)
    suspend fun deleteReferenceEv(id: String)

    /** Enregistre une référence importée en conservant les identifiants de ses coefficients. */
    suspend fun saveReferenceEvForImport(referenceEv: ReferenceEv): String

    // Variantes renvoyant un succès booléen (exceptions interceptées)
    suspend fun getAll(): List<ReferenceEv>
    suspend fun getById(id: String): ReferenceEv?
    suspend fun create(reference: ReferenceEv): Boolean
    suspend fun update(reference: ReferenceEv): Boolean
    suspend fun delete(id: String): Boolean

    /** Supprime toutes les références ; renvoie le nombre de références supprimées. */
    suspend fun clearAllReferences(): Int

    // Remplacement d'une équation d'une référence ; false si la référence est introuvable
    suspend fun updateEquationBW(referenceId: String, equation: Equation): Boolean
    suspend fun updateEquationBEE(referenceId: String, equation: Equation): Boolean
    suspend fun updateEquationDEcom(referenceId: String, equation: Equation): Boolean
    suspend fun updateEquationDEraw(referenceId: String, equation: Equation): Boolean
    suspend fun updateEquationME(referenceId: String, equation: Equation): Boolean
}
