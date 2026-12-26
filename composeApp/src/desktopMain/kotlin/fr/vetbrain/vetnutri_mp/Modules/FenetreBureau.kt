package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Theme.VetNutriTheme
import fr.vetbrain.vetnutri_mp.Utils.AppDispatchers
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.ViewModel.rememberViewModel
import java.awt.FileDialog
import java.awt.Toolkit
import java.io.File
import java.io.IOException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        val scope = rememberCoroutineScope()
        VetNutriTheme {
            ContenuBureau(viewModel) { pdf ->
                FileDialog(window, translate("documents.fenetre.enregistrer"), FileDialog.SAVE).run {
                    val extension = if (pdf) ".pdf" else ".png"
                    file = viewModel.nomDeFichier() + extension
                    isVisible = true
                    // Le système confirme lui-même un remplacement
                    file?.let { File(directory, if (it.endsWith(extension, ignoreCase = true)) it else it + extension) }
                }?.let { fichier -> scope.launch { viewModel.enregistrerFigure(fichier) } }
            }
        }
    }
}

/** Fenêtre de l'application de bureau. [enregistrer] : demande où écrire le graphique, en PDF ou en PNG. */
@Composable
internal fun ContenuBureau(viewModel: ChoixModulesViewModel, enregistrer: (pdf: Boolean) -> Unit) =
    ContenuFenetre(viewModel) { etat -> BarreActions(etat, viewModel, enregistrer) }

@Composable
private fun BarreActions(etat: EtatChoix, viewModel: ChoixModulesViewModel, enregistrer: (pdf: Boolean) -> Unit) {
    val choix = etat.choix
    var message by remember(choix) { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (etat.mode == ModeChoix.LIBRE) {
            val copie = translate("documents.fenetre.copie")
            val occupe = translate("documents.fenetre.pressePapiersOccupe")
            fun mettre(contenu: Copie?) = contenu?.let { c -> copier(c) { message = if (it) copie else occupe } }
            OutlinedButton(enabled = choix != null, onClick = { mettre(etat.codeLatex()?.let { Copie.Texte(it) }) }) {
                Text(translate("documents.fenetre.copierLatex"))
            }
            OutlinedButton(enabled = choix != null, onClick = { mettre(etat.copie(Destination.OFFICE)) }) {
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

/** Écrit le graphique montré, en PDF ou en PNG selon l'extension de [fichier]. */
internal suspend fun ChoixModulesViewModel.enregistrerFigure(fichier: File) {
    val figure = (etat.value.apercu as? Apercu.Image)?.figure ?: return
    try {
        withContext(AppDispatchers.IO) { if (fichier.extension.equals("pdf", ignoreCase = true)) figure.ecrirePdf(fichier) else figure.ecrirePng(fichier) }
    } catch (e: IOException) {
        signaler(e)
    }
}

/** Commande à écrire dans un document LaTeX. */
internal fun EtatChoix.codeLatex(): String? {
    val e = this
    fun commande(genre: Genre, nom: String) = when (genre) {
        Genre.VALEUR -> "\\vnvaleur{$nom}"
        Genre.TABLEAU -> "\\vntableau{$nom}"
        Genre.FIGURE -> "\\vnfigure[width=${nombreBrut(e.largeur)}cm]{$nom}"
    }
    return when (val c = e.choix) {
        is Choix.Element -> {
            val animal = e.animaux.orEmpty().let { tous -> designerAnimal(tous, tous.first { it.id == c.animal }) }
            val consultation = designerConsultation(e.consultations, c.consultation)
            "\\vnanimal${if (consultation.isEmpty()) "" else "[$consultation]"}{$animal}" + (if (c.genre == Genre.VALEUR) " " else "\n") + commande(c.genre, c.nom)
        }
        is Choix.Groupes -> commande(c.genre, c.nom)
        is Choix.Animal, null -> null
    }
}

/** Façon la plus lisible de désigner un animal sans ambiguïté dans un document : nom, numéro de dossier, sinon identifiant. */
internal fun designerAnimal(animaux: List<AnimalResume>, animal: AnimalResume): String {
    fun lisible(x: String) = x.isNotBlank() && x.none { it in "[]{}%#\\$&_^~" }
    fun seul(x: String, champ: (AnimalResume) -> String) = Recherche.normaliser(x).let { n -> animaux.count { Recherche.normaliser(champ(it)) == n } == 1 }
    return when {
        // Un numéro de dossier est cherché avant un nom
        lisible(animal.nom) && seul(animal.nom) { it.nom } && animaux.none { Recherche.normaliser(it.dossier) == Recherche.normaliser(animal.nom) } -> animal.nom
        lisible(animal.dossier) && seul(animal.dossier) { it.dossier } -> animal.dossier
        else -> animal.id
    }
}

/** Sa date, ou son identifiant si deux consultations la partagent ; vide pour la dernière. */
internal fun designerConsultation(consultations: List<ConsultationResume>, id: String): String {
    val date = consultations.firstOrNull { it.id == id }?.date
    return if (id.isEmpty()) "" else if (date == null || consultations.count { it.date == date } > 1) id else date.toString()
}
