package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Components.UserErrorDialog
import fr.vetbrain.vetnutri_mp.Data.AlimentEv
import fr.vetbrain.vetnutri_mp.Data.AnimalEv
import fr.vetbrain.vetnutri_mp.Data.ConsultationEv
import fr.vetbrain.vetnutri_mp.EnLigne.ConteneurWeb
import fr.vetbrain.vetnutri_mp.EnLigne.ValeurNutritionnelle
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Theme.VetNutriTheme
import fr.vetbrain.vetnutri_mp.Utils.enTexte
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.ViewModel.AnimalListViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.BrouillonConsultation
import fr.vetbrain.vetnutri_mp.ViewModel.BrouillonPesee
import fr.vetbrain.vetnutri_mp.ViewModel.CreateAnimalViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EtatSessionWeb
import fr.vetbrain.vetnutri_mp.ViewModel.FicheAnimalWebViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FoodListViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.SessionWebViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel

/** Écrans de la version web dans un espace ouvert. */
private sealed class EcranWeb {
    data object Animaux : EcranWeb()
    data object Creation : EcranWeb()
    data class Modification(val animal: AnimalEv) : EcranWeb()
    data class Fiche(val id: String) : EcranWeb()
    data object Aliments : EcranWeb()
}

/**
 * Racine de la version web (pendant d'`App` des applications installées) : connexion, choix de
 * l'espace, puis animaux (liste, création, modification, fiche) et base partagée en lecture.
 * Les écrans de liste et de saisie d'un animal et la liste des aliments sont ceux des
 * applications ; seule la fiche de l'animal est propre au web (identité, consultations simples,
 * pesées).
 */
@Composable
fun AppWeb(conteneur: ConteneurWeb) {
    VetNutriTheme {
        val session = rememberViewModel { SessionWebViewModel(conteneur.api, conteneur.magasin) }
        LaunchedEffect(session) { session.demarrer() }
        val etat by session.etat.collectAsState()
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
            when (val e = etat) {
                EtatSessionWeb.Demarrage -> AttenteWeb(translate("web.chargement"))
                is EtatSessionWeb.Connexion -> ConnexionWebView(e, session::connecter)
                is EtatSessionWeb.ChoixEspace -> ChoixEspaceWebView(e, session::choisirEspace, session::deconnecter)
                is EtatSessionWeb.EspaceOuvert -> EspaceWebView(conteneur, e, session)
            }
        }
        UserErrorDialog()
    }
}

@Composable
private fun AttenteWeb(texte: String) {
    Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(color = VetNutriColors.Primary)
        Spacer(Modifier.height(AppSizes.paddingMedium))
        Text(texte)
    }
}

@Composable
private fun CarteCentreeWeb(contenu: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(AppSizes.paddingMedium), contentAlignment = Alignment.Center) {
        Card(modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(), elevation = 4.dp) {
            Column(
                    modifier = Modifier.padding(AppSizes.paddingLarge).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
            ) { contenu() }
        }
    }
}

@Composable
private fun ConnexionWebView(etat: EtatSessionWeb.Connexion, onConnecter: (String, String, String) -> Unit) {
    var email by remember { mutableStateOf("") }
    var motDePasse by remember { mutableStateOf("") }
    var code by remember(etat.totpDemande) { mutableStateOf("") }
    CarteCentreeWeb {
        Text("VetNutri", style = MaterialTheme.typography.h5, color = VetNutriColors.Primary)
        Text(translate("web.connexion.titre"), style = MaterialTheme.typography.subtitle1)
        Text(translate("web.connexion.intro"), style = MaterialTheme.typography.caption)
        OutlinedTextField(
                value = email, onValueChange = { email = it }, singleLine = true,
                label = { Text(translate("sync.connexion.email")) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                enabled = !etat.totpDemande, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
                value = motDePasse, onValueChange = { motDePasse = it }, singleLine = true,
                label = { Text(translate("web.connexion.motDePasse")) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                enabled = !etat.totpDemande, modifier = Modifier.fillMaxWidth()
        )
        if (etat.totpDemande) {
            Text(translate("web.connexion.totpIntro"), style = MaterialTheme.typography.body2)
            OutlinedTextField(
                    value = code, onValueChange = { code = it }, singleLine = true,
                    label = { Text(translate("web.connexion.totp")) },
                    modifier = Modifier.fillMaxWidth()
            )
        }
        etat.erreur?.let { Text(it, color = MaterialTheme.colors.error) }
        Button(
                onClick = { onConnecter(email, motDePasse, code) },
                enabled = !etat.enCours,
                modifier = Modifier.fillMaxWidth()
        ) { Text(if (etat.enCours) translate("web.connexion.enCours") else translate("web.connexion.seConnecter")) }
    }
}

@Composable
private fun ChoixEspaceWebView(
        etat: EtatSessionWeb.ChoixEspace,
        onChoisir: (EspaceApi) -> Unit,
        onDeconnecter: () -> Unit
) {
    CarteCentreeWeb {
        Text(translate("web.espace.choisir"), style = MaterialTheme.typography.h6)
        Text(etat.profil.user.displayName ?: etat.profil.user.email, style = MaterialTheme.typography.caption)
        if (etat.profil.workspaces.isEmpty()) Text(translate("web.espace.aucun"))
        etat.profil.workspaces.forEach { espace ->
            Card(
                    modifier = Modifier.fillMaxWidth().clickable(enabled = !etat.enCours) { onChoisir(espace) },
                    elevation = 1.dp
            ) {
                Column(Modifier.padding(AppSizes.paddingMedium)) {
                    Text(espace.name, style = MaterialTheme.typography.subtitle1)
                    Text(libelleEspace(espace), style = MaterialTheme.typography.caption)
                }
            }
        }
        if (etat.enCours) AttenteLigneWeb(translate("web.espace.lecture"))
        etat.erreur?.let { Text(it, color = MaterialTheme.colors.error) }
        TextButton(onClick = onDeconnecter) { Text(translate("sync.connexion.deconnecter")) }
    }
}

@Composable
private fun AttenteLigneWeb(texte: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = VetNutriColors.Primary)
        Text(texte)
    }
}

private fun libelleEspace(espace: EspaceApi): String {
    val type = when (espace.type) {
        "personal" -> translate("web.espace.personnel")
        "cabinet" -> translate("web.espace.cabinet")
        "school", "ecole" -> translate("web.espace.ecole")
        else -> espace.type
    }
    return espace.role?.let { "$type · $it" } ?: type
}

@Composable
private fun EspaceWebView(conteneur: ConteneurWeb, etat: EtatSessionWeb.EspaceOuvert, session: SessionWebViewModel) {
    var ecran by remember(etat.espace.id) { mutableStateOf<EcranWeb>(EcranWeb.Animaux) }
    val listeVm = rememberViewModel(etat.espace.id) {
        AnimalListViewModel(conteneur.animaux, foodRepository = conteneur.aliments, consultationRepository = conteneur.consultations)
    }
    val saisieVm = rememberViewModel(etat.espace.id) { CreateAnimalViewModel(conteneur.animaux) }
    Column(Modifier.fillMaxSize()) {
        BandeauEspaceWeb(
                etat = etat,
                onActualiser = { session.actualiser { listeVm.loadAnimals() } },
                onChangerEspace = if (etat.profil.workspaces.size > 1) session::changerEspace else null,
                onDeconnecter = session::deconnecter
        )
        Divider()
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (val e = ecran) {
                EcranWeb.Animaux -> AnimalListView(
                        viewModel = listeVm,
                        onAddAnimal = {
                            saisieVm.resetAnimal()
                            ecran = EcranWeb.Creation
                        },
                        onSelectAnimal = { ecran = EcranWeb.Fiche(it.uuid) },
                        onEditAnimal = { ecran = EcranWeb.Modification(it) },
                        onShowFoodList = { ecran = EcranWeb.Aliments },
                        onShowCalculationTabs = null,
                        importRapide = false,
                        modifier = Modifier.fillMaxSize()
                )
                EcranWeb.Creation, is EcranWeb.Modification -> {
                    val modification = e as? EcranWeb.Modification
                    LaunchedEffect(e) { modification?.let { saisieVm.updateAnimal(it.animal) } }
                    Column(Modifier.fillMaxSize()) {
                        TopBarSimple(
                                title = if (modification != null) translate("animal.modifierTitre") else translate("animal.ajouterTitre"),
                                onNavigateBack = { ecran = modification?.let { EcranWeb.Fiche(it.animal.uuid) } ?: EcranWeb.Animaux }
                        )
                        CreateAnimalView(
                                viewModel = saisieVm,
                                onNavigateBack = { ecran = modification?.let { EcranWeb.Fiche(it.animal.uuid) } ?: EcranWeb.Animaux },
                                onAnimalCreated = { ecran = EcranWeb.Fiche(it.uuid) },
                                isEditing = modification != null,
                                modifier = Modifier.fillMaxWidth().weight(1f)
                        )
                    }
                }
                is EcranWeb.Fiche -> {
                    val ficheVm = rememberViewModel(e.id) {
                        FicheAnimalWebViewModel(conteneur.animaux, conteneur.consultations, changements = conteneur.magasin.version)
                    }
                    LaunchedEffect(ficheVm) { ficheVm.charger(e.id) }
                    FicheAnimalWebView(
                            viewModel = ficheVm,
                            onRetour = { ecran = EcranWeb.Animaux },
                            onModifier = { ecran = EcranWeb.Modification(it) }
                    )
                }
                EcranWeb.Aliments -> {
                    val alimentsVm = rememberViewModel(etat.espace.id) { FoodListViewModel(conteneur.aliments) }
                    var alimentOuvert by remember { mutableStateOf<String?>(null) }
                    FoodListView(
                            viewModel = alimentsVm,
                            onNavigateBack = { ecran = EcranWeb.Animaux },
                            onOpenSettings = {},
                            onEditFood = { alimentOuvert = it },
                            lectureSeule = true,
                            modifier = Modifier.fillMaxSize()
                    )
                    alimentOuvert?.let { uuid ->
                        DialogueAlimentWeb(
                                aliment = alimentsVm.allFoods.collectAsState().value.firstOrNull { it.uuid == uuid },
                                valeurs = { conteneur.aliments.valeursNutritionnelles(uuid) },
                                onFermer = { alimentOuvert = null }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BandeauEspaceWeb(
        etat: EtatSessionWeb.EspaceOuvert,
        onActualiser: () -> Unit,
        onChangerEspace: (() -> Unit)?,
        onDeconnecter: () -> Unit
) {
    Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = AppSizes.paddingMedium, vertical = AppSizes.paddingSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
    ) {
        Column(Modifier.weight(1f)) {
            Text("VetNutri · ${etat.espace.name}", style = MaterialTheme.typography.subtitle1, color = VetNutriColors.Primary)
            Text(etat.profil.user.displayName ?: etat.profil.user.email, style = MaterialTheme.typography.caption)
        }
        TextButton(onClick = onActualiser) { Text(translate("web.actualiser")) }
        onChangerEspace?.let { TextButton(onClick = it) { Text(translate("web.espace.changer")) } }
        TextButton(onClick = onDeconnecter) { Text(translate("sync.connexion.deconnecter")) }
    }
}

@Composable
private fun FicheAnimalWebView(
        viewModel: FicheAnimalWebViewModel,
        onRetour: () -> Unit,
        onModifier: (AnimalEv) -> Unit
) {
    val animal by viewModel.animal.collectAsState()
    val consultations by viewModel.consultations.collectAsState()
    val enCours by viewModel.enregistrement.collectAsState()
    val erreurSaisie by viewModel.erreurSaisie.collectAsState()
    var brouillon by remember { mutableStateOf<BrouillonConsultation?>(null) }
    var pesee by remember { mutableStateOf<BrouillonPesee?>(null) }
    var aSupprimer by remember { mutableStateOf<ConsultationEv?>(null) }
    var supprimerAnimal by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopBarSimple(title = animal?.nom?.ifBlank { null } ?: translate("web.fiche.titre"), onNavigateBack = onRetour)
        val a = animal
        if (a == null) {
            AttenteWeb(translate("web.chargement"))
            return@Column
        }
        LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = AppSizes.paddingMedium),
                verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)
        ) {
            item {
                Card(elevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
                    AnimalIdentificationView(
                            animal = a,
                            onEdit = { onModifier(a) },
                            onDelete = { supprimerAnimal = true },
                            modifier = Modifier.padding(AppSizes.paddingMedium)
                    )
                }
            }
            item {
                EnTeteSectionWeb(translate("web.fiche.consultations", consultations.size.toString()), translate("web.fiche.nouvelleConsultation"), !enCours) {
                    viewModel.effacerErreurSaisie()
                    brouillon = viewModel.nouveauBrouillon()
                }
            }
            if (consultations.isEmpty()) item { Text(translate("web.fiche.aucuneConsultation"), style = MaterialTheme.typography.body2) }
            items(consultations, key = { it.uuid }) { c ->
                Card(elevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(AppSizes.paddingMedium), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                    listOfNotNull(c.date?.enTexte(), c.objectConsult.ifBlank { null }).joinToString(" · ")
                                            .ifBlank { translate("web.fiche.consultationSansMotif") },
                                    style = MaterialTheme.typography.subtitle1
                            )
                            val details = listOfNotNull(
                                    c.weight?.let { translate("web.fiche.poidsValeur", FicheAnimalWebViewModel.formaterNombre(it)) },
                                    c.BCS?.let { translate("web.fiche.necValeur", it.toString()) },
                                    c.rations.size.takeIf { it > 0 }?.let { translate("web.fiche.rations", it.toString()) }
                            )
                            if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.body2)
                            if (c.observation.isNotBlank()) Text(c.observation, style = MaterialTheme.typography.body2)
                        }
                        TextButton(onClick = {
                            viewModel.effacerErreurSaisie()
                            brouillon = viewModel.brouillon(c)
                        }, enabled = !enCours) { Text(translate("web.modifier")) }
                        TextButton(onClick = { aSupprimer = c }, enabled = !enCours) {
                            Text(translate("web.supprimer"), color = MaterialTheme.colors.error)
                        }
                    }
                }
            }
            item {
                EnTeteSectionWeb(translate("web.fiche.pesees", a.weightHistory.size.toString()), translate("web.fiche.nouvellePesee"), !enCours) {
                    viewModel.effacerErreurSaisie()
                    pesee = BrouillonPesee(date = fr.vetbrain.vetnutri_mp.Utils.today().date.enTexte())
                }
            }
            if (a.weightHistory.isEmpty()) item { Text(translate("web.fiche.aucunePesee"), style = MaterialTheme.typography.body2) }
            items(a.weightHistory.sortedByDescending { it.date }, key = { "p-" + it.uuid }) { p ->
                Text("${p.date.enTexte()} : ${translate("web.fiche.poidsValeur", FicheAnimalWebViewModel.formaterNombre(p.value))}")
            }
            item { Spacer(Modifier.height(AppSizes.paddingLarge)) }
        }
    }

    brouillon?.let { b ->
        DialogueConsultationWeb(
                initial = b,
                erreur = erreurSaisie,
                enCours = enCours,
                onValider = { saisie ->
                    // Conflit : le formulaire reprend la version du serveur (fermé si elle a été supprimée).
                    viewModel.enregistrerConsultation(saisie, surConflit = { brouillon = it }) { brouillon = null }
                },
                onAnnuler = { brouillon = null }
        )
    }
    pesee?.let { b ->
        DialoguePeseeWeb(
                initial = b,
                erreur = erreurSaisie,
                enCours = enCours,
                onValider = { saisie -> viewModel.ajouterPesee(saisie) { pesee = null } },
                onAnnuler = { pesee = null }
        )
    }
    aSupprimer?.let { c ->
        ConfirmDialog(
                title = translate("web.fiche.supprimerConsultationTitre"),
                message = translate("web.fiche.supprimerConsultationMessage"),
                onConfirm = {
                    viewModel.supprimerConsultation(c)
                    aSupprimer = null
                },
                onDismiss = { aSupprimer = null },
                confirmText = translate("web.supprimer"),
                dismissText = translate("web.annuler"),
                isDestructive = true
        )
    }
    if (supprimerAnimal) {
        ConfirmDialog(
                title = translate("web.fiche.supprimerAnimalTitre"),
                message = translate("web.fiche.supprimerAnimalMessage"),
                onConfirm = {
                    supprimerAnimal = false
                    viewModel.supprimerAnimal { onRetour() }
                },
                onDismiss = { supprimerAnimal = false },
                confirmText = translate("web.supprimer"),
                dismissText = translate("web.annuler"),
                isDestructive = true
        )
    }
}

@Composable
private fun EnTeteSectionWeb(titre: String, action: String, actif: Boolean, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = AppSizes.paddingMedium), verticalAlignment = Alignment.CenterVertically) {
        Text(titre, style = MaterialTheme.typography.h6, modifier = Modifier.weight(1f))
        Button(onClick = onAction, enabled = actif) { Text(action) }
    }
}

@Composable
private fun DialogueConsultationWeb(
        initial: BrouillonConsultation,
        erreur: String?,
        enCours: Boolean,
        onValider: (BrouillonConsultation) -> Unit,
        onAnnuler: () -> Unit
) {
    var b by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
            onDismissRequest = onAnnuler,
            title = { Text(if (!initial.existante) translate("web.fiche.nouvelleConsultation") else translate("web.fiche.modifierConsultation")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    ChampWeb(translate("web.saisie.date"), b.date) { b = b.copy(date = it) }
                    ChampWeb(translate("web.saisie.motif"), b.motif) { b = b.copy(motif = it) }
                    ChampWeb(translate("web.saisie.poids"), b.poids, KeyboardType.Decimal) { b = b.copy(poids = it) }
                    ChampWeb(translate("web.saisie.poidsIdeal"), b.poidsIdeal, KeyboardType.Decimal) { b = b.copy(poidsIdeal = it) }
                    ChampWeb(translate("web.saisie.nec"), b.nec, KeyboardType.Number) { b = b.copy(nec = it) }
                    OutlinedTextField(
                            value = b.observation, onValueChange = { b = b.copy(observation = it) },
                            label = { Text(translate("web.saisie.observation")) },
                            modifier = Modifier.fillMaxWidth().height(110.dp)
                    )
                    erreur?.let { Text(it, color = MaterialTheme.colors.error) }
                }
            },
            confirmButton = { Button(onClick = { onValider(b) }, enabled = !enCours) { Text(translate("web.enregistrer")) } },
            dismissButton = { TextButton(onClick = onAnnuler) { Text(translate("web.annuler")) } }
    )
}

@Composable
private fun DialoguePeseeWeb(
        initial: BrouillonPesee,
        erreur: String?,
        enCours: Boolean,
        onValider: (BrouillonPesee) -> Unit,
        onAnnuler: () -> Unit
) {
    var b by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
            onDismissRequest = onAnnuler,
            title = { Text(translate("web.fiche.nouvellePesee")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                    ChampWeb(translate("web.saisie.date"), b.date) { b = b.copy(date = it) }
                    ChampWeb(translate("web.saisie.poids"), b.poids, KeyboardType.Decimal) { b = b.copy(poids = it) }
                    erreur?.let { Text(it, color = MaterialTheme.colors.error) }
                }
            },
            confirmButton = { Button(onClick = { onValider(b) }, enabled = !enCours) { Text(translate("web.enregistrer")) } },
            dismissButton = { TextButton(onClick = onAnnuler) { Text(translate("web.annuler")) } }
    )
}

@Composable
private fun ChampWeb(libelle: String, valeur: String, clavier: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(
            value = valeur, onValueChange = onChange, singleLine = true,
            label = { Text(libelle) },
            keyboardOptions = KeyboardOptions(keyboardType = clavier),
            modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun DialogueAlimentWeb(
        aliment: AlimentEv?,
        valeurs: suspend () -> List<ValeurNutritionnelle>,
        onFermer: () -> Unit
) {
    var liste by remember(aliment?.uuid) { mutableStateOf<List<ValeurNutritionnelle>?>(null) }
    var erreur by remember(aliment?.uuid) { mutableStateOf<String?>(null) }
    LaunchedEffect(aliment?.uuid) {
        try {
            liste = valeurs()
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            erreur = e.message ?: translate("web.aliment.erreur")
        }
    }
    AlertDialog(
            onDismissRequest = onFermer,
            title = { Text(aliment?.nom ?: translate("web.aliment.titre")) },
            text = {
                Column(Modifier.heightInWeb()) {
                    aliment?.brand?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.caption) }
                    Text(translate("web.aliment.lectureSeule"), style = MaterialTheme.typography.caption)
                    Spacer(Modifier.height(AppSizes.paddingSmall))
                    when {
                        erreur != null -> Text(erreur.orEmpty(), color = MaterialTheme.colors.error)
                        liste == null -> AttenteLigneWeb(translate("web.chargement"))
                        liste.orEmpty().isEmpty() -> Text(translate("web.aliment.aucuneValeur"))
                        else -> LazyColumn(Modifier.fillMaxWidth()) {
                            items(liste.orEmpty()) { v ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                    Text(v.libelle, modifier = Modifier.weight(1f), style = MaterialTheme.typography.body2)
                                    Text(FicheAnimalWebViewModel.formaterNombre(v.valeur), style = MaterialTheme.typography.body2)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onFermer) { Text(translate("web.fermer")) } }
    )
}

private fun Modifier.heightInWeb(): Modifier = this.then(Modifier.fillMaxWidth().height(380.dp))
