package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Outil qui met graphiques, tableaux et valeurs dans Word, PowerPoint ou LaTeX. */
interface OutilDocuments {
    /** Paramètres > Documents : modules à installer, documents LaTeX reliés. */
    @Composable
    fun Reglages()

    /** Ouvre la fenêtre de choix sur ce que montre la fiche animal ; [enTableau] : ses tableaux d'abord, sinon ses graphiques. */
    fun montrerAnimal(animal: String, consultation: String?, ration: String?, enTableau: Boolean)
}

/** Fourni par `main.kt` sur ordinateur ; null ailleurs : ces logiciels ne se relient qu'à l'application de bureau. */
val LocalOutilDocuments = staticCompositionLocalOf<OutilDocuments?> { null }
