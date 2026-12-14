package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Utils.AppLog
import fr.vetbrain.vetnutri_mp.Utils.rethrowIfCancellation

/**
 * Instantané de la base partagée (`GET /api/v1/catalog/snapshot`), lu table par table.
 *
 * Le format écrit une ligne de table par ligne de texte, sous l'en-tête `"TABLE": [` (voir
 * `server/README.md`, « Instantané ») : [CatalogueEnLigne] parcourt chaque table une fois pour
 * construire ses index, puis appelle [liberer] (le texte, 50 Mo, n'est pas gardé).
 */
interface SourceInstantane {
    /** Appelle [action] pour chaque ligne de texte de [table] (rien si la table est absente). */
    suspend fun parcourir(table: String, action: (String) -> Unit)

    /** Le texte n'est plus utile : la source peut le libérer. */
    fun liberer() {}
}

/** Découpage du texte de l'instantané (commun au navigateur et aux tests). */
object DecoupageInstantane {
    /** Bornes [début, fin[ du texte des lignes de [table] dans [texte], ou null. */
    fun bornes(texte: String, table: String): Pair<Int, Int>? {
        val entete = "\"$table\": ["
        var debut = texte.indexOf("\n$entete")
        if (debut < 0) return null
        debut += entete.length + 1
        if (texte.startsWith("]", debut)) return debut to debut
        val fin = texte.indexOf("\n]", debut)
        return if (fin < 0) null else debut to fin
    }

    /** Lignes `{…}` d'un morceau de texte (séparateurs et lignes vides ignorés). */
    fun lignes(morceau: String, action: (String) -> Unit) {
        var i = 0
        val n = morceau.length
        while (i < n) {
            var fin = morceau.indexOf('\n', i)
            if (fin < 0) fin = n
            var a = i
            var b = fin
            while (a < b && morceau[a].isWhitespace()) a++
            while (b > a && (morceau[b - 1].isWhitespace() || morceau[b - 1] == ',')) b--
            if (b > a && morceau[a] == '{') action(morceau.substring(a, b))
            i = fin + 1
        }
    }
}

/** Instantané déjà lu en texte (tests, ou téléchargé par [ClientApiEnLigne.instantaneTexte]). */
class InstantaneTexte(texte: String) : SourceInstantane {
    private var texte: String? = texte

    override suspend fun parcourir(table: String, action: (String) -> Unit) {
        val t = texte ?: return
        val (debut, fin) = DecoupageInstantane.bornes(t, table) ?: return
        try {
            DecoupageInstantane.lignes(t.substring(debut, fin), action)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            AppLog.w("InstantaneTexte", "Table $table illisible : ${e.message}")
        }
    }

    override fun liberer() {
        texte = null
    }
}
