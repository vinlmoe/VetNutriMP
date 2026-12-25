package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import fr.vetbrain.vetnutri_mp.Components.RetourSysteme
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.Data.dernierPoidsConnu
import fr.vetbrain.vetnutri_mp.Data.manques
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.Consultation
import fr.vetbrain.vetnutri_mp.Localization.LocalizationKeys.General
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppIcons
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalDetailViewModel
import kotlinx.datetime.LocalDate

/**
 * Vue pour afficher la liste des consultations d'un animal
 *
 * @param viewModel ViewModel contenant les données de l'animal
 * @param showConsultationDetail Indique si le détail d'une consultation est affiché
 * @param onShowConsultationDetail Action à exécuter pour afficher/masquer le détail d'une
 * consultation
 * @param modifier Modificateur optionnel pour personnaliser l'apparence
 */
/**
 * Auteurs des consultations joints au cas ouvert dans la fiche ([fr.vetbrain.vetnutri_mp.Data.auteursDuCas]),
 * par identifiant de la fiche de l'auteur : la fiche de lecture d'un cas les montre.
 */
val LocalAuteursDuCas = androidx.compose.runtime.compositionLocalOf<Map<String, fr.vetbrain.vetnutri_mp.Compte.AuteursConsultation>> { emptyMap() }

@Composable
fun ConsultationsView(
        viewModel: AnimalDetailViewModel,
        showConsultationDetail: Boolean,
        onShowConsultationDetail: (Boolean) -> Unit,
        modifier: Modifier = Modifier
) {
    val animal by viewModel.animal.collectAsState()
    val selectedConsultation by viewModel.selectedConsultation.collectAsState()
    val isEditingConsultation by remember { derivedStateOf { viewModel.isEditingConsultation } }
    val showFullScreenEdit by viewModel.showFullScreenEdit.collectAsState()
    // Traçabilité : qui a créé et modifié chaque consultation (compte connecté à un espace)
    val synchronisation = fr.vetbrain.vetnutri_mp.Components.LocalSynchronisation.current
    val auteursViewModel = fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel(synchronisation, animal?.uuid) {
        fr.vetbrain.vetnutri_mp.ViewModel.AuteursConsultationsViewModel({ synchronisation?.auteurs() }, animal?.uuid.orEmpty())
    }
    val auteursServeur by auteursViewModel.auteurs.collectAsState()
    val auteursCas = LocalAuteursDuCas.current
    // Une consultation importée (copie, cas) n'a pour auteurs du serveur que ceux de l'import : seuls
    // ceux que l'auteur du cas a joints sont montrés (identifiants d'origine)
    val auteurs = remember(auteursServeur, auteursCas, animal?.consultations) {
        auteursServeur.filterKeys { !it.startsWith(fr.vetbrain.vetnutri_mp.Data.PREFIXE_COPIE_EN_LIGNE) } +
                animal?.consultations.orEmpty().mapNotNull { c ->
                    auteursCas[fr.vetbrain.vetnutri_mp.Data.identifiantDansLeCas(c.uuid)]?.let { c.uuid to it }
                }
    }
    val versionsConsultations = animal?.consultations?.map { it.uuid to it.versionEnLigne }
    androidx.compose.runtime.LaunchedEffect(auteursViewModel, versionsConsultations) {
        // Fiche importée (copie d'examen, cas reçu, duplicata) : les auteurs du serveur seraient ceux
        // de l'import, pas ceux des consultations d'origine. Rien n'est montré.
        val importee = animal?.uuid?.startsWith(fr.vetbrain.vetnutri_mp.Data.PREFIXE_COPIE_EN_LIGNE) == true
        if (!animal?.uuid.isNullOrEmpty() && !importee) auteursViewModel.charger()
    }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var consultationToDelete by remember { mutableStateOf<ConsultationEv?>(null) }

    // Trier les consultations de la plus récente à la plus ancienne
    val sortedConsultations =
            remember(animal) {
                val defaultDate =
                        LocalDate(2000, 1, 1) // Date par défaut pour les consultations sans date
                animal?.consultations?.sortedByDescending { it.date ?: defaultDate } ?: emptyList()
            }

    // Affichage conditionnel : vue plein écran ou vue normale
    if (showFullScreenEdit) {
        val availableReferences by viewModel.availableReferences.collectAsState()
        val availableKeywords by viewModel.availableKeywords.collectAsState()
        val consultationSuivie by viewModel.consultationSuivie.collectAsState()

        ConsultationFullScreenEditView(
                consultation = selectedConsultation,
                animalName = animal?.nom ?: "",
                animalEspece = animal?.getEspece(),
                availableReferences = availableReferences,
                availableKeywords = availableKeywords,
                onBackPressed = { consultation -> viewModel.saveFromFullScreen(consultation) },
                onCancel = {
                    // Abandonne un éventuel brouillon et garde une consultation sélectionnée
                    viewModel.cancelConsultationEditing()
                    viewModel.closeFullScreenEdit()
                },
                onLoadReferences = { viewModel.chargerReferencesDisponibles() },
                onLoadKeywords = { viewModel.chargerMotsClesConsultation() },
                onCreateKeyword = { keyword -> viewModel.ajouterMotCleConsultation(keyword) },
                typesTroupeau = animal?.typesTroupeau,
                nouvelle = animal?.consultations?.none { it.uuid == selectedConsultation?.uuid } != false,
                suivi = consultationSuivie != null && consultationSuivie == selectedConsultation?.uuid,
                poidsPrecedent = selectedConsultation?.let { dernierPoidsConnu(animal?.consultations.orEmpty(), it) }
        )
    } else {
        // Vue normale avec layout en colonnes
        ConsultationsMainView(
                viewModel = viewModel,
                animal = animal,
                auteurs = auteurs,
                sortedConsultations = sortedConsultations,
                selectedConsultation = selectedConsultation,
                isEditingConsultation = isEditingConsultation,
                showConsultationDetail = showConsultationDetail,
                onShowConsultationDetail = onShowConsultationDetail,
                showDeleteConfirmation = showDeleteConfirmation,
                onShowDeleteConfirmation = { showDeleteConfirmation = it },
                consultationToDelete = consultationToDelete,
                onConsultationToDelete = { consultationToDelete = it },
                modifier = modifier
        )
    }
}

@Composable
private fun ConsultationsMainView(
        viewModel: AnimalDetailViewModel,
        animal: fr.vetbrain.vetnutri_mp.Data.AnimalEv?,
        auteurs: Map<String, fr.vetbrain.vetnutri_mp.Compte.AuteursConsultation>,
        sortedConsultations: List<ConsultationEv>,
        selectedConsultation: ConsultationEv?,
        isEditingConsultation: Boolean,
        showConsultationDetail: Boolean,
        onShowConsultationDetail: (Boolean) -> Unit,
        showDeleteConfirmation: Boolean,
        onShowDeleteConfirmation: (Boolean) -> Unit,
        consultationToDelete: ConsultationEv?,
        onConsultationToDelete: (ConsultationEv?) -> Unit,
        modifier: Modifier = Modifier
) {
    val lectureSeuleFiche by viewModel.lectureSeule.collectAsState()
    // Dialogue de confirmation de suppression
    if (showDeleteConfirmation) {
        AlertDialog(
                onDismissRequest = { onShowDeleteConfirmation(false) },
                title = { Text(Consultation.DELETE_CONSULTATION.translate()) },
                text = { Text(Consultation.DELETE_CONSULTATION_CONFIRM.translate()) },
                confirmButton = {
                    Button(
                            onClick = {
                                consultationToDelete?.let { consultation ->
                                    viewModel.deleteConsultation(consultation)
                                }
                                onShowDeleteConfirmation(false)
                            },
                            colors =
                                    ButtonDefaults.buttonColors(
                                            backgroundColor = VetNutriColors.Error,
                                            contentColor = Color.White
                                    )
                    ) { Text(General.CONFIRM.translate()) }
                },
                dismissButton = {
                    Button(
                            onClick = { onShowDeleteConfirmation(false) },
                            colors =
                                    ButtonDefaults.buttonColors(
                                            backgroundColor = VetNutriColors.Secondary,
                                            contentColor = VetNutriColors.OnSecondary
                                    )
                    ) { Text(General.CANCEL.translate()) }
                }
        )
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // Téléphone : la liste occupe tout l'écran, le détail la remplace une fois ouvert
        val isCompact = maxWidth < AppSizes.breakpointCompact
        val showDetailOnly = isCompact && showConsultationDetail && selectedConsultation != null
        if (showDetailOnly) RetourSysteme { onShowConsultationDetail(false) }

        val listePane: @Composable (Modifier) -> Unit = { paneModifier ->
            // Liste des consultations
            Column(
                    modifier = paneModifier.fillMaxHeight().padding(AppSizes.paddingMedium),
                    verticalArrangement = Arrangement.spacedBy(AppSizes.paddingMedium)
            ) {
                // FAB remplace le bouton d'ajout; laisser l'espace entête

                Divider(
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.12f),
                        thickness = AppSizes.dividerHeight
                )

                Text(
                        text = translate(Consultation.TITLE),
                        style = MaterialTheme.typography.h6,
                        color = VetNutriColors.Primary
                )

                animal?.let { animalDetails ->
                    if (animalDetails.consultations.isEmpty()) {
                        Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center
                        ) {
                            Text(
                                    text = translate(Consultation.NONE),
                                    style = MaterialTheme.typography.body1,
                                    color = Color.Gray
                            )
                        }
                    } else {
                // Ce qui manque à chaque consultation pour calculer les besoins
                val references by viewModel.availableReferences.collectAsState()
                LaunchedEffect(Unit) { viewModel.chargerReferencesDisponibles() }
                val manques = remember(sortedConsultations, references, animalDetails.typesTroupeau) {
                    val connues = references.takeIf { it.isNotEmpty() }?.map { it.uuid }?.toSet()
                    sortedConsultations.associate { c ->
                        c.uuid to c.manques(references, animalDetails.typesTroupeau?.let { groupesIncompletsTroupeau(it, c, connues) }).enTexte()
                    }
                }
                        // Déterminer si la suppression est autorisée (plus d'une consultation)
                        val canDeleteConsultation = animalDetails.consultations.size > 1

                        LazyColumn(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                verticalArrangement = Arrangement.spacedBy(AppSizes.cardSpacing)
                        ) {
                            items(sortedConsultations) { consultation ->
                                ConsultationCard(
                                        auteurs = auteurs[consultation.uuid]?.let { libelleAuteurs(it) },
                                        consultation = consultation,
                                        isSelected =
                                                selectedConsultation?.uuid == consultation.uuid,
                                        onEdit = {
                                            viewModel.editConsultationFullScreen(consultation)
                                        },
                                        onDelete = {
                                            onConsultationToDelete(consultation)
                                            onShowDeleteConfirmation(true)
                                        },
                                        onDuplicate = {
                                            viewModel.duplicateConsultation(consultation)
                                        },
                                        onSuivi = { viewModel.creerConsultationDeSuivi(consultation) },
                                        aCompleter = if (lectureSeuleFiche) emptyList() else manques[consultation.uuid].orEmpty(),
                                        isDeleteEnabled = canDeleteConsultation,
                                        lectureSeule = lectureSeuleFiche,
                                        onClick = {
                                            viewModel.selectConsultation(consultation)
                                            onShowConsultationDetail(true)
                                        }
                                )
                            }
                        }
                    }
                }
            }
        }

        val detailPane: @Composable (Modifier) -> Unit = { paneModifier ->
            // Détail de la consultation
            if (showConsultationDetail) {
                Box(modifier = paneModifier.fillMaxHeight()) {
                    selectedConsultation?.let { consultation ->
                        val availableReferences by viewModel.availableReferences.collectAsState()

                        // Charger les références au démarrage
                        LaunchedEffect(Unit) { viewModel.chargerReferencesDisponibles() }

                        // Troupeau : état du troupeau par groupe à la place du poids et de la
                        // NEC d'un individu
                        val typesTroupeau = animal?.typesTroupeau
                        if (typesTroupeau != null && consultation.uuid.isNotEmpty()) {
                            DetailConsultationTroupeau(
                                    consultation = consultation,
                                    types = typesTroupeau,
                                    references = availableReferences,
                                    onEdit = { viewModel.editConsultationFullScreen(consultation) },
                                    onDismiss = { onShowConsultationDetail(false) }
                            )
                        } else
                        AppConsultationDetailView(
                                consultation = consultation,
                                availableReferences = availableReferences,
                                onDismiss = {
                                    if (isEditingConsultation) {
                                        // Abandonne un éventuel brouillon et garde une
                                        // consultation sélectionnée
                                        viewModel.cancelConsultationEditing()
                                    }
                                    onShowConsultationDetail(false)
                                },
                                onSave = { updatedConsultation ->
                                    if (isEditingConsultation && consultation.uuid.isEmpty()) {
                                        // Nouvelle consultation
                                        viewModel.addConsultation(updatedConsultation)
                                    } else {
                                        // Mise à jour d'une consultation existante
                                        viewModel.updateConsultation(updatedConsultation)
                                    }
                                    viewModel.stopEditingConsultation()
                                    onShowConsultationDetail(false)
                                },
                                viewModel = viewModel
                        )
                    }
                }
            } else {
                // Message indiquant de sélectionner une consultation
                CenteredMessage(
                        message = translate(Consultation.SELECT_DETAIL_HINT),
                        modifier = paneModifier.fillMaxHeight()
                )
            }
        }

        Scaffold(
                floatingActionButton = {
                    if (!showDetailOnly && !lectureSeuleFiche) {
                        FloatingActionButton(
                                onClick = { viewModel.createNewConsultationFullScreen() },
                                backgroundColor = VetNutriColors.Primary
                        ) {
                            Icon(
                                    imageVector = AppIcons.Add,
                                    contentDescription = translate(Consultation.ADD),
                                    tint = VetNutriColors.OnPrimary
                            )
                        }
                    }
                }
        ) { paddingValues ->
            val contentModifier = Modifier.fillMaxSize().padding(paddingValues)
            when {
                showDetailOnly -> Box(contentModifier) { detailPane(Modifier.fillMaxWidth()) }
                isCompact -> Box(contentModifier) { listePane(Modifier.fillMaxWidth()) }
                else -> Row(modifier = contentModifier) {
                    listePane(Modifier.weight(0.4f))

                    // Séparateur vertical
                    Divider(
                            modifier = Modifier.fillMaxHeight().width(AppSizes.dividerWidth),
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.12f)
                    )

                    detailPane(Modifier.weight(0.6f))
                }
            }
        }
    }
}

/** « Créée par A le … · modifiée par B le … » ; la modification n'est dite que si elle diffère. */
private fun libelleAuteurs(a: fr.vetbrain.vetnutri_mp.Compte.AuteursConsultation): String? {
    fun nom(p: fr.vetbrain.vetnutri_mp.Compte.AuteurLigne?): String? =
            p?.let { it.displayName?.takeIf { n -> n.isNotBlank() } ?: translate("consultation.auteur.inconnu") }
    val creation = nom(a.createdBy)?.let {
        translate("consultation.auteur.creee", it, fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible(a.createdAt))
    }
    val modification = nom(a.updatedBy)?.takeIf { a.updatedAt != a.createdAt }?.let {
        translate("consultation.auteur.modifiee", it, fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible(a.updatedAt))
    }
    return listOfNotNull(creation, modification).joinToString(" · ").ifEmpty { null }
}
