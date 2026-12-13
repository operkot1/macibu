package lv.macibu.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import lv.macibu.telemetry.ui.theme.C
import java.util.Locale
import kotlin.math.abs

data class ChartMarker(val tMs: Long, val color: Color)

/**
 * A chart-ready time series: at most ~2 points per bucket, so drawing cost does not grow with lesson
 * length. [breakBefore] marks a real recording gap (> [GAP_MS]) between point i-1 and i, so gaps are
 * drawn as breaks, never interpolated over. Instances are immutable; build once per sample list.
 */
class ChartSeries(val t: LongArray, val v: FloatArray, val breakBefore: BooleanArray) {
    val size get() = t.size
    val minV: Float = if (v.isEmpty()) 0f else v.min()
    val maxV: Float = if (v.isEmpty()) 0f else v.max()

    companion object {
        const val GAP_MS = 3_000L

        /**
         * Min/max downsampling into [buckets] equal time buckets. Each bucket keeps its minimum and its
         * maximum (in time order), so a short harsh-braking spike survives even on an hour-long lesson.
         */
        fun <T> of(items: List<T>, buckets: Int = 600, time: (T) -> Long, value: (T) -> Float?): ChartSeries {
            // Pass 1: real (non-null) points.
            val rt = LongArray(items.size); val rv = FloatArray(items.size); var n = 0
            for (it in items) { val x = value(it) ?: continue; rt[n] = time(it); rv[n] = x; n++ }
            if (n <= buckets * 2) {
                val br = BooleanArray(n) { i -> i > 0 && rt[i] - rt[i - 1] > GAP_MS }
                return ChartSeries(rt.copyOf(n), rv.copyOf(n), br)
            }
            // gapsUpTo[i] = number of gaps between consecutive real points up to index i.
            val gapsUpTo = IntArray(n)
            for (i in 1 until n) gapsUpTo[i] = gapsUpTo[i - 1] + if (rt[i] - rt[i - 1] > GAP_MS) 1 else 0
            val t0 = rt[0]; val span = (rt[n - 1] - t0).coerceAtLeast(1)
            val outT = LongArray(buckets * 2); val outV = FloatArray(buckets * 2); val outB = BooleanArray(buckets * 2)
            var m = 0; var prevIdx = -1; var i = 0
            fun emit(idx: Int) {
                outT[m] = rt[idx]; outV[m] = rv[idx]
                outB[m] = prevIdx >= 0 && gapsUpTo[idx] - gapsUpTo[prevIdx] > 0
                prevIdx = idx; m++
            }
            for (b in 0 until buckets) {
                val end = t0 + span * (b + 1) / buckets
                if (i >= n || rt[i] > end) continue
                var iMin = i; var iMax = i
                while (i < n && (rt[i] <= end || b == buckets - 1)) {
                    if (rv[i] < rv[iMin]) iMin = i
                    if (rv[i] > rv[iMax]) iMax = i
                    i++
                }
                if (iMin == iMax) emit(iMin) else { emit(minOf(iMin, iMax)); emit(maxOf(iMin, iMax)) }
            }
            return ChartSeries(outT.copyOf(m), outV.copyOf(m), outB.copyOf(m))
        }
    }
}

private val axisTextPaint = android.graphics.Paint().apply {
    color = android.graphics.Color.rgb(138, 151, 168); textSize = 26f; isAntiAlias = true
}
private val STROKE_LINE = Stroke(width = 3f)

/**
 * Time-series line chart. The line path is built once per series and size (not on every cursor move);
 * markers and the cursor are drawn on a separate overlay so moving the cursor only redraws that layer.
 * Tap/drag selects a moment, reported via [onSelect].
 */
@Composable
fun TimeChart(
    series: ChartSeries,
    modifier: Modifier = Modifier,
    height: Dp = 160.dp,
    color: Color = C.Blue,
    symmetric: Boolean = false,
    markers: List<ChartMarker> = emptyList(),
    cursorMs: Long? = null,
    thresholds: FloatArray = NO_THRESHOLDS,
    onSelect: ((Long) -> Unit)? = null,
) {
    if (series.size < 2) {
        Box(modifier.fillMaxWidth().height(height)) { }
        return
    }
    val t0 = series.t.first()
    val t1 = series.t.last()
    val (lo, hi) = remember(series, symmetric) {
        if (symmetric) { val m = maxOf(abs(series.minV), abs(series.maxV), 1f); -m to m }
        else minOf(series.minV, 0f) to maxOf(series.maxV, 1f)
    }
    val select by rememberUpdatedState(onSelect)
    Box(
        modifier.fillMaxWidth().height(height)
            .pointerInput(series) {
                detectTapGestures { o -> select?.invoke(t0 + ((o.x / size.width).coerceIn(0f, 1f) * (t1 - t0)).toLong()) }
            }
            .pointerInput(series) {
                detectHorizontalDragGestures { change, _ -> select?.invoke(t0 + ((change.position.x / size.width).coerceIn(0f, 1f) * (t1 - t0)).toLong()) }
            },
    ) {
        // Base layer: background, zero line, thresholds, the line itself and axis labels.
        Spacer(
            Modifier.matchParentSize().drawWithCache {
                fun px(t: Long) = (t - t0).toFloat() / (t1 - t0).coerceAtLeast(1) * size.width
                fun py(v: Float) = size.height - (v - lo) / (hi - lo) * size.height
                val path = Path()
                for (i in 0 until series.size) {
                    val x = px(series.t[i]); val y = py(series.v[i])
                    if (i == 0 || series.breakBefore[i]) path.moveTo(x, y) else path.lineTo(x, y)
                }
                val hiLabel = "%.1f".format(Locale.US, hi)
                val loLabel = "%.1f".format(Locale.US, lo)
                onDrawBehind {
                    drawRect(C.Surface2)
                    if (symmetric) drawLine(C.Line, Offset(0f, py(0f)), Offset(size.width, py(0f)), 2f)
                    thresholds.forEach { th -> if (th in lo..hi) drawLine(C.Warn.copy(alpha = 0.5f), Offset(0f, py(th)), Offset(size.width, py(th)), 2f) }
                    drawPath(path, color, style = STROKE_LINE)
                    drawContext.canvas.nativeCanvas.apply {
                        drawText(hiLabel, 8f, 28f, axisTextPaint)
                        drawText(loLabel, 8f, size.height - 8f, axisTextPaint)
                    }
                }
            },
        )
        // Overlay: event markers and the selected moment.
        Canvas(Modifier.matchParentSize()) {
            fun px(t: Long) = (t - t0).toFloat() / (t1 - t0).coerceAtLeast(1) * size.width
            markers.forEach { m -> drawLine(m.color.copy(alpha = 0.8f), Offset(px(m.tMs), 0f), Offset(px(m.tMs), size.height), 3f) }
            cursorMs?.let { drawLine(Color.White, Offset(px(it), 0f), Offset(px(it), size.height), 2f) }
        }
    }
}

private val NO_THRESHOLDS = FloatArray(0)

private val progressTextPaint = android.graphics.Paint().apply {
    color = android.graphics.Color.rgb(138, 151, 168); textSize = 24f; isAntiAlias = true
}

/** Simple bar/line chart for progress (one value per lesson or per week). Null = no data, not zero. */
@Composable
fun ProgressChart(values: List<Pair<String, Double?>>, modifier: Modifier = Modifier, height: Dp = 180.dp, maxY: Double = 100.0, color: Color = C.Accent) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        val paint = progressTextPaint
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
