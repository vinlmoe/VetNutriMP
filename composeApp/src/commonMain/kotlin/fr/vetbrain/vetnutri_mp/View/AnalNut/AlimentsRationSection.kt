package fr.vetbrain.vetnutri_mp.View.AnalNut

import fr.vetbrain.vetnutri_mp.Data.calculerAjustement
import fr.vetbrain.vetnutri_mp.Data.suggestDefaultTargetNutrient
import fr.vetbrain.vetnutri_mp.Data.AlimentAdjustmentData
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Balance
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.ActionMenu
import fr.vetbrain.vetnutri_mp.Components.AlimentItem
import fr.vetbrain.vetnutri_mp.Components.MenuActions
import fr.vetbrain.vetnutri_mp.Components.CenteredMessage
import fr.vetbrain.vetnutri_mp.Components.IconWithTooltip
import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Enumer.*
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalDetailViewModel
import fr.vetbrain.vetnutri_mp.Components.genererTexteRationPressePapier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material.icons.filled.Assignment
import kotlinx.coroutines.launch

/**
 * Section réutilisable pour l'affichage et la gestion des aliments d'une ration.
 *
 * @param selectedRation La ration sélectionnée (ou null)
 * @param referenceUtilisee La référence nutritionnelle utilisée (ou null)
 * @param besoinEnergetiqueTotal Le besoin énergétique total de l'animal
 * @param viewModel Le ViewModel pour les opérations sur les données
 * @param onAddAliment Callback pour ajouter un aliment
 * @param onMultiNutrientAdjustment Callback pour l'ajustement multi-nutriments
 * @param onOpenRecipeDialog Callback pour ouvrir le gestionnaire de recettes
 * @param onSaveRecipe Callback pour sauvegarder la ration actuelle comme recette
 * @param showSnackbar Callback pour afficher des messages
 * @param isReadOnly Désactive toute modification de la composition (ration virtuelle agrégée)
 * @param modifier Modificateur optionnel pour personnaliser l'apparence
 */
@Composable
fun SectionAlimentsRation(
        selectedRation: Ration?,
        referenceUtilisee: ReferenceEv?,
        besoinEnergetiqueTotal: Double?,
        besoinEnergetiqueStandard: Double?,
        viewModel: AnimalDetailViewModel? = null,
        equationRepository: fr.vetbrain.vetnutri_mp.Repository.EquationRepository?,
        onAddAliment: () -> Unit,
        onMultiNutrientAdjustment: () -> Unit,
        onOpenRecipeDialog: () -> Unit,
        onSaveRecipe: () -> Unit,
        isExamMode: Boolean = false,
        showSnackbar: (String) -> Unit,
        isCompact: Boolean = false,
        isReadOnly: Boolean = false,
        modifier: Modifier = Modifier,
        autoriserRecettes: Boolean = true,
        onUpdateAliments: (fr.vetbrain.vetnutri_mp.Data.Ration, List<AlimentRation>) -> Unit =
                { ration, aliments -> requireNotNull(viewModel).updateRationAliments(ration, aliments) },
        onUpdateQuantite: (String, Double) -> Unit =
                { id, quantite -> requireNotNull(viewModel).updateAlimentQuantity(id, quantite, selectedRation?.uuid) },
        onRemoveAliment: (String) -> Unit =
                { id -> requireNotNull(viewModel).removeAlimentFromRation(id) }
) {
        var editingAlimentId by remember { mutableStateOf<String?>(null) }
        val coroutineScope = rememberCoroutineScope()
        val clipboardManager = LocalClipboardManager.current

        // Quantité tapée et pas encore validée : enregistrée quand on passe à autre chose.
        // Pas à la perte du focus : refermer le champ pendant un clic décalerait la liste sous le pointeur
        val saisie = remember { SaisieQuantite() }
        SideEffect { saisie.suivre(selectedRation?.uuid, onUpdateQuantite) }
        DisposableEffect(selectedRation?.uuid) {
                onDispose {
                        saisie.valider()
                        editingAlimentId = null
                }
        }
        /** Ration affichée, avec la saisie en attente qui vient d'être enregistrée. */
        val rationApresSaisie: () -> Ration? = {
                val validee = saisie.valider()
                if (validee == null) selectedRation
                else {
                        editingAlimentId = null
                        selectedRation?.copy(
                                alimentMutableList =
                                        selectedRation.alimentMutableList
                                                .map { if (it.uuid == validee.first) it.copy(quantite = validee.second) else it }
                                                .toMutableList()
                        )
                }
        }

        val tactile = isCompact
        val avecAliments = selectedRation?.alimentMutableList?.isNotEmpty() == true

        val ajusterRapidement: () -> Unit = {
                val ration = rationApresSaisie()
                if (ration != null && referenceUtilisee != null) coroutineScope.launch {
                        try {
                                val resultat = calculerAjustement(
                                        ration = ration,
                                        // Objectif proposé d'après la composition de chaque aliment
                                        adjustmentData = ration.alimentMutableList.map {
                                                AlimentAdjustmentData(
                                                        alimentRation = it,
                                                        selectedNutrient = suggestDefaultTargetNutrient(it, referenceUtilisee),
                                                        isLocked = false,
                                                        isEnergyAdjustable = true
                                                )
                                        },
                                        referenceUtilisee = referenceUtilisee,
                                        besoinEnergetiqueTotal = besoinEnergetiqueTotal ?: 0.0,
                                        besoinEnergetiqueStandard = besoinEnergetiqueStandard ?: 0.0,
                                        poidsAnimal = null,
                                        poidsMetabolique = null,
                                        equationRepository = equationRepository
                                )
                                val ajustes = resultat.adjustedAliments
                                if (!resultat.success) showSnackbar(translate(LocalizationKeys.AnalNut.ADJUST_ERROR, resultat.message))
                                else if (ajustes != null) {
                                        onUpdateAliments(ration, ajustes)
                                        // Dans une fiche, le message qui propose d'annuler le dit déjà
                                        if (viewModel == null) showSnackbar(translate(LocalizationKeys.AnalNut.QUICK_ADJUST_SUCCESS, resultat.message))
                                }
                        } catch (e: Exception) {
                                e.rethrowIfCancellation()
                                showSnackbar(
                                        translate(LocalizationKeys.AnalNut.ADJUST_ERROR, e.message ?: translate(LocalizationKeys.General.UNKNOWN_ERROR))
                                )
                        }
                }
        }

        val actions = buildList {
                if (!isExamMode && !isReadOnly && autoriserRecettes) add(
                        ActionSection(
                                ActionMenu(
                                        translate(LocalizationKeys.AnalNut.SAVE_AS_RECIPE), Icons.Filled.Save,
                                        { rationApresSaisie(); onSaveRecipe() }, active = avecAliments
                                )
                        )
                )
                if (!isExamMode) add(
                        ActionSection(
                                ActionMenu(
                                        translate(LocalizationKeys.General.COPY), Icons.Filled.Assignment,
                                        {
                                                rationApresSaisie()?.let { ration ->
                                                        clipboardManager.setText(AnnotatedString(genererTexteRationPressePapier(ration)))
                                                        showSnackbar(translate(LocalizationKeys.Ration.COPIED_TO_CLIPBOARD))
                                                }
                                        },
                                        active = avecAliments
                                )
                        )
                )
                if (!isReadOnly) {
                        add(
                                ActionSection(
                                        ActionMenu(
                                                translate(LocalizationKeys.AnalNut.MULTI_NUTRIENT_ADJUSTMENT), Icons.Filled.Tune,
                                                { rationApresSaisie(); onMultiNutrientAdjustment() }, active = avecAliments
                                        )
                                )
                        )
                        add(
                                ActionSection(
                                        ActionMenu(
                                                translate(LocalizationKeys.AnalNut.QUICK_MULTI_NUTRIENT_ADJUSTMENT), Icons.Filled.Balance,
                                                ajusterRapidement, active = avecAliments && referenceUtilisee != null
                                        ),
                                        principale = true
                                )
                        )
                        if (!isExamMode && autoriserRecettes) add(
                                ActionSection(
                                        ActionMenu(
                                                translate(LocalizationKeys.AnalNut.OPEN_RECIPES), Icons.AutoMirrored.Filled.MenuBook,
                                                { rationApresSaisie(); onOpenRecipeDialog() }
                                        )
                                )
                        )
                        add(
                                ActionSection(
                                        ActionMenu(
                                                translate(LocalizationKeys.AnalNut.ADD_ALIMENT), Icons.Filled.Add,
                                                { rationApresSaisie(); onAddAliment() }
                                        ),
                                        principale = true
                                )
                        )
                }
        }

        val ligneAliment: @Composable (Int, AlimentRation) -> Unit = { index, aliment ->
                AlimentItem(
                        aliment = aliment,
                        feedColor = VetNutriColors.getFeedColor(index),
                        referenceEv = referenceUtilisee,
                        isReadOnly = isReadOnly,
                        tactile = tactile,
                        isEditing = editingAlimentId == aliment.uuid,
                        onStartEditing = {
                                saisie.valider()
                                editingAlimentId = aliment.uuid
                        },
                        onQuantityChange = { quantite ->
                                // Boutons − et + d'une autre ligne : la quantité en cours de frappe est gardée
                                if (editingAlimentId == aliment.uuid) saisie.oublier()
                                else if (saisie.valider() != null) editingAlimentId = null
                                onUpdateQuantite(aliment.uuid, quantite)
                        },
                        onFinishEditing = {
                                saisie.oublier()
                                editingAlimentId = null
                        },
                        onAlimentSuivant = {
                                saisie.oublier()
                                editingAlimentId = selectedRation?.alimentMutableList?.getOrNull(index + 1)?.uuid
                        },
                        onQuantitySaisie = { valeur ->
                                saisie.noter(selectedRation?.uuid, aliment.uuid, valeur, onUpdateQuantite)
                        },
                        onDelete = {
                                if (editingAlimentId == aliment.uuid) saisie.oublier()
                                onRemoveAliment(aliment.uuid)
                        }
                )
        }

        Card(
                modifier = modifier.fillMaxWidth(),
                elevation = AppSizes.elevationMedium,
                backgroundColor = MaterialTheme.colors.surface
        ) {
                Column(
                        modifier = Modifier.fillMaxWidth().padding(AppSizes.paddingMedium),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                ) {
                        // En-tête avec titre et boutons d'action
                        Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                        ) {
                                Text(
                                        text = translate(LocalizationKeys.AnalNut.RATION_ALIMENTS_TITLE),
                                        style = MaterialTheme.typography.subtitle2,
                                        color = VetNutriColors.Primary,
                                        modifier = Modifier.weight(1f)
                                )
                                if (tactile) {
                                        // Les deux gestes courants, puis le reste écrit en toutes lettres
                                        val (visibles, autres) = actions.partition { it.principale }
                                        visibles.forEach { a ->
                                                IconButton(onClick = a.menu.action, enabled = a.menu.active) {
                                                        Icon(
                                                                a.menu.icone, contentDescription = a.menu.libelle,
                                                                tint = VetNutriColors.Primary.copy(alpha = if (a.menu.active) 1f else 0.5f)
                                                        )
                                                }
                                        }
                                        MenuActions(autres.map { it.menu })
                                } else Row(verticalAlignment = Alignment.CenterVertically) {
                                        actions.forEach { a ->
                                                IconWithTooltip(
                                                        imageVector = a.menu.icone,
                                                        contentDescription = a.menu.libelle,
                                                        tooltip = a.menu.libelle,
                                                        tint = VetNutriColors.Primary.copy(alpha = if (a.menu.active) 1f else 0.5f),
                                                        enabled = a.menu.active,
                                                        onClick = a.menu.action,
                                                        modifier = Modifier.size(32.dp),
                                                        iconModifier = Modifier.size(AppSizes.iconSizeSmall)
                                                )
                                        }
                                }
                        }

                        if (isReadOnly) {
                                Text(
                                        text = translate(LocalizationKeys.Ration.GROUP_READ_ONLY_HINT),
                                        style = MaterialTheme.typography.caption,
                                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                                )
                        }

                        Divider()

                        // Liste des aliments
                        if (selectedRation == null) {
                                CenteredMessage(
                                        message = translate(LocalizationKeys.AnalNut.NO_RATION_SELECTED),
                                        modifier = Modifier.fillMaxWidth()
                                )
                        } else if (selectedRation.alimentMutableList.isEmpty()) {
                                CenteredMessage(
                                        message = translate(LocalizationKeys.AnalNut.NO_ALIMENT_IN_RATION),
                                        modifier = Modifier.fillMaxWidth()
                                )
                        } else {
                                if (isCompact) {
                                        // Vue compacte : Column simple
                                        Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalArrangement =
                                                        Arrangement.spacedBy(AppSizes.paddingSmall)
                                        ) {
                                                selectedRation.alimentMutableList.forEachIndexed { index, aliment ->
                                                        key(aliment.uuid) {
                                                                ligneAliment(index, aliment)
                                                        }
                                                }
                                        }
                                } else {
                                        // Vue normale : LazyColumn avec scroll
                                        LazyColumn(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement =
                                                        Arrangement.spacedBy(AppSizes.paddingSmall)
                                        ) {
                                                itemsIndexed(
                                                        selectedRation.alimentMutableList,
                                                        key = { _, it -> it.uuid }
                                                ) { index, aliment ->
                                                        ligneAliment(index, aliment)
                                                }
                                        }
                                }
                        }
                }
        }
}

/** Action de l'en-tête de la section ; [principale] : reste visible sur un petit écran. */
private class ActionSection(val menu: ActionMenu, val principale: Boolean = false)

/**
 * Calcule la densité énergétique d'un aliment selon les formules de la référence
 * @param alimentRation L'aliment ration pour lequel calculer la densité énergétique
 * @param reference La référence contenant les équations DE commerciale et brute
 * @return La densité énergétique en kcal/100g
 */
private fun calculerDensiteEnergetique(
        alimentRation: fr.vetbrain.vetnutri_mp.Data.AlimentRation,
        reference: ReferenceEv
): Double {
        try {
                val aliment = alimentRation.aliment ?: return 0.0

                // Déterminer si l'aliment est commercial (complet/complémentaire) ou brut,
                // selon FoodKind (même règle que EquationEvaluator.calculerEnergiePour100g)
                val estCommercial =
                        aliment.typeAliment == fr.vetbrain.vetnutri_mp.Enumer.FoodKind.COMPLET ||
                                aliment.typeAliment ==
                                        fr.vetbrain.vetnutri_mp.Enumer.FoodKind.COMPLEMENTAIRE

                // Choisir l'équation appropriée
                val equation =
                        if (estCommercial) {
                                reference.equationDEcom
                        } else {
                                reference.equationDEraw
                        }

                if (equation == null || equation.equationScript.isEmpty()) {
                        return 0.0
                }

                // Créer les variables pour l'évaluation
                val variables = mutableMapOf<String, Double>()

                // Ajouter les nutriments principaux nécessaires aux formules
                aliment.valMap.forEach { (nutrient, quantity) ->
                        when (nutrient.label.uppercase()) {
                                "PROTEINE", "PB" -> {
                                        variables["PB"] = quantity.value.toDouble()
                                        variables["PROT"] =
                                                quantity.value
                                                        .toDouble() // Alias pour compatibilité
                                        variables["PROTEINE"] = quantity.value.toDouble()
                                }
                                "LIPIDE" -> {
                                        variables["LIPIDE"] = quantity.value.toDouble()
                                        variables["LIP"] =
                                                quantity.value
                                                        .toDouble() // Alias pour compatibilité
                                }
                                "ENA" -> variables["ENA"] = quantity.value.toDouble()
                                "CENDRE" -> variables["CENDRE"] = quantity.value.toDouble()
                        }
                }

                // Évaluer l'équation
                val resultat =
                        fr.vetbrain.vetnutri_mp.Utils.ExpressionMathematique.evaluer(
                                equation.equationScript,
                                variables
                        )

                return resultat ?: 0.0
        } catch (e: Exception) {
                e.rethrowIfCancellation()
                return 0.0
        }
}
