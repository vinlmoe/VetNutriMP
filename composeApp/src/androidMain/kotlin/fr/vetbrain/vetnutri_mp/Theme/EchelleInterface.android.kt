package fr.vetbrain.vetnutri_mp.Theme

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import kotlin.math.roundToInt

/** Densité de l'appareil, lue sous l'activité : celle de l'activité porte déjà l'échelle ([RessourcesALEchelle]). */
@Composable
internal actual fun densiteDuSysteme(): Density {
    val contexte = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(contexte, configuration) {
        Density((contexte as? ContextWrapper)?.baseContext ?: contexte)
    }
}

/**
 * Ressources d'une activité à l'échelle de l'interface. Un dialogue ou un menu s'ouvre dans sa propre
 * fenêtre et y reprend la densité des ressources de l'activité, pas celle fournie par Compose : sans
 * cela, ils resteraient à la taille du système.
 */
internal class RessourcesALEchelle(private val contexteDeBase: () -> Context) {
    private var echelle = 1f
    private var configuration: Configuration? = null
    private var ressources: Resources? = null

    fun pour(systeme: Resources): Resources {
        val voulue = EchelleInterface.valeur
        if (voulue == 1f) return systeme
        val actuelle = systeme.configuration
        ressources?.let { if (echelle == voulue && configuration?.diff(actuelle) == 0) return it }
        val agrandie = Configuration(actuelle).apply { densityDpi = (actuelle.densityDpi * voulue).roundToInt() }
        return contexteDeBase().createConfigurationContext(agrandie).resources.also {
            echelle = voulue
            configuration = Configuration(actuelle)
            ressources = it
        }
    }
}
