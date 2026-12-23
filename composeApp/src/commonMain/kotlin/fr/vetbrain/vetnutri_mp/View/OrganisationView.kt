package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Tab
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import fr.vetbrain.vetnutri_mp.Components.AdaptiveTabRow
import fr.vetbrain.vetnutri_mp.Components.TopBarSimple
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Sync.EspaceApi
import fr.vetbrain.vetnutri_mp.Sync.SynchronisationService
import fr.vetbrain.vetnutri_mp.Theme.AppSizes
import fr.vetbrain.vetnutri_mp.ViewModel.ExamensEnLigneViewModel

/** Types d'espace partagé : clinique (gérée dans la section Organisation) et école (examens). */
object TypesOrganisation {
    const val CLINIQUE = "cabinet"
    const val ECOLE = "ecole"

    /** Le compte appartient-il à une clinique ? Alors la section s'appelle « Organisation ». */
    fun aUneClinique(espaces: List<EspaceApi>): Boolean = espaces.any { it.type == CLINIQUE }

    /** Un espace partagé à gérer : clinique ou école dont le compte est membre (un étudiant inscrit ne l'est pas). */
    fun aUneOrganisation(espaces: List<EspaceApi>): Boolean = espaces.any { it.type == CLINIQUE || it.type == ECOLE }

    /**
     * Les examens restent pour l'enseignement : membre d'une école, étudiant inscrit à une école
     * ([etudiant], connu après lecture des examens), ou compte sans clinique (comme avant).
     */
    fun avecExamens(espaces: List<EspaceApi>, etudiant: Boolean): Boolean =
            etudiant || espaces.any { it.type == ECOLE } || !aUneClinique(espaces)
}

/**
 * Section Organisation de la liste des animaux : la gestion des cliniques et des écoles du compte
 * (voir [GestionEspace]) et, pour l'enseignement, les examens en ligne. Membre d'une école sans
 * clinique : les examens d'abord, la gestion de l'établissement en second onglet. Sans aucun
 * espace partagé (étudiant inscrit), l'écran reste celui des examens.
 */
@Composable
fun OrganisationView(
        synchronisation: SynchronisationService,
        examensViewModel: ExamensEnLigneViewModel,
        onNavigateBack: () -> Unit,
        onOuvrirNotation: (String, String) -> Unit
) {
    val etat by synchronisation.etat.collectAsState()
    val examens by examensViewModel.ecran.collectAsState()
    val espaces = etat.espacesDisponibles
    val clinique = TypesOrganisation.aUneClinique(espaces)
    val avecExamens = TypesOrganisation.avecExamens(espaces, examens.ecoles.isNotEmpty())
    if (!TypesOrganisation.aUneOrganisation(espaces)) {
        ExamensEnLigneView(examensViewModel, onNavigateBack, onOuvrirNotation)
        return
    }
    // null : pas encore choisi ; l'onglet principal du compte
    var choix by rememberSaveable { mutableStateOf<String?>(null) }
    val onglets = when {
        !avecExamens -> listOf(ONGLET_ORGANISATION)
        clinique -> listOf(ONGLET_ORGANISATION, ONGLET_EXAMENS)
        else -> listOf(ONGLET_EXAMENS, ONGLET_ORGANISATION)
    }
    val onglet = choix?.takeIf { it in onglets } ?: onglets.first()
    // Une école seule s'appelle « Établissement » ; clinique seule « Clinique » ; les deux « Organisations »
    val cleOrganisation = when {
        !clinique -> "organisation.onglet.ecole"
        espaces.any { it.type == TypesOrganisation.ECOLE } -> "organisation.titre"
        else -> "organisation.onglet.clinique"
    }
    Column(Modifier.fillMaxSize()) {
        TopBarSimple(title = translate(if (clinique) "organisation.section.titre" else "examens.titre"), onNavigateBack = onNavigateBack) {
            if (onglet == ONGLET_EXAMENS) ActionsExamens(examensViewModel)
        }
        if (onglets.size > 1) {
            AdaptiveTabRow(selectedTabIndex = onglets.indexOf(onglet), tabCount = onglets.size) {
                onglets.forEach { o ->
                    Tab(selected = o == onglet, onClick = { choix = o }, text = {
                        Text(translate(if (o == ONGLET_EXAMENS) "organisation.onglet.examens" else cleOrganisation))
                    })
                }
            }
        }
        if (onglet == ONGLET_EXAMENS) {
            ContenuExamens(examensViewModel, onOuvrirNotation)
        } else {
            OrganisationsEnPage(
                    synchronisation, setOf(TypesOrganisation.CLINIQUE, TypesOrganisation.ECOLE),
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(AppSizes.paddingMedium).fillMaxWidth()
            )
        }
    }
}

private const val ONGLET_ORGANISATION = "organisation"
private const val ONGLET_EXAMENS = "examens"
