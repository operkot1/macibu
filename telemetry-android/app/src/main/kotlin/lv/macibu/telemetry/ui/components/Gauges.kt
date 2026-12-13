package lv.macibu.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import lv.macibu.telemetry.ui.theme.C
import kotlin.math.abs
import kotlin.math.hypot

private fun accColor(a: Float) = when {
    abs(a) >= 4f -> C.Danger
    abs(a) >= 2.5f -> C.Warn
    else -> C.Accent
}

/** Horizontal bar centred at zero: −[range]..+[range] m/s². No numbers → readable at a glance. */
@Composable
fun CenterBar(value: Float?, range: Float, modifier: Modifier) {
    Canvas(modifier) {
        val r = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(C.Surface2, cornerRadius = r)
        val mid = size.width / 2
        listOf(-4f, -2.5f, 2.5f, 4f).forEach { th ->
            val x = mid + th / range * mid
            drawLine(C.Line, Offset(x, 0f), Offset(x, size.height), 3f)
        }
        drawLine(C.Muted, Offset(mid, 0f), Offset(mid, size.height), 3f)
        if (value != null) {
            val w = (value.coerceIn(-range, range) / range) * mid
            val left = if (w >= 0) mid else mid + w
            drawRoundRect(accColor(value), Offset(left, size.height * 0.15f), Size(abs(w), size.height * 0.7f), r)
        }
    }
}

/** Friction circle: dot shows combined longitudinal (up = acceleration) and lateral acceleration. */
@Composable
fun GCircle(long: Float?, lat: Float?, modifier: Modifier, range: Float = 6f) {
    Canvas(modifier.aspectRatio(1f)) {
        val c = Offset(size.width / 2, size.height / 2)
        val rad = size.minDimension / 2 * 0.95f
        drawCircle(C.Surface2, rad, c)
        listOf(2.5f, 4f).forEach { drawCircle(C.Line, rad * it / range, c, style = Stroke(3f)) }
        drawLine(C.Line, Offset(c.x - rad, c.y), Offset(c.x + rad, c.y), 2f)
        drawLine(C.Line, Offset(c.x, c.y - rad), Offset(c.x, c.y + rad), 2f)
        if (long != null || lat != null) {
            val lo = (long ?: 0f).coerceIn(-range, range)
            val la = (lat ?: 0f).coerceIn(-range, range)
            // Left acceleration (positive lat) is drawn to the left.
            val p = Offset(c.x - la / range * rad, c.y - lo / range * rad)
            drawCircle(accColor(hypot(lo, la)), rad * 0.11f, p)
            drawCircle(Color.White, rad * 0.11f, p, style = Stroke(3f))
        }
    }
}
