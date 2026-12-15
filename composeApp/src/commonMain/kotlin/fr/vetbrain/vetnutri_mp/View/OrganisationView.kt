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

    /**
     * Les examens restent pour l'enseignement : membre d'une école, étudiant inscrit à une école
     * ([etudiant], connu après lecture des examens), ou compte sans clinique (comme avant).
     */
    fun avecExamens(espaces: List<EspaceApi>, etudiant: Boolean): Boolean =
            etudiant || espaces.any { it.type == ECOLE } || !aUneClinique(espaces)
}

/**
 * Section Organisation de la liste des animaux : pour une clinique, sa gestion (nom, membres,
 * rôles, clés d'invitation) ; pour l'enseignement, les examens en ligne. Un compte qui relève des
 * deux a les deux onglets ; sans clinique, l'écran reste celui des examens.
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
    if (!clinique) {
        ExamensEnLigneView(examensViewModel, onNavigateBack, onOuvrirNotation)
        return
    }
    var onglet by rememberSaveable { mutableStateOf(0) }
    val ongletExamens = avecExamens && onglet == 1
    Column(Modifier.fillMaxSize()) {
        TopBarSimple(title = translate("organisation.section.titre"), onNavigateBack = onNavigateBack) {
            if (ongletExamens) ActionsExamens(examensViewModel)
        }
        if (avecExamens) {
            AdaptiveTabRow(selectedTabIndex = onglet, tabCount = 2) {
                Tab(selected = onglet == 0, onClick = { onglet = 0 }, text = { Text(translate("organisation.onglet.clinique")) })
                Tab(selected = onglet == 1, onClick = { onglet = 1 }, text = { Text(translate("organisation.onglet.examens")) })
            }
        }
        if (ongletExamens) {
            ContenuExamens(examensViewModel, onOuvrirNotation)
        } else {
            OrganisationsEnPage(
                    synchronisation, setOf(TypesOrganisation.CLINIQUE),
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(AppSizes.paddingMedium).fillMaxWidth()
            )
        }
    }
}
