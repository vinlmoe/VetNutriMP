package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.Checkbox
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Slider
import androidx.compose.material.Surface
import androidx.compose.material.Tab
import androidx.compose.material.TabRow
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import fr.vetbrain.vetnutri_mp.Components.BasicAppTextField
import fr.vetbrain.vetnutri_mp.Components.ConfirmDialog
import fr.vetbrain.vetnutri_mp.Components.DropdownField
import fr.vetbrain.vetnutri_mp.Components.PuceFiltre
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Theme.VetNutriTheme
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel
import java.awt.FileDialog
import java.awt.Toolkit
import java.io.File

/** Fenêtre de choix, montrée tant qu'une demande attend : un document, ou le bouton de Paramètres. */
@Composable
internal fun FenetreModules(lien: LienDocuments) {
    val demande by lien.fenetre.collectAsState()
    demande?.let { d -> key(d) { FenetreDeChoix(d, lien) } }
}

@Composable
private fun FenetreDeChoix(demande: DemandeChoix, lien: LienDocuments) {
    // Word et PowerPoint cherchent ce titre pour montrer la fenêtre
    val titre = translate("documents.fenetre.titre")
    // Jamais plus grande que l'écran
    val taille = remember {
        val ecran = Toolkit.getDefaultToolkit().screenSize
        DpSize(minOf(if (demande.mode == ModeChoix.ANIMAL) 460 else 1180, ecran.width - 40).dp, minOf(800, ecran.height - 80).dp)
    }
    Window(
        onCloseRequest = { demande.reponse.complete(null) },
        title = titre,
        icon = painterResource("icon.png"),
        state = rememberWindowState(size = taille, position = WindowPosition(Alignment.Center)),
        // Demandée depuis un document : elle passe devant lui
        alwaysOnTop = demande.mode != ModeChoix.LIBRE,
        onKeyEvent = { e ->
            (e.key == Key.Escape && e.type == KeyEventType.KeyDown).also { if (it) demande.reponse.complete(null) }
        }
    ) {
        LaunchedEffect(Unit) {
            window.toFront()
            window.requestFocus()
        }
        val viewModel = rememberViewModel(demande) { ChoixModulesViewModel(demande, lien::nouvelleSource, lien.comparaisons) }
        // La fiche ouverte à côté a pu changer
        val devant = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(devant) { if (devant) viewModel.relire() }
        VetNutriTheme {
            ContenuFenetre(viewModel) { pdf ->
                FileDialog(window, translate("documents.fenetre.enregistrer"), FileDialog.SAVE).run {
                    val extension = if (pdf) ".pdf" else ".png"
                    file = viewModel.nomDeFichier() + extension
                    isVisible = true
                    // Le système confirme lui-même un remplacement
                    file?.let { File(directory, if (it.endsWith(extension, ignoreCase = true)) it else it + extension) }
                }?.let { viewModel.enregistrerFigure(it) }
            }
        }
    }
}

/** [enregistrer] : demande où écrire le graphique, en PDF ou en PNG. */
@Composable
internal fun ContenuFenetre(viewModel: ChoixModulesViewModel, enregistrer: (pdf: Boolean) -> Unit) {
    val etat by viewModel.etat.collectAsState()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ColonneAnimaux(etat, viewModel, if (etat.mode == ModeChoix.ANIMAL) Modifier.weight(1f) else Modifier.width(300.dp))
                if (etat.mode != ModeChoix.ANIMAL) PanneauElements(etat, viewModel, Modifier.weight(1f))
            }
            etat.erreur?.let { erreur ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(erreur, color = VetNutriColors.Error, style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
                    IconButton(onClick = viewModel::oublierErreur) { Icon(Icons.Default.Close, contentDescription = translate("general.close")) }
                }
            }
            BarreActions(etat, viewModel, enregistrer)
        }
    }
}

// ---- Animal et consultation ---------------------------------------------------------------------------------

@Composable
private fun ColonneAnimaux(etat: EtatChoix, viewModel: ChoixModulesViewModel, modifier: Modifier) {
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (viewModel.documents.size > 1) DropdownField(
            label = translate("documents.fenetre.remplacer"), selectedValue = viewModel.documents.firstOrNull { it.code == etat.remplace },
            options = viewModel.documents, onValueChange = { viewModel.choisirRemplace(it.code) }, valueToString = { it.libelle }, modifier = Modifier.fillMaxWidth()
        )
        BasicAppTextField(
            value = etat.recherche, onValueChange = viewModel::chercher, placeholder = translate("documents.fenetre.chercherAnimal"),
            leadingIcon = Icons.Default.Search, modifier = Modifier.fillMaxWidth()
        )
        Liste(etat.trouves.take(ANIMAUX_MAX), etat.animal, { it.id }, { viewModel.choisirAnimal(it.id) }, Modifier.weight(1.1f)) { a ->
            DeuxLignes(
                a.nom.ifBlank { translate("documents.fenetre.sansNom") },
                listOf(if (a.troupeau) translate("documents.fenetre.troupeau") else "", a.race, a.proprietaire, a.dossier).filter { it.isNotBlank() }.joinToString(", ")
            )
        }
        val compte = when {
            etat.animaux == null -> translate("documents.fenetre.lecture")
            etat.trouves.isEmpty() -> translate("documents.fenetre.aucunAnimal")
            etat.trouves.size > ANIMAUX_MAX -> translate("documents.fenetre.premiersAnimaux", ANIMAUX_MAX.toString(), etat.trouves.size.toString())
            else -> translate("documents.fenetre.compteAnimaux", etat.trouves.size.toString())
        }
        Text(compte, style = MaterialTheme.typography.caption, color = Color.Gray)
        Text(translate("documents.fenetre.consultation"), style = MaterialTheme.typography.subtitle2)
        // « Toujours la dernière » suit l'animal : un modèle de lettre se remplit ainsi à chaque visite
        val choix = etat.consultations.map { c ->
            Triple(c.id, dateCourte(c.date).takeIf { c.date != null } ?: translate("documents.fenetre.sansDate"), c.objet.replace(Regex("\\s+"), " "))
        } + if (etat.consultations.isEmpty()) emptyList() else listOf(Triple("", translate("documents.fenetre.toujoursDerniere"), translate("documents.fenetre.toujoursDerniere.aide")))
        Liste(choix, etat.consultation, { it.first }, { viewModel.choisirConsultation(it.first) }, Modifier.weight(1f)) { (_, date, objet) -> DeuxLignes(date, objet) }
    }
}

private const val ANIMAUX_MAX = 300

@Composable
private fun DeuxLignes(titre: String, detail: String) {
    Text(titre, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.caption, color = Color.DarkGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Liste encadrée où un élément est choisi ; elle se place sur lui à l'ouverture. */
@Composable
private fun <T> Liste(elements: List<T>, choisi: String?, cle: (T) -> String, choisir: (T) -> Unit, modifier: Modifier = Modifier, ligne: @Composable (T) -> Unit) {
    val defilement = rememberLazyListState()
    LaunchedEffect(elements.size, choisi) {
        val rang = elements.indexOfFirst { cle(it) == choisi }
        val visibles = defilement.layoutInfo.visibleItemsInfo.map { it.index }
        if (rang >= 0 && rang !in visibles.drop(1).dropLast(1)) defilement.scrollToItem(maxOf(0, rang - 2))
    }
    Encadre(modifier) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 8.dp), state = defilement) {
            items(elements, key = { cle(it) }) { e ->
                val actif = cle(e) == choisi
                Column(
                    Modifier.fillMaxWidth().background(if (actif) VetNutriColors.Primary.copy(alpha = 0.16f) else Color.Transparent)
                        .semantics { selected = actif }.clickable(role = Role.RadioButton) { choisir(e) }.padding(horizontal = 10.dp, vertical = 5.dp)
                ) { ligne(e) }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(defilement), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun Encadre(modifier: Modifier, contenu: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) =
    Box(modifier.fillMaxWidth().background(Color.White).border(1.dp, Color.LightGray), content = contenu)

// ---- Graphique, valeur, tableau, groupes --------------------------------------------------------------------

@Composable
private fun PanneauElements(etat: EtatChoix, viewModel: ChoixModulesViewModel, modifier: Modifier) {
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TabRow(etat.onglet.ordinal, backgroundColor = Color.Transparent, contentColor = VetNutriColors.PrimaryVariant) {
            OngletChoix.entries.forEach { o ->
                Tab(etat.onglet == o, onClick = { viewModel.choisirOnglet(o) }, text = { Text(translate("documents.fenetre.onglet.${o.name.lowercase()}")) })
            }
        }
        when (etat.onglet) {
            OngletChoix.FIGURE -> {
                ReglagesFigure(etat, viewModel)
                Apercu(etat, viewModel, Modifier.weight(1f))
            }
            OngletChoix.VALEUR -> ChoixValeur(etat, viewModel, Modifier.weight(1f))
            OngletChoix.TABLEAU -> {
                Reglages {
                    DropdownField(
                        label = translate("documents.fenetre.onglet.tableau"), selectedValue = etat.tableau, options = etat.contenu?.tableaux.orEmpty(),
                        onValueChange = viewModel::choisirTableau, valueToString = { it.libelle }, modifier = Modifier.width(280.dp)
                    )
                    if (etat.tableau.parRation) ChoixRation(etat, viewModel)
                }
                Apercu(etat, viewModel, Modifier.weight(1f))
            }
            OngletChoix.GROUPES -> ChoixGroupes(etat, viewModel, Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Reglages(contenu: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) { contenu() }

@Composable
private fun ReglagesFigure(etat: EtatChoix, viewModel: ChoixModulesViewModel) = Reglages {
    val c = etat.contenu
    DropdownField(
        label = translate("documents.fenetre.onglet.figure"), selectedValue = etat.figure, options = c?.figures.orEmpty(),
        onValueChange = viewModel::choisirFigure, valueToString = { it.libelle }, modifier = Modifier.width(270.dp)
    )
    if (etat.figure == NomFigure.EVOLUTION) {
        ChoixDesValeurs(
            translate("documents.fenetre.suivie"), c?.suivies.orEmpty().map { ValeurProposee(it.cle, it.description) }, listOfNotNull(etat.suivie), 1
        ) { viewModel.choisirSuivie(it.last()) }
    }
    if (etat.figure.parRation) {
        ChoixDesValeurs(translate("documents.fenetre.nutriments"), c?.nutriments.orEmpty(), etat.nutriments, Int.MAX_VALUE, translate("documents.fenetre.principaux"), viewModel::choisirNutriments)
        ChoixRation(etat, viewModel)
    }
    Largeur(etat, viewModel)
}

@Composable
private fun Largeur(etat: EtatChoix, viewModel: ChoixModulesViewModel) {
    val valeur = avecUnite(nombre(etat.largeur, 1, zeros = false), "cm")
    Column(Modifier.width(220.dp)) {
        Text(translate("documents.fenetre.largeur", valeur), style = MaterialTheme.typography.caption)
        Slider(
            etat.largeur.toFloat(), { viewModel.choisirLargeur(Math.round(it * 2) / 2.0) }, valueRange = 6f..viewModel.largeurMax.toFloat(),
            modifier = Modifier.height(24.dp)
        )
    }
}

/** La première ration est la principale. Un seul choix possible : rien à montrer. */
@Composable
private fun ChoixRation(etat: EtatChoix, viewModel: ChoixModulesViewModel) {
    val rations = etat.contenu?.dossier?.rations.orEmpty()
    if (rations.size < 2) return
    DropdownField(
        label = translate("documents.fenetre.ration"), selectedValue = etat.ration, options = rations.indices.toList(), onValueChange = viewModel::choisirRation,
        valueToString = { rations.getOrNull(it)?.name?.ifBlank { null } ?: translate("documents.fenetre.sansNom") }, modifier = Modifier.width(220.dp)
    )
}

@Composable
private fun ChoixValeur(etat: EtatChoix, viewModel: ChoixModulesViewModel, modifier: Modifier) {
    val valeurs = remember(etat.contenu, etat.rechercheValeur, etat.ration) { etat.valeursProposees }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Reglages {
            BasicAppTextField(
                value = etat.rechercheValeur, onValueChange = viewModel::chercherValeur, placeholder = translate("documents.fenetre.chercherValeur"),
                leadingIcon = Icons.Default.Search, modifier = Modifier.width(300.dp)
            )
            ChoixRation(etat, viewModel)
        }
        Liste(valeurs, etat.valeur, { it.cle }, { viewModel.choisirValeur(it.cle) }, Modifier.weight(1f)) { v ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(v.description, style = MaterialTheme.typography.body2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(v.texte.orEmpty().replace(Regex("\\s+"), " "), style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }
        // Un texte de plusieurs lignes se lit en entier avant d'être inséré
        (etat.apercu as? Apercu.Texte)?.takeIf { '\n' in it.texte || it.texte.length > 60 }?.let {
            Encadre(Modifier.heightIn(max = 180.dp)) {
                SelectionContainer(Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) { Text(it.texte, style = MaterialTheme.typography.body2) }
            }
        }
    }
}

/** L'image prend, dans la largeur du panneau, la place qu'elle aura dans la page. */
@Composable
private fun Apercu(etat: EtatChoix, viewModel: ChoixModulesViewModel, modifier: Modifier) = Encadre(modifier) {
    val defilement = rememberScrollState()
    when (val a = etat.apercu) {
        Apercu.Attente -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp))
        is Apercu.Message -> Text(a.texte, Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 420.dp), color = Color.Gray, textAlign = TextAlign.Center, style = MaterialTheme.typography.body2)
        is Apercu.Image -> BoxWithConstraints(Modifier.fillMaxSize().verticalScroll(defilement).padding(12.dp)) {
            Image(a.image, a.figure.description, Modifier.width(maxWidth * (etat.largeur / viewModel.largeurMax).toFloat()), contentScale = ContentScale.FillWidth)
        }
        is Apercu.Tableau -> Box(Modifier.fillMaxSize().verticalScroll(defilement).padding(12.dp)) { TableauMontre(a.tableau) }
        is Apercu.Texte -> Unit
    }
    VerticalScrollbar(rememberScrollbarAdapter(defilement), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
}

@Composable
private fun TableauMontre(t: TableauModule) = SelectionContainer {
    val style = if (t.colonnes.size > 6) MaterialTheme.typography.caption else MaterialTheme.typography.body2
    val mesure = rememberTextMeasurer()
    val densite = LocalDensity.current
    // Largeur de chaque colonne : celle de son texte, et au moins celle de son mot le plus long
    val (textes, mots) = remember(t, style, densite) {
        val gras = style.copy(fontWeight = FontWeight.Bold)
        fun large(x: String) = with(densite) { mesure.measure(x, gras, softWrap = false).size.width.toDp() } + 2.dp
        val colonnes = t.colonnes.indices.map { j -> (listOf(t.colonnes[j].entete) + t.lignes.map { it.cellules[j] }).distinct() }
        colonnes.map { c -> c.maxOf { large(it) } } to colonnes.map { c -> c.flatMap { it.split(' ', '\n') }.distinct().maxOf { large(it) } }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val place = maxWidth - 10.dp * (t.colonnes.size - 1)
        val (naturelle, moindre) = textes.fold(0.dp) { a, b -> a + b } to mots.fold(0.dp) { a, b -> a + b }
        val part = if (naturelle <= place) 1f else ((place - moindre) / (naturelle - moindre)).coerceIn(0f, 1f)
        val largeurs = textes.indices.map { mots[it] + (textes[it] - mots[it]) * part }
        Column(if (part < 1f) Modifier.fillMaxWidth() else Modifier.width(maxOf(naturelle + 10.dp * (t.colonnes.size - 1), minOf(maxWidth, 320.dp)))) {
            @Composable
            fun rangee(cellules: List<String>, style: TextStyle) = Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                cellules.forEachIndexed { j, x -> Text(x, Modifier.width(largeurs[j]), style = style, textAlign = if (t.colonnes[j].aDroite) TextAlign.End else TextAlign.Start) }
            }
            Text(t.titre, style = MaterialTheme.typography.subtitle2, modifier = Modifier.padding(bottom = 6.dp))
            Divider(color = Color.DarkGray)
            if (t.avecEntetes) {
                rangee(t.colonnes.map { it.entete }, style.copy(fontWeight = FontWeight.Bold))
                Divider(color = Color.DarkGray)
            }
            t.lignes.forEachIndexed { i, l ->
                l.groupe?.takeIf { it != t.lignes.getOrNull(i - 1)?.groupe }?.let { Text(it, style = style.copy(fontStyle = FontStyle.Italic), modifier = Modifier.padding(top = 6.dp)) }
                rangee(l.cellules, if (l.gras) style.copy(fontWeight = FontWeight.Bold) else style)
            }
            Divider(color = Color.DarkGray)
            t.notes.forEach { Text(it, style = MaterialTheme.typography.caption, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

/** Bouton qui ouvre une liste avec recherche, où cocher une ou plusieurs valeurs. */
@Composable
private fun ChoixDesValeurs(libelle: String, proposees: List<ValeurProposee>, choisies: List<String>, maximum: Int, aucune: String = "", choisir: (List<String>) -> Unit) {
    var ouvert by remember { mutableStateOf(false) }
    val resume = choisies.mapNotNull { cle -> proposees.firstOrNull { it.cle == cle }?.libelle }.joinToString(", ").ifEmpty { aucune }
    OutlinedButton(onClick = { ouvert = true }, modifier = Modifier.widthIn(max = 320.dp)) {
        Text("$libelle : $resume".takeIf { resume.isNotEmpty() } ?: libelle, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (!ouvert) return
    var recherche by remember { mutableStateOf("") }
    val index = remember(proposees) { proposees.map { it to Recherche.indexer(it.libelle, it.cle) } }
    val mots = Recherche.mots(recherche)
    AlertDialog(
        onDismissRequest = { ouvert = false },
        title = { Text(libelle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicAppTextField(recherche, { recherche = it }, Modifier.width(360.dp), placeholder = translate("documents.fenetre.chercherValeur"), leadingIcon = Icons.Default.Search)
                LazyColumn(Modifier.width(360.dp).height(380.dp)) {
                    items(index.filter { (_, texte) -> Recherche.correspond(mots, texte) }.map { it.first }, key = { it.cle }) { v ->
                        val cochee = v.cle in choisies
                        val possible = cochee || maximum == 1 || choisies.size < maximum
                        val basculer = {
                            choisir(if (maximum == 1) listOf(v.cle) else if (cochee) choisies - v.cle else choisies + v.cle)
                            if (maximum == 1) ouvert = false
                        }
                        Row(Modifier.fillMaxWidth().clickable(enabled = possible, onClick = basculer).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (maximum > 1) Checkbox(cochee, { basculer() }, enabled = possible)
                            Text(v.libelle, style = MaterialTheme.typography.body2, fontWeight = if (cochee) FontWeight.Bold else null, modifier = Modifier.padding(vertical = 5.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (maximum > 1 && choisies.isNotEmpty()) TextButton(onClick = { choisir(emptyList()) }) { Text(translate("documents.fenetre.toutDecocher")) }
                TextButton(onClick = { ouvert = false }) { Text(translate("general.close")) }
            }
        }
    )
}

// ---- Groupes de rations -------------------------------------------------------------------------------------

private fun couleurDuGroupe(rang: Int): Color = PALETTE[rang % PALETTE.size].let { Color(it.red, it.green, it.blue) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoixGroupes(etat: EtatChoix, viewModel: ChoixModulesViewModel, modifier: Modifier) {
    val c = etat.comparaison
    var supprimer by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Reglages {
            if (etat.comparaisons.isNotEmpty()) {
                val nouvelle = translate("documents.fenetre.groupes.nouvelle")
                DropdownField(
                    label = translate("documents.fenetre.groupes.comparaison"), selectedValue = c.cle, options = listOf("") + etat.comparaisons.map { it.cle },
                    onValueChange = viewModel::choisirComparaison, valueToString = { cle -> etat.comparaisons.firstOrNull { it.cle == cle }?.nom ?: nouvelle }, modifier = Modifier.width(220.dp)
                )
            }
            BasicAppTextField(c.nom, viewModel::nommerComparaison, Modifier.width(230.dp), placeholder = translate("documents.groupes.titre"))
            if (c.cle.isNotEmpty()) TextButton(onClick = { supprimer = true }) { Text(translate("general.delete"), color = VetNutriColors.Error) }
            if (!etat.groupesEnTableau) Largeur(etat, viewModel)
        }
        Row(Modifier.height(210.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RationsARanger(etat, viewModel, Modifier.weight(1.2f))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(translate("documents.fenetre.groupes.remplir"), style = MaterialTheme.typography.caption)
                c.groupes.forEachIndexed { i, g -> key(c.cle, i) { LigneGroupe(i, g, etat.groupe == i, viewModel) } }
                if (c.groupes.size < GROUPES_MAX) Row(
                    Modifier.fillMaxWidth().background(if (etat.groupe == c.groupes.size) VetNutriColors.Primary.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { viewModel.choisirGroupe(c.groupes.size) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = VetNutriColors.PrimaryVariant)
                    Text(translate("documents.fenetre.groupes.nouveau"), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.body2)
                }
            }
        }
        val proposees = remember { viewModel.valeursComparables() }
        Reglages {
            ChoixDesValeurs(translate("documents.fenetre.groupes.valeurs"), proposees, etat.valeursGroupes, VALEURS_MAX, choisir = viewModel::choisirValeursGroupes)
            DropdownField(
                label = translate("documents.fenetre.groupes.expression"), selectedValue = etat.expression, options = EXPRESSIONS, onValueChange = viewModel::choisirExpression,
                valueToString = { translate("documents.fenetre.expression.${it.cle}") }, modifier = Modifier.width(290.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PuceFiltre(translate("documents.fenetre.onglet.figure"), !etat.groupesEnTableau, { viewModel.montrerEnTableau(false) })
                PuceFiltre(translate("documents.fenetre.onglet.tableau"), etat.groupesEnTableau, { viewModel.montrerEnTableau(true) })
            }
        }
        Apercu(etat, viewModel, Modifier.weight(1f))
    }
    if (supprimer) ConfirmDialog(
        title = translate("documents.fenetre.groupes.supprimer"), message = translate("documents.fenetre.groupes.supprimer.aide", c.nom),
        onConfirm = { supprimer = false; viewModel.oublierComparaison() }, onDismiss = { supprimer = false }, confirmText = translate("general.delete"), isDestructive = true
    )
}

private val EXPRESSIONS = listOf(Expression.DENSITE, Expression.ENTRETIEN, Expression.JOUR, Expression.KG, Expression.KG_METABOLIQUE)

/** Un clic range la ration dans le groupe que l'on remplit ; sa couleur dit où elle est. */
@Composable
private fun RationsARanger(etat: EtatChoix, viewModel: ChoixModulesViewModel, modifier: Modifier) {
    val proposees = remember(etat.rations, etat.tousLesTrouves, etat.animal, etat.trouves, etat.rechercheRation) { etat.rationsProposees }
    val ou = etat.comparaison.groupes.flatMapIndexed { i, g -> g.rations.map { it to i } }.toMap()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            PuceFiltre(translate("documents.fenetre.groupes.deLAnimal"), !etat.tousLesTrouves, { viewModel.montrerRationsTrouvees(false) })
            PuceFiltre(translate("documents.fenetre.groupes.desTrouves"), etat.tousLesTrouves, { viewModel.montrerRationsTrouvees(true) })
        }
        BasicAppTextField(etat.rechercheRation, viewModel::chercherRation, Modifier.fillMaxWidth(), placeholder = translate("documents.fenetre.groupes.chercher"), leadingIcon = Icons.Default.Search)
        val defilement = rememberLazyListState()
        Encadre(Modifier.weight(1f)) {
            if (proposees.isEmpty()) Text(translate("documents.fenetre.groupes.aucuneRation"), Modifier.align(Alignment.Center), style = MaterialTheme.typography.caption, color = Color.Gray)
            LazyColumn(Modifier.fillMaxSize().padding(end = 8.dp), state = defilement) {
                items(proposees, key = { it.id }) { r ->
                    val groupe = ou[r.id]
                    Row(
                        Modifier.fillMaxWidth().semantics { selected = groupe != null }.clickable { viewModel.basculerRation(r.id) }.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Pastille(groupe)
                        Text(
                            listOf(if (etat.tousLesTrouves) r.animal else "", dateCourte(r.date), r.nom.ifBlank { translate("documents.fenetre.sansNom") }).filter { it.isNotBlank() }.joinToString(", "),
                            Modifier.padding(start = 8.dp), style = MaterialTheme.typography.body2, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(defilement), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun Pastille(groupe: Int?) = Box(
    Modifier.size(12.dp).clip(CircleShape).background(groupe?.let { couleurDuGroupe(it) } ?: Color.Transparent)
        .border(BorderStroke(1.dp, groupe?.let { couleurDuGroupe(it) } ?: Color.Gray), CircleShape)
)

@Composable
private fun LigneGroupe(rang: Int, groupe: GroupeRations, actif: Boolean, viewModel: ChoixModulesViewModel) {
    // Le champ garde ce qui est tapé, même un nom vide ou déjà pris, qui n'est pas enregistré
    var nom by remember { mutableStateOf(groupe.nom) }
    LaunchedEffect(groupe.nom) { if (nom.trim() != groupe.nom) nom = groupe.nom }
    Row(
        Modifier.fillMaxWidth().background(if (actif) VetNutriColors.Primary.copy(alpha = 0.16f) else Color.Transparent)
            .semantics { selected = actif }.clickable(role = Role.RadioButton) { viewModel.choisirGroupe(rang) }.padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Pastille(rang)
        BasicAppTextField(nom, { nom = it; viewModel.nommerGroupe(rang, it) }, Modifier.weight(1f))
        Text(groupe.rations.size.toString(), style = MaterialTheme.typography.caption)
        IconButton(onClick = { viewModel.retirerGroupe(rang) }, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Default.Close, contentDescription = translate("documents.fenetre.groupes.retirer", groupe.nom), modifier = Modifier.size(16.dp))
        }
    }
}

// ---- Bas de la fenêtre --------------------------------------------------------------------------------------

@Composable
private fun BarreActions(etat: EtatChoix, viewModel: ChoixModulesViewModel, enregistrer: (pdf: Boolean) -> Unit) {
    val choix = etat.choix
    var message by remember(choix) { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (etat.mode == ModeChoix.LIBRE) {
            val copie = translate("documents.fenetre.copie")
            val occupe = translate("documents.fenetre.pressePapiersOccupe")
            OutlinedButton(enabled = choix != null, onClick = { viewModel.codeLatex()?.let { message = if (runCatching { PressePapiers.texte(it) }.isSuccess) copie else occupe } }) {
                Text(translate("documents.fenetre.copierLatex"))
            }
            OutlinedButton(enabled = choix != null, onClick = { message = if (viewModel.copier()) copie else occupe }) {
                Text(translate("documents.fenetre.copier.${if (etat.apercu is Apercu.Image) "image" else if (etat.apercu is Apercu.Tableau) "tableau" else "texte"}"))
            }
            if (choix != null && etat.apercu is Apercu.Image) {
                TextButton(onClick = { enregistrer(false) }) { Text("PNG") }
                TextButton(onClick = { enregistrer(true) }) { Text("PDF") }
            }
            Text(message, style = MaterialTheme.typography.caption, color = VetNutriColors.PrimaryVariant)
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = viewModel::fermer) { Text(translate(if (etat.mode == ModeChoix.LIBRE) "general.close" else "general.cancel")) }
        if (etat.mode != ModeChoix.LIBRE) Button(onClick = viewModel::valider, enabled = choix != null) {
            Text(translate(if (etat.mode == ModeChoix.ANIMAL) "documents.fenetre.remplacer.action" else "documents.macro.inserer"))
        }
    }
}
