package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.vetbrain.vetnutri_mp.Data.AnalyseBacteries
import fr.vetbrain.vetnutri_mp.Data.EtatObjectif
import fr.vetbrain.vetnutri_mp.Data.ObjectifReglementaire
import fr.vetbrain.vetnutri_mp.Data.ParametresFabrication
import fr.vetbrain.vetnutri_mp.Data.ProfilThermique
import fr.vetbrain.vetnutri_mp.Data.ReductionGerme
import fr.vetbrain.vetnutri_mp.Data.ResultatFabrication
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nomEtape
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombre
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombreReductions
import fr.vetbrain.vetnutri_mp.ViewModel.FabricationAlimentViewModel.Companion.nombreSignificatif

/** Ce que l'outil n'est pas : montré partout où il parle de sécurité sanitaire. */
@Composable
internal fun BandeauPedagogique() = Bandeau(translate("fabrication.bacteries.pedagogique"), AmbreAvertissement, Icons.Default.Warning)

/** Réduction des principales bactéries au point le plus froid du produit, et objectifs du règlement. */
@Composable
internal fun OngletBacteries(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, profil: ProfilThermique?, resultat: ResultatFabrication?) {
    BandeauPedagogique()
    if (profil == null) {
        Text(translate("fabrication.erreur.etapeInvalide"), fontSize = 13.sp, color = MaterialTheme.colors.error, modifier = Modifier.padding(16.dp))
        return
    }
    val revision by viewModel.revision.collectAsState()
    val analyse = remember(p, profil, resultat) { viewModel.bacteries(p, profil, resultat) }

    CarteResultat(translate("fabrication.bacteries.objectifs"), translate("fabrication.bacteries.categorie.${analyse.categorie.name}")) {
        analyse.objectifs.forEach { LigneObjectif(it) }
        Aide(translate("fabrication.bacteries.objectifsAide"))
    }
    CarteResultat(translate("fabrication.bacteries.titre"), translate("fabrication.bacteries.aide")) {
        analyse.germes.forEach { LigneGerme(it, profil) }
        if (analyse.etapesSeches.isNotEmpty())
            LigneEtat(Icons.Default.Info, translate("fabrication.bacteries.seches", analyse.etapesSeches.joinToString { "${it + 1}. ${nomEtape(profil.etapes[it])}" },
                    nombre(AnalyseBacteries.HUMIDITE_MINIMALE, 0)), couleurDiscrete())
        if (analyse.matieresPeuTraitees.isNotEmpty())
            LigneEtat(Icons.Default.Warning, translate("fabrication.bacteries.ajouteesApres", analyse.matieresPeuTraitees.joinToString()), AmbreAvertissement)
    }
    CarteResultat(translate("fabrication.bacteries.controle"), translate("fabrication.bacteries.controleAide")) {
        ChampContamination(viewModel, p, revision)
        Text(translate("fabrication.bacteries.controleResultat", petitNombre(analyse.salmonellesAttendues), petitNombre(analyse.risqueControle * 100.0)), fontSize = 13.sp)
    }
    Bandeau(translate("fabrication.bacteries.limites"), couleurDiscrete(), Icons.Default.Info)
}

@Composable
internal fun ChampContamination(viewModel: FabricationAlimentViewModel, p: ParametresFabrication, revision: Int) =
        ChampMesure(translate("fabrication.bacteries.contamination"), p.contaminationDepart, revision, Modifier.widthIn(max = 280.dp).fillMaxWidth(),
                invalide = !p.contaminationDepart.isFinite()) { v -> viewModel.modifier { it.copy(contaminationDepart = v ?: Double.NaN) } }

/** Un nombre trop petit pour être lu n'est pas écrit comme nul. */
private fun petitNombre(v: Double): String = if (v < 0.0001) "< 0.0001" else nombreSignificatif(v)

@Composable
private fun LigneObjectif(o: ObjectifReglementaire) {
    val (icone, couleur) = when (o.etat) {
        EtatObjectif.ATTEINT -> Icons.Default.CheckCircle to VertConforme
        EtatObjectif.NON_ATTEINT -> Icons.Default.Warning to RougeSeuils
        EtatObjectif.PAR_ANALYSE -> Icons.Default.Science to couleurDiscrete()
    }
    LigneEtat(icone, translate("fabrication.bacteries.etat.${o.etat.name}") + " · " + translate("fabrication.bacteries.objectif.${o.cle}", *o.arguments.toTypedArray()), couleur)
}

@Composable
private fun LigneGerme(g: ReductionGerme, profil: ProfilThermique) {
    val couleur = when (g.atteint) {
        true -> VertConforme
        false -> RougeSeuils
        null -> couleurDiscrete()
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(translate("fabrication.germe.${g.germe.name}"), fontSize = 13.sp)
                Text(g.objectif?.let { translate(if (g.atteint == null) "fabrication.bacteries.viseInconnu" else "fabrication.bacteries.vise", nombre(it, 1)) }
                        ?: translate(if (g.germe.spore) "fabrication.bacteries.sporeSansObjectif" else "fabrication.bacteries.sansObjectif"),
                        fontSize = 11.sp, color = couleurDiscrete())
            }
            Text(nombreReductions(g.total), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            if (g.atteint != null) Icon(if (g.atteint == true) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = translate(if (g.atteint == true) "fabrication.conformite.respecte" else "fabrication.conformite.manque"),
                    tint = couleur, modifier = Modifier.size(16.dp))
            else Spacer(Modifier.width(16.dp))
        }
        BarreGrandeur((g.total / (g.objectif ?: AnalyseBacteries.REDUCTIONS_MONTREES)).toFloat(), couleur)
        val etapes = g.parEtape.withIndex().filter { it.value >= 0.05 }
        if (etapes.isNotEmpty()) Text(etapes.joinToString(" · ") { (i, v) -> "${nomEtape(profil.etapes[i])} : ${nombreReductions(v)}" },
                fontSize = 11.sp, color = couleurDiscrete())
    }
}
