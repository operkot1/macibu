package lv.macibu.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import lv.macibu.telemetry.ui.theme.C
import kotlin.math.abs

data class ChartMarker(val tMs: Long, val color: Color)

/**
 * Time-series line chart drawn from real samples. Gaps > 3 s are drawn as breaks (no interpolation
 * over missing data). Tap/drag selects a moment, reported via [onSelect].
 */
@Composable
fun TimeChart(
    points: List<Pair<Long, Float>>,
    modifier: Modifier = Modifier,
    height: Dp = 160.dp,
    color: Color = C.Blue,
    symmetric: Boolean = false,
    markers: List<ChartMarker> = emptyList(),
    cursorMs: Long? = null,
    thresholds: List<Float> = emptyList(),
    onSelect: ((Long) -> Unit)? = null,
) {
    if (points.size < 2) {
        Box(modifier.fillMaxWidth().height(height)) { }
        return
    }
    val t0 = points.first().first
    val t1 = points.last().first
    var lo = points.minOf { it.second }
    var hi = points.maxOf { it.second }
    if (symmetric) { val m = maxOf(abs(lo), abs(hi), 1f); lo = -m; hi = m } else { lo = minOf(lo, 0f); hi = maxOf(hi, 1f) }
    val textPaint = android.graphics.Paint().apply { this.color = android.graphics.Color.rgb(138, 151, 168); textSize = 26f; isAntiAlias = true }

    Canvas(
        modifier.fillMaxWidth().height(height)
            .pointerInput(points) {
                if (onSelect != null) detectTapGestures { o -> onSelect(t0 + ((o.x / size.width) * (t1 - t0)).toLong()) }
            }
            .pointerInput(points) {
                if (onSelect != null) detectHorizontalDragGestures { change, _ -> onSelect(t0 + ((change.position.x / size.width).coerceIn(0f, 1f) * (t1 - t0)).toLong()) }
            },
    ) {
        fun px(t: Long) = (t - t0).toFloat() / (t1 - t0).coerceAtLeast(1) * size.width
        fun py(v: Float) = size.height - (v - lo) / (hi - lo) * size.height
        drawRect(C.Surface2)
        if (symmetric) drawLine(C.Line, Offset(0f, py(0f)), Offset(size.width, py(0f)), 2f)
        thresholds.forEach { th -> if (th in lo..hi) drawLine(C.Warn.copy(alpha = 0.5f), Offset(0f, py(th)), Offset(size.width, py(th)), 2f) }
        val path = Path()
        var prevT = Long.MIN_VALUE
        for ((t, v) in points) {
            if (prevT == Long.MIN_VALUE || t - prevT > 3_000) path.moveTo(px(t), py(v)) else path.lineTo(px(t), py(v))
            prevT = t
        }
        drawPath(path, color, style = Stroke(width = 3f))
        markers.forEach { m -> drawLine(m.color.copy(alpha = 0.8f), Offset(px(m.tMs), 0f), Offset(px(m.tMs), size.height), 3f) }
        cursorMs?.let { drawLine(Color.White, Offset(px(it), 0f), Offset(px(it), size.height), 2f) }
        drawContext.canvas.nativeCanvas.apply {
            drawText("%.1f".format(hi), 8f, 28f, textPaint)
            drawText("%.1f".format(lo), 8f, size.height - 8f, textPaint)
        }
    }
}

/** Simple bar/line chart for progress (one value per lesson or per week). Null = no data, not zero. */
@Composable
fun ProgressChart(values: List<Pair<String, Double?>>, modifier: Modifier = Modifier, height: Dp = 180.dp, maxY: Double = 100.0, color: Color = C.Accent) {
    val paint = android.graphics.Paint().apply { this.color = android.graphics.Color.rgb(138, 151, 168); textSize = 24f; isAntiAlias = true }
    Canvas(modifier.fillMaxWidth().height(height)) {
        drawRect(C.Surface2)
        if (values.isEmpty()) return@Canvas
        val top = maxOf(maxY, values.mapNotNull { it.second }.maxOrNull() ?: 0.0)
        val bottomPad = 34f
        val h = size.height - bottomPad
        val step = size.width / values.size
        listOf(0.25, 0.5, 0.75).forEach { f -> drawLine(C.Line, Offset(0f, (h * (1 - f)).toFloat()), Offset(size.width, (h * (1 - f)).toFloat()), 1f) }
        var prev: Offset? = null
        values.forEachIndexed { i, (label, v) ->
            val x = step * i + step / 2
            if (v != null) {
                val y = (h - v / top * h).toFloat()
                val p = Offset(x, y)
                prev?.let { drawLine(color, it, p, 4f) }
                drawCircle(color, 7f, p)
                drawContext.canvas.nativeCanvas.drawText("%.0f".format(v), x - 14f, y - 12f, paint)
                prev = p
            }
            if (values.size <= 14 || i % (values.size / 10 + 1) == 0) drawContext.canvas.nativeCanvas.drawText(label, x - 30f, size.height - 6f, paint)
        }
    }
}
