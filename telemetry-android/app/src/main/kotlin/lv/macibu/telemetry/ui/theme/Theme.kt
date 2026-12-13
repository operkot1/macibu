package lv.macibu.telemetry.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design tokens. One dark graphite theme (the app lives in a car, often at night), layered surfaces
 * instead of borders, one accent colour reserved for the primary action and good results.
 */
object C {
    val Bg = Color(0xFF0E0F12)
    /** Cards and panels. */
    val Surface = Color(0xFF16181C)
    /** Inputs, list rows, secondary buttons. */
    val Surface2 = Color(0xFF1F2227)
    /** Pressed / selected rows. */
    val Surface3 = Color(0xFF292D33)
    val Line = Color(0xFF2B2F36)
    val Text = Color(0xFFF2F4F7)
    val Muted = Color(0xFF9AA3AE)
    val Faint = Color(0xFF656E7A)
    val Accent = Color(0xFF2EE6A6)
    val AccentInk = Color(0xFF032319)
    val AccentSoft = Color(0x1F2EE6A6)
    val Blue = Color(0xFF4DA3FF)
    val Warn = Color(0xFFFFB020)
    val Danger = Color(0xFFFF4D5E)
    val DangerSoft = Color(0x26FF4D5E)
    val Demo = Color(0xFFB57CFF)

    fun score(v: Int?): Color = when {
        v == null -> Muted
        v >= 90 -> Accent
        v >= 75 -> Warn
        else -> Danger
    }
}

/** Spacing scale (8 dp grid). */
object Sp {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

private val scheme = darkColorScheme(
    primary = C.Accent, onPrimary = C.AccentInk, primaryContainer = C.AccentSoft, onPrimaryContainer = C.Accent,
    secondary = C.Blue, background = C.Bg, onBackground = C.Text,
    surface = C.Surface, onSurface = C.Text, surfaceVariant = C.Surface2, onSurfaceVariant = C.Muted,
    surfaceContainer = C.Surface, surfaceContainerHigh = C.Surface2, surfaceContainerHighest = C.Surface3,
    surfaceContainerLow = C.Surface, surfaceContainerLowest = C.Bg,
    error = C.Danger, outline = C.Line, outlineVariant = C.Line,
)

// Roboto (system font) has tabular digits by default, so live numbers do not jitter.
private val base = TextStyle(fontFamily = FontFamily.Default)

private val typography = Typography(
    displayLarge = base.copy(fontWeight = FontWeight.Bold, fontSize = 56.sp, lineHeight = 60.sp, letterSpacing = (-1).sp),
    displayMedium = base.copy(fontWeight = FontWeight.Bold, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-0.5).sp),
    headlineLarge = base.copy(fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.3).sp),
    headlineMedium = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp),
    headlineSmall = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 28.sp),
    titleLarge = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 26.sp),
    titleMedium = base.copy(fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 24.sp),
    titleSmall = base.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
    bodyLarge = base.copy(fontSize = 17.sp, lineHeight = 24.sp),
    bodyMedium = base.copy(fontSize = 15.sp, lineHeight = 21.sp),
    bodySmall = base.copy(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp),
    labelMedium = base.copy(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp, letterSpacing = 0.3.sp),
    labelSmall = base.copy(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp),
)

/** Numbers: same family as the text (Roboto digits are tabular), not the old monospace. */
val Digits: FontFamily = FontFamily.Default

@Composable
fun TelemetryTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes) {
    CompositionLocalProvider(LocalContentColor provides C.Text, content = content)
}
