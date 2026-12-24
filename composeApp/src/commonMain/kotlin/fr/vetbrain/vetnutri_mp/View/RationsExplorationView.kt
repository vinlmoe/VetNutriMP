package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Utils.messageLisible
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.vetbrain.vetnutri_mp.Components.DropdownField
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Data.*
import fr.vetbrain.vetnutri_mp.Enumer.TypeExpressionBesoin
import fr.vetbrain.vetnutri_mp.View.AnalNut.AnalyseNutritionnelleCard
import fr.vetbrain.vetnutri_mp.View.AnalNut.MultiNutrientAdjustmentView
import fr.vetbrain.vetnutri_mp.View.AnalNut.NutrientDetailDialog
import fr.vetbrain.vetnutri_mp.View.AnalNut.SectionAlimentsRation
import fr.vetbrain.vetnutri_mp.View.Components.*
import fr.vetbrain.vetnutri_mp.ViewModel.MultiRationViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import fr.vetbrain.vetnutri_mp.Localization.translate

/** Réutilise les composants de la vue ration, sans contexte animal ni consultation. */
@Composable
internal fun RationsExplorationView(
        viewModel: MultiRationViewModel,
        scenarios: List<ScenarioExploration>,
        modifier: Modifier = Modifier
) {
    var selection by remember { mutableStateOf(scenarios.first().id) }
    val scenario = scenarios.firstOrNull { it.id == selection } ?: scenarios.first()
    val ration = scenario.ration
    var ajout by remember(selection) { mutableStateOf(false) }
    var ajustement by remember(selection) { mutableStateOf(false) }
    var detail by remember(selection, ration) { mutableStateOf<ValeurNutritionnelle?>(null) }
    var message by remember { mutableStateOf("") }
    var confirmerRetour by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val enregistrement by viewModel.enregistrementCorrections.collectAsState()
    val erreur by viewModel.erreur.collectAsState()
    val preferences by viewModel.preferences.collectAsState()
    // Un même clic peut enregistrer deux quantités (la saisie en cours, puis le bouton d'une autre ligne) :
    // la seconde part du résultat de la première, pas de la ration affichée
    val courants = remember(ration) { mutableStateOf<List<AlimentRation>>(ration.alimentMutableList) }
    fun modifierAliments(aliments: List<AlimentRation>) {
        courants.value = aliments
        viewModel.modifierRationExploration(scenario.id, aliments)
    }
    Column(modifier.fillMaxSize()) {
        TopBarSimple(title = translate("explorationRations.titre"), onNavigateBack = { if (!enregistrement) confirmerRetour = true }) {
            Button(
                    onClick = { viewModel.enregistrerCorrections() },
                    enabled = !enregistrement,
                    colors = ButtonDefaults.buttonColors(
                            backgroundColor = fr.vetbrain.vetnutri_mp.Theme.VetNutriColors.Primary,
                            contentColor = fr.vetbrain.vetnutri_mp.Theme.VetNutriColors.OnPrimary
                    )
            ) {
                Text(if (enregistrement) translate("explorationRations.enregistrement") else translate("explorationRations.enregistrer"))
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(Modifier.fillMaxWidth(), elevation = 0.dp,
                    border = androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0x1F000000))) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (scenarios.size > 1) {
                        DropdownField(label = translate("explorationRations.ration"), selectedValue = scenario.id, options = scenarios.map { it.id },
                                onValueChange = { selection = it }, valueToString = { id ->
                                    val s = scenarios.first { it.id == id }
                                    "$id — ${s.reference.nom} — ${formaterQuantite(s.poids)} kg — K ${formaterQuantite(s.k)}"
                                }, modifier = Modifier.fillMaxWidth())
                    } else {
                        Text("${scenario.reference.nom} — ${formaterQuantite(scenario.poids)} kg — K ${formaterQuantite(scenario.k)}",
                                style = MaterialTheme.typography.h6)
                    }
                    Text(translate("explorationRations.besoins", scenario.besoinStandard?.let { formaterQuantite(it) } ?: "—", scenario.besoinTotal?.let { formaterQuantite(it) } ?: "—"))
                    Text(translate("explorationRations.enregistrerAide"), style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f))
                }
            }
            erreur?.let { Text(it, color = MaterialTheme.colors.error) }
            if (message.isNotEmpty()) Text(message)
            key(selection) {
                SectionAlimentsRation(
                        selectedRation = ration, referenceUtilisee = scenario.reference,
                        besoinEnergetiqueTotal = scenario.besoinTotal,
                        besoinEnergetiqueStandard = scenario.besoinStandard,
                        equationRepository = viewModel.equationRepository,
                        onAddAliment = { ajout = true },
                        onMultiNutrientAdjustment = { ajustement = true },
                        onOpenRecipeDialog = {}, onSaveRecipe = {},
                        autoriserRecettes = false, showSnackbar = { message = it },
                        isCompact = true, isReadOnly = enregistrement,
                        onUpdateAliments = { _, aliments -> modifierAliments(aliments) },
                        onUpdateQuantite = { id, quantite ->
                            modifierAliments(courants.value.map {
                                if (it.uuid == id) it.copy(quantite = quantite) else it
                            })
                        },
                        onRemoveAliment = { id -> modifierAliments(courants.value.filterNot { it.uuid == id }) }
                )
            }
            Text(translate("explorationRations.analyseAide"), style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f))
            AnalyseNutritionnelleCard(
                    ration = ration, referenceUtilisee = scenario.reference,
                    poidsMetabolique = scenario.poidsMetabolique, poidsAnimal = scenario.poids,
                    besoinEnergetiqueEntretien = scenario.besoinStandard, besoinEnergetiqueCible = scenario.besoinTotal,
                    equationRepository = viewModel.equationRepository,
                    typeExpressionBesoin = TypeExpressionBesoin.DEFAULT,
                    onNutrimentClick = { _, valeur -> detail = valeur },
                    // La page défile déjà : la liste interne doit garder une hauteur finie.
                    // Le mode compact de la carte borne sa LazyColumn à 400 dp.
                    isLargeView = false, modifier = Modifier.fillMaxWidth()
            )
        }
    }
    if (confirmerRetour) AlertDialog(
            onDismissRequest = { confirmerRetour = false },
            title = { Text(translate("explorationRations.fermerTitre")) },
            text = { Text(translate("explorationRations.fermerTexte")) },
            confirmButton = { TextButton(onClick = { viewModel.fermerRations() }) { Text(translate("explorationRations.fermer")) } },
            dismissButton = { TextButton(onClick = { confirmerRetour = false }) { Text(translate("explorationRations.continuer")) } }
    )
    if (ajustement && scenario.besoinTotal != null && scenario.besoinStandard != null) {
        MultiNutrientAdjustmentView(
                ration = ration, referenceUtilisee = scenario.reference,
                besoinEnergetiqueTotal = scenario.besoinTotal, besoinEnergetiqueStandard = scenario.besoinStandard,
                poidsAnimal = scenario.poids, poidsMetabolique = scenario.poidsMetabolique,
                equationRepository = viewModel.equationRepository,
                onConfirm = { result ->
                    if (result.success) result.adjustedAliments?.let { modifierAliments(it) }
                    message = result.message
                    ajustement = false
                }, onDismiss = { ajustement = false }
        )
    }
    detail?.let { valeur ->
        NutrientDetailDialog(
                valeurNutritionnelle = valeur, ration = ration,
                poidsMetabolique = scenario.poidsMetabolique, referenceUtilisee = scenario.reference,
                besoinEnergetiqueEntretien = scenario.besoinStandard, besoinEnergetiqueCible = scenario.besoinTotal,
                poidsAnimal = scenario.poids, espece = scenario.reference.espece,
                preferences = preferences, equationRepository = viewModel.equationRepository,
                onDismiss = { detail = null }
        )
    }
    if (ajout) {
        val aliments by viewModel.aliments.collectAsState(initial = emptyList())
        var filtres by remember { mutableStateOf(FoodSearchFilters(selectedEspece = scenario.reference.espece)) }
        var enCours by remember { mutableStateOf(false) }
        Dialog(onDismissRequest = { ajout = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth(0.85f).fillMaxHeight(0.85f)) {
                Column(Modifier.padding(16.dp)) {
                    Text(translate("explorationRations.ajouterAliment"))
                    FoodSearchComponent(
                            foods = aliments, filters = filtres, onFiltersChange = { filtres = it },
                            config = FoodSearchConfig(layout = FoodSearchLayout.VERTICAL, isLoading = enCours,
                                    onFoodSelected = { aliment ->
                                        if (!enCours) {
                                            enCours = true
                                            scope.launch {
                                                try {
                                                    val complet = viewModel.alimentComplet(aliment.uuid)
                                                    if (complet == null) message = translate("explorationRations.alimentIndisponible")
                                                    else {
                                                        modifierAliments(ration.alimentMutableList + AlimentRation(
                                                                aliment = complet, quantite = 1.0,
                                                                refRation = ration.uuid, refAlimUnif = complet.uuid
                                                        ))
                                                        ajout = false
                                                    }
                                                } catch (e: CancellationException) {
                                                    throw e
                                                } catch (e: Exception) {
                                                    e.rethrowIfCancellation()
                                                    message = translate("explorationRations.ajoutImpossible", e.messageLisible())
                                                } finally {
                                                    enCours = false
                                                }
                                            }
                                        }
                                    }), modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                    TextButton(onClick = { ajout = false }) { Text(translate("explorationRations.fermer")) }
                }
            }
        }
    }
}
