package fr.vetbrain.vetnutri_mp.Repository

import fr.vetbrain.vetnutri_mp.Data.ExamGrade
import fr.vetbrain.vetnutri_mp.Data.ExamGradingRuleSet

/**
 * Repository de la notation d'examen : barème par examen et exercice, notes des copies.
 * Implémentation Room : [DatabaseExamGradingRepository].
 */
interface ExamGradingRepository {
    suspend fun getRule(examId: String, exerciseId: String): ExamGradingRuleSet?
    suspend fun saveRule(rule: ExamGradingRuleSet)
    suspend fun getGrades(examId: String, exerciseId: String): List<ExamGrade>
    suspend fun saveGrades(grades: List<ExamGrade>)
    suspend fun clearGrades(examId: String, exerciseId: String)
}
