package fr.vetbrain.vetnutri_mp.Utils

import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

fun instantNow(): Instant {
    val clock: Clock = Clock.System
    return (clock.now())
}

fun today(): LocalDateTime {
    return instantNow().toLocalDateTime(TimeZone.currentSystemDefault())
}

/** Date et heure locales « jj/mm/aaaa hh:mm » d'un instant en millisecondes. */
fun dateHeureLisible(millis: Long): String {
    val d = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault())
    fun n(v: Int) = v.toString().padStart(2, '0')
    return "${n(d.dayOfMonth)}/${n(d.monthNumber)}/${d.year} ${n(d.hour)}:${n(d.minute)}"
}

/** Comme [dateHeureLisible] pour une date ISO 8601 du serveur ; le texte tel quel s'il est illisible. */
fun dateHeureIsoLisible(iso: String?): String {
    iso ?: return ""
    return try {
        dateHeureLisible(Instant.parse(iso).toEpochMilliseconds())
    } catch (e: IllegalArgumentException) {
        AppLog.d("TimeUtils", "Date illisible : $iso")
        iso
    }
}
