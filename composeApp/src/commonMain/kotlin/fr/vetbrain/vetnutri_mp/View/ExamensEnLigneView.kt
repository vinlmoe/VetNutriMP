package fr.vetbrain.vetnutri_mp.View

import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Examens.groupesAEnvoyer
import fr.vetbrain.vetnutri_mp.Examens.GroupeEtudiants
import androidx.compose.ui.semantics.Role
import androidx.compose.material.Checkbox
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Components.AdaptiveTabRow
import fr.vetbrain.vetnutri_mp.Components.DropdownField
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Examens.DatesExamens
import fr.vetbrain.vetnutri_mp.Examens.EtatExamen
import fr.vetbrain.vetnutri_mp.Examens.ExamenEnLigne
import fr.vetbrain.vetnutri_mp.Examens.ExamenEtudiant
import fr.vetbrain.vetnutri_mp.Examens.NotePubliee
import fr.vetbrain.vetnutri_mp.Examens.SaisieExamen
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.ViewModel.EcranExamens
import fr.vetbrain.vetnutri_mp.ViewModel.ExamensEnLigneViewModel

private val VertExamen = Color(0xFF2E7D32)
private val AmbreExamen = Color(0xFFB26A00)
private val RougeExamen = Color(0xFFC62828)

@Composable
private fun discretExamen(): Color = MaterialTheme.colors.onSurface.copy(alpha = 0.62f)

private fun note(v: Double): String {
    val arrondi = kotlin.math.round(v * 100.0) / 100.0
    return if (arrondi == kotlin.math.floor(arrondi)) arrondi.toLong().toString() else arrondi.toString()
}

/**
 * Notation d'examen en ligne : onglet Étudiant (écoles, examens ouverts, remise, note publiée) et
 * onglet Enseignant (examens d'une école, copies remises, notes, clé d'inscription des étudiants).
 * Sans compte connecté, l'écran explique où se connecter.
 */
@Composable
fun ExamensEnLigneView(
        viewModel: ExamensEnLigneViewModel,
        onNavigateBack: () -> Unit,
        /** Ouvre la notation sur l'examen (identifiants d'examen et d'exercice). */
        onOuvrirNotation: (String, String) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        TopBarSimple(title = translate("examens.titre"), onNavigateBack = onNavigateBack) { ActionsExamens(viewModel) }
        ContenuExamens(viewModel, onOuvrirNotation)
    }
}

/** Indicateur de chargement et « Actualiser » des examens, pour une barre du haut. */
@Composable
fun ActionsExamens(viewModel: ExamensEnLigneViewModel) {
    val ecran by viewModel.ecran.collectAsState()
    if (ecran.chargement) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = VetNutriColors.Primary)
    IconButton(onClick = { viewModel.charger() }) {
        Icon(Icons.Default.Refresh, contentDescription = translate("examens.actualiser"), tint = VetNutriColors.Primary)
    }
}

/** Examens en ligne sans barre du haut : onglets Étudiant / Enseignant (section Organisation). */
@Composable
fun ContenuExamens(viewModel: ExamensEnLigneViewModel, onOuvrirNotation: (String, String) -> Unit) {
    val ecran by viewModel.ecran.collectAsState()
    var onglet by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { viewModel.charger() }
    // Un enseignant arrive sur son onglet
    LaunchedEffect(ecran.ecolesEnseignantes.isNotEmpty(), ecran.ecoles.isEmpty()) {
        if (ecran.ecolesEnseignantes.isNotEmpty() && ecran.ecoles.isEmpty()) onglet = 1
    }

    Column(Modifier.fillMaxSize()) {
        if (ecran.disponible == false) {
            Text(translate("examens.indisponible"), modifier = Modifier.padding(AppSizes.paddingMedium), color = discretExamen())
            return@Column
        }
        AdaptiveTabRow(selectedTabIndex = onglet, tabCount = 2) {
            Tab(selected = onglet == 0, onClick = { onglet = 0 }, text = { Text(translate("examens.onglet.etudiant")) })
            Tab(selected = onglet == 1, onClick = { onglet = 1 }, text = { Text(translate("examens.onglet.enseignant")) })
        }
        Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(AppSizes.paddingMedium),
                verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MessagesExamens(ecran) { viewModel.effacerMessage() }
            if (onglet == 0) OngletEtudiant(viewModel, ecran) else OngletEnseignant(viewModel, ecran, onOuvrirNotation)
        }
    }
}

@Composable
private fun MessagesExamens(ecran: EcranExamens, onFermer: () -> Unit) {
    val texte = ecran.erreur ?: ecran.message ?: return
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, if (ecran.erreur != null) RougeExamen else VertExamen)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(texte, color = if (ecran.erreur != null) RougeExamen else VertExamen, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onFermer) { Text(translate("examens.fermer"), fontSize = 12.sp) }
        }
    }
}

@Composable
private fun CarteExamens(titre: String, aide: String? = null, contenu: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary.copy(alpha = 0.25f))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(titre, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = VetNutriColors.PrimaryVariant)
            if (aide != null) Text(aide, fontSize = 12.sp, color = discretExamen())
            contenu()
        }
    }
}

// --- Étudiant -------------------------------------------------------------------------------

@Composable
private fun OngletEtudiant(viewModel: ExamensEnLigneViewModel, ecran: EcranExamens) {
    var cle by remember { mutableStateOf("") }
    CarteExamens(translate("examens.mesEcoles"), aide = translate("examens.mesEcolesAide")) {
        if (ecran.ecoles.isEmpty()) Text(translate("examens.aucuneEcole"), fontSize = 13.sp, color = AmbreExamen)
        ecran.ecoles.forEach { ecole ->
            var numero by remember(ecole.workspaceId, ecole.studentNumber) { mutableStateOf(ecole.studentNumber.orEmpty()) }
            var aQuitter by remember(ecole.workspaceId) { mutableStateOf(false) }
            if (aQuitter) ConfirmDialog(
                    title = translate("examens.quitterEcole"),
                    message = translate("examens.quitterEcole.confirmer", ecole.name),
                    confirmText = translate("examens.quitterEcole"),
                    onConfirm = { aQuitter = false; viewModel.quitterEcole(ecole.workspaceId) },
                    onDismiss = { aQuitter = false },
                    isDestructive = true
            )
            Column(Modifier.fillMaxWidth()) {
                Text(ecole.name, fontWeight = FontWeight.Medium)
                ecole.closingAt?.let { Text(translate("examens.ecoleFerme", dateHeureIsoLisible(it)), fontSize = 12.sp, color = RougeExamen) }
                FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 4.dp) {
                    OutlinedTextField(value = numero, onValueChange = { numero = it }, singleLine = true,
                            label = { Text(translate("examens.numeroEtudiant")) }, modifier = Modifier.width(220.dp))
                    TextButton(onClick = { viewModel.definirNumero(ecole.workspaceId, numero) }) { Text(translate("examens.enregistrer")) }
                    TextButton(onClick = { aQuitter = true }) { Text(translate("examens.quitterEcole"), color = RougeExamen) }
                }
            }
        }
        FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 4.dp) {
            OutlinedTextField(value = cle, onValueChange = { cle = it }, singleLine = true,
                    label = { Text(translate("examens.cleEcole")) }, modifier = Modifier.width(320.dp))
            Button(onClick = { viewModel.rejoindreEcole(cle); cle = "" }, enabled = cle.isNotBlank() && !ecran.chargement,
                    colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)) {
                Text(translate("examens.rejoindre"))
            }
        }
    }
    CarteExamens(translate("examens.mesExamens"), aide = translate("examens.mesExamensAide")) {
        if (ecran.examensEtudiant.isEmpty()) Text(translate("examens.aucunExamen"), fontSize = 13.sp, color = discretExamen())
        ecran.examensEtudiant.forEach { ExamenVuEtudiant(it) }
    }
}

@Composable
private fun EtatExamenPuce(status: String, open: Boolean, opensAt: String) {
    val (texte, couleur) = when {
        open -> translate("examens.etat.ouvert") to VertExamen
        status == EtatExamen.PUBLIE && !open && opensAt > kotlin.time.Clock.System.now().toString() -> translate("examens.etat.aVenir") to AmbreExamen
        status == EtatExamen.BROUILLON -> translate("examens.etat.brouillon") to discretExamen()
        else -> translate("examens.etat.clos") to RougeExamen
    }
    Text(texte, color = couleur, fontSize = 12.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun ExamenVuEtudiant(examen: ExamenEtudiant) {
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary.copy(alpha = 0.15f))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(examen.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                EtatExamenPuce(examen.status, examen.open, examen.opensAt)
            }
            Text(translate("examens.ecoleEtCodes", examen.schoolName, examen.examCode, examen.exerciseCode), fontSize = 12.sp, color = discretExamen())
            Text(translate("examens.periode", dateHeureIsoLisible(examen.opensAt), dateHeureIsoLisible(examen.closesAt)), fontSize = 12.sp)
            if (examen.instructions.isNotBlank()) Text(examen.instructions, fontSize = 13.sp)
            val remise = examen.submission
            Text(
                    if (remise == null) translate("examens.pasDeCopie")
                    else translate("examens.copieRendueLe", dateHeureIsoLisible(remise.submittedAt), remise.attempt.toString(), remise.animalName),
                    fontSize = 12.sp, color = if (remise == null) AmbreExamen else VertExamen
            )
            examen.result?.let { NoteVue(it) }
            if (examen.result == null && examen.submission != null && !examen.gradesPublished) {
                Text(translate("examens.notePasPubliee"), fontSize = 12.sp, color = discretExamen())
            }
        }
    }
}

@Composable
private fun NoteVue(r: NotePubliee) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(translate("examens.note", note(r.score), note(r.maxScore)), fontWeight = FontWeight.Bold, color = VetNutriColors.PrimaryVariant)
        r.detail.forEach { d ->
            Text("• ${d.label} : ${note(d.points)} / ${note(d.maxPoints)}", fontSize = 12.sp, color = if (d.ok) VertExamen else discretExamen())
        }
        r.comment?.let { Text(it, fontSize = 12.sp) }
        if (r.outdated) Text(translate("examens.noteAncienneRemise", r.gradedAttempt.toString()), fontSize = 12.sp, color = AmbreExamen)
    }
}

// --- Enseignant -----------------------------------------------------------------------------

@Composable
private fun OngletEnseignant(viewModel: ExamensEnLigneViewModel, ecran: EcranExamens, onOuvrirNotation: (String, String) -> Unit) {
    var nouvelleEcole by remember { mutableStateOf("") }
    CarteExamens(translate("examens.ecole"), aide = translate("examens.ecoleAide")) {
        val ecoles = ecran.ecolesEnseignantes
        if (ecoles.isNotEmpty()) {
            DropdownField(
                    label = translate("examens.ecole"),
                    selectedValue = ecoles.firstOrNull { it.id == ecran.ecoleId },
                    options = ecoles,
                    onValueChange = { viewModel.choisirEcole(it.id) },
                    valueToString = { it.name },
                    modifier = Modifier.fillMaxWidth()
            )
        } else Text(translate("examens.aucuneEcoleEnseignant"), fontSize = 13.sp, color = discretExamen())
        FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 4.dp) {
            OutlinedTextField(value = nouvelleEcole, onValueChange = { nouvelleEcole = it }, singleLine = true,
                    label = { Text(translate("examens.nomNouvelleEcole")) }, modifier = Modifier.width(280.dp))
            OutlinedButton(onClick = { viewModel.creerEcole(nouvelleEcole); nouvelleEcole = "" }, enabled = nouvelleEcole.isNotBlank() && !ecran.chargement) {
                Text(translate("examens.creerEcole"))
            }
        }
    }
    if (ecran.ecoleId == null || ecran.ecolesEnseignantes.none { it.id == ecran.ecoleId }) return

    CarteExamens(translate("examens.etudiants", ecran.etudiants.size.toString()), aide = translate("examens.etudiantsAide")) {
        Button(onClick = { viewModel.creerCleEtudiants(30, 500) }, enabled = !ecran.chargement,
                colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)) {
            Text(translate("examens.creerCle"))
        }
        ecran.cleEtudiants?.let { cle ->
            Text(translate("examens.cleCreee"), fontSize = 12.sp, color = AmbreExamen)
            SelectionContainer { Text(cle, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
        }
        ecran.etudiants.forEach { e ->
            Text("${e.displayName} · ${e.studentNumber ?: "—"} · ${e.email}", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    var edition by remember(ecran.ecoleId) { mutableStateOf<ExamenEnLigne?>(null) }
    var creation by remember(ecran.ecoleId) { mutableStateOf(false) }
    CarteExamens(translate("examens.examensEcole"), aide = translate("examens.examensEcoleAide")) {
        if (!creation && edition == null) {
            Button(onClick = { creation = true }, colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)) {
                Text(translate("examens.nouvelExamen"))
            }
        }
        if (creation || edition != null) {
            FormulaireExamen(edition, ecran.groupes, onAnnuler = { creation = false; edition = null }) { saisie ->
                viewModel.enregistrerExamen(edition?.id, saisie)
                creation = false
                edition = null
            }
        }
        if (ecran.examens.isEmpty()) Text(translate("examens.aucunExamenEcole"), fontSize = 13.sp, color = discretExamen())
        ecran.examens.forEach { examen ->
            ExamenVuEnseignant(viewModel, ecran, examen, onModifier = { edition = examen; creation = false }, onOuvrirNotation = onOuvrirNotation)
        }
    }
}

@Composable
private fun ExamenVuEnseignant(
        viewModel: ExamensEnLigneViewModel,
        ecran: EcranExamens,
        examen: ExamenEnLigne,
        onModifier: () -> Unit,
        onOuvrirNotation: (String, String) -> Unit
) {
    var confirmerSuppression by remember(examen.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary.copy(alpha = 0.15f))) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(examen.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                EtatExamenPuce(examen.status, examen.open, examen.opensAt)
            }
            Text(translate("examens.codes", examen.examCode, examen.exerciseCode), fontSize = 12.sp, color = discretExamen())
            Text(translate("examens.periode", dateHeureIsoLisible(examen.opensAt), dateHeureIsoLisible(examen.closesAt)), fontSize = 12.sp)
            if (examen.groupRestricted) {
                val noms = ecran.groupes.filter { it.id in examen.groupIds }.joinToString(", ") { it.name }
                Text(if (noms.isEmpty()) translate("examens.groupes.disparus") else translate("examens.groupes.reserve", noms), fontSize = 12.sp,
                        color = if (noms.isEmpty()) RougeExamen else MaterialTheme.colors.onSurface)
            }
            Text(translate("examens.bilan", examen.submissions.toString(), examen.results.toString()) + " · " +
                    translate(if (examen.gradesPublished) "examens.notesVisibles" else "examens.notesMasquees"), fontSize = 12.sp)
            FlowRow(mainAxisSpacing = 4.dp, crossAxisSpacing = 2.dp) {
                TextButton(onClick = onModifier) { Text(translate("examens.modifier"), fontSize = 12.sp) }
                when (examen.status) {
                    EtatExamen.BROUILLON -> TextButton(onClick = { viewModel.changerEtat(examen, EtatExamen.PUBLIE) }) { Text(translate("examens.publier"), fontSize = 12.sp) }
                    EtatExamen.PUBLIE -> TextButton(onClick = { viewModel.changerEtat(examen, EtatExamen.CLOS) }) { Text(translate("examens.clore"), fontSize = 12.sp) }
                    else -> TextButton(onClick = { viewModel.changerEtat(examen, EtatExamen.PUBLIE) }) { Text(translate("examens.rouvrir"), fontSize = 12.sp) }
                }
                TextButton(onClick = { viewModel.basculerCopies(examen.id) }) {
                    Text(translate(if (ecran.examenOuvert == examen.id) "examens.masquerCopies" else "examens.voirCopies"), fontSize = 12.sp)
                }
                if (examen.submissions > 0) {
                    TextButton(onClick = { viewModel.telechargerCopies(examen) }, enabled = !ecran.chargement) { Text(translate("examens.archive"), fontSize = 12.sp) }
                }
                TextButton(onClick = { onOuvrirNotation(examen.examCode, examen.exerciseCode) }) { Text(translate("examens.ouvrirNotation"), fontSize = 12.sp) }
                // Publication après la clôture seulement (refusée par le serveur avant)
                if (examen.gradesPublished) TextButton(onClick = { viewModel.publierNotes(examen, false) }) { Text(translate("examens.depublierNotes"), fontSize = 12.sp) }
                else if (examen.results > 0 && !examen.open) TextButton(onClick = { viewModel.publierNotes(examen, true) }) { Text(translate("examens.publierNotes"), fontSize = 12.sp) }
                if (examen.submissions == 0) TextButton(onClick = { confirmerSuppression = true }) { Text(translate("examens.supprimer"), fontSize = 12.sp, color = RougeExamen) }
            }
            if (ecran.examenOuvert == examen.id) {
                if (ecran.copies.isEmpty()) Text(translate("examens.aucuneCopie"), fontSize = 12.sp, color = discretExamen())
                ecran.copies.forEach { c ->
                    Text(
                            "${c.displayName ?: "—"} · ${c.studentNumber ?: "—"} · ${c.animalName} · " +
                                    translate("examens.remiseN", c.attempt.toString(), dateHeureIsoLisible(c.submittedAt)) +
                                    (c.result?.let { " · " + translate("examens.note", note(it.score), note(it.maxScore)) } ?: ""),
                            fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
    if (confirmerSuppression) {
        AlertDialog(
                onDismissRequest = { confirmerSuppression = false },
                title = { Text(translate("examens.supprimer")) },
                text = { Text(translate("examens.confirmerSuppression", examen.title)) },
                confirmButton = { TextButton(onClick = { confirmerSuppression = false; viewModel.supprimerExamen(examen) }) { Text(translate("examens.supprimer"), color = RougeExamen) } },
                dismissButton = { TextButton(onClick = { confirmerSuppression = false }) { Text(translate("examens.annuler")) } }
        )
    }
}

@Composable
private fun LigneCase(libelle: String, cochee: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.toggleable(cochee, role = Role.Checkbox, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(cochee, onCheckedChange = null, modifier = Modifier.padding(8.dp))
        Text(libelle, fontSize = 13.sp)
    }
}

@Composable
private fun FormulaireExamen(existant: ExamenEnLigne?, groupes: List<GroupeEtudiants>, onAnnuler: () -> Unit, onValider: (SaisieExamen) -> Unit) {
    var examCode by remember(existant) { mutableStateOf(existant?.examCode.orEmpty()) }
    var exerciseCode by remember(existant) { mutableStateOf(existant?.exerciseCode.orEmpty()) }
    var titre by remember(existant) { mutableStateOf(existant?.title.orEmpty()) }
    var consignes by remember(existant) { mutableStateOf(existant?.instructions.orEmpty()) }
    var ouverture by remember(existant) { mutableStateOf(existant?.let { DatesExamens.versLocal(it.opensAt) }.orEmpty()) }
    var cloture by remember(existant) { mutableStateOf(existant?.let { DatesExamens.versLocal(it.closesAt) }.orEmpty()) }
    var etat by remember(existant) { mutableStateOf(existant?.status ?: EtatExamen.BROUILLON) }
    var reserve by remember(existant) { mutableStateOf(existant?.groupRestricted ?: false) }
    var choisis by remember(existant) { mutableStateOf(existant?.groupIds.orEmpty().toSet()) }
    val isoOuverture = DatesExamens.versIso(ouverture)
    val isoCloture = DatesExamens.versIso(cloture)
    val valide = examCode.isNotBlank() && exerciseCode.isNotBlank() && titre.isNotBlank() && isoOuverture != null && isoCloture != null && isoCloture > isoOuverture &&
            (!reserve || choisis.isNotEmpty())

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(translate(if (existant == null) "examens.nouvelExamen" else "examens.modifierExamen"), fontWeight = FontWeight.Bold)
        OutlinedTextField(value = titre, onValueChange = { titre = it }, singleLine = true, label = { Text(translate("examens.champ.titre")) }, modifier = Modifier.fillMaxWidth())
        FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 4.dp) {
            OutlinedTextField(value = examCode, onValueChange = { examCode = it }, singleLine = true, label = { Text(translate("examens.champ.examCode")) }, modifier = Modifier.width(220.dp))
            OutlinedTextField(value = exerciseCode, onValueChange = { exerciseCode = it }, singleLine = true, label = { Text(translate("examens.champ.exerciseCode")) }, modifier = Modifier.width(220.dp))
        }
        OutlinedTextField(value = consignes, onValueChange = { consignes = it }, label = { Text(translate("examens.champ.consignes")) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp))
        FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 4.dp) {
            OutlinedTextField(value = ouverture, onValueChange = { ouverture = it }, singleLine = true, isError = ouverture.isNotBlank() && isoOuverture == null,
                    label = { Text(translate("examens.champ.ouverture")) }, placeholder = { Text("2026-12-14 08:00") }, modifier = Modifier.width(280.dp))
            OutlinedTextField(value = cloture, onValueChange = { cloture = it }, singleLine = true, isError = cloture.isNotBlank() && isoCloture == null,
                    label = { Text(translate("examens.champ.cloture")) }, placeholder = { Text("2026-12-14 12:00") }, modifier = Modifier.width(280.dp))
        }
        DropdownField(
                label = translate("examens.champ.etat"),
                selectedValue = etat,
                options = EtatExamen.TOUS,
                onValueChange = { etat = it },
                valueToString = { translate("examens.etat.$it") },
                modifier = Modifier.width(240.dp)
        )
        if (groupes.isNotEmpty() || reserve) {
            LigneCase(translate("examens.groupes.reserver"), reserve) { reserve = it }
            if (reserve) {
                FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 0.dp) {
                    groupes.forEach { g -> LigneCase("${g.name} (${g.students})", g.id in choisis) { choisis = if (it) choisis + g.id else choisis - g.id } }
                }
                if (choisis.isEmpty()) Text(translate("examens.groupes.choisir"), fontSize = 12.sp, color = AmbreExamen)
            }
        }
        Text(translate("examens.formulaireAide"), fontSize = 11.sp, color = discretExamen())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                    onClick = {
                        onValider(SaisieExamen(examCode.trim(), exerciseCode.trim(), titre.trim(), consignes.trim(),
                                isoOuverture ?: return@Button, isoCloture ?: return@Button, etat, existant?.rowVersion,
                                groupesAEnvoyer(existant, reserve, choisis)))
                    },
                    enabled = valide,
                    colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
            ) { Text(translate("examens.enregistrer")) }
            OutlinedButton(onClick = onAnnuler) { Text(translate("examens.annuler")) }
        }
    }
}

// --- Rendre ma copie (fiche animal) -------------------------------------------------------------

/**
 * « Rendre ma copie » : choix de l'examen ouvert (écoles de l'étudiant), de la consultation et du
 * numéro d'étudiant ; la copie figée (animal, consultation, rations) part dans l'examen.
 */
@Composable
fun DialogueRendreCopie(
        viewModel: ExamensEnLigneViewModel,
        animal: AnimalEv,
        consultationInitiale: String?,
        exporterAnimal: suspend () -> String,
        onDismiss: () -> Unit
) {
    val ecran by viewModel.ecran.collectAsState()
    LaunchedEffect(Unit) { viewModel.chargerEtudiant() }
    val ouverts = ecran.examensOuverts
    var examenId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ouverts) { if (examenId == null || ouverts.none { it.id == examenId }) examenId = ouverts.firstOrNull()?.id }
    val examen = ouverts.firstOrNull { it.id == examenId }
    val consultations = remember(animal) { animal.consultations.sortedByDescending { it.date?.toString().orEmpty() } }
    var consultationId by remember { mutableStateOf(consultationInitiale ?: consultations.firstOrNull()?.uuid) }
    var numero by remember(examen?.schoolId) {
        mutableStateOf(ecran.ecoles.firstOrNull { it.workspaceId == examen?.schoolId }?.studentNumber.orEmpty())
    }
    var confirmer by remember { mutableStateOf(false) }

    AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(translate("examens.rendreCopie")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        ecran.disponible == false -> Text(translate("examens.indisponible"))
                        ecran.chargement && ouverts.isEmpty() -> CircularProgressIndicator(color = VetNutriColors.Primary)
                        ouverts.isEmpty() -> Text(translate("examens.aucunExamenOuvert"), color = AmbreExamen)
                        else -> {
                            DropdownField(
                                    label = translate("examens.examen"),
                                    selectedValue = examen,
                                    options = ouverts,
                                    onValueChange = { examenId = it.id },
                                    valueToString = { "${it.title} (${it.schoolName})" },
                                    modifier = Modifier.fillMaxWidth()
                            )
                            examen?.let {
                                Text(translate("examens.cloture", dateHeureIsoLisible(it.closesAt)), fontSize = 12.sp, color = discretExamen())
                                if (it.instructions.isNotBlank()) Text(it.instructions, fontSize = 12.sp)
                                it.submission?.let { r ->
                                    Text(translate("examens.remplaceraCopie", r.attempt.toString(), dateHeureIsoLisible(r.submittedAt)), fontSize = 12.sp, color = AmbreExamen)
                                }
                            }
                            DropdownField(
                                    label = translate("examens.consultation"),
                                    selectedValue = consultations.firstOrNull { it.uuid == consultationId },
                                    options = consultations,
                                    onValueChange = { consultationId = it.uuid },
                                    valueToString = { c -> listOfNotNull(c.date?.toString(), c.objectConsult.takeIf { o -> o.isNotBlank() }).joinToString(" · ").ifBlank { c.uuid.take(8) } },
                                    modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(value = numero, onValueChange = { numero = it }, singleLine = true,
                                    label = { Text(translate("examens.numeroEtudiant")) }, modifier = Modifier.fillMaxWidth())
                            Text(translate("examens.copieFigee"), fontSize = 11.sp, color = discretExamen())
                        }
                    }
                    ecran.remiseFaite?.takeIf { it.id == examenId }?.let {
                        Text(translate("examens.copieRendue", it.title, (it.submission?.attempt ?: 1).toString()), color = VertExamen, fontSize = 13.sp)
                    }
                    ecran.erreur?.let { Text(it, color = RougeExamen, fontSize = 13.sp) }
                }
            },
            confirmButton = {
                Button(
                        onClick = { if (examen?.submission != null && !confirmer) confirmer = true else {
                            confirmer = false
                            viewModel.rendreCopie(examen?.id ?: return@Button, consultationId, numero, exporterAnimal)
                        } },
                        enabled = examen != null && consultationId != null && !ecran.chargement,
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
                ) { Text(translate(if (confirmer) "examens.confirmerRemplacement" else "examens.rendre")) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(translate("examens.fermer")) } }
    )
}
