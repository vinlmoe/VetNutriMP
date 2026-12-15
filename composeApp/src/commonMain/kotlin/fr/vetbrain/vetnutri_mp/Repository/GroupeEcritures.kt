package fr.vetbrain.vetnutri_mp.Repository

/**
 * Regroupe plusieurs opérations de dépôt en un seul enregistrement. Version web : un seul envoi au
 * serveur, tout ou rien, au lieu d'un aller-retour par opération (un cas ouvert en fiche de
 * lecture en demandait une douzaine). Applications installées : rien à regrouper.
 */
interface GroupeEcritures {
    suspend fun <T> grouper(bloc: suspend () -> T): T

    object Direct : GroupeEcritures {
        override suspend fun <T> grouper(bloc: suspend () -> T): T = bloc()
    }
}
