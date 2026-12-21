package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Card
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Administration.ElementATraiter
import fr.vetbrain.vetnutri_mp.Administration.FilePilotage
import fr.vetbrain.vetnutri_mp.Administration.MoisStatistiques
import fr.vetbrain.vetnutri_mp.Administration.PERIODES_STATISTIQUES
import fr.vetbrain.vetnutri_mp.Administration.SerieStatistique
import fr.vetbrain.vetnutri_mp.Administration.StatistiquesSite
import fr.vetbrain.vetnutri_mp.Administration.aTraiter
import fr.vetbrain.vetnutri_mp.Administration.csv
import fr.vetbrain.vetnutri_mp.Components.FlowRow
import fr.vetbrain.vetnutri_mp.ExcelPlatform.isCsvFileOperationsSupported
import fr.vetbrain.vetnutri_mp.ExcelPlatform.saveCsvFileForExport
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.dateHeureIsoLisible
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation
import fr.vetbrain.vetnutri_mp.ViewModel.AdministrationSiteViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.EcranAdministration
import kotlinx.coroutines.launch

/**
 * Libellé d'un indicateur du pilotage, commun à l'écran et à l'export CSV. Les répartitions
 * reprennent les libellés des autres onglets (statut d'un compte, type de compte, état d'une
 * proposition) ; le reste est sous `admin.pilotage.…`.
 */
internal fun libellePilotage(cle: String): String {
    val valeur = cle.substringAfter('.')
    return when (cle.substringBefore('.')) {
        "statut" -> libelle("admin.comptes.statut", valeur)
        "profession" -> libelle("web.inscription.profession", valeur)
        "espace" -> if (valeur == "personal") translate("sync.espace.type.personal") else libelle("organisation.type", valeur)
        "proposition" -> libelle("admin.propositions.statut", valeur)
        "examen" -> libelle("admin.pilotage.examen", valeur)
        else -> translate("admin.pilotage.$cle")
    }
}

/**
 * Onglet « Pilotage » de l'administration : ce qui attend une décision (chaque file ouvre son
 * onglet par [onOuvrir]), chiffres clés, évolution par mois et répartitions. Le relevé ne
 * contient que des nombres ; il s'exporte en CSV.
 */
@Composable
internal fun OngletPilotage(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration, onOuvrir: (FilePilotage) -> Unit) {
    if (ecran.statistiquesIndisponibles) {
        Text(translate("admin.pilotage.indisponible"), color = discretAdmin())
        return
    }
    val releve = ecran.statistiques ?: return
    val scope = rememberCoroutineScope()

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
                translate("admin.pilotage.releveDu", dateHeureIsoLisible(releve.generatedAt)),
                style = MaterialTheme.typography.caption, color = discretAdmin(), modifier = Modifier.weight(1f)
        )
        if (isCsvFileOperationsSupported()) {
            TextButton(onClick = {
                scope.launch {
                    try {
                        saveCsvFileForExport(
                                releve.csv { libellePilotage(it) },
                                "vetnutri_pilotage_${releve.generatedAt.orEmpty().take(10)}.csv"
                        )
                    } catch (e: Exception) {
                        e.rethrowIfCancellation()
                        AppLog.w("Pilotage", "Export CSV impossible : ${e.message}")
                    }
                }
            }) {
                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(translate("admin.pilotage.exporter"))
            }
        }
    }

    CarteAdmin(translate("admin.pilotage.aTraiter"), translate("admin.pilotage.aTraiter.aide")) {
        val files = releve.aTraiter()
        if (files.isEmpty()) {
            Text(translate("admin.pilotage.rien"), style = MaterialTheme.typography.body2, color = discretAdmin())
        }
        files.forEachIndexed { i, element ->
            if (i > 0) Divider()
            LigneATraiter(element) { onOuvrir(element.file) }
        }
    }

    FlowRow(mainAxisSpacing = AppSizes.paddingSmall, crossAxisSpacing = AppSizes.paddingSmall) {
        Tuile(releve.accounts.actifs.toString(), translate("admin.pilotage.cle.comptes"))
        Tuile(releve.accounts.active30.toString(), translate("admin.pilotage.comptes.actifs30"))
        Tuile(releve.workspaces.active30.toString(), translate("admin.pilotage.espaces.actifs30"))
        Tuile(((releve.workspaces.byType["cabinet"] ?: 0) + (releve.workspaces.byType["ecole"] ?: 0)).toString(), translate("admin.pilotage.cle.organisations"))
        Tuile(releve.data.animals.toString(), translate("admin.pilotage.donnees.animaux"))
        Tuile(releve.data.consultations.toString(), translate("admin.pilotage.donnees.consultations"))
        Tuile(releve.catalog.version?.toString() ?: "—", translate("admin.pilotage.catalogue.version"))
    }

    CarteEvolution(viewModel, ecran, releve)

    CarteAdmin(translate("admin.pilotage.comptes"), translate("admin.pilotage.comptes.aide")) {
        Repartition("statut", releve.accounts.byStatus)
        Divider()
        SousTitre(translate("admin.pilotage.comptes.parType"))
        Repartition("profession", releve.accounts.byProfession)
        Divider()
        Indicateurs(
                "comptes.actifs7" to releve.accounts.active7.toString(),
                "comptes.actifs30" to releve.accounts.active30.toString(),
                "comptes.actifs90" to releve.accounts.active90.toString(),
                "comptes.jamais" to releve.accounts.neverLoggedIn.toString(),
                "comptes.admins" to releve.accounts.admins.toString(),
                "comptes.totp" to releve.accounts.totp.toString(),
                "comptes.invites" to releve.accounts.invitedOnly.toString(),
                "comptes.delai" to (releve.accounts.validationDelayHours?.let { translate("admin.pilotage.heures", it.toString()) } ?: "—")
        )
    }

    CarteAdmin(translate("admin.pilotage.espaces"), translate("admin.pilotage.espaces.aide")) {
        Repartition("espace", releve.workspaces.byType)
        Divider()
        Indicateurs(
                "espaces.actifs30" to releve.workspaces.active30.toString(),
                "espaces.membres" to releve.workspaces.organisationMembers.toString(),
                "espaces.etudiants" to releve.workspaces.students.toString(),
                "sessions.ouvertes" to releve.sessions.open.toString(),
                "sessions.durables" to releve.sessions.persistent.toString()
        )
    }

    CarteAdmin(translate("admin.pilotage.donnees"), translate("admin.pilotage.donnees.aide")) {
        Indicateurs(
                "donnees.animaux" to releve.data.animals.toString(),
                "donnees.troupeaux" to releve.data.herds.toString(),
                "donnees.consultations" to releve.data.consultations.toString(),
                "donnees.rations" to releve.data.rations.toString(),
                "donnees.aliments" to releve.data.personalFoods.toString(),
                "donnees.referentiels" to releve.data.personalReferences.toString()
        )
    }

    CarteAdmin(translate("admin.pilotage.catalogue")) {
        Indicateurs(
                "catalogue.version" to (releve.catalog.version?.toString() ?: "—"),
                "catalogue.publication" to (releve.catalog.publishedAt?.let { dateHeureIsoLisible(it) } ?: "—"),
                "catalogue.aliments" to releve.catalog.foods.toString(),
                "catalogue.referentiels" to releve.catalog.references.toString(),
                "catalogue.equations" to releve.catalog.equations.toString(),
                "catalogue.biblio" to releve.catalog.biblio.toString(),
                "catalogue.groupes" to releve.catalog.groups.toString()
        )
        Divider()
        SousTitre(translate("admin.propositions.titre"))
        Repartition("proposition", releve.catalog.proposalsByStatus)
    }

    CarteAdmin(translate("admin.pilotage.enseignement")) {
        SousTitre(translate("admin.pilotage.enseignement.examens", releve.teaching.examens.toString()))
        Repartition("examen", releve.teaching.examsByStatus)
        Divider()
        Indicateurs(
                "enseignement.copies" to releve.teaching.submissions.toString(),
                "enseignement.notees" to releve.teaching.gradedSubmissions.toString(),
                "enseignement.cas" to releve.teaching.cases.toString(),
                "enseignement.casOuverts" to releve.teaching.openCases.toString(),
                "enseignement.casVivants" to releve.teaching.liveCases.toString(),
                "enseignement.commentaires" to releve.teaching.caseComments.toString(),
                "enseignement.depots" to releve.teaching.dropboxes.toString()
        )
    }

    CarteAdmin(translate("admin.pilotage.recherche")) {
        Indicateurs(
                "recherche.accords" to releve.research.consentingWorkspaces.toString(),
                "recherche.oppositions" to releve.research.optOuts.toString(),
                "recherche.extractions" to releve.research.exports.toString()
        )
    }
}

/** Une file d'attente : libellé, ancienneté du plus ancien élément, nombre et bouton vers son onglet. */
@Composable
private fun LigneATraiter(element: ElementATraiter, onOuvrir: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
        Text(
                element.nombre.toString(),
                style = MaterialTheme.typography.h6, fontWeight = FontWeight.Bold,
                color = if (element.file.decision) VetNutriColors.Primary else discretAdmin(),
                modifier = Modifier.widthIn(min = 36.dp), textAlign = TextAlign.End
        )
        Column(Modifier.weight(1f)) {
            Text(translate("admin.pilotage.attente.${element.file.cle}"), style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
            val anciennete = when (val jours = element.jours) {
                null -> null
                0 -> translate("admin.pilotage.depuis.aujourdhui")
                else -> translate("admin.pilotage.depuis", jours.toString())
            }
            if (anciennete != null) {
                Text(
                        anciennete, style = MaterialTheme.typography.caption,
                        // Une décision qui attend depuis plus d'une semaine se signale.
                        color = if (element.file.decision && (element.jours ?: 0) > JOURS_ALERTE) VetNutriColors.Error else discretAdmin()
                )
            }
        }
        OutlinedButton(onClick = onOuvrir) { Text(translate("admin.propositions.ouvrir")) }
    }
}

/** Ancienneté, en jours, au-delà de laquelle une file en attente de décision est signalée. */
private const val JOURS_ALERTE = 7

@Composable
internal fun Tuile(valeur: String, libelle: String) {
    Card(elevation = 0.dp, border = BorderStroke(1.dp, VetNutriColors.Primary.copy(alpha = 0.25f))) {
        Column(Modifier.width(150.dp).padding(10.dp)) {
            Text(valeur, style = MaterialTheme.typography.h5, fontWeight = FontWeight.Bold, color = VetNutriColors.PrimaryVariant)
            Text(libelle, style = MaterialTheme.typography.caption, color = discretAdmin())
        }
    }
}

@Composable
private fun SousTitre(texte: String) {
    Text(texte, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
}

/** Lignes « indicateur : valeur » ; les clés sont celles de [libellePilotage]. */
@Composable
private fun Indicateurs(vararg lignes: Pair<String, String>) {
    lignes.forEach { (cle, valeur) ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            Text(libellePilotage(cle), style = MaterialTheme.typography.body2, modifier = Modifier.weight(1f))
            Text(valeur, style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium)
        }
    }
}

/** Répartition en barres horizontales, à l'échelle de la plus grande valeur. */
@Composable
private fun Repartition(prefixe: String, valeurs: Map<String, Int>) {
    val maximum = valeurs.values.maxOrNull()?.takeIf { it > 0 } ?: 1
    valeurs.forEach { (cle, nombre) ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSizes.paddingSmall)) {
            Text(libellePilotage("$prefixe.$cle"), style = MaterialTheme.typography.body2, modifier = Modifier.width(150.dp))
            Box(Modifier.weight(1f).height(10.dp)) {
                if (nombre > 0) {
                    Box(
                            Modifier.fillMaxWidth(nombre.toFloat() / maximum).fillMaxHeight()
                                    .clip(RoundedCornerShape(3.dp)).background(VetNutriColors.Primary.copy(alpha = 0.7f))
                    )
                }
            }
            Text(
                    nombre.toString(), style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium,
                    modifier = Modifier.widthIn(min = 40.dp), textAlign = TextAlign.End
            )
        }
    }
}

/** Créations par mois : série et période au choix, une barre par mois. */
@Composable
private fun CarteEvolution(viewModel: AdministrationSiteViewModel, ecran: EcranAdministration, releve: StatistiquesSite) {
    var serie by remember { mutableStateOf(SerieStatistique.INSCRIPTIONS) }
    CarteAdmin(translate("admin.pilotage.evolution"), translate("admin.pilotage.evolution.aide")) {
        FiltreStatut(SerieStatistique.TOUTES, serie, "admin.pilotage.serie") { serie = it }
        FiltreStatut(PERIODES_STATISTIQUES.map { it.toString() }, ecran.periodeStatistiques.toString(), "admin.pilotage.periode") {
            viewModel.choisirPeriodeStatistiques(it.toInt())
        }
        BarresParMois(releve.series, serie)
        Text(
                translate("admin.pilotage.evolution.total", releve.series.sumOf { it.valeur(serie) }.toString(), releve.series.size.toString()),
                style = MaterialTheme.typography.caption, color = discretAdmin()
        )
    }
}

@Composable
private fun BarresParMois(mois: List<MoisStatistiques>, serie: String) {
    val maximum = mois.maxOfOrNull { it.valeur(serie) }?.takeIf { it > 0 } ?: 1
    Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom
    ) {
        mois.forEach { m ->
            val valeur = m.valeur(serie)
            Column(
                    Modifier.width(38.dp).semantics(mergeDescendants = true) { contentDescription = "${m.month} : $valeur" },
                    horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(valeur.toString(), style = MaterialTheme.typography.caption)
                Box(Modifier.height(HAUTEUR_BARRES).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                            Modifier.width(22.dp).fillMaxHeight(valeur.toFloat() / maximum)
                                    .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(VetNutriColors.Primary)
                    )
                }
                Divider()
                Text(moisCourt(m.month), style = MaterialTheme.typography.caption, color = discretAdmin(), maxLines = 1)
            }
        }
    }
}

private val HAUTEUR_BARRES = 110.dp

/** « 2026-12 » → « 12/26 ». */
internal fun moisCourt(mois: String): String {
    val annee = mois.substringBefore('-')
    val numero = mois.substringAfter('-', "")
    return if (annee.length == 4 && numero.length == 2) "$numero/${annee.takeLast(2)}" else mois
}
