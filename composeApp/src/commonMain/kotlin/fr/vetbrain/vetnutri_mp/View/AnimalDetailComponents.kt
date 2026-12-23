package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Utils.enTexte

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import fr.vetbrain.vetnutri_mp.Components.ActionMenu
import fr.vetbrain.vetnutri_mp.Components.IconButtonWithTooltip
import fr.vetbrain.vetnutri_mp.Components.MenuActions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalDetailSection

/** Option d'élément de menu pour la navigation dans la vue de détail de l'animal */
data class MenuOption(val section: AnimalDetailSection, val title: String, val icon: ImageVector)

/**
 * Composant réutilisable pour afficher une ligne d'information avec une étiquette et une valeur
 *
 * @param label L'étiquette à afficher
 * @param value La valeur à afficher
 */
@Composable
fun InfoRow(label: String, value: String) {
        Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = AppSizes.paddingXSmall),
                horizontalArrangement = Arrangement.Start
        ) {
                // Étiquette atténuée et décollée de la valeur, même pour « Date de naissance »
                Text(
                        text = "$label :",
                        style = MaterialTheme.typography.subtitle1,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                        // Largeur minimale commune pour aligner les valeurs ; une étiquette plus longue
                        // élargit sa colonne au lieu de toucher la valeur.
                        modifier = Modifier.widthIn(min = 180.dp).padding(end = AppSizes.paddingMedium)
                )
                Text(
                        text = value,
                        style = MaterialTheme.typography.body1,
                        modifier = Modifier.weight(1f)
                )
        }
}

/**
 * Composant réutilisable pour afficher une carte de consultation
 *
 * @param consultation La consultation à afficher
 * @param isSelected Indique si la consultation est sélectionnée
 * @param onEdit Action à exécuter lors du clic sur le bouton d'édition
 * @param onDelete Action à exécuter lors du clic sur le bouton de suppression
 * @param isDeleteEnabled Indique si le bouton de suppression est activé
 * @param onClick Action à exécuter lors du clic sur la carte
 * @param modifier Modificateur optionnel pour personnaliser l'apparence
 */
@Composable
fun ConsultationCard(
        consultation: ConsultationEv,
        isSelected: Boolean,
        onEdit: () -> Unit,
        onDelete: () -> Unit,
        onDuplicate: () -> Unit = {},
        isDeleteEnabled: Boolean = true,
        onClick: () -> Unit = {},
        modifier: Modifier = Modifier,
        /** « Créée par … · modifiée par … » (compte connecté) ; null : rien. */
        auteurs: String? = null,
        /** Fiche en lecture seule (cas reçu, copie) : ni modifier, ni dupliquer, ni supprimer. */
        lectureSeule: Boolean = false,
        /** Ouvre une consultation de suivi tirée de celle-ci. */
        onSuivi: () -> Unit = {},
        /** Ce qui manque pour calculer les besoins (« À compléter : … ») ; vide : rien. */
        aCompleter: List<String> = emptyList()
) {
        Card(
                modifier =
                        modifier.fillMaxWidth()
                                .padding(
                                        vertical = AppSizes.paddingSmall,
                                        horizontal = AppSizes.paddingXXSmall
                                ),
                elevation =
                        if (isSelected) AppSizes.cardElevationSelected
                        else AppSizes.cardElevationNormal,
                backgroundColor =
                        if (isSelected) VetNutriColors.Primary.copy(alpha = 0.12f)
                        else MaterialTheme.colors.surface,
                shape = MaterialTheme.shapes.medium,
                border =
                        if (isSelected)
                                BorderStroke(
                                        AppSizes.borderWidth,
                                        VetNutriColors.Primary.copy(alpha = 0.5f)
                                )
                        else
                                BorderStroke(
                                        AppSizes.borderWidth.times(0.5f),
                                        Color.LightGray.copy(alpha = 0.5f)
                                )
        ) {
                // Toute la carte est cliquable : l'effet de survol couvre la carte entière
                Row(
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
                        horizontalArrangement = Arrangement.SpaceBetween
                ) {
                        Column(
                                modifier = Modifier.weight(1f).padding(AppSizes.paddingMedium),
                                verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                        ) {
                                // Date de la consultation
                                Row(
                                        horizontalArrangement =
                                                Arrangement.spacedBy(AppSizes.paddingSmall),
                                        verticalAlignment = Alignment.CenterVertically
                                ) {
                                        Icon(
                                                AppIcons.DateRange,
                                                contentDescription = null,
                                                tint = VetNutriColors.Primary,
                                                modifier = Modifier.size(AppSizes.iconSizeSmall)
                                        )
                                        Text(
                                                text = consultation.date?.enTexte()
                                                                ?: translate(LocalizationKeys.AnimalDetail.UNKNOWN_DATE),
                                                style = MaterialTheme.typography.subtitle1,
                                                color = VetNutriColors.Primary
                                        )
                                }

                                // Afficher le poids si disponible
                                consultation.weight?.let { weight ->
                                        Row(
                                                horizontalArrangement =
                                                        Arrangement.spacedBy(AppSizes.paddingSmall),
                                                verticalAlignment = Alignment.CenterVertically
                                        ) {
                                                Icon(
                                                        AppIcons.Weight,
                                                        contentDescription = null,
                                                        tint = Color.Gray,
                                                        modifier =
                                                                Modifier.size(
                                                                        AppSizes.iconSizeXSmall
                                                                )
                                                )
                                                Text(
                                                        text = translate(LocalizationKeys.AnimalDetail.WEIGHT_KG_FORMAT, weight.toString()),
                                                        style = MaterialTheme.typography.caption,
                                                        color = Color.Gray
                                                )
                                        }
                                }

                                if (aCompleter.isNotEmpty()) {
                                        Text(
                                                text = translate("consultation.aCompleter", aCompleter.joinToString()),
                                                style = MaterialTheme.typography.caption,
                                                color = VetNutriColors.OnSecondary,
                                                modifier =
                                                        Modifier.background(VetNutriColors.Secondary, MaterialTheme.shapes.small)
                                                                .padding(horizontal = AppSizes.paddingSmall, vertical = 2.dp)
                                        )
                                }

                                auteurs?.let {
                                        Text(text = it, style = MaterialTheme.typography.caption, color = Color.Gray)
                                }

                                Divider(
                                        modifier =
                                                Modifier.padding(
                                                        vertical = AppSizes.paddingXXSmall
                                                ),
                                        color = Color.LightGray,
                                        thickness = AppSizes.dividerHeight.times(0.5f)
                                )

                                // Motif de la consultation (rien quand il n'est pas saisi : l'icône seule ne dit rien)
                                if (consultation.objectConsult.isNotBlank()) Row(
                                        horizontalArrangement =
                                                Arrangement.spacedBy(AppSizes.paddingSmall),
                                        verticalAlignment = Alignment.Top
                                ) {
                                        Icon(
                                                AppIcons.Info,
                                                contentDescription = null,
                                                tint = VetNutriColors.Secondary,
                                                modifier = Modifier.size(AppSizes.iconSizeSmall)
                                        )
                                        Text(
                                                text = consultation.objectConsult,
                                                style = MaterialTheme.typography.body1,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                        )
                                }

                                // Afficher un aperçu des observations si disponibles
                                if (!consultation.observation.isNullOrEmpty()) {
                                        Row(
                                                horizontalArrangement =
                                                        Arrangement.spacedBy(AppSizes.paddingSmall),
                                                verticalAlignment = Alignment.Top
                                        ) {
                                                Icon(
                                                        AppIcons.Info,
                                                        contentDescription = null,
                                                        tint = Color.Gray,
                                                        modifier =
                                                                Modifier.size(
                                                                        AppSizes.iconSizeSmall
                                                                )
                                                )
                                                Text(
                                                        text = consultation.observation,
                                                        style = MaterialTheme.typography.body2,
                                                        color = Color.Gray,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                )
                                        }
                                }

                                // Afficher le nombre de rations si disponibles
                                if (consultation.rations.isNotEmpty()) {
                                        Row(
                                                horizontalArrangement =
                                                        Arrangement.spacedBy(AppSizes.paddingSmall),
                                                verticalAlignment = Alignment.CenterVertically
                                        ) {
                                                Icon(
                                                        AppIcons.Ration,
                                                        contentDescription = null,
                                                        tint = VetNutriColors.Secondary,
                                                        modifier =
                                                                Modifier.size(
                                                                        AppSizes.iconSizeXSmall
                                                                )
                                                )
                                                Text(
                                                        text =
                                                                translate(LocalizationKeys.AnimalDetail.RATIONS_COUNT_FORMAT, consultation.rations.size.toString()),
                                                        style = MaterialTheme.typography.caption,
                                                        color = VetNutriColors.Secondary
                                                )
                                        }
                                }
                        }
                        // Boutons d'action dans une colonne séparée
                        if (!lectureSeule) Column(
                                modifier =
                                        Modifier.padding(
                                                top = AppSizes.paddingMedium,
                                                end = AppSizes.paddingMedium
                                        ),
                                verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                        ) {
                                IconButtonWithTooltip(
                                        onClick = onEdit,
                                        imageVector = AppIcons.Edit,
                                        contentDescription = translate(LocalizationKeys.Consultation.EDIT_CONSULTATION),
                                        tooltip = translate(LocalizationKeys.Consultation.EDIT_CONSULTATION),
                                        tint = VetNutriColors.Primary,
                                        iconModifier = Modifier.size(AppSizes.iconSizeMedium)
                                )

                                // Le reste dans un menu : la suppression n'est plus à côté du crayon
                                MenuActions(
                                        listOf(
                                                ActionMenu(translate("consultation.suivi"), AppIcons.Add, onSuivi),
                                                ActionMenu(
                                                        translate(LocalizationKeys.Consultation.DUPLICATE_CONSULTATION),
                                                        AppIcons.ContentCopy, onDuplicate
                                                ),
                                                ActionMenu(
                                                        translate(LocalizationKeys.Consultation.DELETE_CONSULTATION),
                                                        AppIcons.Delete, onDelete, active = isDeleteEnabled, danger = true
                                                )
                                        )
                                )
                        }
                }
        }
}

/**
 * Composant réutilisable pour afficher une carte générique avec un titre et un contenu
 *
 * @param title Le titre de la carte
 * @param content Le contenu de la carte
 * @param modifier Modificateur optionnel pour personnaliser l'apparence
 */
@Composable
fun ContentCard(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
        Card(
                modifier = modifier,
                elevation = AppSizes.cardElevationNormal,
                backgroundColor = MaterialTheme.colors.surface
        ) {
                Column(
                        modifier = Modifier.fillMaxSize().padding(AppSizes.paddingMedium),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                ) {
                        Text(
                                text = title,
                                style = MaterialTheme.typography.h6,
                                color = VetNutriColors.Primary
                        )

                        Divider(color = MaterialTheme.colors.onSurface.copy(alpha = 0.12f))

                        content()
                }
        }
}

/**
 * Composant réutilisable pour afficher un message d'information centré
 *
 * @param message Le message à afficher
 * @param icon L'icône à afficher (par défaut, icône d'information)
 * @param modifier Modificateur optionnel pour personnaliser l'apparence
 */
@Composable
fun CenteredMessage(
        message: String,
        icon: ImageVector = Icons.Default.Info,
        modifier: Modifier = Modifier
) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)
                ) {
                        Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = Color.Gray,
                                modifier = Modifier.size(AppSizes.iconSizeLarge)
                        )
                        Text(
                                text = message,
                                style = MaterialTheme.typography.body1,
                                color = Color.Gray
                        )
                }
        }
}

/**
 * Composant réutilisable pour afficher un élément de menu
 *
 * @param option L'option de menu à afficher
 * @param isSelected Indique si l'option est sélectionnée
 * @param onClick Action à exécuter lors du clic sur l'élément
 * @param modifier Modificateur optionnel pour personnaliser l'apparence
 */
@Composable
fun MenuOptionItem(
        option: MenuOption,
        isSelected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier
) {
        Row(
                modifier =
                        modifier.fillMaxWidth()
                                .clickable(onClick = onClick)
                                .padding(vertical = AppSizes.paddingSmall),
                verticalAlignment = Alignment.CenterVertically
        ) {
                Icon(
                        imageVector = option.icon,
                        contentDescription = option.title,
                        tint = if (isSelected) VetNutriColors.Primary else Color.Gray
                )
                Spacer(modifier = Modifier.width(AppSizes.paddingMedium))
                Text(
                        text = option.title,
                        style = MaterialTheme.typography.body1,
                        color = if (isSelected) VetNutriColors.Primary else Color.Gray
                )
        }
}
