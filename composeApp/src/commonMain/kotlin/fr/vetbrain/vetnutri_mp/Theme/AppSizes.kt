package fr.vetbrain.vetnutri_mp.Theme

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Tailles utilisées dans l'application ; l'échelle choisie dans Paramètres s'y ajoute par la densité ([EchelleInterface]). */
object AppSizes {
    // Padding
    val paddingTiny = 2.dp
    val paddingXXSmall = 2.dp
    val paddingXSmall = 4.dp
    val paddingSmall = 8.dp
    val paddingMedium = 16.dp
    val paddingLarge = 24.dp
    val paddingXLarge = 32.dp
    val paddingXXLarge = 48.dp

    // Élévation
    val elevationSmall = 2.dp
    val elevationMedium = 4.dp
    val elevationLarge = 8.dp
    val cardElevationSmall = 2.dp
    val cardElevationNormal = 4.dp
    val cardElevationSelected = 4.dp

    // Tailles d'icônes
    val iconSizeXSmall = 16.dp
    val iconSizeSmall = 20.dp
    val iconSizeMedium = 24.dp
    val iconSizeLarge = 32.dp
    val iconSizeXLarge = 48.dp

    // Tailles de texte
    val fontSizeCaption = 12.sp
    val fontSizeBody2 = 14.sp
    val fontSizeBody1 = 16.sp
    val fontSizeSubtitle1 = 16.sp
    val fontSizeSubtitle2 = 14.sp
    val fontSizeH6 = 20.sp
    val fontSizeH5 = 24.sp
    val fontSizeH4 = 34.sp
    val fontSizeH3 = 48.sp
    val fontSizeH2 = 60.sp
    val fontSizeH1 = 96.sp

    // Tailles de composants
    val buttonHeight = 48.dp
    val textFieldHeight = 56.dp
    val cardMinHeight = 72.dp
    val cardSpacing = 8.dp
    val dividerHeight = 1.dp
    val dividerWidth = 1.dp
    val borderWidth = 1.dp
    val cornerRadius = 4.dp
    val cornerRadiusLarge = 8.dp
    val cornerRadiusXLarge = 16.dp
    val inputMultilineHeight = 120.dp

    // Breakpoints
    val breakpointWideScreen = 900.dp
    /** En dessous : téléphone, une seule colonne (liste puis détail). */
    val breakpointCompact = 600.dp

    /** Hauteur minimale de la grille de l'onglet Rations (listes et analyse) : en dessous, la page défile. */
    val hauteurMinGrilleRations = 600.dp

    // Tailles spécifiques de dialogue
    val dialogMaxHeight = 600.dp
}
