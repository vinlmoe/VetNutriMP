package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.Checkbox
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Administration.ESPECES_RECHERCHE
import fr.vetbrain.vetnutri_mp.Administration.ExtractionRecherche
import fr.vetbrain.vetnutri_mp.Administration.FormulaireExtraction
import fr.vetbrain.vetnutri_mp.Administration.ResultatExtraction
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.Recherche
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.ViewModel.AdministrationSiteViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EcranAdministration
import fr.vetbrain.vetnutri_mp.exportJsonToFile

/** Espèces d'une extraction, libellées. */
internal fun especesLisibles(especes: List<String>): String = especes.joinToString(", ") { libelle("admin.extraction.espece", it) }

/** Critères d'une extraction en une ligne : espèces, années, nombre minimal de consultations. */
internal fun criteresLisibles(extraction: ExtractionRecherche): String {
    val c = extraction.criteria
    return listOfNotNull(
            especesLisibles(c.species).takeIf { it.isNotEmpty() },
            if (c.yearFrom != null || c.yearTo != null) {
                translate("admin.extraction.criteres.annees", c.yearFrom?.toString() ?: "…", c.yearTo?.toString() ?: "…")
            } else null,
            if (c.minConsultations > 1) translate("admin.extraction.criteres.min", c.minConsultations.toString()) else null
    ).joinToString(" · ")
}

/**
 * Onglet « Recherche » de l'administration du site : extraction d'un jeu de données anonymisé,
 * journal des extractions, téléchargement d'un jeu et note de sa transmission à un chercheur.
 * Chaque action demande un code de double authentification frais, saisi dans un dialogue et
 * jamais gardé. Serveur réglé sur la ligne de commande seule : le journal reste lisible.
 */
@Composable
internal fun OngletRecherche(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration, recherche: String) {
    val journal = ecran.journalRecherche
    if (journal == null) {
        if (ecran.rechercheIndisponible) {
            Text(translate("admin.extraction.indisponible"), color = discretAdmin(), style = MaterialTheme.typography.body2)
        }
        return
    }

    // Jeu téléchargé : proposé une fois à l'enregistrement, puis oublié.
    ecran.jeuAEnregistrer?.let { jeu ->
        LaunchedEffect(jeu) {
            val enregistre = try {
                exportJsonToFile(jeu.contenu, jeu.nom)
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                AppLog.w("Recherche", "Enregistrement du jeu impossible : ${e.message}")
                false
            }
            viewModel.jeuEnregistre(enregistre, jeu.nom)
        }
    }

    var formulaire by remember { mutableStateOf(FormulaireExtraction()) }
    var codePourExtraction by remember { mutableStateOf(false) }
    var aTelecharger by remember { mutableStateOf<ExtractionRecherche?>(null) }
    var aTransmettre by remember { mutableStateOf<ExtractionRecherche?>(null) }
    val libre = !ecran.chargement && journal.webExport

    CarteAdmin(translate("admin.extraction.titre"), translate("admin.extraction.aide")) {
        if (!journal.webExport) {
            Text(translate("admin.extraction.ligneDeCommande"), color = VetNutriColors.Error, style = MaterialTheme.typography.body2)
        } else {
            FormulaireExtractionView(formulaire) { formulaire = it }
            val erreur = formulaire.erreur()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
                Button(onClick = { codePourExtraction = true }, enabled = libre && erreur == null) { Text(translate("admin.extraction.extraire")) }
                if (erreur != null) Text(translate(erreur), style = MaterialTheme.typography.caption, color = discretAdmin())
            }
        }
    }

    ecran.derniereExtraction?.let { RapportExtractionView(it) }

    CarteAdmin(translate("admin.extraction.journal"), translate("admin.extraction.journal.aide")) {
        if (journal.exports.isEmpty()) {
            Text(translate("admin.extraction.aucune"), color = discretAdmin(), style = MaterialTheme.typography.body2)
        }
        val extractions = journal.exports.filter { e ->
            Recherche.correspond(
                    recherche, e.purpose, e.id, e.sha256, dateHeureIsoLisible(e.createdAt), criteresLisibles(e),
                    e.transmissions.joinToString(" ") { it.commitmentRef }
            )
        }
        if (extractions.size < journal.exports.size) {
            Text(
                    translate("admin.recherche.resultat", extractions.size.toString(), journal.exports.size.toString()),
                    style = MaterialTheme.typography.caption, color = discretAdmin()
            )
        }
        extractions.forEachIndexed { i, extraction ->
            if (i > 0) Divider()
            LigneExtraction(extraction, libre && extraction.file != null, { aTelecharger = extraction }, { aTransmettre = extraction })
        }
    }

    if (codePourExtraction) {
        DialogueCodeRecherche(
                titre = translate("admin.extraction.extraire"),
                texte = translate("admin.extraction.confirmer.extraction", especesLisibles(ESPECES_RECHERCHE.filter { it in formulaire.especes })),
                confirmer = translate("admin.extraction.extraire"),
                onFermer = { codePourExtraction = false }
        ) { code ->
            viewModel.lancerExtraction(formulaire, code)
            codePourExtraction = false
        }
    }
    aTelecharger?.let { extraction ->
        DialogueCodeRecherche(
                titre = translate("admin.extraction.telecharger"),
                texte = translate("admin.extraction.telecharger.aide"),
                confirmer = translate("admin.extraction.telecharger"),
                onFermer = { aTelecharger = null }
        ) { code ->
            viewModel.telechargerJeu(extraction, code)
            aTelecharger = null
        }
    }
    aTransmettre?.let { extraction ->
        var destinataire by remember(extraction.id) { mutableStateOf("") }
        var engagement by remember(extraction.id) { mutableStateOf("") }
        var signeLe by remember(extraction.id) { mutableStateOf("") }
        DialogueCodeRecherche(
                titre = translate("admin.extraction.transmettre"),
                texte = translate("admin.extraction.transmettre.aide"),
                confirmer = translate("admin.extraction.transmettre"),
                complet = destinataire.trim().length >= 3 && engagement.isNotBlank() && signeLe.isNotBlank(),
                onFermer = { aTransmettre = null },
                champs = {
                    OutlinedTextField(
                            value = destinataire, onValueChange = { destinataire = it.take(500) },
                            label = { Text(translate("admin.extraction.destinataire")) }, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                            value = engagement, onValueChange = { engagement = it.take(255) }, singleLine = true,
                            label = { Text(translate("admin.extraction.engagement")) }, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                            value = signeLe, onValueChange = { signeLe = it.take(10) }, singleLine = true,
                            label = { Text(translate("admin.extraction.dateEngagement")) }, modifier = Modifier.fillMaxWidth()
                    )
                }
        ) { code ->
            viewModel.noterTransmission(extraction, destinataire, engagement, signeLe, code)
            aTransmettre = null
        }
    }
}

@Composable
private fun FormulaireExtractionView(formulaire: FormulaireExtraction, onChange: (FormulaireExtraction) -> Unit) {
    OutlinedTextField(
            value = formulaire.finalite, onValueChange = { onChange(formulaire.copy(finalite = it.take(2000))) },
            label = { Text(translate("admin.extraction.finalite")) }, minLines = 2, modifier = Modifier.fillMaxWidth()
    )
    Text(
            translate("admin.extraction.finalite.aide", formulaire.finalite.trim().length.toString()),
            style = MaterialTheme.typography.caption, color = discretAdmin()
    )
    Text(translate("admin.extraction.especes"), style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold)
    FlowRow(mainAxisSpacing = AppSizes.paddingSmall) {
        ESPECES_RECHERCHE.forEach { espece ->
            val cochee = espece in formulaire.especes
            val basculer = { onChange(formulaire.copy(especes = if (cochee) formulaire.especes - espece else formulaire.especes + espece)) }
            Row(Modifier.clickable(onClick = basculer).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = cochee, onCheckedChange = { basculer() })
                Text(libelle("admin.extraction.espece", espece), style = MaterialTheme.typography.body2)
            }
        }
    }
    FlowRow(mainAxisSpacing = AppSizes.paddingSmall, crossAxisSpacing = AppSizes.paddingSmall) {
        ChampNombre("admin.extraction.anneeDebut", formulaire.anneeDebut) { onChange(formulaire.copy(anneeDebut = it)) }
        ChampNombre("admin.extraction.anneeFin", formulaire.anneeFin) { onChange(formulaire.copy(anneeFin = it)) }
        ChampNombre("admin.extraction.consultationsMin", formulaire.consultationsMin) { onChange(formulaire.copy(consultationsMin = it)) }
        ChampNombre("admin.extraction.k", formulaire.k) { onChange(formulaire.copy(k = it)) }
    }
}

@Composable
private fun ChampNombre(cle: String, valeur: String, onChange: (String) -> Unit) {
    OutlinedTextField(
            value = valeur, onValueChange = { texte -> onChange(texte.filter { it.isDigit() }.take(4)) }, singleLine = true,
            label = { Text(translate(cle)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.widthIn(min = 150.dp, max = 240.dp)
    )
}

/** Rapport de l'extraction qui vient d'être faite : nombres et exclusions par motif. */
@Composable
private fun RapportExtractionView(resultat: ResultatExtraction) {
    val r = resultat.report
    CarteAdmin(translate("admin.extraction.rapport")) {
        listOf(
                "animaux" to r.animals, "consultations" to r.consultations, "espaces" to r.workspacesWithConsent,
                "races" to r.generalizedBreeds, "annees" to r.generalizedYears, "sterilises" to r.generalizedNeutered
        ).forEach { (cle, n) -> LigneNombre(translate("admin.extraction.rapport.$cle"), n) }
        Text(translate("admin.extraction.rapport.exclusions", r.excludedTotal.toString()), style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold)
        r.exclusions().filter { it.second > 0 }.forEach { (motif, n) -> LigneNombre(libelle("admin.extraction.motif", motif), n) }
        Empreinte(resultat.sha256)
    }
}

@Composable
private fun LigneNombre(libelle: String, nombre: Int) {
    Row(Modifier.fillMaxWidth()) {
        Text(libelle, style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
        Text(nombre.toString(), style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold)
    }
}

/** Empreinte du fichier, sélectionnable : le chercheur la compare à celle du fichier reçu. */
@Composable
private fun Empreinte(sha256: String?) {
    if (sha256.isNullOrEmpty()) return
    SelectionContainer { Text(translate("admin.extraction.empreinte", sha256), style = MaterialTheme.typography.caption, color = discretAdmin()) }
}

@Composable
private fun LigneExtraction(extraction: ExtractionRecherche, libre: Boolean, onTelecharger: () -> Unit, onTransmettre: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
                translate(
                        "admin.extraction.ligne", dateHeureIsoLisible(extraction.createdAt), extraction.animals.toString(),
                        extraction.excluded.toString(), extraction.k.toString()
                ),
                style = MaterialTheme.typography.body2, fontWeight = FontWeight.Bold
        )
        Text(extraction.purpose, style = MaterialTheme.typography.body2)
        Text(criteresLisibles(extraction), style = MaterialTheme.typography.caption, color = discretAdmin())
        Empreinte(extraction.sha256)
        extraction.transmissions.forEach { t ->
            Text(
                    translate("admin.extraction.transmission.ligne", dateHeureIsoLisible(t.transmittedAt), t.commitmentRef, t.commitmentSignedOn.orEmpty()),
                    style = MaterialTheme.typography.caption, color = VetNutriColors.PrimaryVariant
            )
        }
        FlowRow(mainAxisSpacing = AppSizes.paddingSmall) {
            OutlinedButton(onClick = onTelecharger, enabled = libre) { Text(translate("admin.extraction.telecharger")) }
            OutlinedButton(onClick = onTransmettre, enabled = libre) { Text(translate("admin.extraction.transmettre")) }
        }
    }
}

/**
 * Dialogue d'une action de recherche : explication, champs propres à l'action, puis le code de
 * double authentification. Le code ne vit que le temps du dialogue.
 */
@Composable
internal fun DialogueCodeRecherche(
        titre: String,
        texte: String,
        confirmer: String,
        onFermer: () -> Unit,
        complet: Boolean = true,
        champs: @Composable () -> Unit = {},
        onConfirmer: (String) -> Unit
) {
    var code by remember { mutableStateOf("") }
    AlertDialog(
            onDismissRequest = onFermer,
            title = { Text(titre) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(texte, style = MaterialTheme.typography.body2)
                    champs()
                    OutlinedTextField(
                            value = code, onValueChange = { code = it.take(64) }, singleLine = true,
                            label = { Text(translate("admin.extraction.code")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth()
                    )
                    Text(translate("admin.extraction.code.aide"), style = MaterialTheme.typography.caption, color = discretAdmin())
                }
            },
            confirmButton = { Button(onClick = { onConfirmer(code) }, enabled = complet && code.isNotBlank()) { Text(confirmer) } },
            dismissButton = { TextButton(onClick = onFermer) { Text(translate("general.cancel")) } }
    )
}
