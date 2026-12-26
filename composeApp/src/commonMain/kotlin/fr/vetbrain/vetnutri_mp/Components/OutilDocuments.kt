package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Outil qui met graphiques, tableaux et valeurs dans Word, PowerPoint ou LaTeX. */
interface OutilDocuments {
    /** Faux : pas d'onglet Documents dans Paramètres. */
    val aDesReglages: Boolean get() = true

    /** Paramètres > Documents : modules à installer, documents LaTeX reliés. */
    @Composable
    fun Reglages()

    /** Fenêtre de choix quand elle s'ouvre dans l'application elle-même ; sur ordinateur, elle est à côté. */
    @Composable
    fun Fenetre() = Unit

    /** Ouvre la fenêtre de choix sur ce que montre la fiche animal ; [enTableau] : ses tableaux d'abord, sinon ses graphiques. */
    fun montrerAnimal(animal: String, consultation: String?, ration: String?, enTableau: Boolean)
}

/** Fourni par `main.kt` sur ordinateur (documents reliés) et par `AppWeb` dans le navigateur (copie sans lien) ; null sur téléphone et tablette. */
val LocalOutilDocuments = staticCompositionLocalOf<OutilDocuments?> { null }
