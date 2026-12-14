package fr.vetbrain.vetnutri_mp.Export

/**
 * Assainit le HTML brut d'un conseil ([TextBlock.RawHtml]) avant de l'insérer dans un compte rendu.
 *
 * Ce HTML peut avoir été écrit par quelqu'un d'autre : conseil de la base partagée, d'un groupe,
 * d'un collègue du même espace, ou venu d'un fichier JSON importé. Il est affiché dans l'aperçu
 * (vue web d'iOS et d'Android), imprimé et converti en PDF. Seule une liste fermée de balises et
 * d'attributs de mise en forme passe : texte, listes, tableaux, images embarquées (`data:`) et
 * graphiques SVG produits par l'application. Tout le reste est retiré :
 *  - `script`, `style`, `iframe`, `object`… avec leur contenu ;
 *  - les attributs d'événement (`onclick`…), `href`, et tout `src` qui n'est pas une image `data:` ;
 *  - dans `style`, `fill` et `stroke`, toute valeur qui charge une ressource (`url(`, `image-set(`,
 *    `@import`, adresse `http`…).
 * Le résultat ne contient donc ni script ni adresse externe.
 */
object AssainisseurHtml {

    private val balisesPermises = setOf(
            "div", "span", "p", "br", "hr", "b", "strong", "i", "em", "u", "s", "del", "sub", "sup", "small",
            "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "blockquote", "pre", "code",
            "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption", "colgroup", "col", "img",
            "svg", "g", "line", "rect", "circle", "ellipse", "path", "polyline", "polygon", "text", "tspan"
    )

    /** Balises retirées avec tout ce qu'elles contiennent. */
    private val balisesRetireesAvecContenu = setOf(
            "script", "style", "iframe", "object", "noscript", "template", "title", "head",
            "textarea", "select", "math", "foreignobject", "frameset", "applet", "xmp", "noembed", "noframes"
    )

    private val attributsPermis = setOf(
            "class", "style", "colspan", "rowspan", "align", "valign", "width", "height", "border",
            "cellpadding", "cellspacing", "lang", "dir", "alt", "src",
            "x", "y", "x1", "y1", "x2", "y2", "cx", "cy", "r", "rx", "ry", "d", "points", "dx", "dy",
            "fill", "stroke", "stroke-width", "stroke-dasharray", "stroke-linecap", "stroke-linejoin",
            "opacity", "fill-opacity", "stroke-opacity", "transform", "viewbox", "xmlns", "version",
            "preserveaspectratio", "font-family", "font-size", "font-weight", "font-style",
            "text-anchor", "dominant-baseline"
    )

    private const val XMLNS_SVG = "http://www.w3.org/2000/svg"
    private val imageEmbarquee = Regex("^data:image/(png|jpeg|jpg|gif|webp);base64,[A-Za-z0-9+/=\\s]*$")
    private val motsInterditsDansUnStyle = listOf(
            "url(", "image-set(", "image(", "cross-fade(", "element(", "src(", "expression", "@import",
            "javascript:", "behavior", "-moz-binding", "http:", "https:", "//", "<", ">"
    )

    fun assainir(html: String): String {
        val sortie = StringBuilder(html.length)
        var i = 0
        while (i < html.length) {
            val c = html[i]
            if (c != '<') {
                sortie.append(c)
                i++
                continue
            }
            // Commentaire, déclaration, instruction de traitement : retirés.
            if (html.startsWith("<!--", i)) {
                val fin = html.indexOf("-->", i + 4)
                i = if (fin < 0) html.length else fin + 3
                continue
            }
            if (i + 1 < html.length && (html[i + 1] == '!' || html[i + 1] == '?')) {
                val fin = html.indexOf('>', i)
                i = if (fin < 0) html.length else fin + 1
                continue
            }
            val balise = lireBalise(html, i)
            if (balise == null) {
                // « < » qui n'ouvre pas une balise : du texte.
                sortie.append("&lt;")
                i++
                continue
            }
            i = balise.fin
            val nom = balise.nom.lowercase()
            if (nom in balisesRetireesAvecContenu) {
                if (!balise.fermante && !balise.autoFermante) i = apresFermeture(html, i, nom)
                continue
            }
            if (nom !in balisesPermises) continue
            if (balise.fermante) {
                sortie.append("</").append(nom).append('>')
                continue
            }
            sortie.append('<').append(nom)
            for ((nomAttribut, valeur) in balise.attributs) {
                val permis = valeurPermise(nom, nomAttribut.lowercase(), valeur) ?: continue
                sortie.append(' ').append(nomAttribut).append("=\"").append(echapperAttribut(permis)).append('"')
            }
            sortie.append(if (balise.autoFermante) " />" else ">")
        }
        return sortie.toString()
    }

    /** Couleur d'un texte mis en forme : hexadécimale, nom simple ou `rgb(…)` ; null sinon. */
    fun couleurSure(couleur: String?): String? {
        val c = couleur?.trim() ?: return null
        return if (couleurPermise.matches(c)) c else null
    }

    private val couleurPermise = Regex("^(#[0-9a-fA-F]{3,8}|[a-zA-Z]{1,30}|rgba?\\([0-9., %]{1,40}\\))$")

    private class Balise(
            val nom: String,
            val fermante: Boolean,
            val autoFermante: Boolean,
            val attributs: List<Pair<String, String>>,
            val fin: Int
    )

    /** Lit la balise qui commence à [debut] (sur « < »), ou null si ce n'en est pas une. */
    private fun lireBalise(html: String, debut: Int): Balise? {
        var i = debut + 1
        val fermante = i < html.length && html[i] == '/'
        if (fermante) i++
        val debutNom = i
        while (i < html.length && (html[i].isLetterOrDigit() || html[i] == '-' || html[i] == ':')) i++
        if (i == debutNom || !html[debutNom].isLetter()) return null
        val nom = html.substring(debutNom, i)
        val attributs = mutableListOf<Pair<String, String>>()
        var autoFermante = false
        while (true) {
            while (i < html.length && html[i].isWhitespace()) i++
            if (i >= html.length) return null // balise jamais fermée
            if (html[i] == '>') return Balise(nom, fermante, autoFermante, attributs, i + 1)
            if (html[i] == '/') {
                autoFermante = true
                i++
                continue
            }
            autoFermante = false
            val debutAttribut = i
            while (i < html.length && !html[i].isWhitespace() && html[i] != '=' && html[i] != '>' && html[i] != '/') i++
            val nomAttribut = html.substring(debutAttribut, i)
            if (nomAttribut.isEmpty()) {
                i++ // caractère inattendu (« = » seul…) : ignoré
                continue
            }
            while (i < html.length && html[i].isWhitespace()) i++
            var valeur = ""
            if (i < html.length && html[i] == '=') {
                i++
                while (i < html.length && html[i].isWhitespace()) i++
                if (i >= html.length) return null
                if (html[i] == '"' || html[i] == '\'') {
                    val guillemet = html[i]
                    val finValeur = html.indexOf(guillemet, i + 1)
                    if (finValeur < 0) return null
                    valeur = html.substring(i + 1, finValeur)
                    i = finValeur + 1
                } else {
                    val debutValeur = i
                    while (i < html.length && !html[i].isWhitespace() && html[i] != '>') i++
                    valeur = html.substring(debutValeur, i)
                }
            }
            attributs += nomAttribut to valeur
        }
    }

    /** Position après la balise fermante de [nom] (fin du texte si elle manque). */
    private fun apresFermeture(html: String, depuis: Int, nom: String): Int {
        var i = depuis
        while (true) {
            val position = html.indexOf("</", i)
            if (position < 0) return html.length
            if (html.regionMatches(position + 2, nom, 0, nom.length, ignoreCase = true)) {
                val fin = html.indexOf('>', position)
                return if (fin < 0) html.length else fin + 1
            }
            i = position + 2
        }
    }

    /** Valeur à garder pour cet attribut, ou null s'il est retiré. */
    private fun valeurPermise(balise: String, attribut: String, valeur: String): String? {
        if (attribut !in attributsPermis) return null
        if (!attribut.all { it.isLetterOrDigit() || it == '-' }) return null
        val v = decoderEntites(valeur)
        return when (attribut) {
            "src" -> if (balise == "img" && imageEmbarquee.matches(v.trim())) v.trim() else null
            "xmlns" -> if (v.trim() == XMLNS_SVG) XMLNS_SVG else null
            "style", "fill", "stroke" -> if (styleSur(v)) v else null
            else -> v
        }
    }

    /** Faux si le style peut charger une ressource ou sortir de l'attribut. */
    private fun styleSur(style: String): Boolean {
        // Commentaires, barres obliques inverses (échappements CSS) et blancs retirés avant la recherche.
        val compact = style.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
                .filterNot { it == '\\' || it.isWhitespace() || it.code < 0x20 }
                .lowercase()
        return motsInterditsDansUnStyle.none { it in compact }
    }

    /** Entités décodées pour l'examen de la valeur (`&#106;avascript:` ne passe pas inaperçu). */
    private fun decoderEntites(valeur: String): String {
        if ('&' !in valeur) return valeur
        return entite.replace(valeur) { m ->
            val corps = m.groupValues[1]
            when {
                corps.startsWith("#x") || corps.startsWith("#X") -> corps.substring(2).toIntOrNull(16)?.let(::caractere)
                corps.startsWith("#") -> corps.substring(1).toIntOrNull()?.let(::caractere)
                else -> entitesNommees[corps.lowercase()]
            } ?: m.value
        }
    }

    private val entite = Regex("&(#[xX]?[0-9a-fA-F]{1,7}|[a-zA-Z]{2,8});?")
    private val entitesNommees = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "colon" to ":", "lpar" to "(", "rpar" to ")", "tab" to "\t", "newline" to "\n")

    private fun caractere(code: Int): String? =
            if (code in 1..0xFFFF) code.toChar().toString() else null

    private fun echapperAttribut(valeur: String): String =
            valeur.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
}
