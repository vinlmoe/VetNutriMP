package fr.vetbrain.vetnutri_mp.Data

import fr.vetbrain.vetnutri_mp.Sync.TablesSynchronisees
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Lignes d'une fiche du catalogue (aliment, référentiel…) au format des lignes Room de la
 * synchronisation : table → lignes, la table de la fiche portant une seule ligne.
 */
typealias LignesFiche = Map<String, List<JsonObject>>

enum class NatureChangement { MODIFIEE, AJOUTEE, RETIREE }

/**
 * Un écart entre deux états d'une fiche : une colonne modifiée d'une ligne présente des deux
 * côtés ([colonne], [avant], [apres]), ou une ligne entière ajoutée ou retirée ([ligne]).
 * [cle] : clé de la ligne dans sa table ; vide pour la ligne de la fiche elle-même.
 */
data class ChangementFiche(
        val table: String,
        val cle: String,
        val nature: NatureChangement,
        val colonne: String? = null,
        val avant: JsonElement? = null,
        val apres: JsonElement? = null,
        val ligne: JsonObject? = null
)

/**
 * Comparaison de deux états d'une fiche du catalogue, et application d'une liste d'écarts à
 * un état : sert au résumé d'une demande de révision (ce que l'auteur a saisi) et à la revue
 * de l'administrateur (ce qu'il retient). Calcul pur, sans base ni réseau.
 */
object ComparaisonFiche {

    /** Tables d'une fiche de [racine] : la table elle-même puis ses tables enfants. */
    fun tables(racine: String, vararg etats: LignesFiche): List<String> {
        val connues = listOf(racine) + TablesSynchronisees.enfants(racine).map { it.nom }
        return (connues + etats.flatMap { it.keys }).distinct()
    }

    /** Colonnes de la clé de [table] ; vide pour une table inconnue. */
    fun colonnesCle(table: String): List<String> = TablesSynchronisees.table(table)?.cle.orEmpty()

    /** Colonnes qui ne se comparent pas : propres à l'appareil (`id` d'ESPECES_ALIMENTS). */
    private fun ignorees(table: String): Set<String> = TablesSynchronisees.table(table)?.colonnesIgnorees.orEmpty()

    /** Clé de [ligne] dans [table] ; vide pour la ligne de la fiche ([racine]). */
    fun cle(racine: String, table: String, ligne: JsonObject): String {
        if (table == racine) return ""
        val colonnes = colonnesCle(table).ifEmpty { ligne.keys.sorted() }
        return colonnes.joinToString("\u001F") { texte(ligne[it]) }
    }

    private fun texte(valeur: JsonElement?): String = when (valeur) {
        null, is JsonNull -> ""
        is JsonPrimitive -> valeur.content
        else -> valeur.toString()
    }

    /** Même valeur de colonne : absente et nulle se valent, `12` et `12.0` aussi. */
    fun memeValeur(a: JsonElement?, b: JsonElement?): Boolean {
        val videA = a == null || a is JsonNull
        val videB = b == null || b is JsonNull
        if (videA || videB) return videA && videB
        if (a is JsonPrimitive && b is JsonPrimitive) {
            if (a.isString != b.isString) return false
            if (!a.isString) {
                val x = a.doubleOrNull
                val y = b.doubleOrNull
                if (x != null && y != null) return x == y
            }
            return a.content == b.content
        }
        return a == b
    }

    /** Écarts pour passer de [avant] à [apres] (colonnes de clé et colonnes ignorées exclues). */
    fun comparer(racine: String, avant: LignesFiche, apres: LignesFiche): List<ChangementFiche> {
        val resultat = ArrayList<ChangementFiche>()
        for (table in tables(racine, avant, apres)) {
            val horsComparaison = ignorees(table) + colonnesCle(table)
            val a = avant[table].orEmpty().associateBy { cle(racine, table, it) }
            val b = apres[table].orEmpty().associateBy { cle(racine, table, it) }
            for ((cle, ligne) in b) {
                val ancienne = a[cle]
                if (ancienne == null) {
                    resultat += ChangementFiche(table, cle, NatureChangement.AJOUTEE, ligne = ligne)
                    continue
                }
                for (colonne in (ancienne.keys + ligne.keys).distinct()) {
                    if (colonne in horsComparaison) continue
                    if (memeValeur(ancienne[colonne], ligne[colonne])) continue
                    resultat += ChangementFiche(
                            table, cle, NatureChangement.MODIFIEE, colonne,
                            ancienne[colonne] ?: JsonNull, ligne[colonne] ?: JsonNull
                    )
                }
            }
            for ((cle, ligne) in a) {
                if (cle !in b) resultat += ChangementFiche(table, cle, NatureChangement.RETIREE, ligne = ligne)
            }
        }
        return resultat
    }

    /** L'écart qui annule [changement]. */
    fun inverse(changement: ChangementFiche): ChangementFiche = when (changement.nature) {
        NatureChangement.MODIFIEE -> changement.copy(avant = changement.apres, apres = changement.avant)
        NatureChangement.AJOUTEE -> changement.copy(nature = NatureChangement.RETIREE)
        NatureChangement.RETIREE -> changement.copy(nature = NatureChangement.AJOUTEE)
    }

    /**
     * [lignes] après [changements]. Une colonne modifiée d'une ligne absente est ignorée, une
     * ligne ajoutée remplace celle de même clé, une ligne retirée absente ne change rien : des
     * écarts calculés sur un autre état de la fiche s'appliquent sans erreur.
     */
    fun appliquer(racine: String, lignes: LignesFiche, changements: List<ChangementFiche>): LignesFiche {
        val resultat = LinkedHashMap<String, MutableList<JsonObject>>()
        for (table in tables(racine, lignes)) resultat[table] = lignes[table].orEmpty().toMutableList()
        for (c in changements) {
            val liste = resultat.getOrPut(c.table) { ArrayList() }
            val position = liste.indexOfFirst { cle(racine, c.table, it) == c.cle }
            when (c.nature) {
                NatureChangement.MODIFIEE -> {
                    val colonne = c.colonne ?: continue
                    if (position < 0) continue
                    liste[position] = JsonObject(liste[position] + (colonne to (c.apres ?: JsonNull)))
                }
                NatureChangement.AJOUTEE -> {
                    val ligne = c.ligne ?: continue
                    if (position < 0) liste += ligne else liste[position] = ligne
                }
                NatureChangement.RETIREE -> if (position >= 0) liste.removeAt(position)
            }
        }
        return resultat
    }
}
