package io.meshdriving.app.ui.components

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.ui.theme.Pal
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class ChartPoint(val ts: Long, val value: Double)

/**
 * Lightweight line chart drawn on a Compose Canvas. X is time (ms epoch), Y is value.
 * Deliberately restrained: hairline grid, one accent line, soft fill, last-value marker.
 */
@Composable
fun LineChart(
    points: List<ChartPoint>,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 168.dp,
    yFormatter: (Double) -> String = { String.format(Locale.US, "%.0f", it) },
    xFormatter: (Long) -> String = { Fmt.clockShort(it) },
    includeZero: Boolean = false,
) {
    val density = LocalDensity.current
    val labelPx = with(density) { 10.sp.toPx() }
    val textPaint = remember(labelPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = labelPx
            this.color = Pal.Dim.toArgb()
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }
    val gridColor = Pal.OutlineSoft
    val zeroColor = Pal.Outline

    Canvas(modifier = modifier.fillMaxWidth().height(height)) {
        if (points.isEmpty()) return@Canvas
        val left = 46.dp.toPx()
        val right = size.width - 10.dp.toPx()
        val top = 10.dp.toPx()
        val bottom = size.height - 20.dp.toPx()
        val w = right - left
        val h = bottom - top
        if (w <= 0f || h <= 0f) return@Canvas

        var vMin = points.minOf { it.value }
        var vMax = points.maxOf { it.value }
        if (includeZero) {
            vMin = min(vMin, 0.0)
            vMax = max(vMax, 0.0)
        }
        if (abs(vMax - vMin) < 1e-9) {
            vMin -= 1.0
            vMax += 1.0
        } else {
            val pad = (vMax - vMin) * 0.12
            vMin -= pad
            vMax += pad
        }
        val vRange = vMax - vMin
        val t0 = points.first().ts
        val t1 = points.last().ts
        val tSpan = (t1 - t0).coerceAtLeast(1L)

        fun xOf(ts: Long): Float = if (points.size == 1) left + w / 2f else left + ((ts - t0).toFloat() / tSpan) * w
        fun yOf(v: Double): Float = bottom - ((v - vMin) / vRange).toFloat() * h

        // Horizontal grid + Y labels
        val steps = 3
        for (i in 0 until steps) {
            val frac = i / (steps - 1f)
            val y = top + h * frac
            val value = vMax - vRange * frac
            drawLine(gridColor, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx() * 0.6f)
            val label = yFormatter(value)
            val tw = textPaint.measureText(label)
            drawContext.canvas.nativeCanvas.drawText(label, left - 7.dp.toPx() - tw, y + labelPx * 0.35f, textPaint)
        }
        if (includeZero && vMin < 0.0 && vMax > 0.0) {
            val zy = yOf(0.0)
            drawLine(zeroColor, Offset(left, zy), Offset(right, zy), strokeWidth = 1.dp.toPx())
        }
        // Vertical grid + X labels
        for (i in 0 until 3) {
            val frac = i / 2f
            val x = left + w * frac
            drawLine(gridColor, Offset(x, top), Offset(x, bottom), strokeWidth = 1.dp.toPx() * 0.6f)
            val ts = t0 + (tSpan * frac).toLong()
            val label = xFormatter(ts)
            val tw = textPaint.measureText(label)
            val lx = when (i) {
                0 -> x
                2 -> x - tw
                else -> x - tw / 2
            }.coerceIn(left, right - tw)
            drawContext.canvas.nativeCanvas.drawText(label, lx, size.height - 4.dp.toPx(), textPaint)
        }

        // Line + fill
        if (points.size >= 2) {
            val line = Path()
            val fill = Path()
            points.forEachIndexed { i, p ->
                val x = xOf(p.ts)
                val y = yOf(p.value)
                if (i == 0) {
                    line.moveTo(x, y)
                    fill.moveTo(x, bottom)
                    fill.lineTo(x, y)
                } else {
                    line.lineTo(x, y)
                    fill.lineTo(x, y)
                }
            }
            fill.lineTo(xOf(points.last().ts), bottom)
            fill.close()
            drawPath(
                fill,
                brush = Brush.verticalGradient(
                    colors = listOf(color.copy(alpha = 0.26f), color.copy(alpha = 0.0f)),
                    startY = top, endY = bottom,
                ),
            )
            drawPath(line, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }

        // Sample dots (only when sparse enough to stay readable)
        if (points.size in 2..32) {
            points.forEach { p ->
                drawCircle(color.copy(alpha = 0.9f), radius = 2.2.dp.toPx(), center = Offset(xOf(p.ts), yOf(p.value)))
            }
        }
        // Last value marker
        val last = points.last()
        val lx = xOf(last.ts)
        val ly = yOf(last.value)
        drawCircle(color.copy(alpha = 0.22f), radius = 8.dp.toPx(), center = Offset(lx, ly))
        drawCircle(color, radius = 3.5.dp.toPx(), center = Offset(lx, ly))
        drawCircle(Pal.Bg, radius = 1.4.dp.toPx(), center = Offset(lx, ly))
    }
}

/** Simple rounded bar chart for packet-rate histograms. */
@Composable
fun BarChart(
    bars: List<Float>,
    labels: List<String>,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 132.dp,
    yFormatter: (Double) -> String = { String.format(Locale.US, "%.0f", it) },
) {
    val density = LocalDensity.current
    val labelPx = with(density) { 10.sp.toPx() }
    val textPaint = remember(labelPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = labelPx
            this.color = Pal.Dim.toArgb()
            typeface = android.graphics.Typeface.MONOSPACE
        }
    }
    Canvas(modifier = modifier.fillMaxWidth().height(height)) {
        if (bars.isEmpty()) return@Canvas
        val left = 34.dp.toPx()
        val right = size.width - 6.dp.toPx()
        val top = 8.dp.toPx()
        val bottom = size.height - 20.dp.toPx()
        val w = right - left
        val h = bottom - top
        if (w <= 0f || h <= 0f) return@Canvas
        val rawMax = bars.maxOrNull() ?: 0f
        val niceMax = max(1.0, ceil(rawMax.toDouble() * 1.1))
        // grid at 0, half, max
        for (i in 0..2) {
            val frac = i / 2f
            val y = bottom - h * frac
            drawLine(Pal.OutlineSoft, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx() * 0.6f)
            val label = yFormatter(niceMax * frac)
            val tw = textPaint.measureText(label)
            drawContext.canvas.nativeCanvas.drawText(label, left - 6.dp.toPx() - tw, y + labelPx * 0.35f, textPaint)
        }
        val slot = w / bars.size
        val barW = max(2.dp.toPx(), slot * 0.62f)
        bars.forEachIndexed { i, v ->
            val frac = (v / niceMax).toFloat().coerceIn(0f, 1f)
            val bh = max(if (v > 0f) 2.dp.toPx() else 0f, h * frac)
            val x = left + slot * i + (slot - barW) / 2f
            drawRoundRect(
                color = if (v > 0f) color.copy(alpha = 0.85f) else Pal.OutlineSoft,
                topLeft = Offset(x, bottom - bh),
                size = Size(barW, bh),
                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            )
        }
        // labels: first, middle, last
        if (labels.isNotEmpty()) {
            val idxs = listOf(0, labels.size / 2, labels.size - 1).distinct()
            for (idx in idxs) {
                val label = labels.getOrNull(idx) ?: continue
                val tw = textPaint.measureText(label)
                val center = left + slot * idx + slot / 2f
                val lx = (center - tw / 2f).coerceIn(left, right - tw)
                drawContext.canvas.nativeCanvas.drawText(label, lx, size.height - 4.dp.toPx(), textPaint)
            }
        }
    }
}

/** Rounds a tick label to a tidy precision; kept for future axes. */
@Suppress("unused")
internal fun niceFloor(v: Double): Double = floor(v)
