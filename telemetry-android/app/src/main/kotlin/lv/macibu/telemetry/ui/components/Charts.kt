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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** Shared label paint; colour and size are set at draw time so the light/dark theme and density apply. */
private val axisTextPaint = android.graphics.Paint().apply { isAntiAlias = true }

/**
 * Time-series line chart. The line path is built once per series and size (not on every cursor move);
 * markers and the cursor are drawn on a separate overlay so moving the cursor only redraws that layer.
 * Tap/drag selects a moment, reported via [onSelect]. Transparent: the caller provides the surface.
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
    val lineC = C.Line; val faint = C.Faint; val warn = C.Warn; val cursorC = C.Text
    Box(
        modifier.fillMaxWidth().height(height)
            .pointerInput(series) {
                detectTapGestures { o -> select?.invoke(t0 + ((o.x / size.width).coerceIn(0f, 1f) * (t1 - t0)).toLong()) }
            }
            .pointerInput(series) {
                detectHorizontalDragGestures { change, _ -> select?.invoke(t0 + ((change.position.x / size.width).coerceIn(0f, 1f) * (t1 - t0)).toLong()) }
            },
    ) {
        // Base layer: hairline grid, thresholds, the line itself and axis labels.
        Spacer(
            Modifier.matchParentSize().drawWithCache {
                val padV = 6.dp.toPx()
                val plotH = size.height - 2 * padV
                fun px(t: Long) = (t - t0).toFloat() / (t1 - t0).coerceAtLeast(1) * size.width
                fun py(v: Float) = padV + plotH - (v - lo) / (hi - lo) * plotH
                val path = Path()
                for (i in 0 until series.size) {
                    val x = px(series.t[i]); val y = py(series.v[i])
                    if (i == 0 || series.breakBefore[i]) path.moveTo(x, y) else path.lineTo(x, y)
                }
                val hiLabel = "%.1f".format(Locale.US, hi)
                val loLabel = "%.1f".format(Locale.US, lo)
                val hair = 1.dp.toPx()
                val stroke = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                val textSize = 11.sp.toPx()
                onDrawBehind {
                    drawLine(lineC, Offset(0f, py(hi)), Offset(size.width, py(hi)), hair)
                    drawLine(lineC, Offset(0f, py(lo)), Offset(size.width, py(lo)), hair)
                    if (symmetric || lo < 0f) drawLine(lineC, Offset(0f, py(0f)), Offset(size.width, py(0f)), hair)
                    thresholds.forEach { th ->
                        if (th in lo..hi) drawLine(warn.copy(alpha = 0.45f), Offset(0f, py(th)), Offset(size.width, py(th)), hair, pathEffect = dash)
                    }
                    drawPath(path, color, style = stroke)
                    axisTextPaint.color = faint.toArgb(); axisTextPaint.textSize = textSize
                    drawContext.canvas.nativeCanvas.apply {
                        drawText(hiLabel, 4.dp.toPx(), py(hi) + textSize + 2.dp.toPx(), axisTextPaint)
                        drawText(loLabel, 4.dp.toPx(), py(lo) - 4.dp.toPx(), axisTextPaint)
                    }
                }
            },
        )
        // Overlay: event markers and the selected moment.
        Canvas(Modifier.matchParentSize()) {
            fun px(t: Long) = (t - t0).toFloat() / (t1 - t0).coerceAtLeast(1) * size.width
            val w = 1.5.dp.toPx()
            markers.forEach { m -> drawLine(m.color.copy(alpha = 0.55f), Offset(px(m.tMs), 0f), Offset(px(m.tMs), size.height), w) }
            cursorMs?.let {
                val x = px(it)
                drawLine(cursorC.copy(alpha = 0.85f), Offset(x, 0f), Offset(x, size.height), w)
                drawCircle(cursorC, 3.dp.toPx(), Offset(x, 3.dp.toPx()))
            }
        }
    }
}

private val NO_THRESHOLDS = FloatArray(0)

/**
 * Calm line chart for progress (one value per lesson or per week). Null = no data, not zero.
 * Transparent: drawn on the caller's card. Hairline grid, thin line, small dots; value labels only
 * when there are few points (otherwise just the latest).
 */
@Composable
fun ProgressChart(values: List<Pair<String, Double?>>, modifier: Modifier = Modifier, height: Dp = 180.dp, maxY: Double = 100.0, color: Color = C.Accent) {
    val lineC = C.Line; val faint = C.Faint; val muted = C.Muted; val dotHole = C.Surface
    Canvas(modifier.fillMaxWidth().height(height)) {
        val paint = axisTextPaint
        val textSize = 11.sp.toPx()
        paint.textSize = textSize
        val bottomPad = textSize + 10.dp.toPx()
        val topPad = textSize + 8.dp.toPx()
        val h = size.height - bottomPad - topPad
        val hair = 1.dp.toPx()
        listOf(0.0, 0.5, 1.0).forEach { f ->
            val y = (topPad + h * (1 - f)).toFloat()
            drawLine(lineC, Offset(0f, y), Offset(size.width, y), hair)
        }
        if (values.isEmpty()) return@Canvas
        val top = maxOf(maxY, values.mapNotNull { it.second }.maxOrNull() ?: 0.0)
        val step = size.width / values.size
        val fmt = if (top <= 10.0) "%.1f" else "%.0f"
        val lastIdx = values.indexOfLast { it.second != null }
        val showAll = values.count { it.second != null } <= 8
        val stroke = 1.75.dp.toPx()
        var prev: Offset? = null
        val pts = ArrayList<Pair<Offset, Int>>()
        values.forEachIndexed { i, (label, v) ->
            val x = step * i + step / 2
            if (v != null) {
                val p = Offset(x, (topPad + h - v / top * h).toFloat())
                prev?.let { drawLine(color, it, p, stroke, cap = StrokeCap.Round) }
                pts += p to i
                prev = p
            }
            if (values.size <= 14 || i % (values.size / 10 + 1) == 0) {
                paint.color = faint.toArgb()
                val tw = paint.measureText(label)
                drawContext.canvas.nativeCanvas.drawText(label, x - tw / 2, size.height - 4.dp.toPx(), paint)
            }
        }
        pts.forEach { (p, i) ->
            drawCircle(color, 3.5.dp.toPx(), p)
            drawCircle(dotHole, 1.75.dp.toPx(), p)
            if (showAll || i == lastIdx) {
                val label = fmt.format(Locale.US, values[i].second)
                paint.color = (if (i == lastIdx) muted else faint).toArgb()
                val tw = paint.measureText(label)
                drawContext.canvas.nativeCanvas.drawText(label, p.x - tw / 2, p.y - 8.dp.toPx(), paint)
            }
        }
    }
}
