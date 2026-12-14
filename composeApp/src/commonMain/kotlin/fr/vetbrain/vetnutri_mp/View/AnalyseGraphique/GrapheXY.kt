package fr.vetbrain.vetnutri_mp.View.AnalyseGraphique

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import io.github.koalaplot.core.bar.BarScope
import io.github.koalaplot.core.bar.DefaultBar
import io.github.koalaplot.core.gestures.GestureConfig
import io.github.koalaplot.core.style.KoalaPlotTheme
import io.github.koalaplot.core.style.LineStyle
import io.github.koalaplot.core.util.VerticalRotation
import io.github.koalaplot.core.util.rotateVertically
import io.github.koalaplot.core.xygraph.AxisModel
import io.github.koalaplot.core.xygraph.AxisStyle
import io.github.koalaplot.core.xygraph.XYGraph
import io.github.koalaplot.core.xygraph.XYGraphScope
import io.github.koalaplot.core.xygraph.rememberAxisContent
import io.github.koalaplot.core.xygraph.rememberAxisStyle
import io.github.koalaplot.core.xygraph.rememberGridStyle

// Graphique XY des écrans d'analyse : mêmes paramètres que l'ancien `XYGraph` de Koala Plot
// (libellés et titres d'axes séparés, quadrillage, zoom), sur l'API actuelle (`AxisContent`,
// `GridStyle`, `GestureConfig`). Koala Plot doit suivre la version de Compose : compilé pour une
// autre version, il échoue à l'exécution dans la version web (champs privés de Material 3).

/** Graphique XY dont les axes sont des composables ([xAxisLabels], [xAxisTitle]…). */
@Composable
fun <X, Y> GrapheXY(
        xAxisModel: AxisModel<X>,
        yAxisModel: AxisModel<Y>,
        modifier: Modifier = Modifier,
        xAxisStyle: AxisStyle = rememberAxisStyle(),
        xAxisLabels: @Composable (X) -> Unit,
        xAxisTitle: @Composable () -> Unit = {},
        yAxisStyle: AxisStyle = rememberAxisStyle(),
        yAxisLabels: @Composable (Y) -> Unit,
        yAxisTitle: @Composable () -> Unit = {},
        horizontalMajorGridLineStyle: LineStyle? = KoalaPlotTheme.axis.majorGridlineStyle,
        horizontalMinorGridLineStyle: LineStyle? = KoalaPlotTheme.axis.minorGridlineStyle,
        verticalMajorGridLineStyle: LineStyle? = KoalaPlotTheme.axis.majorGridlineStyle,
        verticalMinorGridLineStyle: LineStyle? = KoalaPlotTheme.axis.minorGridlineStyle,
        panEnabled: Boolean = false,
        zoomEnabled: Boolean = false,
        allowIndependentZoom: Boolean = false,
        content: @Composable XYGraphScope<X, Y>.() -> Unit
) {
    XYGraph(
            xAxisModel = xAxisModel,
            yAxisModel = yAxisModel,
            xAxisContent = rememberAxisContent(labels = { xAxisLabels(it) }, title = xAxisTitle, style = xAxisStyle),
            yAxisContent = rememberAxisContent(labels = { yAxisLabels(it) }, title = yAxisTitle, style = yAxisStyle),
            modifier = modifier,
            gridStyle = rememberGridStyle(
                    horizontalMajorStyle = horizontalMajorGridLineStyle,
                    horizontalMinorStyle = horizontalMinorGridLineStyle,
                    verticalMajorStyle = verticalMajorGridLineStyle,
                    verticalMinorStyle = verticalMinorGridLineStyle
            ),
            gestureConfig = GestureConfig(
                    panXEnabled = panEnabled,
                    panYEnabled = panEnabled,
                    zoomXEnabled = zoomEnabled,
                    zoomYEnabled = zoomEnabled,
                    independentZoomEnabled = allowIndependentZoom
            ),
            content = content
    )
}

/** Graphique XY dont les libellés et titres d'axes sont des textes. */
@Composable
fun <X, Y> GrapheXY(
        xAxisModel: AxisModel<X>,
        yAxisModel: AxisModel<Y>,
        modifier: Modifier = Modifier,
        xAxisStyle: AxisStyle = rememberAxisStyle(),
        xAxisLabels: (X) -> String = { it.toString() },
        xAxisTitle: String? = null,
        yAxisStyle: AxisStyle = rememberAxisStyle(),
        yAxisLabels: (Y) -> String = { it.toString() },
        yAxisTitle: String? = null,
        horizontalMajorGridLineStyle: LineStyle? = KoalaPlotTheme.axis.majorGridlineStyle,
        horizontalMinorGridLineStyle: LineStyle? = KoalaPlotTheme.axis.minorGridlineStyle,
        verticalMajorGridLineStyle: LineStyle? = KoalaPlotTheme.axis.majorGridlineStyle,
        verticalMinorGridLineStyle: LineStyle? = KoalaPlotTheme.axis.minorGridlineStyle,
        panEnabled: Boolean = false,
        zoomEnabled: Boolean = false,
        allowIndependentZoom: Boolean = false,
        content: @Composable XYGraphScope<X, Y>.() -> Unit
) {
    GrapheXY(
            xAxisModel = xAxisModel,
            yAxisModel = yAxisModel,
            modifier = modifier,
            xAxisStyle = xAxisStyle,
            xAxisLabels = { x: X ->
                Text(
                        xAxisLabels(x),
                        color = MaterialTheme.colorScheme.onBackground,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp)
                )
            },
            xAxisTitle = {
                if (xAxisTitle != null) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(xAxisTitle, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)
                    }
                }
            },
            yAxisStyle = yAxisStyle,
            yAxisLabels = { y: Y ->
                Text(
                        yAxisLabels(y),
                        color = MaterialTheme.colorScheme.onBackground,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp)
                )
            },
            yAxisTitle = {
                if (yAxisTitle != null) {
                    Box(modifier = Modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
                        Text(
                                yAxisTitle,
                                color = MaterialTheme.colorScheme.onBackground,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.rotateVertically(VerticalRotation.COUNTER_CLOCKWISE)
                                        .padding(bottom = KoalaPlotTheme.sizes.gap)
                        )
                    }
                }
            },
            horizontalMajorGridLineStyle = horizontalMajorGridLineStyle,
            horizontalMinorGridLineStyle = horizontalMinorGridLineStyle,
            verticalMajorGridLineStyle = verticalMajorGridLineStyle,
            verticalMinorGridLineStyle = verticalMinorGridLineStyle,
            panEnabled = panEnabled,
            zoomEnabled = zoomEnabled,
            allowIndependentZoom = allowIndependentZoom,
            content = content
    )
}

/** Barre pleine d'un histogramme (ancien `DefaultVerticalBar` de Koala Plot). */
@Composable
fun BarScope.DefaultVerticalBar(
        brush: Brush,
        modifier: Modifier = Modifier,
        shape: Shape = RectangleShape,
        border: BorderStroke? = null
) = DefaultBar(brush, modifier, shape, border)

@Composable
fun BarScope.DefaultVerticalBar(color: Color, shape: Shape = RectangleShape, border: BorderStroke? = null) =
        DefaultBar(SolidColor(color), shape = shape, border = border)
