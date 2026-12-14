package fr.vetbrain.vetnutri_mp.View

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Data.ChangementFiche
import fr.vetbrain.vetnutri_mp.Data.ComparaisonFiche
import fr.vetbrain.vetnutri_mp.Data.NatureChangement
import fr.vetbrain.vetnutri_mp.Enumer.NutrientResolver
import fr.vetbrain.vetnutri_mp.Localization.translate
import fr.vetbrain.vetnutri_mp.Localization.translateEnum
import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import fr.vetbrain.vetnutri_mp.Theme.VetNutriColors
import fr.vetbrain.vetnutri_mp.View.SettingsSections.libelleTable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Nom lisible d'une colonne de fiche (`fiche.colonne.<colonne>`), ou le nom de la colonne. */
internal fun libelleColonneFiche(colonne: String): String =
        translate("fiche.colonne.$colonne").let { if (it == "fiche.colonne.$colonne") colonne else it }

/** Colonnes d'une ligne enfant qui portent une valeur (ni clé, ni colonne propre à l'appareil). */
internal fun colonnesDeValeur(table: String, ligne: JsonObject): List<String> {
    val definition = TablesSynchronisees.table(table)
    val exclues = definition?.cle.orEmpty() + definition?.colonnesIgnorees.orEmpty()
    return ligne.keys.filter { it !in exclues }
}

/**
 * Ce que désigne une ligne enfant d'une fiche : le nutriment d'une valeur nutritionnelle, sinon
 * les colonnes de sa clé hors lien vers la fiche (espèce, indication, référence citée…).
 */
internal fun libelleLigneFiche(table: String, ligne: JsonObject): String {
    val definition = TablesSynchronisees.table(table)
    val propres = definition?.cle.orEmpty().filter { it != definition?.parent?.colonne }
    val valeurs = propres.map { colonne -> (ligne[colonne] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content.orEmpty() }
    if (table == "NUTRIENT_VALUES") {
        val libelle = valeurs.firstOrNull().orEmpty()
        val nutriment = NutrientResolver.AllNutrientResolver(libelle)
        return nutriment?.let { "${it.translateEnum()} (${it.unite})" } ?: libelle
    }
    return valeurs.filter { it.isNotBlank() }.joinToString(" · ")
}

/** Un écart en une ligne : « Calcium (g) : 1.2 → 1.4 », « Ajout · Espèces · chat ». */
internal fun libelleChangement(racine: String, changement: ChangementFiche): String {
    val enTete = if (changement.table == racine) emptyList() else listOf(libelleTable(changement.table))
    return when (changement.nature) {
        NatureChangement.MODIFIEE -> {
            val colonne = changement.colonne.orEmpty()
            val ligne = changement.ligne?.let { libelleLigneFiche(changement.table, it) }
            val champ = (enTete + listOfNotNull(ligne?.takeIf { it.isNotBlank() }) +
                    listOfNotNull(libelleColonneFiche(colonne).takeIf { changement.table == racine || colonne != "value" }))
                    .joinToString(" · ")
            "$champ : ${valeurLisible(changement.avant)} → ${valeurLisible(changement.apres)}"
        }
        NatureChangement.AJOUTEE, NatureChangement.RETIREE -> {
            val ligne = changement.ligne ?: JsonObject(emptyMap())
            val valeur = ligne["value"]?.takeIf { it !is JsonNull }?.let { " : ${valeurLisible(it)}" }.orEmpty()
            val nature = translate(
                    if (changement.nature == NatureChangement.AJOUTEE) "admin.propositions.ligne.added" else "admin.propositions.ligne.removed"
            )
            (listOf(nature) + enTete + libelleLigneFiche(changement.table, ligne)).filter { it.isNotBlank() }.joinToString(" · ") + valeur
        }
    }
}

/**
 * Écarts où chaque modification porte la ligne qu'elle touche (pour la nommer) : [lignes] est
 * un état de la fiche qui contient ces lignes.
 */
internal fun avecLignes(racine: String, changements: List<ChangementFiche>, lignes: Map<String, List<JsonObject>>): List<ChangementFiche> =
        changements.map { c ->
            if (c.nature != NatureChangement.MODIFIEE || c.ligne != null) c
            else c.copy(ligne = lignes[c.table].orEmpty().firstOrNull { ComparaisonFiche.cle(racine, c.table, it) == c.cle })
        }

/** Résumé des corrections d'une fiche, une ligne par écart ([maximum] lignes au plus). */
@Composable
internal fun ResumeChangements(racine: String, changements: List<ChangementFiche>, modifier: Modifier = Modifier, maximum: Int = 40) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        changements.take(maximum).forEach { c ->
            Text(
                    libelleChangement(racine, c),
                    style = MaterialTheme.typography.caption,
                    color = if (c.nature == NatureChangement.RETIREE) VetNutriColors.Error else MaterialTheme.colors.onSurface
            )
        }
        if (changements.size > maximum) {
            Text(
                    translate("admin.propositions.lignesMasquees", (changements.size - maximum).toString()),
                    style = MaterialTheme.typography.caption
            )
        }
    }
}
