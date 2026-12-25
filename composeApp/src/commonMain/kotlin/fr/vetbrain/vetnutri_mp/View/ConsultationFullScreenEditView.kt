package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Components.RetourSysteme
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.AppDatePicker
import fr.vetbrain.vetnutri_mp.Components.AppTextField
import fr.vetbrain.vetnutri_mp.Components.IconButtonWithTooltip
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationKeyword
import fr.vetbrain.vetnutri_mp.Data.ManquesConsultation
import fr.vetbrain.vetnutri_mp.Data.manques
import fr.vetbrain.vetnutri_mp.Utils.enTexte
import kotlinx.coroutines.delay
import fr.vetbrain.vetnutri_mp.Data.avecParametresType
import fr.vetbrain.vetnutri_mp.Data.SupplementalvariableP
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.ConsultationEdit
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Ration
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import kotlin.uuid.ExperimentalUuidApi
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalUuidApi::class)
@Composable
fun ConsultationFullScreenEditView(
        consultation: ConsultationEv?,
        animalName: String = "",
        animalEspece: fr.vetbrain.vetnutri_mp.Enumer.Espece? = null,
        availableReferences: List<fr.vetbrain.vetnutri_mp.Data.ReferenceEv> = emptyList(),
        availableKeywords: List<ConsultationKeyword> = emptyList(),
        onBackPressed: (ConsultationEv) -> Unit,
        onCancel: () -> Unit,
        onLoadReferences: () -> Unit = {},
        onLoadKeywords: () -> Unit = {},
        onCreateKeyword: (ConsultationKeyword) -> Unit = {},
        // Troupeau : groupes d'individus (null = individu). L'état du troupeau (effectif, poids,
        // NEC, référentiel, K de chaque groupe) remplace les champs de l'individu.
        typesTroupeau: List<fr.vetbrain.vetnutri_mp.Data.TypeAnimalTroupeau>? = null,
        // Consultation jamais enregistrée : quittée sans rien saisir, elle n'est pas créée
        nouvelle: Boolean = consultation == null || consultation.uuid.isEmpty(),
        // Consultation de suivi : créée à la demande de l'utilisateur, donc gardée même sans saisie
        suivi: Boolean = false,
        // Dernier poids mesuré et sa date, rappelés sous le champ du poids
        poidsPrecedent: Pair<Double, LocalDate>? = null
) {
        val editedConsultationState =
                remember(consultation) {
                        val newConsultation = consultation ?: ConsultationEv()

                        // Si c'est une nouvelle consultation, créer automatiquement une ration par
                        // défaut
                        if (consultation == null && newConsultation.rations.isEmpty()) {
                                val defaultRation =
                                        fr.vetbrain.vetnutri_mp.Data.Ration(
                                                idConsult = newConsultation.uuid,
                                                name = translate(Ration.CURRENT_NAME),
                                                actual = true, // Marquer comme ration actuelle par
                                                // défaut
                                                number = 1
                                        )
                                newConsultation.rations.add(defaultRation)
                        }

                        mutableStateOf(newConsultation)
                }
        var editedConsultation by editedConsultationState
        // État à l'ouverture (toute saisie remplace la consultation par une copie)
        val consultationInitiale = remember(consultation) { editedConsultation }
        // Lu une fois : la liste des consultations change pendant l'enregistrement
        val estNouvelle = remember(consultation?.uuid) { nouvelle }
        var weightText by
                remember(consultation) { mutableStateOf(consultation?.weight?.toString() ?: "") }
        var showDateError by remember(consultation) { mutableStateOf(false) }
        var showWeightError by remember(consultation) { mutableStateOf(false) }
        var dateErrorMessage by remember(consultation) { mutableStateOf<String?>(null) }
        var weightErrorMessage by remember(consultation) { mutableStateOf<String?>(null) }

        // Ce qui manque, annoncé à la validation (null : pas de dialogue)
        var manquesAnnonces by remember { mutableStateOf<ManquesConsultation?>(null) }
        // Champ où l'alerte doit conduire
        var champDemande by remember { mutableStateOf<ManquesConsultation?>(null) }
        val focusPoids = remember { FocusRequester() }
        val focusVariable = remember { FocusRequester() }
        val vueReferences = remember { BringIntoViewRequester() }

        var showExitConfirmationDialog by remember { mutableStateOf(false) }

        // États pour les dialogues de sélection de références
        val showReferenceGeneraleDialogState = remember(consultation) { mutableStateOf(false) }
        var showReferenceGeneraleDialog by showReferenceGeneraleDialogState
        val showReferenceMaladieDialogState = remember(consultation) { mutableStateOf(false) }
        var showReferenceMaladieDialog by showReferenceMaladieDialogState
        val showKeywordDialogState = remember(consultation) { mutableStateOf(false) }
        var showKeywordDialog by showKeywordDialogState

        // Filtrer les références générales par espèce
        val referencesGeneralesFiltrees =
                remember(availableReferences, animalEspece) {
                        if (animalEspece != null) {
                                availableReferences.filter {
                                        !it.maladie && it.espece == animalEspece
                                }
                        } else {
                                availableReferences.filter { !it.maladie }
                        }
                }

        // Filtrer les références complémentaires par espèce
        val referencesMaladies =
                remember(availableReferences, animalEspece) {
                        if (animalEspece != null) {
                                availableReferences.filter {
                                        it.maladie && it.espece == animalEspece
                                }
                        } else {
                                availableReferences.filter { it.maladie }
                        }
                }

        // Trouver la référence générale sélectionnée
        val referenceGeneraleSelectionnee =
                remember(editedConsultation.referenceGeneraleId, availableReferences) {
                        availableReferences.find {
                                it.uuid == editedConsultation.referenceGeneraleId
                        }
                }

        val keywordsById =
                remember(availableKeywords) { availableKeywords.associateBy { it.uuid } }

        // Charger les références et mots-clés au démarrage
        LaunchedEffect(Unit) {
                onLoadReferences()
                onLoadKeywords()
        }

        // Faux seulement quand la saisie est réellement enregistrée ou abandonnée : un enregistrement
        // refusé (variable manquante…) laisse la sauvegarde automatique active
        var shouldAutoSave by remember { mutableStateOf(true) }

        fun manquesActuels(): ManquesConsultation =
                editedConsultation.manques(
                        availableReferences,
                        typesTroupeau?.let {
                                groupesIncompletsTroupeau(
                                        it, editedConsultation,
                                        availableReferences.takeIf { r -> r.isNotEmpty() }?.map { r -> r.uuid }?.toSet()
                                )
                        }
                )

        // Une seule règle, quelle que soit la façon de quitter l'écran (coche, retour, menu) : ce qui a
        // été saisi est enregistré, complet ou non. Rien de saisi : rien n'est écrit, et une nouvelle
        // consultation n'est pas créée.
        val enregistrerEtQuitter = {
                shouldAutoSave = false
                if (suivi || editedConsultation != consultationInitiale) {
                        onBackPressed(
                                if (editedConsultation.uuid.isEmpty())
                                        editedConsultation.copy(uuid = fr.vetbrain.vetnutri_mp.Utils.genUniqueUUID())
                                else editedConsultation
                        )
                } else onCancel()
        }

        val quitterEnEnregistrant by rememberUpdatedState(enregistrerEtQuitter)
        RetourSysteme(enregistrerEtQuitter)
        // Effet pour sauvegarder automatiquement quand le composant est détruit
        DisposableEffect(Unit) {
                onDispose {
                        if (shouldAutoSave) {
                                quitterEnEnregistrant()
                        }
                }
        }

        // « Compléter » : ouvre ou active le premier champ manquant, une fois l'alerte refermée
        LaunchedEffect(champDemande) {
                val manques = champDemande ?: return@LaunchedEffect
                delay(150)
                try {
                        when {
                                manques.poids -> focusPoids.requestFocus()
                                manques.referentiel -> {
                                        vueReferences.bringIntoView()
                                        showReferenceGeneraleDialog = true
                                }
                                manques.variables.isNotEmpty() -> focusVariable.requestFocus()
                        }
                } catch (e: IllegalStateException) {
                        // Champ pas encore à l'écran : l'utilisateur garde la main
                        e.rethrowIfCancellation()
                        fr.vetbrain.vetnutri_mp.Utils.AppLog.d("ConsultationFullScreenEditView", "Champ non atteint : ${e.message}")
                }
                champDemande = null
        }

        Scaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = {
                        TopAppBar(
                                title = {
                                        Column {
                                                Text(
                                                text =
                                                        when {
                                                                suivi -> translate("consultation.edit.followUpTitle")
                                                                estNouvelle -> ConsultationEdit.NEW_TITLE.translate()
                                                                else -> ConsultationEdit.EDIT_TITLE.translate()
                                                        },
                                                        style = MaterialTheme.typography.h6,
                                                        maxLines = 1,
                                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                        color = MaterialTheme.colors.onSurface
                                                )
                                                if (animalName.isNotEmpty()) {
                                                        Text(
                                                                text = animalName,
                                                                style =
                                                                        MaterialTheme.typography
                                                                                .subtitle2,
                                                                color =
                                                                        MaterialTheme.colors.onSurface
                                                                                .copy(alpha = 0.6f)
                                                        )
                                                }
                                        }
                                },
                                navigationIcon = {
                                        IconButtonWithTooltip(
                                                onClick = {
                                                        enregistrerEtQuitter()
                                                },
                                                imageVector = AppIcons.ArrowBack,
                                                contentDescription = LocalizationKeys.AnimalDetail.BACK.translate(),
                                                tooltip = LocalizationKeys.AnimalDetail.BACK.translate(),
                                                tint = MaterialTheme.colors.onSurface
                                        )
                                },
                                actions = {
                                        // Seule façon de perdre la saisie : le demander
                                        if (suivi || editedConsultation != consultationInitiale) TextButton(
                                                onClick = { showExitConfirmationDialog = true }
                                        ) { Text(translate("consultation.edit.abandon")) }
                                },
                                // Barre claire, comme les autres écrans
                                backgroundColor = MaterialTheme.colors.surface,
                                contentColor = MaterialTheme.colors.onSurface,
                                elevation = 0.dp
                        )
                },
                floatingActionButton = {
                        FloatingActionButton(
                                onClick = {
                                        val manques = manquesActuels()
                                        if (manques.complete) enregistrerEtQuitter() else manquesAnnonces = manques
                                },
                                backgroundColor = VetNutriColors.Primary
                        ) {
                                Icon(
                                        imageVector = AppIcons.Check,
                                        contentDescription = ConsultationEdit.CONFIRM_VALIDE.translate(),
                                        tint = VetNutriColors.OnPrimary
                                )
                        }
                }
        ) { paddingValues ->
                Column(
                        modifier =
                                Modifier.fillMaxSize()
                                        .padding(paddingValues)
                                        .verticalScroll(rememberScrollState())
                                        .padding(AppSizes.paddingLarge),
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)
                ) {
                        // Date
                        AppDatePicker(
                                selectedDate = editedConsultation.date,
                                onDateSelected = { date: LocalDate ->
                                        editedConsultation = editedConsultation.copy(date = date)
                                        showDateError = false
                                        dateErrorMessage = null
                                },
                                label = fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Consultation.DATE.translate(),
                                isError = showDateError,
                                errorMessage = dateErrorMessage,
                                modifier = Modifier.fillMaxWidth()
                        )

                        // Troupeau : état du troupeau par groupe d'individus, à la place du poids,
                        // de la NEC et du poids idéal d'un individu
                        if (typesTroupeau != null) {
                                EditeurEtatTroupeau(
                                        types = typesTroupeau,
                                        consultation = editedConsultation,
                                        referencesDuGroupe = { type ->
                                                val espece = type.especeEnum() ?: animalEspece
                                                val generales = availableReferences.filter { !it.maladie }
                                                generales.filter { it.espece == espece }.ifEmpty { generales }.sortedBy { it.nom }
                                        },
                                        onChange = { parametres ->
                                                editedConsultation = editedConsultation.avecParametresType(parametres)
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                )
                        } else {
                        // Poids (grand clavier numérique via OutlinedTextField)
                        Column(modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                        value = weightText,
                                        onValueChange = { newValue: String ->
                                                // Filtrer pour n'accepter que les chiffres, point et virgule
                                                val texteFiltre =
                                                        newValue.filter { char ->
                                                                char.isDigit() || char == '.' || char == ','
                                                        }
                                                // S'assurer qu'il n'y a qu'un seul séparateur décimal
                                                val pointCount = texteFiltre.count { it == '.' }
                                                val virguleCount = texteFiltre.count { it == ',' }
                                                if (pointCount <= 1 &&
                                                                virguleCount <= 1 &&
                                                                pointCount + virguleCount <= 1
                                                ) {
                                                        weightText = texteFiltre
                                                        val texteNormalise = texteFiltre.replace(',', '.')
                                                        try {
                                                                if (texteNormalise.isNotEmpty()) {
                                                                        val weight = texteNormalise.toDouble()
                                                                        editedConsultation =
                                                                                editedConsultation.copy(
                                                                                        weight = weight
                                                                                )
                                                                        showWeightError = false
                                                                        weightErrorMessage = null
                                                                } else {
                                                                        editedConsultation =
                                                                                editedConsultation.copy(
                                                                                        weight = null
                                                                                )
                                                                        showWeightError = false
                                                                        weightErrorMessage = null
                                                                }
                                                        } catch (e: Exception) {
                                                                e.rethrowIfCancellation()
                                                                showWeightError = true
                                                                weightErrorMessage =
                                                                        ConsultationEdit.FORMAT_WEIGHT_ERROR.translate()
                                                        }
                                                }
                                        },
                                        label = { Text(translate("consultation.edit.weightLabel")) },
                                        leadingIcon = {
                                                Icon(
                                                        imageVector = AppIcons.Weight,
                                                        contentDescription = null
                                                )
                                        },
                                        isError = showWeightError,
                                        modifier = Modifier.fillMaxWidth().focusRequester(focusPoids),
                                        keyboardOptions =
                                                KeyboardOptions(
                                                        keyboardType = KeyboardType.Decimal,
                                                        imeAction = ImeAction.Done
                                                ),
                                        singleLine = true
                                )
                                poidsPrecedent?.let { (poids, date) ->
                                        Text(
                                                text = translate(
                                                        "consultation.edit.previousWeight",
                                                        fr.vetbrain.vetnutri_mp.Utils.TextUtils.formatDecimal(poids, 2), date.enTexte()
                                                ),
                                                style = MaterialTheme.typography.caption,
                                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                                                modifier = Modifier.padding(start = 4.dp, top = 2.dp)
                                        )
                                }
                                val currentWeightErrorMessage = weightErrorMessage
                                if (showWeightError && currentWeightErrorMessage != null) {
                                        Text(
                                                text = currentWeightErrorMessage,
                                                color = MaterialTheme.colors.error,
                                                style = MaterialTheme.typography.caption,
                                                modifier = Modifier.padding(start = 4.dp, top = 2.dp)
                                        )
                                }
                        }

                        // Section Références Nutritionnelles
                        CarteReferencesConsultation(
                                availableReferences = availableReferences,
                                editedConsultationState = editedConsultationState,
                                referenceGeneraleSelectionnee = referenceGeneraleSelectionnee,
                                referencesMaladies = referencesMaladies,
                                showReferenceGeneraleDialogState = showReferenceGeneraleDialogState,
                                showReferenceMaladieDialogState = showReferenceMaladieDialogState,
                                modifier = Modifier.bringIntoViewRequester(vueReferences)
                        )

                        // Section Variables Supplémentaires
        val variablesRequises =
                remember(referenceGeneraleSelectionnee, editedConsultation.referencesMaladies, referencesMaladies) {
                        val selectedDiseaseRefs = referencesMaladies.filter { maladieRef ->
                                editedConsultation.referencesMaladies.contains(maladieRef.uuid)
                        }
                        fr.vetbrain.vetnutri_mp.Utils.VariablesEnergie.variablesRequises(
                                reference = referenceGeneraleSelectionnee,
                                referencesComplementaires = selectedDiseaseRefs
                        )
                }

                        // Section Variables Supplémentaires
                        VariablesSupplementairesConsultation(
                                editedConsultationState = editedConsultationState,
                                variablesRequises = variablesRequises,
                                focusPremiere = focusVariable
                        )

                        // Section Note d'État Corporel
                        Card(
                                modifier = Modifier.fillMaxWidth(),
                                elevation = AppSizes.elevationSmall,
                                backgroundColor = VetNutriColors.Surface
                        ) {
                                Column(
                                        modifier = Modifier.padding(AppSizes.paddingLarge),
                                        verticalArrangement =
                                                Arrangement.spacedBy(AppSizes.paddingMedium)
                                ) {
                                        Text(
                                                text = ConsultationEdit.BCS_SECTION_TITLE.translate(),
                                                style = MaterialTheme.typography.h6,
                                                color = VetNutriColors.Primary
                                        )

                                        Divider(color = VetNutriColors.Primary.copy(alpha = 0.3f))

                                        // Sélecteur de BCS
                                        ScoreSelector(
                                                label = ConsultationEdit.BCS_SELECTOR_LABEL.translate(),
                                                valeurSelectionnee =
                                                        editedConsultation.BCS?.toDouble(),
                                                onScoreSelected = { score ->
                                                        editedConsultation =
                                                                editedConsultation.copy(
                                                                        BCS = score?.toInt()
                                                                )
                                                },
                                                plageScore = 1..9,
                                                descriptions =
                                                        mapOf(
                                                                1 to
                                                                        ConsultationEdit.BCS_DESC_1.translate(),
                                                                2 to
                                                                        ConsultationEdit.BCS_DESC_2.translate(),
                                                                3 to
                                                                        ConsultationEdit.BCS_DESC_3.translate(),
                                                                4 to
                                                                        ConsultationEdit.BCS_DESC_4.translate(),
                                                                5 to
                                                                        ConsultationEdit.BCS_DESC_5.translate(),
                                                                6 to
                                                                        ConsultationEdit.BCS_DESC_6.translate(),
                                                                7 to
                                                                        ConsultationEdit.BCS_DESC_7.translate(),
                                                                8 to
                                                                        ConsultationEdit.BCS_DESC_8.translate(),
                                                                9 to
                                                                        ConsultationEdit.BCS_DESC_9.translate()
                                                        )
                                        )
                                }
                        }

                        // Poids idéal
                        val idealWeightTextState =
                                remember(consultation) {
                                        mutableStateOf(consultation?.idealWeight?.toString() ?: "")
                                }
                        var idealWeightText by idealWeightTextState
                        val showIdealWeightErrorState = remember(consultation) { mutableStateOf(false) }
                        var showIdealWeightError by showIdealWeightErrorState
                        val idealWeightErrorMessageState =
                                remember(consultation) { mutableStateOf<String?>(null) }
                        var idealWeightErrorMessage by idealWeightErrorMessageState

                        // Calcul de l'estimation du poids idéal
                        val estimatedIdealWeight =
                                remember(editedConsultation.weight, editedConsultation.BCS) {
                                        if (editedConsultation.weight != null &&
                                                        editedConsultation.BCS != null
                                        ) {
                                                fr.vetbrain.vetnutri_mp.Data.CalculMetabolique.estimerPoidsIdeal(
                                                        editedConsultation.weight!!,
                                                        editedConsultation.BCS!!
                                                )
                                        } else {
                                                null
                                        }
                                }

                        LignePoidsIdealConsultation(
                                editedConsultationState = editedConsultationState,
                                estimatedIdealWeight = estimatedIdealWeight,
                                idealWeightErrorMessageState = idealWeightErrorMessageState,
                                idealWeightTextState = idealWeightTextState,
                                showIdealWeightErrorState = showIdealWeightErrorState
                        )

                        }

                        // Objectif
                        AppTextField(
                                value = editedConsultation.objectConsult,
                                onValueChange = { newValue: String ->
                                        editedConsultation =
                                                editedConsultation.copy(objectConsult = newValue)
                                },
                                label = fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Consultation.OBJECTIVE.translate(),
                                leadingIcon = AppIcons.Info,
                                modifier = Modifier.fillMaxWidth()
                        )

                        // Section Mots-clés
                        CarteMotsClesConsultation(
                                editedConsultationState = editedConsultationState,
                                keywordsById = keywordsById,
                                showKeywordDialogState = showKeywordDialogState
                        )

                        // Observations
                        AppTextField(
                                value = editedConsultation.observation,
                                onValueChange = { newValue: String ->
                                        editedConsultation =
                                                editedConsultation.copy(observation = newValue)
                                },
                                label = fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Consultation.OBSERVATION.translate(),
                                leadingIcon = AppIcons.Info,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                                maxLines = 6,
                                singleLine = false
                        )

                        // Coefficients de l'individu (pour un troupeau, définis par groupe)
                        if (typesTroupeau == null) {
                        // Section Coefficients
                        CarteCoefficientsConsultation(
                                availableReferences = availableReferences,
                                editedConsultationState = editedConsultationState,
                                referenceGeneraleSelectionnee = referenceGeneraleSelectionnee
                        )

                        }

                        // Espacement final
                        Spacer(modifier = Modifier.height(AppSizes.paddingLarge))
                }
        }

        if (showReferenceGeneraleDialog) {
                ReferenceGeneraleDialog(
                        value = editedConsultation.referenceGeneraleId ?: "",
                        onValueChange = { newValue: String ->
                                editedConsultation =
                                        editedConsultation.copy(referenceGeneraleId = newValue)
                                showReferenceGeneraleDialog = false
                        },
                        availableReferences = referencesGeneralesFiltrees
                )
        }

        if (showReferenceMaladieDialog) {
                ReferenceMaladieDialog(
                        references = editedConsultation.referencesMaladies,
                        availableReferences = referencesMaladies,
                        onReferenceSelected = { referenceId ->
                                editedConsultation =
                                        editedConsultation.copy(
                                                referencesMaladies = referenceId.toMutableList()
                                        )
                        },
                        onReferenceRemoved = { referenceId ->
                                editedConsultation =
                                        editedConsultation.copy(
                                                referencesMaladies = referenceId.toMutableList()
                                        )
                        },
                        onDismiss = { showReferenceMaladieDialog = false }
                )
        }

        if (showKeywordDialog) {
                ConsultationKeywordDialog(
                        selectedKeywordIds = editedConsultation.keywordIds,
                        availableKeywords = availableKeywords,
                        onKeywordsSelected = { keywordIds ->
                                editedConsultation =
                                        editedConsultation.copy(
                                                keywordIds = keywordIds.toMutableList()
                                        )
                        },
                        onKeywordCreated = { keyword ->
                                onCreateKeyword(keyword)
                                editedConsultation =
                                        editedConsultation.copy(
                                                keywordIds =
                                                        (editedConsultation.keywordIds +
                                                                        keyword.uuid)
                                                                .distinct()
                                                                .toMutableList()
                                        )
                        },
                        onDismiss = { showKeywordDialog = false }
                )
        }

        // Il manque de quoi calculer les besoins : y aller, ou enregistrer et compléter plus tard
        manquesAnnonces?.let { manques ->
                AlertDialog(
                        onDismissRequest = { manquesAnnonces = null },
                        title = { Text(translate("consultation.edit.incompleteTitle")) },
                        text = {
                                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingXSmall)) {
                                        Text(translate("consultation.edit.incompleteDesc"))
                                        manques.enTexte().forEach {
                                                Text("• $it", fontWeight = FontWeight.Medium, color = VetNutriColors.Primary)
                                        }
                                }
                        },
                        confirmButton = {
                                TextButton(
                                        onClick = {
                                                manquesAnnonces = null
                                                champDemande = manques
                                        }
                                ) { Text(translate("consultation.edit.completeNow")) }
                        },
                        dismissButton = {
                                TextButton(
                                        onClick = {
                                                manquesAnnonces = null
                                                enregistrerEtQuitter()
                                        }
                                ) { Text(translate("consultation.edit.completeLater")) }
                        }
                )
        }

        // Dialogue de confirmation pour l'annulation de la saisie
        if (showExitConfirmationDialog) {
                AlertDialog(
                        onDismissRequest = { showExitConfirmationDialog = false },
                        title = { Text(ConsultationEdit.CANCEL_DIALOG_TITLE.translate()) },
                        text = {
                                Text(
                                        translate("consultation.edit.abandonDesc")
                                )
                        },
                        confirmButton = {
                                TextButton(
                                        onClick = {
                                                shouldAutoSave = false
                                                showExitConfirmationDialog = false
                                                onCancel()
                                        }
                                ) {
                                        Text(ConsultationEdit.CANCEL_DIALOG_CONFIRM.translate())
                                }
                        },
                        dismissButton = {
                                TextButton(onClick = { showExitConfirmationDialog = false }) {
                                        Text(ConsultationEdit.CANCEL_DIALOG_CONTINUE.translate())
                                }
                        }
                )
        }
}
