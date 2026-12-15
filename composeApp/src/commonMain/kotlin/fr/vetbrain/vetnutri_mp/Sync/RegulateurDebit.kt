package fr.vetbrain.vetnutri_mp.Sync

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Régulateur du nombre de requêtes d'une application vers le serveur.
 *
 * Le serveur plafonne les requêtes par compte (`Http/RequestThrottle`, 429 `rate_limited`). Pour
 * ne jamais l'atteindre, même si une boucle s'emballe (synchronisation relancée sans fin, écran
 * qui recharge), chaque requête prend ici un créneau : une rafale de [rafale] requêtes part sans
 * attendre, puis une requête par [intervalle]. Avec les valeurs par défaut : 60 d'un coup, puis
 * 8 par seconde, sous le plafond du serveur (600 par minute).
 */
class RegulateurDebit(
        private val intervalle: Duration = 125.milliseconds,
        private val rafale: Int = 60,
        horloge: TimeSource = TimeSource.Monotonic
) {
    private val verrou = Mutex()
    private val origine = horloge.markNow()
    private var dernierCreneau: Duration? = null

    /** Attend, s'il le faut, le créneau de la prochaine requête. */
    suspend fun attendre() {
        if (intervalle <= Duration.ZERO) return
        val attente = verrou.withLock { reserver() }
        if (attente > Duration.ZERO) delay(attente)
    }

    /** Réserve le créneau suivant et rend le temps à attendre (négatif ou nul : tout de suite). */
    private fun reserver(): Duration {
        val maintenant = origine.elapsedNow()
        // Un régulateur resté au repos ne garde pas plus d'une rafale d'avance.
        val plancher = maintenant - intervalle * rafale
        val creneau = maxOf(dernierCreneau ?: plancher, plancher) + intervalle
        dernierCreneau = creneau
        return creneau - maintenant
    }

    companion object {
        /** Aucune attente (tests). */
        val SANS_LIMITE = RegulateurDebit(Duration.ZERO)

        /** Essais d'une requête refusée pour débit dépassé, après le premier. */
        const val REPRISES = 2

        /**
         * Attente avant de renvoyer une requête refusée par 429 `rate_limited` : le délai annoncé
         * par le serveur (`Retry-After`), borné pour ne pas figer l'application.
         */
        fun attenteApresRefus(e: ApiException): Duration = (e.retryAfterSeconds ?: 5).coerceIn(1, 65).seconds
    }
}
