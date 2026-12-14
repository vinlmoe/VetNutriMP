package fr.vetbrain.vetnutri_mp.Examens

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Dates des examens : le serveur parle en ISO 8601 UTC, l'écran en heure locale
 * « AAAA-MM-JJ HH:MM ».
 */
object DatesExamens {
    /** Date du serveur affichée en heure locale ; le texte tel quel s'il est illisible. */
    fun versLocal(iso: String?, fuseau: TimeZone = TimeZone.currentSystemDefault()): String {
        iso ?: return ""
        return try {
            val l = Instant.parse(iso).toLocalDateTime(fuseau)
            "${l.year}-${deux(l.monthNumber)}-${deux(l.dayOfMonth)} ${deux(l.hour)}:${deux(l.minute)}"
        } catch (e: IllegalArgumentException) {
            fr.vetbrain.vetnutri_mp.Utils.AppLog.d("DatesExamens", "Date illisible : ${e.message}")
            iso
        }
    }

    /** Saisie locale « AAAA-MM-JJ HH:MM » (ou avec « T ») vers l'ISO UTC du serveur ; null si invalide. */
    fun versIso(saisie: String, fuseau: TimeZone = TimeZone.currentSystemDefault()): String? {
        val texte = saisie.trim().replace(' ', 'T')
        if (texte.isEmpty()) return null
        return try {
            val instant = LocalDateTime.parse(texte).toInstant(fuseau)
            Instant.fromEpochSeconds(instant.epochSeconds).toString()
        } catch (e: IllegalArgumentException) {
            fr.vetbrain.vetnutri_mp.Utils.AppLog.d("DatesExamens", "Saisie de date invalide : ${e.message}")
            null
        }
    }

    private fun deux(n: Int) = n.toString().padStart(2, '0')
}
