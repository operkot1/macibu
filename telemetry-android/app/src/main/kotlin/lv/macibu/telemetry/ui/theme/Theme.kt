package lv.macibu.telemetry.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object C {
    // Graphite (neutral, not blue-tinted) for a dashboard look; high-contrast text.
    val Bg = Color(0xFF0D0E10)
    val Surface = Color(0xFF17191C)
    val Surface2 = Color(0xFF23262B)
    val Line = Color(0xFF353A41)
    val Text = Color(0xFFF2F4F7)
    val Muted = Color(0xFF9EA6B0)
    val Accent = Color(0xFF2EE6A6)
    val Blue = Color(0xFF4DA3FF)
    val Warn = Color(0xFFFFB020)
    val Danger = Color(0xFFFF4D5E)
    val Demo = Color(0xFFB57CFF)

    fun score(v: Int?): Color = when {
        v == null -> Muted
        v >= 90 -> Accent
        v >= 75 -> Warn
        else -> Danger
    }
}

private val scheme = darkColorScheme(
    primary = C.Accent, onPrimary = Color(0xFF00281B), secondary = C.Blue, background = C.Bg, onBackground = C.Text,
    surface = C.Surface, onSurface = C.Text, surfaceVariant = C.Surface2, onSurfaceVariant = C.Muted, error = C.Danger,
    outline = C.Line,
)

private val typography = Typography(
    headlineLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 32.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 26.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 18.sp),
    bodyLarge = TextStyle(fontSize = 18.sp),
    bodyMedium = TextStyle(fontSize = 16.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp),
)

val Digits = FontFamily.Monospace

@Composable
fun TelemetryTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, typography = typography) {
    CompositionLocalProvider(LocalContentColor provides C.Text, content = content)
}
