package fr.vetbrain.vetnutri_mp.View.SettingsComponents

import fr.vetbrain.vetnutri_mp.Components.AdaptiveTabRow
import fr.vetbrain.vetnutri_mp.Components.LocalOutilDocuments
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.View.SettingsSection
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Settings
import fr.vetbrain.vetnutri_mp.Localization.translate

/**
 * Navigation par onglets pour les paramètres avec animations
 * @param selectedTab Index de l'onglet sélectionné
 * @param onTabSelected Callback appelé lors de la sélection d'un onglet
 * @param modifier Modificateur appliqué au composant
 */
@Composable
fun SettingsTabs(
        selectedTab: Int,
        onTabSelected: (Int) -> Unit,
        modifier: Modifier = Modifier,
        isExamMode: Boolean = false
) {
    val tabs =
            listOfNotNull(
                    TabInfo(
                            title = translate(Settings.TAB_INTERFACE),
                            icon = Icons.Default.Settings,
                            section = SettingsSection.INTERFACE
                    ),
                    TabInfo(
                            title = translate(Settings.TAB_PREFERENCES),
                            icon = Icons.Default.Person,
                            section = SettingsSection.PREFERENCES
                    ),
                    TabInfo(
                            title = translate(Settings.TAB_IMPORT),
                            icon = Icons.Default.Build,
                            section = SettingsSection.IMPORTATION
                    ),
                    TabInfo(
                            title = translate(Settings.TAB_EXCEL),
                            icon = Icons.Default.TableChart,
                            section = SettingsSection.EXCEL
                    ),
                    TabInfo(
                            title = translate(Settings.TAB_RECIPES),
                            icon = Icons.Default.Restaurant,
                            section = SettingsSection.RECIPES
                    ),
                    TabInfo(
                            title = translate(Settings.TAB_ADMINISTRATION),
                            icon = Icons.Default.AdminPanelSettings,
                            section = SettingsSection.ADMINISTRATION
                    ),
                    TabInfo(
                            title = translate("settings.tabSync"),
                            icon = Icons.Default.Sync,
                            section = SettingsSection.SYNCHRONISATION
                    ),
                    // Toujours le dernier : il n'existe que sur ordinateur
                    if (LocalOutilDocuments.current?.aDesReglages != true) null
                    else TabInfo(
                            title = translate("settings.tabDocuments"),
                            icon = Icons.Default.Description,
                            section = SettingsSection.DOCUMENTS
                    )
            )

    Column(modifier = modifier) {
        // Navigation par onglets avec animations
        AdaptiveTabRow(
                selectedTabIndex = selectedTab,
                tabCount = tabs.size,
                backgroundColor = MaterialTheme.colors.surface,
                contentColor = VetNutriColors.Primary,
                // Icône et libellé côte à côte : plus large qu'un onglet ordinaire
                minTabWidth = 160.dp
        ) {
            tabs.forEachIndexed { index, tab ->
                val isSelected = selectedTab == index
                val isRecipeTab = tab.section == SettingsSection.RECIPES
                val isEnabled = !(isExamMode && isRecipeTab)
                val scale by
                        animateFloatAsState(
                                targetValue = if (isSelected) 1.05f else 1.0f,
                                animationSpec = tween(durationMillis = 200),
                                label = "tab_scale"
                        )

                Tab(
                        selected = isSelected,
                        onClick = { if (isEnabled) onTabSelected(index) },
                        modifier = Modifier.padding(vertical = 8.dp).scale(scale)
                ) {
                    Row(
                            // Marge latérale : en mode défilant, les onglets ne se touchent pas
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                                imageVector = tab.icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = if (isEnabled) VetNutriColors.Primary else Color.Gray
                        )
                        Text(
                                text = tab.title,
                                style = MaterialTheme.typography.body2,
                                fontWeight =
                                        if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                color = if (isEnabled) MaterialTheme.colors.onSurface else Color.Gray
                        )
                    }
                }
            }
        }

        // Ligne de séparation avec animation
        Divider(color = VetNutriColors.Primary.copy(alpha = 0.2f), thickness = 1.dp)
    }
}

/**
 * Informations sur un onglet
 * @param title Titre de l'onglet
 * @param icon Icône de l'onglet
 * @param section Section correspondante
 */
private data class TabInfo(
        val title: String,
        val icon: androidx.compose.ui.graphics.vector.ImageVector,
        val section: SettingsSection
)
