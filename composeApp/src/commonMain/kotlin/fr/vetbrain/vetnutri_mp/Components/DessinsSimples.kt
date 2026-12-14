package fr.vetbrain.vetnutri_mp.Components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import fr.vetbrain.vetnutri_mp.Utils.CodeQr

/**
 * Camembert dessiné directement (parts dans le sens horaire à partir du haut). Remplace le
 * `PieChart` de KoalaPlot, qui ne dessine rien dans la version web.
 */
@Composable
fun Camembert(valeurs: List<Float>, couleurs: List<Color>, modifier: Modifier = Modifier) {
    Canvas(modifier.aspectRatio(1f)) {
        val total = valeurs.filter { it > 0f }.sum()
        if (total <= 0f) return@Canvas
        val cote = minOf(size.width, size.height)
        val coin = Offset((size.width - cote) / 2, (size.height - cote) / 2)
        var depart = -90f
        valeurs.forEachIndexed { i, valeur ->
            if (valeur <= 0f) return@forEachIndexed
            val angle = valeur / total * 360f
            drawArc(couleurs.getOrElse(i) { Color.Gray }, depart, angle, useCenter = true, topLeft = coin, size = Size(cote, cote))
            depart += angle
        }
    }
}

/**
 * Code QR de [texte], calculé sur le poste ([CodeQr]) et dessiné en noir sur blanc avec sa marge
 * de quatre modules. Rien n'est affiché si le texte est trop long pour un code.
 */
@Composable
fun CodeQrView(texte: String, description: String, modifier: Modifier = Modifier) {
    val matrice = remember(texte) { CodeQr.matrice(texte) } ?: return
    Canvas(modifier.aspectRatio(1f).semantics { contentDescription = description }) {
        val marge = 4
        // Modules de taille entière en pixels : pas de liseré gris entre deux modules.
        val module = kotlin.math.floor(minOf(size.width, size.height) / (matrice.size + 2 * marge))
        if (module < 1f) return@Canvas
        val cote = module * (matrice.size + 2 * marge)
        val origine = Offset(kotlin.math.floor((size.width - cote) / 2), kotlin.math.floor((size.height - cote) / 2))
        drawRect(Color.White, origine, Size(cote, cote))
        matrice.forEachIndexed { y, ligne ->
            var x = 0
            while (x < ligne.size) {
                if (!ligne[x]) { x++; continue }
                var fin = x
                while (fin + 1 < ligne.size && ligne[fin + 1]) fin++
                drawRect(
                        Color.Black,
                        Offset(origine.x + (marge + x) * module, origine.y + (marge + y) * module),
                        Size((fin - x + 1) * module, module)
                )
                x = fin + 1
            }
        }
    }
}
