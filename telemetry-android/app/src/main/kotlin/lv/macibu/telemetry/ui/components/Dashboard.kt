package lv.macibu.telemetry.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lv.macibu.telemetry.core.live.GPoint
import lv.macibu.telemetry.core.live.QualityLevel
import lv.macibu.telemetry.ui.theme.C
import lv.macibu.telemetry.ui.theme.Digits
import kotlin.math.abs
import kotlin.math.hypot

/** Intensity colours for acceleration, m/s². Same thresholds as the event detector's "noticeable" zone. */
fun intensityColor(a: Float): Color = when {
    abs(a) >= 4f -> C.Danger
    abs(a) >= 2.5f -> C.Warn
    else -> C.Accent
}

fun qualityColor(q: QualityLevel): Color = when (q) {
    QualityLevel.GOOD -> C.Accent
    QualityLevel.LIMITED -> C.Warn
    QualityLevel.POOR -> C.Danger
    QualityLevel.NONE -> C.Muted
}

fun qualityWord(q: QualityLevel): String = when (q) {
    QualityLevel.GOOD -> "точно"
    QualityLevel.LIMITED -> "приблизительно"
    QualityLevel.POOR -> "грубо"
    QualityLevel.NONE -> "нет данных"
}

/** Dashboard panel: graphite surface, no decoration. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 12.dp, content: @Composable () -> Unit) {
    Box(modifier.background(C.Surface, RoundedCornerShape(14.dp)).padding(padding)) { content() }
}

/** Small caption above a value. The only small text on the dashboard. */
@Composable
fun Caption(text: String, color: Color = C.Muted, size: TextUnit = 14.sp) =
    Text(text, color = color, fontSize = size, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
fun BigValue(text: String, size: TextUnit, color: Color = C.Text, weight: FontWeight = FontWeight.Bold) =
    Text(text, fontSize = size, lineHeight = size, fontFamily = Digits, fontWeight = weight, color = color, maxLines = 1)

/** Round speed-limit sign (red ring), as on the road. Shows "—" when the instructor has not set a limit. */
@Composable
fun SpeedLimitSign(limit: Int?, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).background(if (limit != null) Color.White else C.Surface2, CircleShape)
            .border(size * 0.11f, if (limit != null) C.Danger else C.Line, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            limit?.toString() ?: "—", fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.Bold,
            color = if (limit != null) Color.Black else C.Muted, fontFamily = Digits,
        )
    }
}

/**
 * Friction circle (G-force). Dot = current combined acceleration (up = speeding up, left = turning left),
 * fading trail = last seconds, small ticks = peaks of the lesson on each axis. Range ±[range] m/s².
 */
@Composable
fun GForceIndicator(
    long: Float?, lat: Float?, trail: List<GPoint>, peaks: Peaks, modifier: Modifier = Modifier, range: Float = 6f,
) {
    val lo by animateFloatAsState((long ?: 0f).coerceIn(-range, range), tween(180), label = "gLong")
    val la by animateFloatAsState((lat ?: 0f).coerceIn(-range, range), tween(180), label = "gLat")
    Canvas(modifier.aspectRatio(1f)) {
        val c = Offset(size.width / 2, size.height / 2)
        val rad = size.minDimension / 2 * 0.94f
        fun pos(l: Float, t: Float) = Offset(c.x - t.coerceIn(-range, range) / range * rad, c.y - l.coerceIn(-range, range) / range * rad)
        drawCircle(C.Surface2, rad, c)
        // Zones: noticeable (2.5) and strong (4) acceleration.
        drawCircle(C.Warn.copy(alpha = 0.55f), rad * 2.5f / range, c, style = Stroke(3f))
        drawCircle(C.Danger.copy(alpha = 0.55f), rad * 4f / range, c, style = Stroke(3f))
        drawCircle(C.Line, rad, c, style = Stroke(3f))
        drawLine(C.Line, Offset(c.x - rad, c.y), Offset(c.x + rad, c.y), 2f)
        drawLine(C.Line, Offset(c.x, c.y - rad), Offset(c.x, c.y + rad), 2f)
        // Peak ticks on the axes.
        val tick = rad * 0.07f
        peaks.accel?.let { v -> val p = pos(v, 0f); drawLine(intensityColor(v), Offset(p.x - tick, p.y), Offset(p.x + tick, p.y), 6f) }
        peaks.brake?.let { v -> val p = pos(-v, 0f); drawLine(intensityColor(v), Offset(p.x - tick, p.y), Offset(p.x + tick, p.y), 6f) }
        peaks.left?.let { v -> val p = pos(0f, v); drawLine(intensityColor(v), Offset(p.x, p.y - tick), Offset(p.x, p.y + tick), 6f) }
        peaks.right?.let { v -> val p = pos(0f, -v); drawLine(intensityColor(v), Offset(p.x, p.y - tick), Offset(p.x, p.y + tick), 6f) }
        // Trail of the last seconds.
        val recent = trail.takeLast(TRAIL_POINTS)
        recent.forEachIndexed { i, g ->
            if (g.long == null && g.lat == null) return@forEachIndexed
            val a = (i + 1f) / recent.size
            drawCircle(intensityColor(hypot(g.long ?: 0f, g.lat ?: 0f)).copy(alpha = 0.15f + 0.45f * a), rad * 0.035f, pos(g.long ?: 0f, g.lat ?: 0f))
        }
        if (long != null || lat != null) {
            val p = pos(lo, la)
            drawCircle(intensityColor(hypot(lo, la)), rad * 0.1f, p)
            drawCircle(Color.White, rad * 0.1f, p, style = Stroke(4f))
        }
    }
}

private const val TRAIL_POINTS = 25 // 5 s at 5 Hz

data class Peaks(val accel: Float?, val brake: Float?, val left: Float?, val right: Float?)

/**
 * One-directional intensity scale 0..[range] m/s² with the current value, the lesson peak (white tick)
 * and coloured zones. Null value = no data: the bar stays empty and the number shows "—".
 */
@Composable
fun IntensityScale(label: String, value: Float?, peak: Float?, modifier: Modifier = Modifier, range: Float = 6f, compact: Boolean = false) {
    val v by animateFloatAsState((value ?: 0f).coerceIn(0f, range), tween(180), label = label)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = if (compact) 15.sp else 17.sp, color = C.Muted, modifier = Modifier.width(if (compact) 92.dp else 108.dp), maxLines = 1)
        Canvas(Modifier.weight(1f).height(if (compact) 18.dp else 22.dp)) {
            val r = CornerRadius(size.height / 2, size.height / 2)
            drawRoundRect(C.Surface2, cornerRadius = r)
            listOf(2.5f, 4f).forEach { th -> val x = th / range * size.width; drawLine(C.Line, Offset(x, 0f), Offset(x, size.height), 3f) }
            if (value != null && v > 0.05f) drawRoundRect(intensityColor(v), Offset.Zero, Size(v / range * size.width, size.height), r)
            peak?.let { p -> val x = p.coerceIn(0f, range) / range * size.width; drawLine(Color.White, Offset(x, -2f), Offset(x, size.height + 2f), 4f) }
        }
        Text(
            value?.let { "%.1f".format(if (it > 0f) it else 0f) } ?: "—", // never "-0.0"
            fontSize = if (compact) 20.sp else 24.sp, fontFamily = Digits, fontWeight = FontWeight.SemiBold,
            color = value?.let { intensityColor(it) } ?: C.Muted, modifier = Modifier.width(if (compact) 50.dp else 58.dp), maxLines = 1,
        )
    }
}

/** Real-time chart of longitudinal (green) and lateral (amber) acceleration over the recent history. */
@Composable
fun LiveAccelChart(history: List<GPoint>, windowMs: Long, modifier: Modifier = Modifier, range: Float = 6f) {
    Canvas(modifier) {
        drawRoundRect(C.Surface2, cornerRadius = CornerRadius(10f, 10f))
        val midY = size.height / 2
        fun y(v: Float) = midY - v.coerceIn(-range, range) / range * (size.height / 2 * 0.92f)
        listOf(-4f, -2.5f, 2.5f, 4f).forEach { th ->
            drawLine((if (abs(th) >= 4f) C.Danger else C.Warn).copy(alpha = 0.35f), Offset(0f, y(th)), Offset(size.width, y(th)), 2f)
        }
        drawLine(C.Line, Offset(0f, midY), Offset(size.width, midY), 2f)
        if (history.size < 2) return@Canvas
        val tEnd = history.last().tMs
        fun x(t: Long) = size.width * (1f - (tEnd - t).toFloat() / windowMs)
        fun line(color: Color, f: (GPoint) -> Float?) {
            val path = Path()
            var started = false
            var prevT = 0L
            for (g in history) {
                val v = f(g)
                if (v == null || (started && g.tMs - prevT > 1_500)) { started = false; if (v == null) continue }
                if (!started) { path.moveTo(x(g.tMs), y(v)); started = true } else path.lineTo(x(g.tMs), y(v))
                prevT = g.tMs
            }
            drawPath(path, color, style = Stroke(4f))
        }
        line(C.Warn) { it.lat }
        line(C.Accent) { it.long }
    }
}

/** Status line: coloured dot + label + value. */
@Composable
fun StatusRow(label: String, value: String, color: Color, valueSize: TextUnit = 18.sp, labelWidth: Dp = 0.dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Text(label, color = C.Muted, fontSize = 15.sp, maxLines = 1, modifier = if (labelWidth > 0.dp) Modifier.width(labelWidth) else Modifier)
        Text(value, color = C.Text, fontSize = valueSize, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Score bar 0..100 for the training-quality block; null = "мало данных", never a made-up number. */
@Composable
fun ScoreBar(label: String, score: Int?, reason: String?, compact: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontSize = if (compact) 15.sp else 17.sp, color = C.Text, modifier = Modifier.weight(1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (score != null) {
            Canvas(Modifier.weight(1f).height(if (compact) 12.dp else 14.dp)) {
                val r = CornerRadius(size.height / 2, size.height / 2)
                drawRoundRect(C.Surface2, cornerRadius = r)
                drawRoundRect(C.score(score), Offset.Zero, Size(size.width * score / 100f, size.height), r)
            }
            Text("$score", fontSize = if (compact) 20.sp else 22.sp, fontFamily = Digits, fontWeight = FontWeight.Bold, color = C.score(score),
                modifier = Modifier.width(44.dp), maxLines = 1)
        } else {
            Text(if (reason != null) "мало данных" else "—", fontSize = 15.sp, color = C.Muted, modifier = Modifier.weight(1f).padding(end = 4.dp), maxLines = 1)
        }
    }
}

/** Big touch tab for the dashboard's secondary panel. */
@Composable
fun DashTab(text: String, selected: Boolean, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.height(if (compact) 42.dp else 48.dp).background(if (selected) C.Surface2 else C.Surface, RoundedCornerShape(10.dp))
            .border(2.dp, if (selected) C.Accent else C.Line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = if (compact) 14.sp else 16.sp, fontWeight = FontWeight.SemiBold, color = if (selected) C.Text else C.Muted, maxLines = 1) }
}
