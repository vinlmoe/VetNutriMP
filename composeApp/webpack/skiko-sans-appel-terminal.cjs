/*
 * Chargeur webpack pour skiko.mjs (version web, wasmJs).
 *
 * Safari 27.2 (WebKit) : une fois la fonction appelante optimisée, un argument flottant valant
 * 0 ou 1 passé à WebAssembly par un appel terminal JavaScript arrive en NaN. skiko.mjs enveloppe
 * chaque export de Skia dans un tel appel :
 *
 *     export let f = (...a) => (f = loadedWasm._["f"])(...a)
 *
 * Compose mesure et dessine alors avec des valeurs fausses : page blanche, sans erreur en console.
 * Le chargeur réécrit ces enveloppes pour que l'appel ne soit plus en position terminale :
 *
 *     export let f = (...a) => { try { return (f = loadedWasm._["f"])(...a); } catch (e) { throw e; } }
 *
 * (un appel dans un bloc try n'est jamais terminal ; une variable intermédiaire ne suffit pas,
 * le minifieur la supprime et rétablit l'appel terminal).
 *
 * La construction échoue si aucune enveloppe n'est reconnue : une mise à jour de Skiko qui change
 * leur forme ne peut pas ramener la page blanche en silence. À retirer quand Safari est corrigé.
 */
const ENVELOPPE = /^export let ([A-Za-z0-9_$]+) = \(\.\.\.a\) => \(\1 = loadedWasm\._\["\1"\]\)\(\.\.\.a\)$/gm;

module.exports = function (source) {
    let nombre = 0;
    const resultat = source.replace(ENVELOPPE, (_, nom) => {
        nombre++;
        return `export let ${nom} = (...a) => { try { return (${nom} = loadedWasm._["${nom}"])(...a); } catch (e) { throw e; } }`;
    });
    if (nombre === 0) {
        throw new Error('skiko-sans-appel-terminal : aucune enveloppe reconnue dans skiko.mjs ' +
            '(forme changée ? voir composeApp/webpack/skiko-sans-appel-terminal.cjs).');
    }
    const restantes = (resultat.match(/^export let .*=> \(.*\)\(\.\.\.a\)$/gm) || []).length;
    if (restantes > 0) {
        throw new Error(`skiko-sans-appel-terminal : ${restantes} enveloppe(s) de forme inconnue dans skiko.mjs.`);
    }
    return resultat;
};
