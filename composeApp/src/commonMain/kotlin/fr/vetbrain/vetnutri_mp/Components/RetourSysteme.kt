package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Écrans affichés qui répondent au Retour du système (touche ou geste d'Android, flèche du navigateur),
 * du plus général au plus profond : le dernier posé répond. Les dialogues et les menus n'y sont pas, le
 * système (ou Compose) les ferme avant.
 */
@Stable
class PileRetour {
    private val actions = mutableStateListOf<() -> Unit>()

    /** Nombre d'écrans qui répondent, l'un dans l'autre. */
    val taille: Int get() = actions.size

    internal fun ajouter(action: () -> Unit) { actions.add(action) }

    internal fun retirer(action: () -> Unit) { actions.remove(action) }

    /** Fait répondre l'écran le plus profond ; faux si aucun ne répond. */
    fun revenir(): Boolean {
        val action = actions.lastOrNull() ?: return false
        action()
        return true
    }
}

/** Pile de l'application affichée ; null dans un aperçu ou un test sans application. */
val LocalPileRetour = staticCompositionLocalOf<PileRetour?> { null }

/**
 * Le Retour du système fait la même chose que le bouton Retour visible de l'écran. [TopBar] et
 * [TopBarSimple] l'appellent déjà : à poser à la main seulement là où le bouton Retour est dessiné
 * autrement, ou pour refermer d'abord une partie de l'écran (tiroir, détail d'une liste) ; dans ce cas
 * sous un `if` : posé au moment où cette partie s'ouvre, il répond avant l'écran.
 */
@Composable
fun RetourSysteme(onRetour: () -> Unit) {
    val pile = LocalPileRetour.current ?: return
    val action by rememberUpdatedState(onRetour)
    val entree = remember(pile) { { action() } }
    DisposableEffect(pile, entree) {
        pile.ajouter(entree)
        onDispose { pile.retirer(entree) }
    }
}

/**
 * Écoute le Retour du système à la racine de l'application. [profondeur] : nombre de retours possibles
 * avant l'accueil ; à 0, rien n'est retenu (Android quitte l'application, le navigateur la page).
 */
@Composable
expect fun EcouterRetourSysteme(profondeur: Int, onRetour: () -> Unit)
