package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Localization.traduireRace
import fr.vetbrain.vetnutri_mp.Utils.enTexte
import fr.vetbrain.vetnutri_mp.Utils.lireDate
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme as M3MaterialTheme
import androidx.compose.material3.Text as M3Text
import androidx.compose.material3.TextButton as M3TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import fr.vetbrain.vetnutri_mp.Components.ChampRace
import fr.vetbrain.vetnutri_mp.Components.ComboBox
import kotlinx.coroutines.launch
import fr.vetbrain.vetnutri_mp.Enumer.Espece
import fr.vetbrain.vetnutri_mp.Enumer.Sex
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Animal as AnimalKeys
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.CreateAnimalViewModel
import fr.vetbrain.vetnutri_mp.Data.ExamSession
import kotlin.uuid.ExperimentalUuidApi
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

@OptIn(ExperimentalUuidApi::class, ExperimentalMaterialApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CreateAnimalView(
        viewModel: CreateAnimalViewModel,
        onNavigateBack: () -> Unit,
        onAnimalCreated: (fr.vetbrain.vetnutri_mp.Data.AnimalEv) -> Unit,
        isEditing: Boolean = false,
        examSession: ExamSession? = null,
        modifier: Modifier = Modifier
) {
        val animal = viewModel.animal.collectAsState().value
        val isSaving = viewModel.isSaving.collectAsState().value
        val saveSuccess = viewModel.saveSuccess.collectAsState().value
        // Relu si la fiche change (version web : version du serveur reprise après un conflit).
        var dateText by remember(animal.uuid, animal.versionEnLigne) { mutableStateOf(animal.birthdate?.enTexte() ?: "") }
        var showDateError by remember { mutableStateOf(false) }
        var isDatePickerVisible by remember { mutableStateOf(false) }
        var availableRaces by remember { mutableStateOf<List<String>>(emptyList()) }
        var showExamExerciseError by remember { mutableStateOf(false) }
        val coroutineScope = rememberCoroutineScope()

        // FocusRequesters pour la navigation clavier entre champs (Tab / ImeAction.Next)
        val focusId = remember { FocusRequester() }
        val focusExamExercise = remember { FocusRequester() }
        val focusNom = remember { FocusRequester() }
        val focusProprietaire = remember { FocusRequester() }
        val focusDate = remember { FocusRequester() }

        // Charger les races disponibles pour l'espèce actuelle
        LaunchedEffect(animal.specieId) {
                coroutineScope.launch {
                        try {
                                availableRaces = viewModel.getRacesBySpecies(animal.specieId)
                        } catch (e: Exception) {
                                e.rethrowIfCancellation()
                                availableRaces = emptyList()
                        }
                }
        }

        LaunchedEffect(saveSuccess) {
                if (saveSuccess) {
                        viewModel.resetSaveStatus()
                        if (!isEditing) {
                                onAnimalCreated(animal)
                                viewModel.resetAnimal()
                        } else {
                                onNavigateBack()
                        }
                }
        }

        Scaffold(
                floatingActionButton = {
                        FloatingActionButton(
                                onClick = {
                                        if (examSession != null &&
                                                animal.examExerciseId.isNullOrBlank()
                                        ) {
                                                showExamExerciseError = true
                                                return@FloatingActionButton
                                        }
                                        val updatedAnimal =
                                                if (examSession != null) {
                                                        animal.copy(
                                                                exam = true,
                                                                examStudentId =
                                                                        examSession.studentId.trim(),
                                                                examStudentNumber =
                                                                        examSession.studentNumber.trim(),
                                                                examExerciseId =
                                                                        animal.examExerciseId?.trim()
                                                        )
                                                } else {
                                                        animal
                                                }
                                        if (updatedAnimal != animal) {
                                                viewModel.updateAnimal(updatedAnimal)
                                        }
                                        viewModel.saveAnimal()
                                },
                                backgroundColor = VetNutriColors.Primary
                        ) {
                                Icon(
                                        imageVector = AppIcons.Check,
                                        contentDescription = AnimalKeys.SAVE_ANIMAL_DESC.translate(),
                                        tint = VetNutriColors.OnPrimary
                                )
                        }
                }
        ) { paddingValues ->
                Column(
                        modifier =
                                modifier.fillMaxSize()
                                        .padding(paddingValues)
                                        .padding(AppSizes.paddingMedium)
                                        .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)
                ) {
                        // Individu ou troupeau : le troupeau n'a ni espèce, ni race, ni sexe ; ses
                        // individus sont décrits par groupe
                        SelecteurIndividuTroupeau(
                                estTroupeau = animal.estTroupeau,
                                onChange = { troupeau ->
                                        viewModel.updateAnimal(
                                                animal.copy(
                                                        typesTroupeau =
                                                                if (troupeau) animal.typesTroupeau ?: typesTroupeauParDefaut(animal.getEspece())
                                                                else null
                                                )
                                        )
                                },
                                modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                                value = animal.id ?: "",
                                onValueChange = { newId: String ->
                                        viewModel.updateAnimal(animal.copy(id = newId))
                                },
                                label = { Text(AnimalKeys.ID.translate()) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                keyboardActions = KeyboardActions(onNext = {
                                        if (examSession != null) focusExamExercise.requestFocus()
                                        else focusNom.requestFocus()
                                }),
                                modifier = Modifier.fillMaxWidth().focusRequester(focusId)
                        )

                        if (examSession != null) {
                                OutlinedTextField(
                                        value = animal.examExerciseId ?: "",
                                        onValueChange = { newValue: String ->
                                                showExamExerciseError = false
                                                viewModel.updateAnimal(
                                                        animal.copy(examExerciseId = newValue)
                                                )
                                        },
                                        label = { Text(AnimalKeys.EXAM_EXERCISE_ID.translate()) },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                        keyboardActions = KeyboardActions(onNext = { focusNom.requestFocus() }),
                                        modifier = Modifier.fillMaxWidth().focusRequester(focusExamExercise),
                                        isError = showExamExerciseError
                                )
                                if (showExamExerciseError) {
                                        Text(
                                                text = "error.invalidValue".translate(),
                                                color = MaterialTheme.colors.error,
                                                style = MaterialTheme.typography.caption
                                        )
                                }
                        }

                        OutlinedTextField(
                                value = animal.nom,
                                onValueChange = { newName: String ->
                                        viewModel.updateAnimal(animal.copy(nom = newName))
                                },
                                label = { Text(AnimalKeys.NAME.translate()) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                keyboardActions = KeyboardActions(onNext = { focusProprietaire.requestFocus() }),
                                modifier = Modifier.fillMaxWidth().focusRequester(focusNom)
                        )

                        OutlinedTextField(
                                value = animal.ownerName,
                                onValueChange = { newOwner: String ->
                                        viewModel.updateAnimal(animal.copy(ownerName = newOwner))
                                },
                                label = { Text(AnimalKeys.OWNER.translate()) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                keyboardActions = KeyboardActions(onNext = { focusDate.requestFocus() }),
                                modifier = Modifier.fillMaxWidth().focusRequester(focusProprietaire)
                        )

                        // Troupeau : groupes d'individus (espèce, race, sexe) à la place des champs de l'individu
                        val typesTroupeau = animal.typesTroupeau
                        if (typesTroupeau != null) {
                                EditeurTypesTroupeau(
                                        types = typesTroupeau,
                                        onChange = { types ->
                                                viewModel.updateAnimal(animal.copy(typesTroupeau = types.toMutableList()))
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                )
                        } else {
                        ComboBox(
                                items = Espece.valuesExcept(Espece.CH).toList(),
                                init = animal.getEspece(),
                                label = AnimalKeys.SPECIES.translate(),
                                onItemSelected = { selectedLabel ->
                                        val selectedEspece =
                                                Espece.values().find { it.label == selectedLabel }
                                        selectedEspece?.let {
                                                viewModel.updateAnimal(
                                                        animal.copy().apply { specieId = it.label }
                                                )
                                        }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                itemLabelProvider = { it.translateEnum() }
                        )

                        // Race affichée dans la langue de l'interface au chargement de l'animal, puis
                        // telle que saisie (pas de traduction pendant la frappe) ; le texte enregistré
                        // ne change que si l'utilisateur la modifie
                        var raceSaisie by remember(animal.uuid, animal.versionEnLigne) {
                                mutableStateOf(traduireRace(animal.race, animal.getEspece()))
                        }
                        ChampRace(
                                value = raceSaisie,
                                onValueChange = { newBreed: String ->
                                        raceSaisie = newBreed
                                        viewModel.updateAnimal(animal.copy(race = newBreed))
                                },
                                espece = animal.getEspece(),
                                racesConnues = availableRaces,
                                label = AnimalKeys.BREED.translate(),
                                modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                                value = dateText,
                                onValueChange = { newDate: String ->
                                        dateText = newDate
                                        val date = lireDate(newDate)
                                        if (date != null) viewModel.updateAnimal(animal.copy(birthdate = date))
                                        showDateError = date == null && newDate.isNotBlank()
                                },
                                label = { Text(AnimalKeys.BIRTH_DATE.translate()) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                modifier = Modifier.fillMaxWidth().focusRequester(focusDate),
                                isError = showDateError
                        )

                        if (showDateError) {
                                Text(
                                        text = "error.invalidValue".translate(),
                                        color = MaterialTheme.colors.error,
                                        style = MaterialTheme.typography.caption
                                )
                        }

                        // Choix de la date : calendrier ou aujourd'hui, côte à côte sous le champ
                        Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                        ) {
                                TextButton(onClick = { isDatePickerVisible = true }) {
                                        Text("general.selectDate".translate())
                                }

                                TextButton(
                                        onClick = {
                                                val today =
                                                        kotlinx.datetime.Clock.System.now()
                                                                .toLocalDateTime(
                                                                        kotlinx.datetime.TimeZone
                                                                                .currentSystemDefault()
                                                                )
                                                                .date
                                                dateText = today.enTexte()
                                                viewModel.updateAnimal(animal.copy(birthdate = today))
                                                showDateError = false
                                        }
                                ) { Text("general.today".translate()) }
                        }

                        if (isDatePickerVisible) {
                                val pickerState = rememberDatePickerState()
                                val vetNutriColorScheme = lightColorScheme(
                                        primary = VetNutriColors.Primary,
                                        onPrimary = VetNutriColors.OnPrimary,
                                        secondary = VetNutriColors.Secondary,
                                        onSecondary = VetNutriColors.OnSecondary,
                                        error = VetNutriColors.Error,
                                        onError = VetNutriColors.OnError,
                                        background = VetNutriColors.Background,
                                        onBackground = VetNutriColors.OnBackground,
                                        surface = VetNutriColors.Background,
                                        onSurface = VetNutriColors.OnBackground,
                                        surfaceVariant = VetNutriColors.Background
                                )
                                M3MaterialTheme(colorScheme = vetNutriColorScheme) {
                                        DatePickerDialog(
                                                onDismissRequest = { isDatePickerVisible = false },
                                                confirmButton = {
                                                        M3TextButton(
                                                                onClick = {
                                                                        val selected: Long? = pickerState.selectedDateMillis
                                                                        if (selected != null) {
                                                                                val date = Instant.fromEpochMilliseconds(selected)
                                                                                        .toLocalDateTime(TimeZone.currentSystemDefault())
                                                                                        .date
                                                                                dateText = date.enTexte()
                                                                                viewModel.updateAnimal(animal.copy(birthdate = date))
                                                                                showDateError = false
                                                                        }
                                                                        isDatePickerVisible = false
                                                                }
                                                        ) { M3Text("general.confirm".translate()) }
                                                },
                                                dismissButton = {
                                                        M3TextButton(onClick = { isDatePickerVisible = false }) {
                                                                M3Text("general.cancel".translate())
                                                        }
                                                }
                                        ) {
                                                DatePicker(state = pickerState)
                                        }
                                }
                        }

                        ComboBox(
                                items = Sex.values().toList(),
                                init = animal.getSex(),
                                label = AnimalKeys.SEX.translate(),
                                onItemSelected = { selectedLabel ->
                                        val selectedSex =
                                                Sex.values().find { it.label == selectedLabel }
                                        selectedSex?.let {
                                                val newAnimal = animal.copy()
                                                newAnimal.sexId = it.id
                                                viewModel.updateAnimal(newAnimal)
                                        }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                itemLabelProvider = { it.translateEnum() }
                        )
                        }

                        OutlinedTextField(
                                value = animal.summary,
                                onValueChange = { newSummary: String ->
                                        viewModel.updateAnimal(animal.copy(summary = newSummary))
                                },
                                label = { Text(AnimalKeys.SUMMARY.translate()) },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 3
                        )
                }
        }
}
