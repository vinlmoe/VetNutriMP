package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import fr.vetbrain.vetnutri_mp.Components.ChampListe
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Components.TexteReference
import fr.vetbrain.vetnutri_mp.Components.lien
import fr.vetbrain.vetnutri_mp.Components.rememberOuvrirAdresse
import fr.vetbrain.vetnutri_mp.Data.AppuiPublication
import fr.vetbrain.vetnutri_mp.Data.BiblioRef
import fr.vetbrain.vetnutri_mp.Data.CinetiqueNutriment
import fr.vetbrain.vetnutri_mp.Data.LectureSource
import fr.vetbrain.vetnutri_mp.Data.ParametreCinetique
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.PublicationThermique
import fr.vetbrain.vetnutri_mp.Data.SourcesThermiques
import fr.vetbrain.vetnutri_mp.Data.TraceConstante
import fr.vetbrain.vetnutri_mp.Data.TypeEtape
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre

/** « Vitamine B1, z = 26 °C ». */
@Composable
private fun nomConstante(t: TraceConstante): String =
        nomNutriment(t.nutriment) + " · " + valeurConstante(t)

@Composable
private fun valeurConstante(t: TraceConstante): String =
        if (t.parametre == ParametreCinetique.PERTE && t.valeur == null) translate("fabrication.parametre.PERTE.etapes")
        else if (t.parametre == ParametreCinetique.D && t.valeur == null) translate("fabrication.parametre.D.stable")
        else translate("fabrication.parametre.${t.parametre.name}.valeur", nombre(t.valeur ?: Double.NaN, 1))

@Composable
private fun LienPublication(p: PublicationThermique) {
    val ouvrir = rememberOuvrirAdresse()
    TextButton(onClick = { ouvrir(p.adresse) }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(translate("biblioRef.ouvrir"), fontSize = 12.sp) }
}

@Composable
private fun Constat(a: AppuiPublication) {
    Text(translate("fabrication.source.${a.cle}"), fontSize = 12.sp)
    Text(translate("fabrication.lecture.${a.lecture.name}"), fontSize = 11.sp,
            color = if (a.lecture == LectureSource.CITATION) AmbreAvertissement else couleurDiscrete())
}

/** Onglet « Publications » : de chaque publication, ce qui en a été tiré ; et les constantes sans source. */
@Composable
internal fun OngletPublications(viewModel: FabricationAlimentViewModel, p: ParametresFabrication) {
    val bibliographie by viewModel.bibliographie.collectAsState()
    val traces = remember(p.cinetiques, bibliographie) { viewModel.traces(p, bibliographie) }
    val parPublication = remember(traces) { SourcesThermiques.parPublication(traces) }
    val sansSource = traces.filter { it.sansSource }
    val aVerifier = traces.filter { t -> t.citation == null && t.appuis.isNotEmpty() && t.appuis.all { it.lecture == LectureSource.CITATION } }
    val absentes = parPublication.keys.count { viewModel.dansLaBibliographie(it, bibliographie) == null }

    Bandeau(translate("fabrication.publications.portee"), AmbreAvertissement, Icons.Default.Info)
    FlowRow(mainAxisSpacing = 8.dp, crossAxisSpacing = 8.dp) {
        Indicateur(translate("fabrication.publications.sourcees"), "${traces.size - sansSource.size} / ${traces.size}", null)
        Indicateur(translate("fabrication.publications.utilisees"), parPublication.size.toString(), null)
        if (aVerifier.isNotEmpty()) Indicateur(translate("fabrication.publications.aVerifier"), aVerifier.size.toString(), null, couleur = AmbreAvertissement)
    }
    if (parPublication.isNotEmpty()) {
        if (absentes == 0) LigneEtat(Icons.Default.CheckCircle, translate("fabrication.publications.dejaCopiees"), VertConforme)
        else OutlinedButton(onClick = { viewModel.copierPublications() }) {
            Text(translate("fabrication.publications.copier", absentes.toString()), fontSize = 12.sp)
        }
    }
    if (sansSource.isNotEmpty()) CarteResultat(translate("fabrication.publications.sansSourceTitre", sansSource.size.toString()), translate("fabrication.publications.sansSourceAide")) {
        sansSource.forEach { LigneEtat(Icons.Default.Warning, nomConstante(it) + ancienneValeur(it), AmbreAvertissement) }
    }
    val citees = traces.filter { it.citation != null }
    if (citees.isNotEmpty()) CarteResultat(translate("fabrication.publications.citees")) {
        citees.groupBy { it.citation }.forEach { (reference, constantes) ->
            reference?.let { TexteCitation(it, LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold)) }
            constantes.forEach { Text(nomConstante(it) + (if (it.note.isBlank()) "" else " — ${it.note}"), fontSize = 12.sp) }
        }
    }
    parPublication.forEach { (publication, appuis) ->
        CartePublication(publication) {
            appuis.groupBy({ it.second }, { it.first }).forEach { (appui, constantes) ->
                Text(constantes.map { nomConstante(it) }.joinToString(" ; "), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Constat(appui)
            }
        }
    }
    val types = p.procede.etapes.map { it.type }
    val sanitaires = listOfNotNull(SourcesThermiques.F0.takeIf { TypeEtape.STERILISATION in types }, SourcesThermiques.P70.takeIf { TypeEtape.PASTEURISATION in types },
            SourcesThermiques.PENETRATION.takeIf { p.procede.etapes.any { e -> e.retard > 1.0 } })
    val comparaisons = SourcesThermiques.APPUIS.filter { a -> a.parametres.isEmpty() && p.cinetiques.any { it.active && it.nutriment in a.nutriments } }
    (sanitaires + comparaisons).forEach { a -> CartePublication(a.publication) { Constat(a) } }
}

@Composable
private fun ancienneValeur(t: TraceConstante): String =
        t.proposee?.takeIf { t.modifiee }?.let { " " + translate("fabrication.publications.proposee", nombre(it, 1)) } ?: ""

@Composable
private fun CartePublication(p: PublicationThermique, contenu: @Composable ColumnScope.() -> Unit) {
    CarteResultat(p.citationCourte) {
        Text(listOf(p.titre, p.revue).filter { it.isNotBlank() && it != p.citationCourte }.joinToString(". "), fontSize = 12.sp, color = couleurDiscrete())
        contenu()
        LienPublication(p)
    }
}

private fun libelleReference(r: BiblioRef): String = r.completeRef.ifBlank { r.toString() }

@Composable
private fun TexteCitation(r: BiblioRef, style: TextStyle, avant: String = "") =
        TexteReference(r.copy(completeRef = avant + libelleReference(r)), style = style)

/** D'où vient chaque valeur d'un nutriment, et la référence que l'utilisateur cite pour les siennes. */
@Composable
internal fun OrigineConstantes(
        c: CinetiqueNutriment,
        bibliographie: List<BiblioRef>,
        cle: String,
        onModifier: ((CinetiqueNutriment) -> CinetiqueNutriment) -> Unit
) {
    var choix by remember { mutableStateOf(false) }
    val traces = remember(c, bibliographie) { SourcesThermiques.traces(c, bibliographie.associateBy { it.uuid }) }
    val ouvrir = rememberOuvrirAdresse()
    if (traces.isNotEmpty()) TitreSection(translate("fabrication.publications.origine"))
    traces.forEach { t ->
        val valeur = valeurConstante(t) + " : "
        when {
            t.appuis.isNotEmpty() -> Text(buildAnnotatedString {
                append(valeur)
                t.appuis.forEachIndexed { i, a ->
                    if (i > 0) append(" ; ")
                    lien(a.publication.citationCourte, a.publication.adresse, ouvrir)
                }
            }, fontSize = 12.sp)
            t.citation != null -> TexteCitation(t.citation, LocalTextStyle.current.copy(fontSize = 12.sp), valeur)
            else -> LigneEtat(Icons.Default.Warning, valeurConstante(t) + " : " + translate("fabrication.publications.sansSource") + ancienneValeur(t), AmbreAvertissement)
        }
    }
    // Proposé dès qu'une valeur n'est plus celle d'une publication
    if (traces.any { it.appuis.isEmpty() } || c.biblioRefId != null || c.note.isNotEmpty()) {
        ChampListe(
                valeur = c.biblioRefId?.let { id -> bibliographie.firstOrNull { it.uuid == id }?.let(::libelleReference) ?: translate("fabrication.publications.introuvable") } ?: "",
                libelle = translate("fabrication.publications.reference"),
                action = translate("fabrication.publications.choisir"),
                onOuvrir = { choix = true },
                modifier = Modifier.fillMaxWidth(),
                onEffacer = if (c.biblioRefId == null) null else ({ onModifier { it.copy(biblioRefId = null) } }),
                actionEffacer = translate("fabrication.publications.retirer")
        )
        var note by remember(cle) { mutableStateOf(c.note) }
        OutlinedTextField(
                value = note,
                onValueChange = { v ->
                    note = v
                    onModifier { it.copy(note = v) }
                },
                label = { Text(translate("fabrication.publications.note"), fontSize = 11.sp) },
                modifier = Modifier.fillMaxWidth()
        )
    }
    if (choix) DialogueChoixReference(bibliographie, onChoix = { r ->
        onModifier { it.copy(biblioRefId = r.uuid) }
        choix = false
    }) { choix = false }
}

@Composable
private fun DialogueChoixReference(bibliographie: List<BiblioRef>, onChoix: (BiblioRef) -> Unit, onDismiss: () -> Unit) {
    var recherche by remember { mutableStateOf("") }
    val trouvees = remember(bibliographie, recherche) {
        bibliographie.filter { Recherche.correspond(recherche, it.firstAuthor, it.completeRef, it.year.toString()) }.sortedBy { it.firstAuthor.lowercase() }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Card(Modifier.fillMaxWidth(0.9f).widthIn(max = 720.dp).fillMaxHeight(0.85f), elevation = 8.dp) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(translate("fabrication.publications.choisir"), style = MaterialTheme.typography.h6, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = translate("multiration.fermer")) }
                }
                OutlinedTextField(value = recherche, onValueChange = { recherche = it }, singleLine = true,
                        label = { Text(translate("fabrication.publications.rechercher")) }, modifier = Modifier.fillMaxWidth())
                if (trouvees.isEmpty()) Aide(translate("fabrication.publications.aucuneReference"))
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(trouvees, key = { it.uuid }) { r ->
                        Column(Modifier.fillMaxWidth().clickable { onChoix(r) }.heightIn(min = 48.dp).padding(vertical = 8.dp), verticalArrangement = Arrangement.Center) {
                            Text(r.toString(), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            if (r.completeRef.isNotBlank()) Text(r.completeRef, fontSize = 12.sp, color = couleurDiscrete(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Divider()
                    }
                }
            }
        }
    }
}
