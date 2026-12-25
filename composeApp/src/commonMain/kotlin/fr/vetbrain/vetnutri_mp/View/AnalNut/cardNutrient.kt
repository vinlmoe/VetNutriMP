package fr.vetbrain.vetnutri_mp.View.AnalNut

import fr.vetbrain.vetnutri_mp.Localization.pourcent
import fr.vetbrain.vetnutri_mp.Data.PreferencesApplication
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Data.ReferenceEv
import fr.vetbrain.vetnutri_mp.Data.ValeurNutritionnelle
import fr.vetbrain.vetnutri_mp.Data.Ration
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Enumer.*
import fr.vetbrain.vetnutri_mp.Repository.EquationRepository
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.TextUtils
import fr.vetbrain.vetnutri_mp.Utils.GraphFormattingUtils
import fr.vetbrain.vetnutri_mp.Components.TooltipArea
import fr.vetbrain.vetnutri_mp.Data.analyserValeursNutritionnellesRation
import fr.vetbrain.vetnutri_mp.Data.analyserValeursNutritionnellesRationSelective
import fr.vetbrain.vetnutri_mp.Data.calculerAffichageNutriment
import fr.vetbrain.vetnutri_mp.Data.calculerConformite
import fr.vetbrain.vetnutri_mp.Data.ConformiteStatus
import fr.vetbrain.vetnutri_mp.Data.grouperNutrimentsParCategorie
import fr.vetbrain.vetnutri_mp.Data.estNutrimentAnalysisRatio
import fr.vetbrain.vetnutri_mp.Data.obtenirTitreCategorie
import kotlinx.coroutines.withContext
import io.github.koalaplot.core.util.ExperimentalKoalaPlotApi
import fr.vetbrain.vetnutri_mp.Data.NutrientPieData
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

/**
 * Obtient le nom traduit d'un nutriment selon son type en utilisant les traductions JSON
 */
private fun obtenirNomTraduitNutriment(nom: String, nutriment: Any): String {
    return when (nutriment) {
        is NutrientLipid -> nutriment.translateEnum()
        is NutrientMacro -> nutriment.translateEnum()
        is NutrientMain -> nutriment.translateEnum()
        is NutrientMin -> nutriment.translateEnum()
        is NutrientOther -> nutriment.translateEnum()
        is NutrientVitam -> nutriment.translateEnum()
        is AAEnum -> nutriment.translateEnum()
        is NutrientAnalysis -> nutriment.translateEnum()
        is NutrientEnergy -> nutriment.translateEnum()
        is CustomNutrient -> nutriment.nameToString()
        else -> nom // Fallback sur le nom original si le type n'est pas reconnu
    }
}

/** Données pour un item de la grille (titre ou nutriment) */
private sealed class GridItem {
    data class TitreSection(val categorie: String, val titre: String) : GridItem()
    data class NutrimentItem(val nom: String, val valeur: ValeurNutritionnelle) : GridItem()
}

/** Composant pour afficher l'analyse nutritionnelle d'une ration */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnalyseNutritionnelleCard(
        ration: Ration,
        poidsMetabolique: Double?,
        referenceUtilisee: ReferenceEv?,
        besoinEnergetiqueEntretien: Double?,
        besoinEnergetiqueCible: Double? = besoinEnergetiqueEntretien,
        poidsAnimal: Double?,
        modifier: Modifier = Modifier,
        nutrimentsSelectionnes: List<String>? = null,
        onNutrimentClick: (String, ValeurNutritionnelle) -> Unit,
        // Paramètres pour les préférences (maintenant optionnels)
        animal: AnimalEv? = null,
        preferences: PreferencesApplication? = null,
        equationRepository: EquationRepository? = null,
        // Nouveau paramètre pour les préférences pré-chargées
        typeExpressionBesoin: TypeExpressionBesoin? = null,
        // Actions supplémentaires à afficher dans l'en-tête (ex: sélection d'unité)
        headerActions: @Composable RowScope.() -> Unit = {},
        // Option pour personnaliser le titre (ex: "Analyse")
        titleOverride: String? = null,
        // Badge de contexte (ex: BESOINS)
        contextBadgeLabel: String? = null,
        contextBadgeColor: Color = VetNutriColors.Primary,
        contextBadgeOnClick: (() -> Unit)? = null,
        contextBadgeTooltip: String? = null,
        // Option pour masquer l'indication d'expression des besoins
        showDisplayModeText: Boolean = true,
        // Paramètre pour adapter la hauteur selon la vue (large ou compacte)
        isLargeView: Boolean = false,
        // Références de maladies pour le contrôle et les graphes
        referencesMaladies: List<ReferenceEv> = emptyList(),
        // Énergie loin du besoin : les alertes sur les autres nutriments passent au second plan
        alertesAttenuees: Boolean = false
) {
    // Etat pour basculer entre affichage filtré et complet
    var afficherTousLesNutriments by remember { mutableStateOf(false) }

    // Utiliser les préférences pré-chargées ou les charger localement si nécessaire
    var localTypeExpressionBesoin by remember { mutableStateOf<TypeExpressionBesoin?>(null) }
    var preferencesLoaded by remember { mutableStateOf(false) }

    // Priorité aux préférences pré-chargées
    val finalTypeExpressionBesoin = typeExpressionBesoin ?: localTypeExpressionBesoin

    LaunchedEffect(animal, preferences, typeExpressionBesoin) {
        // Si les préférences sont déjà fournies, les utiliser
        if (typeExpressionBesoin != null) {
            localTypeExpressionBesoin = typeExpressionBesoin
            preferencesLoaded = true
            return@LaunchedEffect
        }

        // Sinon, charger les préférences localement (fallback)
        animal?.let { animalData ->
            preferences?.let { prefs ->
                localTypeExpressionBesoin =
                        prefs.getPreferencesEspece(animalData.getEspece()).getTypeExpressionBesoinEnum()
                preferencesLoaded = true
            }
                    ?: run {
                        localTypeExpressionBesoin = TypeExpressionBesoin.DEFAULT
                        preferencesLoaded = false
                    }
        }
                ?: run {
                    localTypeExpressionBesoin = TypeExpressionBesoin.DEFAULT
                    preferencesLoaded = false
                }
    }

    var valeursNutritionnellesBase by remember {
        mutableStateOf<Map<String, ValeurNutritionnelle>>(emptyMap())
    }

    // Valeurs pour les camemberts Composition / Origine Énergie : en mode "nutriments
    // sélectionnés", les 6 nutriments de base peuvent être absents de la sélection ; ils sont
    // alors complétés ici pour que les pourcentages des camemberts restent exacts, sans les
    // faire apparaître dans la liste affichée.
    var valeursNutritionnellesPies by remember {
        mutableStateOf<Map<String, ValeurNutritionnelle>>(emptyMap())
    }

    var valeursNutritionnellesLoading by remember { mutableStateOf(true) }

    LaunchedEffect(
        afficherTousLesNutriments,
        nutrimentsSelectionnes,
        ration,
        referenceUtilisee,
        equationRepository
    ) {
        valeursNutritionnellesLoading = true

        val customLabelsPresentsInRation =
                ration.alimentMutableList
                        .mapNotNull { it.aliment }
                        .flatMap { aliment ->
                                aliment.valMap.entries.mapNotNull { (nutrient, quantity) ->
                                        if (nutrient is CustomNutrient && quantity.value > 0.0) {
                                                nutrient.label
                                        } else {
                                                null
                                        }
                                }
                        }
                        .distinct()

        val effectiveSelectedNutrients =
                if (nutrimentsSelectionnes.isNullOrEmpty()) {
                        nutrimentsSelectionnes
                } else {
                        (nutrimentsSelectionnes + customLabelsPresentsInRation).distinct()
                }

        val shouldUseEquations = referenceUtilisee != null && equationRepository != null

        val resultat = withContext(AppDispatchers.Default) {
            if (
                afficherTousLesNutriments ||
                effectiveSelectedNutrients == null ||
                effectiveSelectedNutrients.isEmpty()
            ) {
                if (shouldUseEquations) {
                    fr.vetbrain.vetnutri_mp.Data.analyserValeursNutritionnellesRationAvecEquations(
                        ration = ration,
                        equationRepository = equationRepository!!,
                        referenceEv = referenceUtilisee
                    )
                } else {
                    analyserValeursNutritionnellesRation(ration)
                }
            } else {
                if (shouldUseEquations) {
                    fr.vetbrain.vetnutri_mp.Data.analyserValeursNutritionnellesRationSelective(
                        ration = ration,
                        nutrimentsSelectionnes = effectiveSelectedNutrients,
                        equationRepository = equationRepository,
                        referenceEv = referenceUtilisee
                    )
                } else {
                    analyserValeursNutritionnellesRationSelective(ration, effectiveSelectedNutrients)
                }
            }
        }

        valeursNutritionnellesBase = resultat

        val labelsPies = listOf(
            NutrientMain.HUMIDITE,
            NutrientMain.PROTEINE,
            NutrientMain.LIPIDE,
            NutrientMain.ENA,
            NutrientMain.CENDRE,
            NutrientMain.CELLULOSE
        ).map { it.label }
        val labelsManquants = labelsPies.filter { it !in resultat.keys }
        valeursNutritionnellesPies = if (labelsManquants.isEmpty()) {
            resultat
        } else {
            val complement = withContext(AppDispatchers.Default) {
                if (shouldUseEquations) {
                    fr.vetbrain.vetnutri_mp.Data.analyserValeursNutritionnellesRationSelective(
                        ration = ration,
                        nutrimentsSelectionnes = labelsManquants,
                        equationRepository = equationRepository,
                        referenceEv = referenceUtilisee
                    )
                } else {
                    analyserValeursNutritionnellesRationSelective(ration, labelsManquants)
                }
            }
            resultat + complement
        }

        valeursNutritionnellesLoading = false
    }

    // Les équations complémentaires sont déjà appliquées dans analyserValeursNutritionnellesRationAvecEquations
    // via getNutrientWithComplementary, donc on utilise directement les valeurs de base
    val valeursNutritionnelles = valeursNutritionnellesBase

    // Grouper les nutriments par catégorie
    val nutrimentsGroupes =
            remember(valeursNutritionnelles) {
                grouperNutrimentsParCategorie(valeursNutritionnelles)
            }
            
    // Préparer les données pour les pie charts (map complétée des 6 nutriments de base)
    val compositionData = remember(valeursNutritionnellesPies) {
        generateCompositionData(valeursNutritionnellesPies)
    }
    val energyData = remember(valeursNutritionnellesPies) {
        generateEnergyData(valeursNutritionnellesPies)
    }

    Card(modifier = modifier, elevation = AppSizes.elevationSmall) {
        Column(
                modifier = Modifier.fillMaxSize().padding(AppSizes.paddingSmall),
                verticalArrangement = Arrangement.spacedBy(AppSizes.paddingXSmall)
        ) {
            var afficherBullet by remember { mutableStateOf(false) }
            if (valeursNutritionnellesLoading) {
                Box(
                        modifier = Modifier.fillMaxWidth().padding(AppSizes.paddingSmall),
                        contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else {
                // En-tête avec titre et bouton toggle : les actions passent à la ligne quand la
                // carte est étroite plutôt que d'écraser le titre et son badge
                FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.align(Alignment.CenterVertically)) {
                        val resolvedTitle =
                                titleOverride
                                        ?: translate(LocalizationKeys.AnalNut.NUTR_ANALYSIS_TITLE)
                        Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement =
                                        Arrangement.spacedBy(AppSizes.paddingXSmall)
                        ) {
                            if (resolvedTitle.isNotBlank()) {
                                Text(
                                        text = resolvedTitle,
                                        style = MaterialTheme.typography.subtitle1,
                                        fontWeight = FontWeight.Bold,
                                        color = VetNutriColors.Primary
                                )
                            }
                            contextBadgeLabel?.let { badge ->
                                TooltipArea(
                                        tooltip =
                                                contextBadgeTooltip
                                                        ?: translate(
                                                                LocalizationKeys.AnalNut
                                                                        .TOOLTIP_SWITCH_ANALYSIS
                                                        )
                                ) {
                                    Surface(
                                            modifier =
                                                    if (contextBadgeOnClick != null) {
                                                        Modifier.clickable {
                                                            contextBadgeOnClick.invoke()
                                                        }
                                                    } else {
                                                        Modifier
                                                    },
                                            color = contextBadgeColor.copy(alpha = 0.15f),
                                            shape = MaterialTheme.shapes.small
                                    ) {
                                        Text(
                                                text = badge,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                style = MaterialTheme.typography.overline,
                                                fontWeight = FontWeight.Bold,
                                                color = contextBadgeColor,
                                                maxLines = 1,
                                                softWrap = false
                                        )
                                    }
                                }
                            }
                        }

                        // Indicateur des préférences d'affichage
                        if (showDisplayModeText) {
                            finalTypeExpressionBesoin?.let { typeExpr ->
                                Text(
                                        text = translate(LocalizationKeys.AnalNut.DISPLAY_MODE, typeExpr.translateEnum()),
                                        style = MaterialTheme.typography.caption,
                                        color =
                                                if (preferencesLoaded) VetNutriColors.Primary
                                                else VetNutriColors.Error,
                                        modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                    }

                    Row(
                            modifier = Modifier.align(Alignment.CenterVertically),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingXSmall)
                    ) {
                        headerActions()
                        Text(
                                text = if (afficherTousLesNutriments) translate(LocalizationKeys.AnalNut.ALL) else translate(LocalizationKeys.AnalNut.SELECTED),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                        )

                        IconButton(
                                onClick = { afficherTousLesNutriments = !afficherTousLesNutriments },
                                modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                    imageVector =
                                            if (afficherTousLesNutriments) Icons.Filled.ToggleOn
                                            else Icons.Filled.ToggleOff,
                                    contentDescription =
                                            if (afficherTousLesNutriments)
                                                    translate(LocalizationKeys.AnalNut.SHOW_SELECTED_ONLY)
                                            else translate(LocalizationKeys.AnalNut.SHOW_ALL),
                                    tint =
                                            if (afficherTousLesNutriments) VetNutriColors.Primary
                                            else MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                                    modifier = Modifier.size(24.dp)
                            )
                        }

                        // Toggle d'affichage BulletGraph
                        Text(
                                text = if (afficherBullet) translate(LocalizationKeys.AnalNut.BULLET_VIEW) else translate(LocalizationKeys.AnalNut.CARDS_VIEW),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                        )
                        IconButton(
                                onClick = { afficherBullet = !afficherBullet },
                                modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                    imageVector =
                                            if (afficherBullet) Icons.Filled.ToggleOn
                                            else Icons.Filled.ToggleOff,
                                    contentDescription =
                                            if (afficherBullet) translate(LocalizationKeys.AnalNut.SHOW_CARDS)
                                            else translate(LocalizationKeys.AnalNut.SHOW_BULLETS),
                                    tint =
                                            if (afficherBullet) VetNutriColors.Primary
                                            else MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                                    modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }

                // Liste avec titres de section et grilles de nutriments
                LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall),
                        modifier =
                                if (isLargeView) {
                                    // En vue large, utiliser une hauteur adaptative basée sur l'espace
                                    // disponible
                                    Modifier.fillMaxWidth().fillMaxHeight()
                                } else {
                                    // En vue compacte, utiliser une hauteur fixe pour éviter les
                                    // conflits de scroll
                                    Modifier.fillMaxWidth().height(400.dp)
                                }
                ) {
                    // Ajouter les pie charts si mode bullet activé
                    if (afficherBullet) {
                        item {
                            Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
                            ) {
                                if (compositionData.isNotEmpty()) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        PieChartCard(
                                                title = translate(LocalizationKeys.AnalNut.COMPOSITION),
                                                data = compositionData,
                                                modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                                if (energyData.isNotEmpty()) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        PieChartCard(
                                                title = translate(LocalizationKeys.AnalNut.ENERGY_ORIGIN),
                                                data = energyData,
                                                modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }
                    }
                
                // Ordre d'affichage des catégories
                val ordreCategories =
                        listOf("BASE", "MACRO", "MIN", "VITAM", "LIPID", "AMA", "ANA", "OTHER", "ENERGY")

                ordreCategories.forEach { categorie ->
                    nutrimentsGroupes[categorie]?.let { nutriments ->
                        // Filtrer les nutriments à 0 si "tous" n'est pas sélectionné
                        val nutrimentsAffiches =
                                if (afficherTousLesNutriments) {
                                    nutriments
                                } else {
                                    nutriments.filter {
                                        val isNutrientRatio = estNutrimentAnalysisRatio(it.second.nutriment)
                                        isNutrientRatio || it.second.valeur > 0.0
                                    }
                                }
                        // Afficher la section uniquement si elle contient des nutriments après filtrage
                        if (nutrimentsAffiches.isNotEmpty()) {
                            // Titre de section
                            item {
                                TitreSectionCard(
                                        titre = obtenirTitreCategorie(categorie),
                                        modifier = Modifier.fillMaxWidth()
                                )
                            }

                            if (!afficherBullet) {
                                // Grille des nutriments (cartes)
                                item {
                                    Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement =
                                                    Arrangement.spacedBy(AppSizes.paddingXSmall)
                                    ) {
                                        nutrimentsAffiches.chunked(3).forEach { rangeeNutriments ->
                                            Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement =
                                                            Arrangement.spacedBy(
                                                                    AppSizes.paddingXSmall
                                                            )
                                            ) {
                                                rangeeNutriments.forEach { (nom, valeur) ->
                                                    NutrimentCard(
                                                            nom = nom,
                                                            valeurNutritionnelle = valeur,
                                                            poidsMetabolique = poidsMetabolique,
                                                            referenceUtilisee = referenceUtilisee,
                                                            besoinEnergetiqueEntretien =
                                                                    besoinEnergetiqueEntretien,
                                                            besoinEnergetiqueCible =
                                                                    besoinEnergetiqueCible,
                                                            poidsAnimal = poidsAnimal,
                                                            modifier = Modifier.weight(1f),
                                                            onClick = {
                                                                onNutrimentClick(nom, valeur)
                                                            },
                                                            typeExpressionBesoin =
                                                                    finalTypeExpressionBesoin,
                                                            preferencesLoaded = preferencesLoaded,
                                                            referencesMaladies = referencesMaladies,
                                                            alertesAttenuees = alertesAttenuees
                                                    )
                                                }
                                                repeat(3 - rangeeNutriments.size) {
                                                    Spacer(modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                // Liste de bullet graphs, un par nutriment
                                items(items = nutrimentsAffiches) { pair ->
                                    val nom = pair.first
                                    val valeur = pair.second
                                    val apport = valeur.valeur
                                    val typeExpr =
                                            finalTypeExpressionBesoin
                                                    ?: TypeExpressionBesoin.DEFAULT
                                    
                                    // Convertir la valeur selon l'unité des préférences pour le graphique bullet
                                    // Mais pas pour les ratios (CAP, KNA, O6O3, etc.) qui sont des valeurs pures
                                    // (même critère que ReferenceBulletGraph pour les bornes : unite.isBlank())
                                    val isRatio = estNutrimentAnalysisRatio(valeur.nutriment)
                                    val apportConverti = if (isRatio) {
                                        // Pour les ratios, utiliser la valeur brute sans conversion
                                        apport
                                    } else {
                                        when (typeExpr) {
                                            TypeExpressionBesoin.PAR_KG -> {
                                                poidsAnimal?.let { poids ->
                                                    if (poids > 0) apport / poids else apport
                                                } ?: apport
                                            }
                                            TypeExpressionBesoin.PAR_KG_METABOLIQUE -> {
                                                poidsMetabolique?.let { poidsMetab ->
                                                    if (poidsMetab > 0) apport / poidsMetab else apport
                                                } ?: apport
                                            }
                                            TypeExpressionBesoin.PAR_KCAL -> {
                                                besoinEnergetiqueEntretien?.let { bee ->
                                                    if (bee > 0) (apport / bee) * 1000 else apport
                                                } ?: apport
                                            }
                                            TypeExpressionBesoin.PAR_KJ -> {
                                                besoinEnergetiqueEntretien?.let { bee ->
                                                    if (bee > 0) {
                                                        val beeEnKj = bee * 4.184
                                                        (apport / beeEnKj) * 1000
                                                    } else apport
                                                } ?: apport
                                            }
                                        }
                                    }
                                    val apportBulletGraph =
                                            if (valeur.nutriment == NutrientMain.ENERGIE &&
                                                            besoinEnergetiqueCible != null &&
                                                            besoinEnergetiqueCible > 0.0
                                            ) {
                                                (apport / besoinEnergetiqueCible) * 100.0
                                            } else {
                                                apportConverti
                                            }
                                    
                                    if (referenceUtilisee != null) {
                                        // Obtenir l'icône de conformité pour déterminer la couleur
                                        val iconeConformiteBullet = obtenirIconeConformite(
                                                valeurNutritionnelle = valeur,
                                                referenceUtilisee = referenceUtilisee,
                                                besoinEnergetiqueEntretien = besoinEnergetiqueEntretien,
                                                poidsAnimal = poidsAnimal,
                                                poidsMetabolique = poidsMetabolique,
                                                referencesMaladies = referencesMaladies,
                                                besoinEnergetiqueCible = besoinEnergetiqueCible
                                        )?.attenuee(alertesAttenuees && valeur.nutriment != NutrientMain.ENERGIE)
                                        
                                        Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            // Calculer l'affichage selon les préférences
                                            val (valeurAffichee, uniteAffichee) = calculerAffichageNutriment(
                                                    valeurNutritionnelle = valeur,
                                                    typeExpressionBesoin = typeExpr,
                                                    poidsMetabolique = poidsMetabolique,
                                                    poidsAnimal = poidsAnimal,
                                                    besoinEnergetiqueEntretien = besoinEnergetiqueEntretien,
                                                    referenceUtilisee = referenceUtilisee
                                            )
                                            
                                            // Couleur selon l'icône de conformité : violet pour maladie, bleu si une flèche, rouge si deux
                                            val couleurTexte = when {
                                                iconeConformiteBullet?.enSecondPlan == true -> MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                                                iconeConformiteBullet?.isMaladie == true -> Color(0xFF9C27B0) // Violet pour références de maladies
                                                iconeConformiteBullet?.isCritical == true -> VetNutriColors.Error // Rouge pour deux flèches
                                                iconeConformiteBullet != null -> Color(0xFF2196F3) // Bleu pour une flèche
                                                else -> MaterialTheme.colors.onSurface // Noir par défaut si aucune flèche
                                            }
                                            
                                            Column(
                                                    modifier = Modifier.width(200.dp)
                                            ) {
                                                // Nom du nutriment avec icône si nécessaire
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Text(
                                                            text = obtenirNomTraduitNutriment(nom, valeur.nutriment),
                                                            style = MaterialTheme.typography.caption,
                                                            color =
                                                                    MaterialTheme.colors.onSurface.copy(
                                                                            alpha = 0.8f
                                                                    ),
                                                            fontWeight = FontWeight.Bold
                                                    )
                                                    
                                                    // Icône de conformité aux références (+ ou -)
                                                    iconeConformiteBullet?.let { conformite ->
                                                        if (conformite.isCritical && !conformite.isMaladie) {
                                                            // Double icône pour les références critiques (sauf maladie)
                                                            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                                                Icon(
                                                                        imageVector = conformite.icone,
                                                                        contentDescription = conformite.description,
                                                                        tint = conformite.couleur,
                                                                        modifier = Modifier.size(10.dp)
                                                                )
                                                                Icon(
                                                                        imageVector = conformite.icone,
                                                                        contentDescription = conformite.description,
                                                                        tint = conformite.couleur,
                                                                        modifier = Modifier.size(10.dp)
                                                                )
                                                            }
                                                        } else {
                                                            // Icône simple
                                                            Icon(
                                                                    imageVector = conformite.icone,
                                                                    contentDescription = conformite.description,
                                                                    tint = conformite.couleur,
                                                                    modifier = Modifier.size(12.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                Text(
                                                        text = "$valeurAffichee $uniteAffichee",
                                                        style = MaterialTheme.typography.overline,
                                                        color = couleurTexte
                                                )
                                            }
                                            Box(modifier = Modifier.weight(1f)) {
                                                ReferenceBulletGraph(
                                                        valeurApport = apportBulletGraph,
                                                        reference = referenceUtilisee,
                                                        nutriment = valeur.nutriment,
                                                        typeExpressionBesoin = typeExpr,
                                                        poidsAnimal = poidsAnimal,
                                                        poidsMetabolique = poidsMetabolique,
                                                        besoinEnergetiqueEntretien =
                                                                besoinEnergetiqueEntretien,
                                                        besoinEnergetiqueCible =
                                                                besoinEnergetiqueCible,
                                                        referencesMaladies = referencesMaladies,
                                                        onClick = { onNutrimentClick(nom, valeur) },
                                                        ration = ration,
                                                        equationRepository = equationRepository
                                                )
                                            }
                                        }
                                    } else {
                                        // Calculer l'affichage selon les préférences même sans référence
                                        val (valeurAffichee, uniteAffichee) = calculerAffichageNutriment(
                                                valeurNutritionnelle = valeur,
                                                typeExpressionBesoin = typeExpr,
                                                poidsMetabolique = poidsMetabolique,
                                                poidsAnimal = poidsAnimal,
                                                besoinEnergetiqueEntretien = besoinEnergetiqueEntretien,
                                                referenceUtilisee = null
                                        )
                                        
                                        // Obtenir l'icône de conformité pour déterminer la couleur (même sans référence principale)
                                        val iconeConformiteBullet = obtenirIconeConformite(
                                                valeurNutritionnelle = valeur,
                                                referenceUtilisee = null,
                                                besoinEnergetiqueEntretien = besoinEnergetiqueEntretien,
                                                poidsAnimal = poidsAnimal,
                                                poidsMetabolique = poidsMetabolique,
                                                referencesMaladies = referencesMaladies,
                                                besoinEnergetiqueCible = besoinEnergetiqueCible
                                        )?.attenuee(alertesAttenuees && valeur.nutriment != NutrientMain.ENERGIE)
                                        
                                        // Couleur selon l'icône de conformité : violet pour maladie, bleu si une flèche, rouge si deux
                                        val couleurTexte = when {
                                            iconeConformiteBullet?.enSecondPlan == true -> MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                                            iconeConformiteBullet?.isMaladie == true -> Color(0xFF9C27B0) // Violet pour références de maladies
                                            iconeConformiteBullet?.isCritical == true -> VetNutriColors.Error // Rouge pour deux flèches
                                            iconeConformiteBullet != null -> Color(0xFF2196F3) // Bleu pour une flèche
                                            else -> MaterialTheme.colors.onSurface // Noir par défaut si aucune flèche
                                        }
                                        
                                        Column {
                                                // Nom du nutriment avec icône si nécessaire
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Text(
                                                            text = obtenirNomTraduitNutriment(nom, valeur.nutriment),
                                                            style = MaterialTheme.typography.caption,
                                                            color = MaterialTheme.colors.onSurface,
                                                            fontWeight = FontWeight.Bold
                                                    )
                                                    
                                                    // Icône de conformité aux références (+ ou -)
                                                    iconeConformiteBullet?.let { conformite ->
                                                        if (conformite.isCritical && !conformite.isMaladie) {
                                                            // Double icône pour les références critiques (sauf maladie)
                                                            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                                                Icon(
                                                                        imageVector = conformite.icone,
                                                                        contentDescription = conformite.description,
                                                                        tint = conformite.couleur,
                                                                        modifier = Modifier.size(10.dp)
                                                                )
                                                                Icon(
                                                                        imageVector = conformite.icone,
                                                                        contentDescription = conformite.description,
                                                                        tint = conformite.couleur,
                                                                        modifier = Modifier.size(10.dp)
                                                                )
                                                            }
                                                        } else {
                                                            // Icône simple
                                                            Icon(
                                                                    imageVector = conformite.icone,
                                                                    contentDescription = conformite.description,
                                                                    tint = conformite.couleur,
                                                                    modifier = Modifier.size(12.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                Text(
                                                        text = "$valeurAffichee $uniteAffichee",
                                                        style = MaterialTheme.typography.overline,
                                                        color = couleurTexte
                                                )
                                        }
                                    }
                                    Divider(
                                            modifier = Modifier.fillMaxWidth(),
                                            color =
                                                    MaterialTheme.colors.onSurface.copy(
                                                            alpha = 0.05f
                                                    )
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }
}

/** Composant pour afficher un titre de section */
@Composable
private fun TitreSectionCard(titre: String, modifier: Modifier = Modifier) {
    Card(
            modifier = modifier,
            elevation = 2.dp,
            backgroundColor = VetNutriColors.Primary.copy(alpha = 0.1f)
    ) {
        Row(
                modifier = Modifier.fillMaxWidth().padding(AppSizes.paddingSmall),
                verticalAlignment = Alignment.CenterVertically
        ) {
            Divider(
                    modifier = Modifier.weight(1f).height(1.dp),
                    color = VetNutriColors.Primary.copy(alpha = 0.3f)
            )
            Text(
                    text = titre,
                    style = MaterialTheme.typography.subtitle2,
                    fontWeight = FontWeight.Bold,
                    color = VetNutriColors.Primary,
                    modifier = Modifier.padding(horizontal = AppSizes.paddingSmall)
            )
            Divider(
                    modifier = Modifier.weight(1f).height(1.dp),
                    color = VetNutriColors.Primary.copy(alpha = 0.3f)
            )
        }
    }
}

// grouperNutrimentsParCategorie/determinerCategorieNutriment/obtenirTitreCategorie/ordreNutrimentParType
// vivent maintenant dans Data/NutrientDisplayCalculations.kt (partagés avec l'export PDF).

/** Composant card pour afficher un nutriment individuel */
@Composable
private fun NutrimentCard(
        nom: String,
        valeurNutritionnelle: ValeurNutritionnelle,
        poidsMetabolique: Double?,
        referenceUtilisee: ReferenceEv?,
        besoinEnergetiqueEntretien: Double?,
        besoinEnergetiqueCible: Double?,
        poidsAnimal: Double?,
        modifier: Modifier = Modifier,
        onClick: () -> Unit,
        typeExpressionBesoin: TypeExpressionBesoin?,
        preferencesLoaded: Boolean = false,
        referencesMaladies: List<ReferenceEv> = emptyList(),
        alertesAttenuees: Boolean = false
) {
    // Vérifier la conformité aux références
    val iconeConformite =
            obtenirIconeConformite(
                    valeurNutritionnelle,
                    referenceUtilisee,
                    besoinEnergetiqueEntretien,
                    poidsAnimal,
                    poidsMetabolique,
                    referencesMaladies,
                    besoinEnergetiqueCible
            )?.attenuee(alertesAttenuees && valeurNutritionnelle.nutriment != NutrientMain.ENERGIE)

    Card(
            modifier = modifier.fillMaxWidth().clickable { onClick() },
            elevation = AppSizes.elevationSmall,
            backgroundColor = MaterialTheme.colors.surface
    ) {
        Column(
                modifier = Modifier.padding(AppSizes.paddingXSmall),
                verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Nom du nutriment avec icônes de statut
            Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                        text = obtenirNomTraduitNutriment(nom, valeurNutritionnelle.nutriment),
                        style = MaterialTheme.typography.caption,
                        fontWeight = FontWeight.Bold,
                        color = VetNutriColors.Primary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                )

                Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                ) {
                    // Icône de conformité aux références (+ ou -)
                    iconeConformite?.let { conformite ->
                        if (conformite.isCritical && !conformite.isMaladie) {
                            // Double icône pour les références
                            // critiques non respectées (sauf maladies qui utilisent une seule flèche)
                            Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                                Icon(
                                        imageVector = conformite.icone,
                                        contentDescription = conformite.description,
                                        tint = conformite.couleur,
                                        modifier = Modifier.size(10.dp)
                                )
                                Icon(
                                        imageVector = conformite.icone,
                                        contentDescription = conformite.description,
                                        tint = conformite.couleur,
                                        modifier = Modifier.size(10.dp)
                                )
                            }
                        } else {
                            // Icône simple pour les références
                            // optimales ou les maladies
                            Icon(
                                    imageVector = conformite.icone,
                                    contentDescription = conformite.description,
                                    tint = conformite.couleur,
                                    modifier = Modifier.size(12.dp)
                            )
                        }
                    }

                    // Icône de statut (seulement si incomplet)
                    if (!valeurNutritionnelle.complete) {
                        Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = translate("analnut.status.incomplete_info"),
                                tint = VetNutriColors.Error,
                                modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }

            // Valeur et unité selon les préférences d'expression
            if (preferencesLoaded) {
                val (valeurAffichee, uniteAffichee) =
                        calculerAffichageNutriment(
                                valeurNutritionnelle = valeurNutritionnelle,
                                typeExpressionBesoin = typeExpressionBesoin,
                                poidsMetabolique = poidsMetabolique,
                                poidsAnimal = poidsAnimal,
                                besoinEnergetiqueEntretien = besoinEnergetiqueEntretien,
                                referenceUtilisee = referenceUtilisee
                        )
                // Couleur selon l'icône de conformité : violet pour maladie, bleu si une flèche, rouge si deux
                val couleurTexte = when {
                    iconeConformite?.enSecondPlan == true -> MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                    iconeConformite?.isMaladie == true -> Color(0xFF9C27B0) // Violet pour références de maladies
                    iconeConformite?.isCritical == true -> VetNutriColors.Error // Rouge pour deux flèches
                    iconeConformite != null -> Color(0xFF2196F3) // Bleu pour une flèche
                    else -> MaterialTheme.colors.onSurface // Noir par défaut si aucune flèche
                }

                Text(
                        text = "$valeurAffichee $uniteAffichee",
                        style = MaterialTheme.typography.overline,
                        color = couleurTexte,
                        maxLines = 2
                )
            } else {
                // Afficher un indicateur de chargement des préférences
                Text(
                        text = translate("analnut.msg.loading_preferences"),
                        style = MaterialTheme.typography.overline,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                        maxLines = 2
                )
            }
        }
    }
}

/** Données pour l'icône de conformité */
private data class IconeConformite(
        val icone: ImageVector,
        val couleur: Color,
        val description: String,
        val isCritical:
                Boolean, // true pour MIN/MAX (double icône), false pour OPTIMIN/OPTIMAX (simple
// icône)
        val isMaladie: Boolean = false, // true pour les références de maladies (couleur violette)
        val enSecondPlan: Boolean = false
) {
        fun attenuee(oui: Boolean): IconeConformite =
                if (oui) copy(couleur = Color.Gray.copy(alpha = 0.6f), enSecondPlan = true) else this
}

/**
 * Détermine l'icône de conformité aux références nutritionnelles. Délègue le calcul pur (sans
 * dépendance Compose) à `Data.calculerConformite`, partagé avec l'export PDF, et ne fait ici que
 * la conversion vers icône/couleur pour l'affichage.
 */
private fun obtenirIconeConformite(
        valeurNutritionnelle: ValeurNutritionnelle,
        referenceUtilisee: ReferenceEv?,
        besoinEnergetiqueEntretien: Double?,
        poidsAnimal: Double?,
        poidsMetabolique: Double?,
        referencesMaladies: List<ReferenceEv> = emptyList(),
        besoinEnergetiqueCible: Double? = besoinEnergetiqueEntretien
): IconeConformite? {
    val resultat = calculerConformite(
            valeurNutritionnelle,
            referenceUtilisee,
            besoinEnergetiqueEntretien,
            poidsAnimal,
            poidsMetabolique,
            referencesMaladies,
            besoinEnergetiqueCible
    ) ?: return null

    val isMaladie = resultat.status == ConformiteStatus.CARENCE_MALADIE ||
            resultat.status == ConformiteStatus.EXCES_MALADIE
    val isCarence = resultat.status == ConformiteStatus.CARENCE ||
            resultat.status == ConformiteStatus.CARENCE_MALADIE

    return IconeConformite(
            icone = if (isCarence) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward,
            couleur = if (isMaladie) Color(0xFF9C27B0) else VetNutriColors.Error,
            description = resultat.description,
            isCritical = resultat.isCritical,
            isMaladie = isMaladie
    )
}

@OptIn(ExperimentalKoalaPlotApi::class)
@Composable
private fun PieChartCard(
    title: String,
    data: List<NutrientPieData>,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        elevation = AppSizes.elevationSmall
    ) {
        Column(
            modifier = Modifier.padding(AppSizes.paddingMedium),
            verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.subtitle2,
                fontWeight = FontWeight.Bold,
                color = VetNutriColors.Primary
            )

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                 fr.vetbrain.vetnutri_mp.Components.Camembert(
                         valeurs = data.map { it.value.toFloat() },
                         couleurs = data.map { Color(it.colorValue.toULong()) },
                         modifier = Modifier.size(140.dp)
                     )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 150.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                data.forEach { item ->
                    PieChartLegendItem(
                        name = item.name,
                        color = Color(item.colorValue.toULong()),
                        percentage = item.percentage
                    )
                }
            }
        }
    }
}

@Composable
private fun PieChartLegendItem(
    name: String,
    color: Color,
    percentage: Double
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .background(color, MaterialTheme.shapes.small)
            )
            Text(
                text = name,
                style = MaterialTheme.typography.caption,
                fontWeight = FontWeight.Medium
            )
        }
        
        Text(
            text = pourcent(TextUtils.formatDecimal(percentage, 1)),
            style = MaterialTheme.typography.caption,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
        )
    }
}

private fun parseColor(hexColor: String): Color {
    return try {
        val cleanHex = hexColor.removePrefix("#")
        val colorValue = cleanHex.toLong(16)
        Color(colorValue or 0xFF000000L)
    } catch (e: Exception) {
        e.rethrowIfCancellation()
        Color.Gray
    }
}

private fun generateCompositionData(valeurs: Map<String, ValeurNutritionnelle>): List<NutrientPieData> {
    val targetNutrients = listOf(
        NutrientMain.HUMIDITE,
        NutrientMain.PROTEINE,
        NutrientMain.LIPIDE,
        NutrientMain.ENA,
        NutrientMain.CENDRE,
        NutrientMain.CELLULOSE
    )
    
    val data = mutableListOf<NutrientPieData>()
    var total = 0.0
    
    targetNutrients.forEach { nutrient ->
        val value = valeurs[nutrient.name]?.valeur ?: 0.0
        if (value > 0) {
            total += value
        }
    }
    
    if (total == 0.0) return emptyList()
    
    targetNutrients.forEach { nutrient ->
        val value = valeurs[nutrient.name]?.valeur ?: 0.0
        if (value > 0) {
            data.add(NutrientPieData(
                name = nutrient.translateEnum(),
                value = value,
                colorValue = parseColor(nutrient.color).value.toLong(),
                percentage = (value / total) * 100.0
            ))
        }
    }
    return data
}

private fun generateEnergyData(valeurs: Map<String, ValeurNutritionnelle>): List<NutrientPieData> {
    val prot = valeurs[NutrientMain.PROTEINE.name]?.valeur ?: 0.0
    val lipid = valeurs[NutrientMain.LIPIDE.name]?.valeur ?: 0.0
    val ena = valeurs[NutrientMain.ENA.name]?.valeur ?: 0.0
    
    val energyProt = prot * 3.5
    val energyLipid = lipid * 8.5
    val energyEna = ena * 3.5
    
    val total = energyProt + energyLipid + energyEna
    
    if (total == 0.0) return emptyList()
    
    val list = mutableListOf<NutrientPieData>()
    
    if (energyProt > 0) {
        list.add(NutrientPieData(
            name = NutrientMain.PROTEINE.translateEnum(),
            value = energyProt,
            colorValue = parseColor(NutrientMain.PROTEINE.color).value.toLong(),
            percentage = (energyProt / total) * 100.0
        ))
    }
    if (energyLipid > 0) {
        list.add(NutrientPieData(
            name = NutrientMain.LIPIDE.translateEnum(),
            value = energyLipid,
            colorValue = parseColor(NutrientMain.LIPIDE.color).value.toLong(),
            percentage = (energyLipid / total) * 100.0
        ))
    }
    if (energyEna > 0) {
        list.add(NutrientPieData(
            name = NutrientMain.ENA.translateEnum(),
            value = energyEna,
            colorValue = parseColor(NutrientMain.ENA.color).value.toLong(),
            percentage = (energyEna / total) * 100.0
        ))
    }
    
    return list
}
