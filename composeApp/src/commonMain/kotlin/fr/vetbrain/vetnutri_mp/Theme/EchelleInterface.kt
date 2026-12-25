package fr.vetbrain.vetnutri_mp.Theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.createPreferencesStorage
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import kotlin.math.roundToInt

/**
 * Échelle de l'interface choisie dans Paramètres et gardée sur l'appareil (dans la version web, le temps
 * de la page : rien n'est gardé sur le poste). Elle s'applique à la densité de l'écran, donc à tout ce
 * qui est mesuré en dp ou en sp, sans multiplicateur à écrire dans les vues : à 150 %, un écran de
 * 900 dp en compte 600 et passe de lui-même à la mise en page d'un petit écran.
 */
object EchelleInterface {
    const val MIN = 0.5f
    const val MAX = 2f
    const val PAS = 0.1f
    private const val CLE = "interface.scale"

    var valeur by mutableStateOf(1f)
        private set

    /** Bornée, et arrondie au centième : dix pas de 0,1 donnent 1 et non 1,0000001. */
    fun regler(echelle: Float) {
        valeur = (echelle.coerceIn(MIN, MAX) * 100).roundToInt() / 100f
    }

    suspend fun enregistrer() = createPreferencesStorage().saveString(CLE, valeur.toString())

    /** Reprend l'échelle enregistrée ; sans réglage, ou s'il est illisible, l'échelle ne change pas. */
    suspend fun charger() {
        try {
            createPreferencesStorage().getString(CLE, "").toFloatOrNull()?.takeIf { it.isFinite() }?.let(::regler)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("EchelleInterface", "Échelle de l'interface illisible : ${e.message}")
        }
    }
}

/** Densité de l'écran avant l'échelle : un thème dans un autre (version web) ne la multiplie pas deux fois. */
private val LocalDensiteSysteme = staticCompositionLocalOf<Density?> { null }

/** Densité de l'écran telle que le système la donne, sans l'échelle de l'interface. */
@Composable
internal expect fun densiteDuSysteme(): Density

@Composable
internal fun AvecEchelleInterface(contenu: @Composable () -> Unit) {
    val systeme = LocalDensiteSysteme.current ?: densiteDuSysteme()
    CompositionLocalProvider(
            LocalDensiteSysteme provides systeme,
            LocalDensity provides Density(systeme.density * EchelleInterface.valeur, systeme.fontScale),
            content = contenu
    )
}
