package fr.vetbrain.vetnutri_mp.Utils

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Dispatcher des entrées-sorties de la plateforme : `Dispatchers.IO` pour les applications
 * installées, `Dispatchers.Default` pour la version web (wasmJs n'a qu'un fil d'exécution).
 */
internal expect val dispatcherEntreesSorties: CoroutineDispatcher

object AppDispatchers {
    private val platformDispatcher = PlatformDispatcher()
    private var _io: CoroutineDispatcher = dispatcherEntreesSorties
    private var _default: CoroutineDispatcher = Dispatchers.Default
    private var _main: CoroutineDispatcher = try {
        platformDispatcher.provideMainDispatcher()
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        // Fallback pour éviter les erreurs Android sur desktop
        Dispatchers.Main
    }

    // Pour les opérations de base de données et I/O
    val IO: CoroutineDispatcher
        get() = _io

    // Pour les opérations CPU-intensives
    val Default: CoroutineDispatcher
        get() = _default

    // Pour les opérations UI
    val Main: CoroutineDispatcher
        get() {
            return _main
        }

    // Fonction pour injecter des dispatchers pour les tests
    internal fun setDispatchers(
            io: CoroutineDispatcher = dispatcherEntreesSorties,
            default: CoroutineDispatcher = Dispatchers.Default,
            main: CoroutineDispatcher
    ) {
        _io = io
        _default = default
        _main = main
    }

    // Fonction pour réinitialiser les dispatchers par défaut
    internal fun resetDispatchers() {
        _io = dispatcherEntreesSorties
        _default = Dispatchers.Default
        _main = try {
            platformDispatcher.provideMainDispatcher()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            // Fallback pour éviter les erreurs Android sur desktop
            Dispatchers.Main
        }
    }
}
