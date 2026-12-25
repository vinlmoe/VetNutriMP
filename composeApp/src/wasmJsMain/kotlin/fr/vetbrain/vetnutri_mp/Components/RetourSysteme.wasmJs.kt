package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.delay

private fun positionJs(): Int = js("((history.state && history.state.vetnutriRetour) || 0)")

private fun ajouterEntreeJs(position: Int): Unit = js("{ history.pushState({ vetnutriRetour: position }, ''); }")

private fun deplacerJs(pas: Int): Unit = js("{ history.go(pas); }")

/**
 * [action] à chaque changement d'entrée. Une entrée sans numéro ne vient pas de l'application (adresse
 * modifiée à la main) : elle prend le numéro de la précédente, l'écran ne bouge pas.
 */
private fun ecouterHistoriqueJs(action: () -> Unit): Unit = js(
        """{
        let derniere = (history.state && history.state.vetnutriRetour) || 0;
        history.replaceState({ vetnutriRetour: derniere }, '');
        const ajouter = history.pushState;
        history.pushState = function (etat) {
            if (etat && etat.vetnutriRetour !== undefined) { derniere = etat.vetnutriRetour; }
            return ajouter.apply(this, arguments);
        };
        window.addEventListener('popstate', (e) => {
            if (!e.state || e.state.vetnutriRetour === undefined) {
                history.replaceState({ vetnutriRetour: derniere }, '');
                return;
            }
            derniere = e.state.vetnutriRetour;
            action();
        });
    }"""
)

private object EntreesDeLaPage : EntreesHistorique {
    override val position: Int get() = positionJs()
    override fun ajouter(position: Int) = ajouterEntreeJs(position)
    override fun deplacer(pas: Int) = deplacerJs(pas)
}

/** Un seul suivi par page : il survit au changement d'espace, qui recrée l'application. */
private object RetourNavigateur {
    var action: () -> Unit = {}
    val historique = HistoriqueRetour(EntreesDeLaPage) { action() }

    init { ecouterHistoriqueJs { historique.auDeplacement() } }
}

/** Relie la flèche du navigateur aux dialogues et aux menus de Compose, qui se ferment avant l'écran. */
private class EntreeDialogues(private val onOuvert: (Boolean) -> Unit) : NavigationEventInput() {
    override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) = onOuvert(hasEnabledHandlers)
    fun fermer() = dispatchOnBackCompleted()
}

/** Un menu qui se ferme en ouvrant un écran compte pour un seul changement. */
private const val DELAI_ALIGNEMENT_MS = 150L

@Composable
actual fun EcouterRetourSysteme(profondeur: Int, onRetour: () -> Unit) {
    val repartiteur = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    var dialogueOuvert by remember { mutableStateOf(false) }
    var retours by remember { mutableStateOf(0) }
    val dialogues = remember { EntreeDialogues { dialogueOuvert = it } }
    DisposableEffect(repartiteur, dialogues) {
        repartiteur?.addInput(dialogues)
        onDispose { repartiteur?.removeInput(dialogues) }
    }
    val action by rememberUpdatedState { if (dialogueOuvert) dialogues.fermer() else onRetour() }
    DisposableEffect(Unit) {
        RetourNavigateur.action = { action(); retours++ }
        onDispose {
            RetourNavigateur.action = {}
            RetourNavigateur.historique.suivre(0)
        }
    }
    val niveau = profondeur + if (dialogueOuvert) 1 else 0
    LaunchedEffect(niveau, retours) {
        delay(DELAI_ALIGNEMENT_MS)
        RetourNavigateur.historique.suivre(niveau)
    }
}
