package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Export.HtmlSection
import fr.vetbrain.vetnutri_mp.Export.SectionCategory

/**
 * Repository des conseils personnalisés (sections HTML de catégorie `CONSEIL*`) et de leurs modèles.
 * Implémentation Room : [DatabaseConseilRepository].
 */
interface ConseilRepository {
    /** Récupère tous les conseils actifs */
    suspend fun getConseilsActifs(): Result<List<HtmlSection>>

    /** Récupère les conseils par espèce */
    suspend fun getConseilsParEspece(espece: String): Result<List<HtmlSection>>

    /** Incrémente le compteur d'utilisation d'un conseil */
    suspend fun incrementerUsage(conseilId: String): Result<Unit>

    /** Récupère les conseils les plus utilisés */
    suspend fun getConseilsPopulaires(limit: Int = 10): Result<List<HtmlSection>>

    /** Récupère les conseils récemment utilisés */
    suspend fun getConseilsRecents(limit: Int = 20): Result<List<HtmlSection>>

    /** Recherche de conseils par mot-clé */
    suspend fun rechercherConseils(query: String, limit: Int = 50): Result<List<HtmlSection>>

    /** Récupère les conseils par catégorie */
    suspend fun getConseilsByCategory(category: SectionCategory): Result<List<HtmlSection>>

    /** Crée un conseil à partir d'un template */
    suspend fun creerConseilDepuisTemplate(
            templateId: String,
            titre: String,
            modifications: Map<String, String> = emptyMap()
    ): Result<HtmlSection>

    /** Récupère le nombre total de conseils actifs */
    suspend fun getConseilsCount(): Result<Int>

    /** Sauvegarde un conseil (insert ou update) */
    suspend fun saveConseil(conseil: HtmlSection): Result<Unit>

    /** Récupère tous les templates de conseils */
    suspend fun getTemplatesConseils(): Result<List<HtmlSection>>

    /** Sauvegarde un conseil comme template */
    suspend fun sauvegarderCommeTemplate(conseilId: String, nomTemplate: String): Result<HtmlSection>

    /** Sauvegarde un nouveau conseil */
    suspend fun sauvegarderConseil(conseil: HtmlSection): Result<Unit>

    /** Met à jour un conseil existant */
    suspend fun mettreAJourConseil(conseil: HtmlSection): Result<Unit>

    /** Supprime un conseil */
    suspend fun supprimerConseil(conseilId: String): Result<Unit>
}
