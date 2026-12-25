package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Localization.pourcent
import fr.vetbrain.vetnutri_mp.Data.ResultatFabrication
import fr.vetbrain.vetnutri_mp.ExcelPlatform.isCsvFileOperationsSupported
import fr.vetbrain.vetnutri_mp.ExcelPlatform.saveCsvFileForExport
import fr.vetbrain.vetnutri_mp.Export.DocumentType
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.ViewModel.ExportAlimentFini
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombreSignificatif
import fr.vetbrain.vetnutri_mp.ViewModel.FormatAlimentFini
import fr.vetbrain.vetnutri_mp.exportApiEnvelopeToFile
import fr.vetbrain.vetnutri_mp.exportPdfDocument
import kotlinx.coroutines.launch

/** Ce que la fiche du produit fini garde, choisi à l'enregistrement comme à l'export. */
internal class OptionsFiche(nom: String) {
    var nom by mutableStateOf(nom)
    var avecPartielles by mutableStateOf(true)
    var citer by mutableStateOf(true)
}

@Composable
internal fun ChampsFiche(o: OptionsFiche, r: ResultatFabrication, avecPublications: Boolean = true) {
    val partielles = r.teneurs.filter { it.partielle }
    if (avecPublications) CaseFiche(o.citer, translate("fabrication.publications.citerFiche")) { o.citer = it }
    if (partielles.isNotEmpty()) {
        CaseFiche(o.avecPartielles, translate("fabrication.garderPartielles", partielles.size.toString())) { o.avecPartielles = it }
        Text(
                partielles.sortedByDescending { it.partInconnue }.joinToString { "${nomNutriment(it.nutriment.label)} (${pourcent(nombreSignificatif(it.partInconnue))})" },
                fontSize = 11.sp, color = couleurDiscrete()
        )
    }
}

@Composable
internal fun ChampNomAliment(o: OptionsFiche) = OutlinedTextField(
        value = o.nom, onValueChange = { o.nom = it }, singleLine = true,
        label = { Text(translate("fabrication.nomAliment"), fontSize = 11.sp) }, modifier = Modifier.fillMaxWidth()
)

@Composable
private fun CaseFiche(cochee: Boolean, texte: String, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onChange(!cochee) }) {
        Checkbox(checked = cochee, onCheckedChange = onChange, colors = CheckboxDefaults.colors(checkedColor = VetNutriColors.Primary))
        Text(texte, fontSize = 12.sp)
    }
}

/** Export du produit fini, enregistré dans la base ou non. */
@Composable
internal fun DialogueExporterAliment(viewModel: FabricationAlimentViewModel, r: ResultatFabrication, options: OptionsFiche, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val formats = remember { FormatAlimentFini.entries.filter { it != FormatAlimentFini.TABLEUR || isCsvFileOperationsSupported() } }
    var format by remember { mutableStateOf(formats.first()) }
    var enCours by remember { mutableStateOf(false) }

    fun exporter() {
        enCours = true
        scope.launch {
            try {
                val export = viewModel.preparerExport(options.nom, format, options.avecPartielles, options.citer)
                // Faux : l'utilisateur a renoncé dans la boîte d'enregistrement, le dialogue reste ouvert
                val ecrit = when (export) {
                    is ExportAlimentFini.Json -> exportApiEnvelopeToFile(export.enveloppe, export.nomFichier)
                    is ExportAlimentFini.Csv -> saveCsvFileForExport(export.texte, export.nomFichier)
                    is ExportAlimentFini.Pdf -> exportPdfDocument(DocumentType.FICHE_ALIMENT, export.donnees, export.nomFichier)
                    null -> false
                }
                if (ecrit) viewModel.signalerExport(options.nom)
                if (ecrit || export == null) onDismiss()
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                viewModel.signalerEchecExport(e)
                onDismiss()
            } finally {
                enCours = false
            }
        }
    }

    DialogueAdaptatif(
            titre = translate("fabrication.exporterAlimentTitre"),
            onDismiss = onDismiss,
            boutons = {
                TextButton(onClick = onDismiss) { Text(translate("multiration.annuler")) }
                Button(
                        onClick = { exporter() }, enabled = !enCours && options.nom.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(backgroundColor = VetNutriColors.Primary, contentColor = VetNutriColors.OnPrimary)
                ) { Text(translate("fabrication.exporterBouton")) }
            }
    ) {
        ChampNomAliment(options)
        formats.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { format = f }) {
                RadioButton(selected = format == f, onClick = { format = f }, colors = RadioButtonDefaults.colors(selectedColor = VetNutriColors.Primary))
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text(translate("fabrication.format.${f.name}"), fontSize = 13.sp)
                    Text(translate("fabrication.format.${f.name}.aide"), fontSize = 11.sp, color = couleurDiscrete())
                }
            }
        }
        // Le format d'import CSV n'a pas de colonne pour la bibliographie
        ChampsFiche(options, r, avecPublications = format != FormatAlimentFini.TABLEUR)
    }
}
