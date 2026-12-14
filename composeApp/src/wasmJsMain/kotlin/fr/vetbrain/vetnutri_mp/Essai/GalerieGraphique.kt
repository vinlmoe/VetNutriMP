package fr.vetbrain.vetnutri_mp.Essai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import fr.vetbrain.vetnutri_mp.Components.Camembert
import fr.vetbrain.vetnutri_mp.Components.CodeQrView
import fr.vetbrain.vetnutri_mp.View.Graph.HistogrammeGenerique

/** Adresse de la page : `?galerie` affiche [GalerieGraphique] à la place de l'application. */
internal fun galerieDemandee(): Boolean = js("new URLSearchParams(location.search).has('galerie')")

private val COULEURS = listOf(Color(0xFF00897B), Color(0xFFE53935), Color(0xFFFFB300), Color(0xFF3949AB), Color(0xFF8E24AA))

/**
 * Planche d'essai du dessin (camembert, arcs, tracés, histogramme, composants Material, QR code),
 * sans session ni serveur : sert à comparer le rendu d'un navigateur à l'autre (`?galerie`).
 */
@Composable
internal fun GalerieGraphique() {
    val valeurs = listOf(40f, 25f, 20f, 10f, 5f)
    MaterialTheme {
        Column(
                modifier = Modifier.fillMaxSize().background(Color.White).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    Text("1. Camembert")
                    Camembert(valeurs, COULEURS, Modifier.size(200.dp))
                }
                Column {
                    Text("2. drawArc")
                    Canvas(Modifier.size(200.dp)) {
                        var depart = -90f
                        valeurs.forEachIndexed { i, v ->
                            val angle = v * 3.6f
                            drawArc(COULEURS[i], depart, angle, useCenter = true)
                            depart += angle
                        }
                    }
                }
                Column {
                    Text("3. Path arcTo + contour")
                    Canvas(Modifier.size(200.dp)) {
                        val chemin = Path().apply {
                            moveTo(size.width / 2, size.height / 2)
                            arcTo(Rect(Offset.Zero, Size(size.width, size.height)), 0f, 250f, false)
                            close()
                        }
                        drawPath(chemin, COULEURS[3])
                        drawPath(chemin, Color.Black, style = Stroke(3.dp.toPx()))
                        drawCircle(COULEURS[1], 20.dp.toPx(), Offset(40.dp.toPx(), 40.dp.toPx()))
                        drawArc(COULEURS[2], 0f, 270f, useCenter = false, style = Stroke(8.dp.toPx()),
                                topLeft = Offset(120.dp.toPx(), 10.dp.toPx()), size = Size(60.dp.toPx(), 60.dp.toPx()))
                    }
                }
                Column {
                    Text("4. QR code")
                    CodeQrView("otpauth://totp/VetNutri:essai%40example.org?secret=JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP&issuer=VetNutri&algorithm=SHA1&digits=6&period=30", "QR", Modifier.size(220.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.width(420.dp).height(260.dp)) {
                    Text("5. Histogramme")
                    HistogrammeGenerique(listOf("A", "B", "C", "D"), listOf(12f, 30f, 22f, 8f), "Essai", "u")
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("7. Exposants : kg⁰·⁷⁵ · m² · 10⁻³ · x⁴⁵⁶⁸⁹⁺ · H₂O · 中文 · µg · ≥ ≤ ± × → α β")
                    Text("6. Material")
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(progress = 0.7f)
                        Switch(checked = true, onCheckedChange = {})
                        Switch(checked = false, onCheckedChange = {})
                        Checkbox(checked = true, onCheckedChange = {})
                        RadioButton(selected = true, onClick = {})
                        Icon(Icons.Filled.Home, null)
                        Icon(Icons.Filled.Settings, null)
                    }
                    LinearProgressIndicator(progress = 0.4f, modifier = Modifier.width(300.dp))
                    Slider(value = 0.3f, onValueChange = {}, modifier = Modifier.width(300.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Card(elevation = 8.dp, shape = RoundedCornerShape(16.dp)) { Text("Carte", Modifier.padding(16.dp)) }
                        Box(Modifier.size(56.dp).clip(CircleShape).background(Brush.linearGradient(listOf(COULEURS[0], COULEURS[3]))))
                        Box(Modifier.size(56.dp).background(Brush.radialGradient(listOf(COULEURS[2], COULEURS[1]))))
                        Button(onClick = {}) { Text("Bouton") }
                        OutlinedButton(onClick = {}) { Text("Contour") }
                        FloatingActionButton(onClick = {}) { Icon(Icons.Filled.Home, null) }
                    }
                }
            }
        }
    }
}
