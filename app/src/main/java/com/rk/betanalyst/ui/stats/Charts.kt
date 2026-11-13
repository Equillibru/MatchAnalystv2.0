@file:OptIn(ExperimentalLayoutApi::class)

package com.rk.betanalyst.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rk.betanalyst.ui.theme.LocalBetColors
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One line in a [LineChart]. Dashed lines are the "reference" estimate; solid lines what happened. */
data class ChartSeries(val name: String, val values: List<Double>, val color: Color, val dashed: Boolean = false)

data class RefLine(val value: Double, val label: String, val color: Color)

private val DASH = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)

/**
 * Minimal multi-series line chart on Canvas (one y-axis). Tap anywhere to inspect the nearest point;
 * the readout above the plot shows every series' value there. Legend underneath (always for 2+ series).
 */
@Composable
fun LineChart(
    series: List<ChartSeries>,
    yFormat: (Double) -> String,
    xLabel: (Int) -> String,
    modifier: Modifier = Modifier,
    refLines: List<RefLine> = emptyList(),
    yMinFloor: Double? = null,
    yMaxCeil: Double? = null,
    height: Dp = 160.dp,
) {
    val usable = series.filter { it.values.size >= 2 }
    if (usable.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val bc = LocalBetColors.current
    val count = usable.maxOf { it.values.size }
    val all = usable.flatMap { it.values } + refLines.map { it.value }
    var minV = all.minOrNull() ?: 0.0
    var maxV = all.maxOrNull() ?: 1.0
    if (yMinFloor != null) minV = minOf(minV, yMinFloor)
    if (yMaxCeil != null) maxV = maxOf(maxV, yMaxCeil)
    if (maxV - minV < 1e-9) {
        maxV += 1.0
        minV -= 1.0
    }
    val pad = (maxV - minV) * 0.06
    val lo = minV - pad
    val hi = maxV + pad
    val range = hi - lo
    var selected by remember(usable) { mutableStateOf<Int?>(null) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val sel = selected
        Text(
            if (sel == null) {
                "Tap the chart to see values"
            } else {
                xLabel(sel) + ": " + usable.joinToString(", ") { s ->
                    s.name + " " + (s.values.getOrNull(sel)?.let(yFormat) ?: "—")
                }
            },
            style = MaterialTheme.typography.labelMedium,
            color = if (sel == null) cs.onSurfaceVariant else cs.onSurface,
            maxLines = 2,
        )
        Row(verticalAlignment = Alignment.Top) {
            Column(
                modifier = Modifier.height(height).width(52.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(yFormat(maxV), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                Text(yFormat(minV), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
            }
            Canvas(
                Modifier
                    .weight(1f)
                    .height(height)
                    .pointerInput(count) {
                        detectTapGestures { pos ->
                            val step = if (count > 1) size.width.toFloat() / (count - 1) else 1f
                            selected = (pos.x / step).roundToInt().coerceIn(0, count - 1)
                        }
                    },
            ) {
                val w = size.width
                val h = size.height
                fun y(v: Double): Float = (h - ((v - lo) / range * h)).toFloat()
                val stepX = if (count > 1) w / (count - 1).toFloat() else w
                val grid = bc.chartGrid
                // recessive grid: top, middle, bottom
                listOf(0f, h / 2f, h).forEach { gy ->
                    drawLine(grid, Offset(0f, gy), Offset(w, gy), strokeWidth = 1.dp.toPx())
                }
                refLines.forEach { r ->
                    drawLine(
                        color = r.color,
                        start = Offset(0f, y(r.value)),
                        end = Offset(w, y(r.value)),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f), 0f),
                    )
                }
                usable.forEach { s ->
                    val path = Path()
                    s.values.forEachIndexed { i, v ->
                        val px = i * stepX
                        if (i == 0) path.moveTo(px, y(v)) else path.lineTo(px, y(v))
                    }
                    drawPath(
                        path,
                        color = s.color,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = if (s.dashed) DASH else null,
                        ),
                    )
                    val last = s.values.size - 1
                    drawCircle(cs.surface, radius = 5.dp.toPx(), center = Offset(last * stepX, y(s.values[last])))
                    drawCircle(s.color, radius = 3.5.dp.toPx(), center = Offset(last * stepX, y(s.values[last])))
                }
                if (sel != null) {
                    val sx = sel * stepX
                    drawLine(cs.onSurfaceVariant, Offset(sx, 0f), Offset(sx, h), strokeWidth = 1.dp.toPx())
                    usable.forEach { s ->
                        s.values.getOrNull(sel)?.let { v ->
                            drawCircle(cs.surface, radius = 6.dp.toPx(), center = Offset(sx, y(v)))
                            drawCircle(s.color, radius = 4.dp.toPx(), center = Offset(sx, y(v)))
                        }
                    }
                }
            }
        }
        Row {
            Spacer(Modifier.width(52.dp))
            Text(xLabel(0), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(xLabel(count - 1), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        if (usable.size >= 2 || refLines.isNotEmpty()) {
            Legend(usable.map { Triple(it.name, it.color, it.dashed) } + refLines.map { Triple(it.label, it.color, true) })
        }
    }
}

/** Legend: line swatch (solid or dashed, matching the plot) + name in text colour. */
@Composable
fun Legend(items: List<Triple<String, Color, Boolean>>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { (name, color, dashed) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.width(22.dp).height(10.dp)) {
                    drawLine(
                        color = color,
                        start = Offset(0f, size.height / 2),
                        end = Offset(size.width, size.height / 2),
                        strokeWidth = 2.dp.toPx(),
                        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) else null,
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Calibration (reliability) chart: x = average predicted chance in a bin, y = how often it actually won.
 * Points on the dashed diagonal are perfectly calibrated; dot area grows with the number of picks.
 */
@Composable
fun CalibrationChart(bins: List<CalBin>, modifier: Modifier = Modifier) {
    if (bins.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val bc = LocalBetColors.current
    val lowest = minOf(bins.minOf { it.avgPredicted }, bins.minOf { it.actual }, 0.4)
    val lo = (kotlin.math.floor(lowest * 10) / 10).coerceIn(0.0, 0.9)
    val hi = 1.0
    val maxCount = bins.maxOf { it.count }.coerceAtLeast(1)
    var selected by remember(bins) { mutableStateOf<Int?>(null) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val sel = selected?.let { bins.getOrNull(it) }
        Text(
            if (sel == null) "Tap a dot to see the bin"
            else "Predicted ${pctText(sel.lo)}–${pctText(sel.hi)}: ${sel.count} picks, " +
                "avg predicted ${pctText(sel.avgPredicted)}, actually won ${pctText(sel.actual)}",
            style = MaterialTheme.typography.labelMedium,
            color = if (sel == null) cs.onSurfaceVariant else cs.onSurface,
            maxLines = 2,
        )
        Row(verticalAlignment = Alignment.Top) {
            Canvas(
                Modifier
                    .weight(1f)
                    .aspectRatio(1.4f)
                    .pointerInput(bins) {
                        detectTapGestures { pos ->
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            var best: Int? = null
                            var bestD = Float.MAX_VALUE
                            bins.forEachIndexed { i, b ->
                                val bx = ((b.avgPredicted - lo) / (hi - lo) * w).toFloat()
                                val dotY = (h - (b.actual - lo) / (hi - lo) * h).toFloat()
                                val d = (bx - pos.x) * (bx - pos.x) + (dotY - pos.y) * (dotY - pos.y)
                                if (d < bestD) {
                                    bestD = d
                                    best = i
                                }
                            }
                            selected = best
                        }
                    },
            ) {
                val w = size.width
                val h = size.height
                fun x(v: Double): Float = ((v - lo) / (hi - lo) * w).toFloat()
                fun y(v: Double): Float = (h - (v.coerceIn(lo, hi) - lo) / (hi - lo) * h).toFloat()
                // grid every 10 points
                var g = kotlin.math.ceil(lo * 10) / 10
                while (g <= hi + 1e-9) {
                    drawLine(bc.chartGrid, Offset(x(g), 0f), Offset(x(g), h), strokeWidth = 1.dp.toPx())
                    drawLine(bc.chartGrid, Offset(0f, y(g)), Offset(w, y(g)), strokeWidth = 1.dp.toPx())
                    g += 0.1
                }
                // perfect calibration diagonal
                drawLine(
                    cs.onSurfaceVariant,
                    Offset(x(lo), y(lo)),
                    Offset(x(hi), y(hi)),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = DASH,
                )
                val path = Path()
                bins.sortedBy { it.avgPredicted }.forEachIndexed { i, b ->
                    if (i == 0) path.moveTo(x(b.avgPredicted), y(b.actual)) else path.lineTo(x(b.avgPredicted), y(b.actual))
                }
                drawPath(path, bc.seriesActual, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
                bins.forEachIndexed { i, b ->
                    val r = (4.dp.toPx() + 6.dp.toPx() * sqrt(b.count.toFloat() / maxCount))
                    val c = Offset(x(b.avgPredicted), y(b.actual))
                    drawCircle(cs.surface, radius = r + 2.dp.toPx(), center = c)
                    drawCircle(bc.seriesActual, radius = r, center = c)
                    if (selected == i) drawCircle(cs.onSurface, radius = r + 3.dp.toPx(), center = c, style = Stroke(1.5.dp.toPx()))
                }
            }
        }
        Row {
            Text(pctText(lo), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("predicted chance", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("100%", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        Legend(
            listOf(
                Triple("Actual win rate per bin", bc.seriesActual, false),
                Triple("Perfect calibration", cs.onSurfaceVariant, true),
            ),
        )
    }
}

private fun pctText(p: Double): String = "${(p * 100).roundToInt()}%"

/** Horizontal comparison bars for Brier scores (lower is better); values are always printed. */
@Composable
fun BrierBars(rows: List<Pair<BrierRow, Color>>, modifier: Modifier = Modifier) {
    if (rows.isEmpty()) return
    val max = rows.maxOf { it.first.score }.coerceAtLeast(0.0001)
    val cs = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (row, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(112.dp), maxLines = 1)
                Canvas(Modifier.weight(1f).height(12.dp)) {
                    drawRoundRect(
                        color = cs.surfaceVariant,
                        size = size,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                    drawRoundRect(
                        color = color,
                        size = androidx.compose.ui.geometry.Size((row.score / max).toFloat() * size.width, size.height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    String.format(java.util.Locale.US, "%.3f", row.score),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.width(48.dp),
                )
            }
        }
        Spacer(Modifier.size(0.dp))
    }
}
