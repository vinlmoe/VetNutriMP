package fr.vetbrain.vetnutri_mp.Modules

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import kotlin.io.encoding.Base64
import kotlin.math.ceil
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Polices de la page, posées par `main` : elles comprennent la police de secours (exposants, indices). */
internal object PolicesFigures {
    var resolveur: FontFamily.Resolver? = null
        set(value) {
            if (field === value) return
            field = value
            mesureur = value?.let { TextMeasurer(it, Density(1f), LayoutDirection.Ltr, cacheSize = 0) }
            largeurs.clear()
        }
    private var mesureur: TextMeasurer? = null
    private val largeurs = HashMap<Triple<String, Double, Boolean>, Double>()

    /** [echelle] : pixels par point. */
    fun mesurer(texte: String, corps: Double, gras: Boolean, echelle: Double): TextLayoutResult = checkNotNull(mesureur) { "Polices de la page non prêtes" }.measure(
        texte, TextStyle(fontFamily = FontFamily.SansSerif, fontSize = (corps * echelle).sp, fontWeight = if (gras) FontWeight.Bold else FontWeight.Normal),
        softWrap = false, maxLines = 1
    )

    /** Mesurée en grand : à la taille de la page, le navigateur arrondit chaque lettre. */
    fun largeur(texte: String, corps: Double, gras: Boolean): Double =
        largeurs.getOrPut(Triple(texte, corps, gras)) { mesurer(texte, corps, gras, FIN).multiParagraph.maxIntrinsicWidth / FIN }

    private const val FIN = 8.0
}

internal actual fun largeurDuTexte(texte: String, corps: Double, gras: Boolean): Double = PolicesFigures.largeur(texte, corps, gras)

internal actual fun FigureModule.enImage(pointsParPouce: Int): ImageBitmap {
    val echelle = pointsParPouce / 72.0
    val image = ImageBitmap(ceil(l * echelle).toInt(), ceil(h * echelle).toInt())
    val taille = Size(image.width.toFloat(), image.height.toFloat())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), taille) {
        drawRect(Color.White)
        ToileNavigateur(this, echelle, l, h).dessiner()
    }
    return image
}

internal actual fun copier(copie: Copie, fini: (Boolean) -> Unit) = when (copie) {
    is Copie.Image -> {
        val png = Image.makeFromBitmap(copie.figure.enImage(copie.pointsParPouce).asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)
        if (png == null) fini(false) else copierJs(Base64.encode(png.bytes), null, "", fini)
    }
    is Copie.Texte -> copierJs(null, copie.html, copie.texte, fini)
}

/**
 * Une image, ou un texte et sa mise en forme. L'écriture directe peut être refusée (page sans HTTPS, autorisation
 * retirée) : un texte passe alors par la commande de copie du navigateur, qu'une image n'a pas.
 */
private fun copierJs(png: String?, html: String?, texte: String, fini: (Boolean) -> Unit): Unit = js(
    """{
    const autrement = () => {
        if (png) { return false; }
        let pris = false;
        const poser = (e) => {
            e.preventDefault();
            e.stopImmediatePropagation();
            e.clipboardData.setData('text/plain', texte);
            if (html) { e.clipboardData.setData('text/html', html); }
            pris = true;
        };
        document.addEventListener('copy', poser, true);
        try { document.execCommand('copy'); } catch (e) { console.warn('Copie impossible', e); }
        document.removeEventListener('copy', poser, true);
        return pris;
    };
    try {
        const pieces = {};
        if (png) {
            const binaire = atob(png);
            const octets = new Uint8Array(binaire.length);
            for (let i = 0; i < binaire.length; i++) { octets[i] = binaire.charCodeAt(i); }
            pieces['image/png'] = new Blob([octets], { type: 'image/png' });
        } else {
            pieces['text/plain'] = new Blob([texte], { type: 'text/plain' });
            if (html) { pieces['text/html'] = new Blob([html], { type: 'text/html' }); }
        }
        navigator.clipboard.write([new ClipboardItem(pieces)]).then(() => fini(true), (e) => { console.warn('Copie directe refusée', e); fini(autrement()); });
    } catch (e) {
        console.warn('Copie directe impossible', e);
        fini(autrement());
    }
    }"""
)

/** Toile de Compose. [echelle] : pixels par point. */
private class ToileNavigateur(private val dessin: DrawScope, private val echelle: Double, largeur: Double, hauteur: Double) : Toile(largeur, hauteur) {
    private fun px(x: Double) = (x * echelle).toFloat()
    private fun point(x: Double, y: Double) = Offset(px(x), px(y))

    override fun ligneDeTexte(x: Double, y: Double, texte: String, corps: Double, couleur: Color, gras: Boolean, cale: Cale, debout: Boolean) {
        val mesure = PolicesFigures.mesurer(texte, corps, gras, echelle)
        val large = mesure.multiParagraph.maxIntrinsicWidth
        val debut = when (cale) {
            Cale.GAUCHE -> 0f
            Cale.CENTRE -> -large / 2
            Cale.DROITE -> -large
        }
        val centre = point(x, y)
        fun DrawScope.ecrire() = drawText(mesure, couleur, Offset(centre.x + debut, centre.y + px(corps * BASE) - mesure.firstBaseline))
        if (debout) dessin.rotate(-90f, centre) { ecrire() } else dessin.ecrire()
    }

    override fun chemin(points: List<Pair<Double, Double>>, couleur: Color, epaisseur: Double, tirets: Boolean) =
        dessin.drawPath(trace(points), couleur, style = trait(epaisseur, tirets))

    override fun rond(x: Double, y: Double, rayon: Double, fond: Color, bord: Color?, epaisseur: Double) {
        dessin.drawCircle(fond, px(rayon), point(x, y))
        if (bord != null) dessin.drawCircle(bord, px(rayon), point(x, y), style = trait(epaisseur))
    }

    override fun polygone(points: List<Pair<Double, Double>>, fond: Color, bord: Color?, epaisseur: Double) {
        val forme = trace(points).apply { close() }
        dessin.drawPath(forme, fond)
        if (bord != null) dessin.drawPath(forme, bord, style = trait(epaisseur))
    }

    private fun trace(points: List<Pair<Double, Double>>) = Path().apply {
        points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(px(x), px(y)) else lineTo(px(x), px(y)) }
    }

    private fun trait(epaisseur: Double, tirets: Boolean = false) = Stroke(
        px(epaisseur), join = StrokeJoin.Round, pathEffect = if (tirets) PathEffect.dashPathEffect(FloatArray(TIRETS.size) { px(TIRETS[it].toDouble()) }) else null
    )
}
