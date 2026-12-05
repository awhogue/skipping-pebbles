package org.secondthought.skippingpebbles.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.secondthought.skippingpebbles.ui.theme.Muted
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

val PaceColor = Color(0xFF0A9BEB)
val ElevationColor = Color(0xFF2FAE78)
private val GridColor = Color(0x22FFFFFF)

/**
 * A single-series line chart over workout distance. Drag or tap to inspect;
 * [selectedX] is shared between charts so their crosshairs move together.
 *
 * @param points (x, y) in data units; null y = gap (e.g. stopped).
 * @param invertY draw larger values lower (pace: faster is up).
 * @param yTicks tick values to draw, labeled with [yLabel].
 */
@Composable
fun ProfileChart(
    title: String,
    summary: String,
    points: List<Pair<Double, Double?>>,
    xMax: Double,
    yRange: ClosedFloatingPointRange<Double>,
    yTicks: List<Double>,
    yLabel: (Double) -> String,
    xLabel: (Double) -> String,
    xReadout: (Double) -> String,
    xTicks: List<Double>,
    color: Color,
    invertY: Boolean,
    selectedX: Double?,
    onSelect: (Double?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val axisStyle = remember { TextStyle(color = Muted, fontSize = 12.sp) }
    val sel = selectedX?.let { x -> points.minByOrNull { kotlin.math.abs(it.first - x) } }

    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            Text(title, Modifier.weight(1f), fontSize = 16.sp)
            Text(
                if (sel != null) "${xReadout(sel.first)}  ·  ${sel.second?.let(yLabel) ?: "stopped"}" else summary,
                color = Muted, fontSize = 14.sp,
            )
        }
        Canvas(
            Modifier.fillMaxWidth().height(150.dp)
                .pointerInput(xMax) {
                    val leftPad = 44.dp.toPx()
                    fun toX(px: Float) = ((px - leftPad) / (size.width - leftPad) * xMax).coerceIn(0.0, xMax)
                    detectHorizontalDragGestures(
                        onDragStart = { onSelect(toX(it.x)) },
                        onDragEnd = { },
                        onHorizontalDrag = { change, _ -> onSelect(toX(change.position.x)) },
                    )
                }
                .pointerInput(xMax, selectedX) {
                    val leftPad = 44.dp.toPx()
                    detectTapGestures { o ->
                        val x = ((o.x - leftPad) / (size.width - leftPad) * xMax).coerceIn(0.0, xMax)
                        onSelect(if (selectedX != null && kotlin.math.abs(x - selectedX) < xMax * 0.03) null else x)
                    }
                }
        ) {
            val left = 44.dp.toPx()
            val bottom = size.height - 20.dp.toPx()
            val top = 6.dp.toPx()
            val w = size.width - left
            val span = (yRange.endInclusive - yRange.start).takeIf { it > 0 } ?: 1.0
            fun px(x: Double) = left + (x / xMax * w).toFloat()
            fun py(y: Double): Float {
                val f = ((y.coerceIn(yRange) - yRange.start) / span).toFloat()
                return if (invertY) top + f * (bottom - top) else bottom - f * (bottom - top)
            }

            // Recessive grid and axis labels.
            for (t in yTicks) {
                val y = py(t)
                drawLine(GridColor, Offset(left, y), Offset(size.width, y), 1.dp.toPx())
                val l = measurer.measure(yLabel(t), axisStyle)
                drawText(l, topLeft = Offset(left - l.size.width - 6.dp.toPx(), y - l.size.height / 2))
            }
            for (t in xTicks) {
                val x = px(t)
                val l = measurer.measure(xLabel(t), axisStyle)
                drawText(l, topLeft = Offset((x - l.size.width / 2).coerceIn(left, size.width - l.size.width), bottom + 4.dp.toPx()))
            }

            // The series: 2dp line, broken where y is null.
            val path = Path()
            var pen = false
            for ((x, y) in points) {
                if (y == null) { pen = false; continue }
                if (pen) path.lineTo(px(x), py(y)) else path.moveTo(px(x), py(y))
                pen = true
            }
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

            // Crosshair + marker with a surface ring.
            if (sel != null) {
                val x = px(sel.first)
                drawLine(Muted, Offset(x, top), Offset(x, bottom), 1.dp.toPx())
                sel.second?.let { y ->
                    drawCircle(Color(0xFF1E2124), 6.dp.toPx(), Offset(x, py(y)))
                    drawCircle(color, 4.dp.toPx(), Offset(x, py(y)))
                }
            }
        }
    }
}

/** About [n] "nice" tick values (1, 2, 5 × 10^k steps) covering [lo, hi]. */
fun niceTicks(lo: Double, hi: Double, n: Int = 4): List<Double> {
    if (hi <= lo) return listOf(lo)
    val raw = (hi - lo) / n
    val mag = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 5.0, 10.0).map { it * mag }.first { it >= raw }
    val out = mutableListOf<Double>()
    var t = ceil(lo / step) * step
    while (t <= hi + 1e-9) { out += t; t += step }
    return out
}
