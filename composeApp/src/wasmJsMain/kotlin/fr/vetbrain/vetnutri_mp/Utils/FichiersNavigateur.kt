package fr.vetbrain.vetnutri_mp.Utils

import fr.vetbrain.vetnutri_mp.Data.FichierJson
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.js.Promise
import kotlinx.coroutines.await

// Fichiers dans la version web : ouverture par un <input type="file"> (le navigateur ne donne que
// le contenu des fichiers choisis), enregistrement par téléchargement, impression d'un document
// HTML (« Enregistrer au format PDF » de la boîte d'impression du navigateur).

/**
 * Ouvre le sélecteur de fichiers ; la promesse donne le nombre de fichiers lus (gardés côté
 * JavaScript), ou -1 si l'utilisateur annule.
 */
private fun choisirFichiersJs(accepter: String, plusieurs: Boolean): Promise<JsNumber> = js(
        """new Promise((resolve) => {
        const entree = document.createElement('input');
        entree.type = 'file';
        if (accepter) { entree.accept = accepter; }
        entree.multiple = plusieurs;
        entree.style.display = 'none';
        document.body.appendChild(entree);
        let fini = false;
        entree.addEventListener('change', async () => {
            fini = true;
            const lus = [];
            for (const f of Array.from(entree.files || [])) {
                try { lus.push({ nom: f.name, texte: await f.text() }); } catch (e) { lus.push({ nom: f.name, texte: '' }); }
            }
            entree.remove();
            globalThis.__vetnutriFichiers = lus;
            resolve(lus.length);
        });
        entree.addEventListener('cancel', () => { if (!fini) { entree.remove(); resolve(-1); } });
        entree.click();
    })"""
)

private fun nomFichierJs(i: Int): String = js("((globalThis.__vetnutriFichiers || [])[i] || {}).nom || ''")

private fun texteFichierJs(i: Int): String = js("((globalThis.__vetnutriFichiers || [])[i] || {}).texte || ''")

private fun oublierFichiersJs(): Unit = js("{ globalThis.__vetnutriFichiers = undefined; }")

private fun choisirImageJs(): Promise<JsNumber> = js(
        """new Promise((resolve) => {
        const entree = document.createElement('input');
        entree.type = 'file';
        entree.accept = 'image/png,image/jpeg';
        entree.style.display = 'none';
        document.body.appendChild(entree);
        let fini = false;
        entree.addEventListener('change', async () => {
            fini = true;
            const f = (entree.files || [])[0];
            entree.remove();
            if (!f) { resolve(-1); return; }
            try {
                const octets = new Uint8Array(await f.arrayBuffer());
                let binaire = '';
                for (let i = 0; i < octets.length; i += 32768) { binaire += String.fromCharCode.apply(null, octets.subarray(i, i + 32768)); }
                globalThis.__vetnutriImage = btoa(binaire);
                resolve(1);
            } catch (e) { resolve(-1); }
        });
        entree.addEventListener('cancel', () => { if (!fini) { entree.remove(); resolve(-1); } });
        entree.click();
    })"""
)

private fun imageChoisieJs(): String = js("(() => { const v = globalThis.__vetnutriImage || ''; globalThis.__vetnutriImage = undefined; return v; })()")

/** Image PNG ou JPEG choisie par l'utilisateur, en base64 ; null s'il annule. */
suspend fun choisirImageBase64(): String? {
    if (choisirImageJs().await<JsNumber>().toInt() < 0) return null
    return imageChoisieJs().takeIf { it.isNotEmpty() }
}

/** Fichiers choisis par l'utilisateur ([accepter] : extensions, `.json`), ou null s'il annule. */
suspend fun choisirFichiers(accepter: String, plusieurs: Boolean): List<FichierJson>? {
    val nombre = choisirFichiersJs(accepter, plusieurs).await<JsNumber>().toInt()
    if (nombre < 0) return null
    return try {
        (0 until nombre).map { FichierJson(nomFichierJs(it), texteFichierJs(it)) }
    } finally {
        oublierFichiersJs()
    }
}

private fun telechargerBase64Js(base64: String, nomFichier: String, typeMime: String): Unit = js(
        """{
        const binaire = atob(base64);
        const octets = new Uint8Array(binaire.length);
        for (let i = 0; i < binaire.length; i++) { octets[i] = binaire.charCodeAt(i); }
        const blob = new Blob([octets], { type: typeMime });
        const lien = document.createElement('a');
        lien.href = URL.createObjectURL(blob);
        lien.download = nomFichier;
        document.body.appendChild(lien);
        lien.click();
        lien.remove();
        setTimeout(() => URL.revokeObjectURL(lien.href), 10000);
    }"""
)

/** Fait télécharger des octets (archive, image) sous le nom [nomFichier]. */
@OptIn(ExperimentalEncodingApi::class)
fun telechargerOctets(contenu: ByteArray, nomFichier: String, typeMime: String) =
        telechargerBase64Js(Base64.encode(contenu), nomFichier, typeMime)

/**
 * Imprime le document [html] dans un cadre caché de la page : la boîte d'impression du navigateur
 * propose « Enregistrer au format PDF ». Pas de nouvelle fenêtre (bloquée hors d'un clic). Cadre
 * isolé (`sandbox` sans `allow-scripts`) : le document peut contenir du HTML écrit par d'autres.
 */
fun imprimerHtml(html: String): Unit = js(
        """{
        const ancien = document.getElementById('vetnutri-impression');
        if (ancien) { ancien.remove(); }
        const cadre = document.createElement('iframe');
        cadre.id = 'vetnutri-impression';
        cadre.setAttribute('aria-hidden', 'true');
        // Sans allow-scripts : aucun script du document (conseils partagés, HTML brut) ne
        // s'exécute, même si la politique de sécurité du site manque.
        cadre.setAttribute('sandbox', 'allow-same-origin allow-modals');
        cadre.style.position = 'fixed';
        cadre.style.right = '0';
        cadre.style.bottom = '0';
        cadre.style.width = '0';
        cadre.style.height = '0';
        cadre.style.border = '0';
        cadre.onload = () => {
            setTimeout(() => {
                try {
                    // Le compte rendu (données de l'animal et du client) ne reste pas dans la
                    // page après l'impression : cadre retiré à la fermeture de la boîte.
                    cadre.contentWindow.addEventListener('afterprint', () => cadre.remove());
                    cadre.contentWindow.focus();
                    cadre.contentWindow.print();
                } catch (e) { console.warn(e); cadre.remove(); }
            }, 200);
        };
        cadre.srcdoc = html;
        document.body.appendChild(cadre);
    }"""
)

/** Retire le cadre d'impression s'il est encore là (fin de session). */
fun retirerCadreImpression(): Unit = js(
        """{
        const cadre = document.getElementById('vetnutri-impression');
        if (cadre) { cadre.remove(); }
    }"""
)
