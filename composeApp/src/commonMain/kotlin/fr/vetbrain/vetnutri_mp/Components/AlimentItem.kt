package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Remove
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Data.AlimentRation
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Data.quantiteVoisine
import fr.vetbrain.vetnutri_mp.Enumer.ContEnum
import fr.vetbrain.vetnutri_mp.Enumer.FoodKind
import fr.vetbrain.vetnutri_mp.Enumer.NutrientMain
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.NumberUtils

/**
 * Calcule la quantité en unités (sachet, cuillère, etc.) pour un aliment
 * @param aliment L'aliment ration
 * @return Une chaîne de caractères représentant la quantité en unités ou null si non applicable
 */
fun calculerQuantiteEnUnites(aliment: AlimentRation): String? {
        val alim = aliment.aliment ?: return null
        val cont = alim.cont ?: return null
        val quantInt = alim.quantInt ?: return null

        // Vérifier que le cont n'est pas NO et que quantInt > 0
        if (cont == ContEnum.NO || quantInt <= 0) return null

        // Calculer le nombre d'unités
        val nombreUnites = aliment.quantite / quantInt

        // Formater le résultat
        val qte = NumberUtils.format(nombreUnites.toDouble(), 1)
        val plural = if (nombreUnites > 1) "s" else ""
        return when (cont) {
                ContEnum.SACHET ->
                        translate("alimentItem.unit.sachet", qte, plural, quantInt.toString())
                ContEnum.CAN ->
                        translate("alimentItem.unit.can", qte, plural, quantInt.toString())
                ContEnum.ML -> translate("alimentItem.unit.ml", qte, quantInt.toString())
                ContEnum.COMP ->
                        translate("alimentItem.unit.comp", qte, plural, quantInt.toString())
                ContEnum.BOUCH ->
                        translate("alimentItem.unit.bouch", qte, plural, quantInt.toString())
                ContEnum.DOSETTE ->
                        translate("alimentItem.unit.dosette", qte, plural, quantInt.toString())
                ContEnum.GEL -> translate("alimentItem.unit.gel", qte, quantInt.toString())
                ContEnum.PRESSION ->
                        translate("alimentItem.unit.pression", qte, plural, quantInt.toString())
                else -> null
        }
}

fun genererTexteRationPressePapier(ration: fr.vetbrain.vetnutri_mp.Data.Ration): String {
        val lignes = ration.alimentMutableList.map { aliment ->
                val marque = aliment.aliment?.brand?.takeIf { it.isNotBlank() }?.let { "$it, " } ?: ""
                val nom = aliment.aliment?.nom ?: translate("alimentItem.unnamedFood")
                val quantite = "${NumberUtils.format(aliment.quantite.coerceAtLeast(0.0), 1)} g"
                val unite = calculerQuantiteEnUnites(aliment)?.let { " ($it)" } ?: ""
                translate("alimentItem.clipboardLine", marque, nom, quantite, unite)
        }
        val titre = translate("alimentItem.clipboardTitle", ration.name)
        return (listOf(titre) + lignes).joinToString("\n")
}

/**
 * Composant pour afficher un aliment dans une liste
 *
 * @param aliment L'aliment à afficher
 * @param isEditing Indique si l'aliment est en cours d'édition
 * @param onStartEditing Action à exécuter pour commencer l'édition
 * @param onQuantityChange Action à exécuter lorsque la quantité change
 * @param onFinishEditing Action à exécuter lorsque l'édition est terminée
 * @param onDelete Action à exécuter pour supprimer l'aliment
 * @param onQuantitySaisie Quantité en cours de frappe (null : champ vide ou valeur inchangée)
 * @param isReadOnly Masque les actions d'édition et de suppression (ex. ration virtuelle agrégée)
 * @param onAlimentSuivant Entrée validée : passe à l'aliment suivant (par défaut, ferme la saisie)
 * @param tactile Petit écran : cibles de 48 dp
 * @param modifier Modificateur optionnel
 */
@Composable
fun AlimentItem(
        aliment: AlimentRation,
        isEditing: Boolean,
        onStartEditing: () -> Unit,
        onQuantityChange: (Double) -> Unit,
        onFinishEditing: () -> Unit,
        onDelete: () -> Unit,
        feedColor: Color? = null,
        referenceEv: ReferenceEv? = null,
        isReadOnly: Boolean = false,
        onQuantitySaisie: (Double?) -> Unit = {},
        onAlimentSuivant: () -> Unit = onFinishEditing,
        tactile: Boolean = false,
        modifier: Modifier = Modifier
) {
        // En lecture seule, aucune édition de quantité n'est possible
        @Suppress("NAME_SHADOWING") val isEditing = isEditing && !isReadOnly
        // État local pour la quantité en cours d'édition
        var quantityText by
                remember(aliment.uuid, aliment.quantite) { mutableStateOf(aliment.quantite.toString()) }

        // État local pour l'affichage du dialogue de composition
        var showCompositionDialog by remember { mutableStateOf(false) }

        // FocusRequester pour gérer le focus automatique
        val focusRequester = remember { FocusRequester() }
        
        // Synchroniser quantityText avec aliment.quantite quand on n'est pas en mode édition
        LaunchedEffect(aliment.uuid, aliment.quantite, isEditing) {
                if (!isEditing) {
                        quantityText = aliment.quantite.coerceAtLeast(0.0).toString()
                }
        }
        
        // Demander le focus automatiquement quand on passe en mode édition
        LaunchedEffect(isEditing) {
                if (isEditing) {
                        // Petit délai pour s'assurer que le composant est bien rendu
                        kotlinx.coroutines.delay(50)
                        focusRequester.requestFocus()
                }
        }

        Card(
                modifier = modifier.fillMaxWidth(),
                elevation = AppSizes.elevationSmall,
                backgroundColor = MaterialTheme.colors.surface
        ) {
                Column(modifier = Modifier.padding(AppSizes.paddingSmall)) {
                        // En-tête avec nom et boutons d'action
                        Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                        ) {
                                feedColor?.let { color ->
                                        Box(
                                                modifier = Modifier
                                                        .size(10.dp)
                                                        .background(color, MaterialTheme.shapes.small)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                                text = aliment.aliment?.nom ?: translate("alimentItem.noNameLabel"),
                                                style =
                                                        MaterialTheme.typography
                                                                .body2.copy(fontSize = MaterialTheme.typography.body2.fontSize * 0.9f), // taille réduite
                                                fontWeight = FontWeight.Medium
                                        )

                                        // Informations supplémentaires sous le nom
                                        aliment.aliment?.let { alim ->
                                                val typeAliment = alim.typeAliment
                                                val marque = alim.brand
                                                val humidite =
                                                        alim.getNutrient(NutrientMain.HUMIDITE)

                                                Row(
                                                        horizontalArrangement =
                                                                Arrangement.spacedBy(
                                                                        AppSizes.paddingXSmall
                                                                )
                                                ) {
                                                        // Afficher la marque si c'est un aliment
                                                        // complet ou
                                                        // complémentaire
                                                        if ((typeAliment == FoodKind.COMPLET ||
                                                                        typeAliment ==
                                                                                FoodKind.COMPLEMENTAIRE) &&
                                                                        !marque.isNullOrBlank()
                                                        ) {
                                                                Text(
                                                                        text = marque,
                                                                        style =
                                                                                MaterialTheme
                                                                                        .typography
                                                                                        .caption.copy(fontSize = MaterialTheme.typography.caption.fontSize * 0.9f),
                                                                        color =
                                                                                MaterialTheme.colors
                                                                                        .onSurface
                                                                                        .copy(
                                                                                                alpha =
                                                                                                        0.7f
                                                                                        )
                                                                )
                                                        }

                                                        // Afficher l'état humide/sec basé sur
                                                        // l'humidité
                                                        humidite?.let { hum ->
                                                                val etatHumidite =
                                                                        if (hum > 15.0) translate("alimentItem.moist")
                                                                        else translate("alimentItem.dry")
                                                                Text(
                                                                        text = etatHumidite,
                                                                        style =
                                                                                MaterialTheme
                                                                                        .typography
                                                                                        .caption.copy(fontSize = MaterialTheme.typography.caption.fontSize * 0.9f),
                                                                        color =
                                                                                if (hum > 15.0)
                                                                                        VetNutriColors
                                                                                                .Primary
                                                                                else
                                                                                        VetNutriColors
                                                                                                .Secondary
                                                                )
                                                        }
                                                }
                                        }
                                }

                                // Composition et suppression, loin de la quantité que l'on modifie sans cesse
                                if (tactile) {
                                        MenuActions(
                                                buildList {
                                                        add(
                                                                ActionMenu(
                                                                        translate("alimentItem.viewComposition"), AppIcons.Search,
                                                                        { showCompositionDialog = true }, active = aliment.aliment != null
                                                                )
                                                        )
                                                        if (!isReadOnly) add(
                                                                ActionMenu(
                                                                        translate("alimentItem.remove"), Icons.Filled.Delete,
                                                                        onDelete, danger = true
                                                                )
                                                        )
                                                }
                                        )
                                } else {
                                        IconButton(
                                                onClick = { showCompositionDialog = true },
                                                enabled = aliment.aliment != null,
                                                modifier = Modifier.size(28.dp)
                                        ) {
                                                Icon(
                                                        imageVector = AppIcons.Search,
                                                        contentDescription = translate("alimentItem.viewComposition"),
                                                        tint = VetNutriColors.Primary,
                                                        modifier = Modifier.size(18.dp)
                                                )
                                        }
                                        if (!isReadOnly) {
                                                Spacer(Modifier.width(AppSizes.paddingSmall))
                                                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                                                        Icon(
                                                                imageVector = Icons.Filled.Delete,
                                                                contentDescription = translate(LocalizationKeys.General.DELETE),
                                                                tint = VetNutriColors.Error,
                                                                modifier = Modifier.size(18.dp)
                                                        )
                                                }
                                        }
                                }
                        }

                        // Informations sur l'aliment
                        Column(
                                modifier =
                                        Modifier.fillMaxWidth()
                                                .padding(top = AppSizes.paddingXSmall)
                        ) {
                                Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                ) {
                                        Text(
                                                text = translate("alimentItem.quantityLabel"),
                                                style = MaterialTheme.typography.caption.copy(fontSize = MaterialTheme.typography.caption.fontSize * 0.9f)
                                        ) // texte réduit

                                        if (isEditing) {
                                                val valider = {
                                                        // La virgule vaut un point ; champ vide : quantité inchangée
                                                        val nouvelle = quantityText.replace(',', '.').toDoubleOrNull() ?: aliment.quantite
                                                        onQuantityChange(nouvelle.coerceAtLeast(0.0))
                                                }
                                                val validerEtContinuer = {
                                                        valider()
                                                        onAlimentSuivant()
                                                }

                                                // Mode édition avec le composant
                                                // BasicNumberTextField
                                                BasicNumberTextField(
                                                        value = quantityText,
                                                        onValueChange = { newValue ->
                                                                // Filtrer pour n'accepter que les
                                                                // nombres
                                                                // et décimaux (point ou virgule)
                                                                val texteFiltre =
                                                                        newValue.filter { char ->
                                                                                char.isDigit() ||
                                                                                        char == '.' ||
                                                                                        char == ','
                                                                        }
                                                                // S'assurer qu'il n'y a qu'un seul séparateur décimal
                                                                val pointCount =
                                                                        texteFiltre.count { it == '.' }
                                                                val virguleCount =
                                                                        texteFiltre.count { it == ',' }
                                                                if (pointCount <= 1 &&
                                                                                virguleCount <= 1 &&
                                                                                pointCount +
                                                                                        virguleCount <=
                                                                                        1
                                                                ) {
                                                                        quantityText = texteFiltre
                                                                        onQuantitySaisie(
                                                                                texteFiltre.replace(',', '.')
                                                                                        .toDoubleOrNull()
                                                                                        ?.takeIf { it != aliment.quantite }
                                                                        )
                                                                }
                                                        },
                                                        placeholder = "",
                                                        modifier =
                                                                Modifier.weight(1f).height(40.dp)
                                                                        .onPreviewKeyEvent {
                                                                                if (it.key == Key.Enter && it.type == KeyEventType.KeyDown) {
                                                                                        validerEtContinuer()
                                                                                        true
                                                                                } else if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                                                                                        // Seule façon d'abandonner la quantité tapée
                                                                                        onFinishEditing()
                                                                                        true
                                                                                } else {
                                                                                        false
                                                                                }
                                                                        },
                                                        singleLine = true,
                                                        focusRequester = focusRequester,
                                                        selectAllOnFocus = true,
                                                        imeAction = ImeAction.Next,
                                                        keyboardActions = KeyboardActions(onNext = { validerEtContinuer() })
                                                )

                                                Button(
                                                        onClick = {
                                                                valider()
                                                                onFinishEditing()
                                                        },
                                                        colors =
                                                                ButtonDefaults.buttonColors(
                                                                        backgroundColor =
                                                                                VetNutriColors
                                                                                        .Primary,
                                                                        contentColor =
                                                                                VetNutriColors
                                                                                        .OnPrimary
                                                                ),
                                                        modifier =
                                                                Modifier.padding(
                                                                        start =
                                                                                AppSizes.paddingSmall
                                                                )
                                                ) {
                                                        Text(
                                                                translate(LocalizationKeys.General.OK),
                                                                style =
                                                                        MaterialTheme.typography
                                                                                .caption.copy(fontSize = MaterialTheme.typography.caption.fontSize * 0.9f)
                                                        )
                                                }
                                        } else {
                                                // Mode affichage
                                                val texteQuantite = "${NumberUtils.format(aliment.quantite.coerceAtLeast(0.0), 1)} g"
                                                if (isReadOnly) Text(
                                                        text = texteQuantite,
                                                        style = MaterialTheme.typography.body2,
                                                        fontWeight = FontWeight.Medium
                                                ) else ReglageQuantite(
                                                        texteQuantite = texteQuantite,
                                                        quantite = aliment.quantite,
                                                        nomAliment = aliment.aliment?.nom.orEmpty(),
                                                        tactile = tactile,
                                                        onQuantite = onQuantityChange,
                                                        onSaisir = onStartEditing
                                                )
                                        }
                                }

                                // Affichage de la quantité en unités si applicable
                                calculerQuantiteEnUnites(aliment)?.let { quantiteUnites ->
                                        Text(
                                                text = quantiteUnites,
                                                style = MaterialTheme.typography.caption.copy(fontSize = MaterialTheme.typography.caption.fontSize * 0.9f),
                                                color =
                                                        MaterialTheme.colors.onSurface.copy(
                                                                alpha = 0.7f
                                                        ),
                                                modifier = Modifier.padding(top = 2.dp)
                                        )
                                }
                        }
                }
        }

        if (showCompositionDialog) {
                aliment.aliment?.let { alim ->
                        IngredientCompositionDialog(
                                aliment = alim,
                                referenceEv = referenceEv,
                                onDismiss = { showCompositionDialog = false }
                        )
                }
        }
}

/** « − 120 g + » : les boutons règlent la quantité par pas, le milieu l'ouvre à la saisie. */
@Composable
private fun ReglageQuantite(
        texteQuantite: String,
        quantite: Double,
        nomAliment: String,
        tactile: Boolean,
        onQuantite: (Double) -> Unit,
        onSaisir: () -> Unit
) {
        val cible = if (tactile) 48.dp else 28.dp
        val icone = if (tactile) 24.dp else 18.dp
        Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                        onClick = { onQuantite(quantiteVoisine(quantite, augmenter = false)) },
                        enabled = quantite > 0.0,
                        modifier = Modifier.size(cible)
                ) {
                        Icon(
                                Icons.Filled.Remove, contentDescription = translate("alimentItem.decrease", nomAliment),
                                tint = VetNutriColors.Primary.copy(alpha = if (quantite > 0.0) 1f else 0.4f),
                                modifier = Modifier.size(icone)
                        )
                }
                val description = translate("alimentItem.editQuantity")
                Row(
                        modifier = Modifier.heightIn(min = cible)
                                .semantics { contentDescription = description }
                                .clickable(role = Role.Button, onClick = onSaisir)
                                .padding(horizontal = AppSizes.paddingXSmall),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                        Text(text = texteQuantite, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
                        Icon(
                                Icons.Filled.Edit, contentDescription = null,
                                tint = VetNutriColors.Secondary, modifier = Modifier.size(14.dp)
                        )
                }
                IconButton(
                        onClick = { onQuantite(quantiteVoisine(quantite, augmenter = true)) },
                        modifier = Modifier.size(cible)
                ) {
                        Icon(
                                Icons.Filled.Add, contentDescription = translate("alimentItem.increase", nomAliment),
                                tint = VetNutriColors.Primary, modifier = Modifier.size(icone)
                        )
                }
        }
}
