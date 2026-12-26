package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.vetbrain.vetnutri_mp.Components.OutilDocuments
import fr.vetbrain.vetnutri_mp.EnLigne.ConteneurWeb
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Outil des documents de la version web : la même fenêtre de choix que sur ordinateur, sans lien avec le document.
 * Ce qui est choisi se copie, écrit pour le logiciel où il sera collé.
 */
class OutilEnLigne(private val conteneur: ConteneurWeb) : OutilDocuments {
    private val demande = MutableStateFlow<DemandeChoix?>(null)
    private val comparaisons = Comparaisons(CarnetEnMemoire())

    override val aDesReglages = false

    @Composable
    override fun Reglages() = Unit

    override fun montrerAnimal(animal: String, consultation: String?, ration: String?, enTableau: Boolean) {
        demande.value = DemandeChoix(ModeChoix.COPIE, animal, consultation, ration = ration, onglet = if (enTableau) OngletChoix.TABLEAU else OngletChoix.FIGURE)
    }

    @Composable
    override fun Fenetre() {
        val ouverte by demande.collectAsState()
        val d = ouverte ?: return
        fun fermer() { demande.value = null }
        Dialog(onDismissRequest = ::fermer, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(if (maxWidth < AppSizes.breakpointCompact) Modifier.fillMaxSize() else Modifier.padding(20.dp).widthIn(max = 1280.dp).fillMaxSize()) {
                    key(d) {
                        val viewModel = rememberViewModel(d) { ChoixModulesViewModel(d, { SourceEnLigne(conteneur) }, comparaisons) }
                        val version by conteneur.magasin.version.collectAsState()
                        LaunchedEffect(version) { viewModel.relire() }
                        ContenuEnLigne(viewModel, ::fermer)
                    }
                }
            }
        }
    }
}

/** Fenêtre de la version web. */
@Composable
internal fun ContenuEnLigne(viewModel: ChoixModulesViewModel, fermer: () -> Unit) = ContenuFenetre(viewModel) { BarreCopie(it, fermer) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BarreCopie(etat: EtatChoix, fermer: () -> Unit) {
    var message by remember(etat.apercu) { mutableStateOf("") }
    var refuse by remember(etat.apercu) { mutableStateOf(false) }
    val copie = translate("documents.fenetre.copie")
    val refus = translate("documents.copie.refuse")
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(translate("documents.copie.pour"), style = MaterialTheme.typography.body2)
        Destination.entries.forEach { d ->
            OutlinedButton(
                enabled = etat.sePrete(d),
                onClick = { etat.copie(d)?.let { c -> copier(c) { pris -> message = if (pris) copie else refus; refuse = !pris } } }
            ) { Text(d.libelle) }
        }
        Text(
            message, Modifier.weight(1f), style = MaterialTheme.typography.caption, color = if (refuse) VetNutriColors.Error else VetNutriColors.PrimaryVariant
        )
        TextButton(onClick = fermer) { Text(translate("general.close")) }
    }
}
