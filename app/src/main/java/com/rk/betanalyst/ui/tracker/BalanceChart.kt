package com.rk.betanalyst.ui.tracker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.theme.LocalBetColors

/** Minimal line chart of balance after each settled bet (no chart library). Goal shown as dashed line. */
@Composable
fun BalanceChart(points: List<Double>, goal: Double?, modifier: Modifier = Modifier) {
    if (points.size < 2) return
    val line = LocalBetColors.current.chartLine
    val goalColor = LocalBetColors.current.chartGoal
    val grid = MaterialTheme.colorScheme.outlineVariant
    val dot = MaterialTheme.colorScheme.primary

    val dataMax = points.maxOrNull() ?: 0.0
    val dataMin = points.minOrNull() ?: 0.0
    // Include the goal only if it is not far above the data, so the curve stays readable.
    val showGoal = goal != null && goal > 0 && goal <= dataMax * 3 + 1
    val maxV = if (showGoal && goal != null) maxOf(dataMax, goal) else dataMax
    val minV = minOf(0.0, dataMin)
    val range = (maxV - minV).takeIf { it > 0.0 } ?: 1.0

    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val w = size.width
            val h = size.height
            fun y(v: Double): Float = (h - ((v - minV) / range * h)).toFloat()
            val stepX = w / (points.size - 1).toFloat()

            // baseline at zero
            drawLine(grid, Offset(0f, y(0.0)), Offset(w, y(0.0)), strokeWidth = 1.dp.toPx())
            if (showGoal && goal != null) {
                drawLine(
                    color = goalColor,
                    start = Offset(0f, y(goal)),
                    end = Offset(w, y(goal)),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
                )
            }
            val path = Path()
            points.forEachIndexed { i, v ->
                val x = i * stepX
                if (i == 0) path.moveTo(x, y(v)) else path.lineTo(x, y(v))
            }
            drawPath(path, color = line, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
            val last = points.last()
            drawCircle(dot, radius = 4.dp.toPx(), center = Offset(w, y(last)))
        }
        Row(Modifier.fillMaxWidth()) {
            Text(
                "Low ${Fmt.money(dataMin)} · High ${Fmt.money(dataMax)}" +
                    if (showGoal && goal != null) " · goal ${Fmt.money(goal)} (dashed)" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
