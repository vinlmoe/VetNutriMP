package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class NatureCellule { INCHANGEE, MODIFIEE, AJOUTEE, RETIREE }

/**
 * Une case de la revue d'une proposition : une colonne de la fiche ([colonne]), ou une ligne
 * enfant entière (sa seule colonne de valeur dans [colonne] ; null : la ligne ne vaut que par
 * sa présence, comme une espèce). [avant] : fiche partagée actuelle ; [apres] : proposition.
 */
data class CelluleRevue(
        val index: Int,
        val table: String,
        /** Clé de la ligne dans sa table ; vide pour la ligne de la fiche. */
        val cle: String,
        val ligne: JsonObject,
        val colonne: String?,
        val avant: JsonElement?,
        val apres: JsonElement?,
        val nature: NatureCellule,
        /** Faux : la case ne s'écarte pas seule (colonne d'une fiche nouvelle). */
        val refusable: Boolean,
        /** Fiche partagée modifiée directement : une valeur inchangée se corrige aussi. */
        val editable: Boolean = false
) {
    val changee: Boolean get() = nature != NatureCellule.INCHANGEE

    /** La valeur proposée peut être retouchée par l'administrateur. */
    val retouchable: Boolean get() = colonne != null && (editable || nature == NatureCellule.MODIFIEE || nature == NatureCellule.AJOUTEE)
}

/** Décision de l'administrateur sur une case : retenue ou écartée, valeur retouchée ou non. */
data class DecisionCellule(val retenue: Boolean = true, val retouche: JsonElement? = null)

/**
 * Revue d'une proposition par l'administrateur : toute la fiche proposée, case par case, avec
 * la valeur actuelle en regard. Chaque écart se retient, s'écarte ou se retouche ; [contenu]
 * donne la fiche finale à accepter. Calcul pur, à partir de la proposition ([propose]) et de
 * ses écarts avec la fiche partagée.
 */
class RevueProposition(
        val table: String,
        val rowId: String,
        val propose: LignesFiche,
        val cellules: List<CelluleRevue>
) {
    /** Cases par table, dans l'ordre de la fiche ; les écarts d'abord dans une table enfant. */
    val parTable: List<Pair<String, List<CelluleRevue>>> =
            cellules.groupBy { it.table }.map { (t, c) -> t to c }

    val changees: List<CelluleRevue> = cellules.filter { it.changee }

    /** Cases qu'une décision peut toucher : les écarts, et toute valeur d'une fiche en édition. */
    private val decidables: List<CelluleRevue> = cellules.filter { it.changee || it.editable }

    private fun decision(decisions: Map<Int, DecisionCellule>, cellule: CelluleRevue): DecisionCellule =
            decisions[cellule.index] ?: DecisionCellule()

    /** Écarts à appliquer à la proposition pour obtenir la fiche décidée. */
    private fun corrections(decisions: Map<Int, DecisionCellule>): List<ChangementFiche> = decidables.mapNotNull { c ->
        val d = decision(decisions, c)
        val ecartee = c.refusable && !d.retenue
        val retouche = d.retouche?.takeIf { c.retouchable && !ComparaisonFiche.memeValeur(it, c.apres) }
        when {
            ecartee -> when (c.nature) {
                NatureCellule.MODIFIEE -> ChangementFiche(c.table, c.cle, NatureChangement.MODIFIEE, c.colonne, c.apres, c.avant)
                NatureCellule.AJOUTEE -> ChangementFiche(c.table, c.cle, NatureChangement.RETIREE, ligne = c.ligne)
                NatureCellule.RETIREE -> ChangementFiche(c.table, c.cle, NatureChangement.AJOUTEE, ligne = c.ligne)
                NatureCellule.INCHANGEE -> null
            }
            retouche != null -> ChangementFiche(c.table, c.cle, NatureChangement.MODIFIEE, c.colonne, c.apres, retouche)
            else -> null
        }
    }

    /** La fiche décidée diffère de la proposition (un écart écarté ou une valeur retouchée). */
    fun retouchee(decisions: Map<Int, DecisionCellule>): Boolean = corrections(decisions).isNotEmpty()

    /** Tous les écarts sont écartés : il ne reste rien à accepter (la proposition se refuse). */
    fun rienRetenu(decisions: Map<Int, DecisionCellule>): Boolean =
            changees.isNotEmpty() && changees.all { it.refusable && !decision(decisions, it).retenue }

    fun ecartees(decisions: Map<Int, DecisionCellule>): Int = changees.count { it.refusable && !decision(decisions, it).retenue }

    fun retouchees(decisions: Map<Int, DecisionCellule>): Int = decidables.count { c ->
        val d = decision(decisions, c)
        (!c.refusable || d.retenue) && d.retouche != null && c.retouchable && !ComparaisonFiche.memeValeur(d.retouche, c.apres)
    }

    /** Lignes de la fiche décidée. */
    fun lignes(decisions: Map<Int, DecisionCellule>): LignesFiche =
            ComparaisonFiche.appliquer(table, propose, corrections(decisions))

    /** Fiche décidée au format du serveur (`content` d'une acceptation avec retouche). */
    fun contenu(decisions: Map<Int, DecisionCellule>): JsonObject = buildJsonObject {
        put("table", table)
        put("rowId", rowId)
        put("rows", JsonObject(lignes(decisions).mapValues { (_, l) -> JsonArray(l) }))
    }

    companion object {
        /** Posées par le serveur pour chaque version (ou propres à une fiche personnelle) : une saisie serait ignorée. */
        private val COLONNES_DU_SERVEUR = setOf("version", "deprecated", "remplacePar", "RefRation")

        /** Fiche partagée [lignes] ouverte pour être corrigée case par case, sans proposition. */
        fun edition(table: String, rowId: String, lignes: LignesFiche): RevueProposition =
                construire(table, rowId, lignes, emptyList()).let { r ->
                    RevueProposition(table, rowId, lignes, r.cellules.map { it.copy(editable = it.colonne != null && it.colonne !in COLONNES_DU_SERVEUR) })
                }

        /**
         * Revue de [propose] dont [changements] sont les écarts avec la fiche partagée actuelle
         * (de l'actuelle vers la proposition ; pour une fiche nouvelle, tout est ajouté).
         */
        fun construire(table: String, rowId: String, propose: LignesFiche, changements: List<ChangementFiche>): RevueProposition {
            val modifiees = changements.filter { it.nature == NatureChangement.MODIFIEE }
                    .associateBy { Triple(it.table, it.cle, it.colonne) }
            val ajoutees = changements.filter { it.nature == NatureChangement.AJOUTEE }.map { it.table to it.cle }.toSet()
            val cellules = ArrayList<CelluleRevue>()
            fun ajouter(t: String, cle: String, ligne: JsonObject, colonne: String?, avant: JsonElement?, apres: JsonElement?,
                        nature: NatureCellule, refusable: Boolean) {
                cellules += CelluleRevue(cellules.size, t, cle, ligne, colonne, avant, apres, nature, refusable)
            }
            for (t in ComparaisonFiche.tables(table, propose)) {
                val definition = TablesSynchronisees.table(t)
                val horsValeur = definition?.cle.orEmpty() + definition?.colonnesIgnorees.orEmpty()
                val changes = ArrayList<() -> Unit>()
                val inchangees = ArrayList<() -> Unit>()
                for (ligne in propose[t].orEmpty()) {
                    val cle = ComparaisonFiche.cle(table, t, ligne)
                    val nouvelle = (t to cle) in ajoutees
                    val colonnes = ligne.keys.filter { it !in horsValeur }
                    if (t == table) {
                        // Ligne de la fiche : une case par colonne ; fiche nouvelle : rien ne s'écarte seul.
                        for (colonne in colonnes) {
                            val m = modifiees[Triple(t, cle, colonne)]
                            when {
                                nouvelle -> ajouter(t, cle, ligne, colonne, null, ligne[colonne], NatureCellule.AJOUTEE, false)
                                m != null -> ajouter(t, cle, ligne, colonne, m.avant, m.apres, NatureCellule.MODIFIEE, true)
                                else -> ajouter(t, cle, ligne, colonne, ligne[colonne], ligne[colonne], NatureCellule.INCHANGEE, false)
                            }
                        }
                        continue
                    }
                    val seule = colonnes.singleOrNull()
                    if (nouvelle) {
                        changes += { ajouter(t, cle, ligne, seule, null, seule?.let { ligne[it] }, NatureCellule.AJOUTEE, true) }
                    } else if (colonnes.isEmpty()) {
                        inchangees += { ajouter(t, cle, ligne, null, null, null, NatureCellule.INCHANGEE, false) }
                    } else {
                        for (colonne in colonnes) {
                            val m = modifiees[Triple(t, cle, colonne)]
                            if (m != null) changes += { ajouter(t, cle, ligne, colonne, m.avant, m.apres, NatureCellule.MODIFIEE, true) }
                            else inchangees += { ajouter(t, cle, ligne, colonne, ligne[colonne], ligne[colonne], NatureCellule.INCHANGEE, false) }
                        }
                    }
                }
                for (c in changements) {
                    if (c.table != t || c.nature != NatureChangement.RETIREE) continue
                    val ligne = c.ligne ?: continue
                    val seule = ligne.keys.filter { it !in horsValeur }.singleOrNull()
                    changes += { ajouter(t, c.cle, ligne, seule, seule?.let { ligne[it] }, null, NatureCellule.RETIREE, t != table) }
                }
                changes.forEach { it() }
                inchangees.forEach { it() }
            }
            return RevueProposition(table, rowId, propose, cellules)
        }

        /**
         * Valeur saisie par l'administrateur pour une colonne dont [modele] est la valeur connue
         * (proposée, sinon actuelle) : un nombre reste un nombre, un texte un texte ; null si la
         * saisie ne convient pas (texte dans une colonne numérique).
         */
        fun valeurSaisie(texte: String, modele: JsonElement?): JsonElement? {
            val m = (modele as? JsonPrimitive)?.takeIf { it !is JsonNull }
            if (m != null && !m.isString) {
                val n = texte.trim().replace(",", ".")
                n.toLongOrNull()?.let { return JsonPrimitive(it) }
                return n.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { JsonPrimitive(it) }
            }
            if (m == null && texte.isBlank()) return JsonNull
            return JsonPrimitive(texte)
        }
    }
}
