package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Export.HtmlSection
import fr.vetbrain.vetnutri_mp.Export.SectionCategory

/** Repository des sections HTML réutilisables. Implémentation Room : [DatabaseHtmlSectionRepository]. */
interface HtmlSectionRepository {
    /** Sauvegarde une section HTML */
    suspend fun saveSection(section: HtmlSection): Result<Unit>

    /** Met à jour une section HTML */
    suspend fun updateSection(section: HtmlSection): Result<Unit>

    /** Supprime une section HTML */
    suspend fun deleteSection(sectionId: String): Result<Unit>

    /** Récupère une section HTML par son ID */
    suspend fun getSectionById(id: String): Result<HtmlSection?>

    /** Récupère toutes les sections HTML */
    suspend fun getAllSections(): Result<List<HtmlSection>>

    /** Récupère les sections par catégorie */
    suspend fun getSectionsByCategory(category: SectionCategory): Result<List<HtmlSection>>

    /** Récupère les sections modèles */
    suspend fun getTemplateSections(): Result<List<HtmlSection>>

    /** Recherche des sections HTML */
    suspend fun searchSections(query: String): Result<List<HtmlSection>>

    /** Crée une nouvelle section à partir d'un modèle */
    suspend fun createFromTemplate(templateId: String, newTitle: String): Result<HtmlSection>

    /** Duplique une section existante */
    suspend fun duplicateSection(sectionId: String, newTitle: String): Result<HtmlSection>
}
