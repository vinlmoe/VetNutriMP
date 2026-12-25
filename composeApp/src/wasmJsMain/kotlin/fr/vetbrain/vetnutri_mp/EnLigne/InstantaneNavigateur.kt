package fr.vetbrain.vetnutri_mp.EnLigne

import fr.vetbrain.vetnutri_mp.Localization.translate
import kotlin.js.Promise
import kotlinx.coroutines.await

// Instantané de la base partagée lu par le navigateur : le texte (50 Mo une fois décompressé) est
// gardé côté JavaScript le temps que CatalogueEnLigne construise ses index, passé à Kotlin par
// morceaux d'environ 1 Mo (jamais une seule chaîne de 45 Mo), puis libéré. Le navigateur garde le
// fichier compressé dans son cache HTTP et le revalide par l'ETag.

private fun telechargerInstantaneJs(): Promise<JsAny?> = js(
        """(async () => {
        const options = { credentials: 'same-origin', headers: { 'Accept': 'application/json' } };
        // Instantané allégé (sans les valeurs nutritionnelles, lues à la demande) ; un serveur
        // qui ne l'a pas encore (404) : instantané complet.
        let r = await fetch('/api/v1/catalog/snapshot?light=1', options);
        if (r.status === 404) { r = await fetch('/api/v1/catalog/snapshot', options); }
        if (r.status === 404) { return true; } // rien n'est encore publié
        if (!r.ok) { throw new Error('HTTP ' + r.status); }
        globalThis.__vetnutriInstantane = await r.text();
        return null;
    })()"""
)

/** Bornes [début, fin[ des lignes de [table] dans le texte, en « début:fin », ou chaîne vide. */
private fun bornesTableJs(table: String): String = js(
        """(() => {
        const t = globalThis.__vetnutriInstantane || '';
        const entete = '\n"' + table + '": [';
        let debut = t.indexOf(entete);
        if (debut < 0) { return ''; }
        debut += entete.length;
        if (t.charAt(debut) === ']') { return ''; }
        const fin = t.indexOf('\n]', debut);
        if (fin < 0) { return ''; }
        return debut + ':' + fin;
    })()"""
)

/** Morceau [debut, fin[ du texte, prolongé jusqu'à la fin de ligne (donne la position suivante). */
private fun morceauJs(debut: Int, taille: Int, fin: Int): String = js(
        """(() => {
        const t = globalThis.__vetnutriInstantane || '';
        let b = Math.min(debut + taille, fin);
        if (b < fin) { const n = t.indexOf('\n', b); b = (n < 0 || n > fin) ? fin : n + 1; }
        globalThis.__vetnutriSuivant = b;
        return t.substring(debut, b);
    })()"""
)

/** Fin du texte à partir de « "nutrientLabels" » (instantané allégé), ou chaîne vide. */
private fun finLibellesJs(): String = js(
        """(() => {
        const t = globalThis.__vetnutriInstantane || '';
        const i = t.lastIndexOf('\n}, "nutrientLabels":');
        return i < 0 ? '' : t.substring(i);
    })()"""
)

private fun suivantJs(): Int = js("globalThis.__vetnutriSuivant || 0")

private fun libererJs(): Unit = js("{ globalThis.__vetnutriInstantane = null; globalThis.__vetnutriSuivant = 0; }")

/** Lecture de l'instantané dans le navigateur (version web). */
class InstantaneNavigateur private constructor() : SourceInstantane {

    override suspend fun parcourir(table: String, action: (String) -> Unit) {
        val bornes = bornesTableJs(table).takeIf { it.isNotEmpty() } ?: return
        var debut = bornes.substringBefore(':').toInt()
        val fin = bornes.substringAfter(':').toInt()
        while (debut < fin) {
            val morceau = morceauJs(debut, TAILLE_MORCEAU, fin)
            val suivant = suivantJs()
            DecoupageInstantane.lignes(morceau, action)
            if (suivant <= debut) break
            debut = suivant
        }
    }

    override fun libellesNutritifs(): List<String>? =
            finLibellesJs().takeIf { it.isNotEmpty() }?.let { DecoupageInstantane.libellesNutritifs(it) }

    override fun liberer() = libererJs()

    companion object {
        private const val TAILLE_MORCEAU = 1 shl 20

        /** Télécharge l'instantané (cookie de session du navigateur, même origine). */
        suspend fun charger(): SourceInstantane {
            // Dit au catalogue de ne pas redemander à chaque lecture une base partagée qui n'existe pas
            if (telechargerInstantaneJs().await<JsAny?>() != null) {
                throw fr.vetbrain.vetnutri_mp.Sync.ApiException(404, "catalog_not_published", translate("web.basePartageeAbsente"))
            }
            return InstantaneNavigateur()
        }
    }
}
