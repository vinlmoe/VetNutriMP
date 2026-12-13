package fr.vetbrain.vetnutri_mp.Utils

// Fonctions du navigateur utilisées par la version web (interopérabilité Kotlin/Wasm ↔ JavaScript).

/** Origine de la page (`https://app.exemple.fr`) : l'API est sur la même origine. */
fun origineDuSite(): String = js("window.location.origin")

/** Langue préférée du navigateur (`fr-FR`, `en-US`…). */
fun langueDuNavigateur(): String = js("(navigator.language || 'fr')")

internal fun dateActuelleMs(): Double = js("Date.now()")

internal fun ouvrirAdresse(url: String): Unit = js("{ window.open(url, '_blank', 'noopener'); }")

internal fun copierDansPressePapiers(texte: String): Unit =
        js("{ if (navigator.clipboard) { navigator.clipboard.writeText(texte); } }")

/** Fait télécharger [contenu] au navigateur sous le nom [nomFichier] (export choisi par l'utilisateur). */
internal fun telechargerTexte(contenu: String, nomFichier: String, typeMime: String): Unit = js(
        """{
        const blob = new Blob([contenu], { type: typeMime });
        const lien = document.createElement('a');
        lien.href = URL.createObjectURL(blob);
        lien.download = nomFichier;
        document.body.appendChild(lien);
        lien.click();
        lien.remove();
        setTimeout(() => URL.revokeObjectURL(lien.href), 10000);
    }"""
)

internal fun estSousWindows(): Boolean = js("(navigator.userAgent || '').indexOf('Windows') >= 0")

/** Retire le message d'attente de `index.html` une fois l'interface affichée. */
fun masquerAttente(): Unit = js("{ const e = document.getElementById('attente'); if (e) { e.remove(); } }")
