package fr.vetbrain.vetnutri_mp.EnLigne

import kotlin.js.Promise
import kotlinx.coroutines.await
import kotlinx.serialization.json.JsonObject

// Instantané de la base partagée lu par le navigateur : le texte (50 Mo une fois décompressé)
// reste côté JavaScript, en mémoire le temps de la page ; seules les lignes demandées passent à
// Kotlin. Le navigateur garde le fichier compressé dans son cache HTTP et le revalide par l'ETag.

private fun telechargerInstantaneJs(): Promise<JsAny?> = js(
        """(async () => {
        const r = await fetch('/api/v1/catalog/snapshot', { credentials: 'same-origin', headers: { 'Accept': 'application/json' } });
        if (!r.ok) { throw new Error('HTTP ' + r.status); }
        globalThis.__vetnutriInstantane = await r.text();
        return null;
    })()"""
)

/** Texte des lignes de [table] (une ligne JSON par ligne de texte), filtré par [motif] s'il n'est pas vide. */
private fun lignesTableJs(table: String, motif: String): String = js(
        """(() => {
        const t = globalThis.__vetnutriInstantane || '';
        const entete = '\n"' + table + '": [';
        let debut = t.indexOf(entete);
        if (debut < 0) { return ''; }
        debut += entete.length;
        if (t.charAt(debut) === ']') { return ''; }
        const fin = t.indexOf('\n]', debut);
        if (fin < 0) { return ''; }
        if (!motif) { return t.substring(debut, fin); }
        const morceaux = [];
        let i = t.indexOf(motif, debut);
        while (i >= 0 && i < fin) {
            const a = t.lastIndexOf('\n', i) + 1;
            let b = t.indexOf('\n', i);
            if (b < 0 || b > fin) { b = fin; }
            morceaux.push(t.substring(a, b));
            i = t.indexOf(motif, b);
        }
        return morceaux.join('\n');
    })()"""
)

/** Lecture de l'instantané dans le navigateur (version web). */
class InstantaneNavigateur private constructor() : SourceInstantane {

    override suspend fun lignes(table: String): List<JsonObject> =
            DecoupageInstantane.decoder(lignesTableJs(table, "").lineSequence())

    override suspend fun lignesContenant(table: String, motif: String): List<JsonObject> =
            DecoupageInstantane.decoder(lignesTableJs(table, motif).lineSequence())

    companion object {
        /** Télécharge l'instantané (cookie de session du navigateur, même origine). */
        suspend fun charger(): SourceInstantane {
            telechargerInstantaneJs().await<JsAny?>()
            return InstantaneNavigateur()
        }
    }
}
