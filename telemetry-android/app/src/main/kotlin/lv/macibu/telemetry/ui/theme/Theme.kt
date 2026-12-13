package lv.macibu.telemetry.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Dark (default) or light palette; read through [C], so every screen recomposes when it changes. */
object ThemeState {
    var light by mutableStateOf(false)
}

private class Palette(
    val bg: Long, val surface: Long, val surface2: Long, val surface3: Long, val line: Long,
    val text: Long, val muted: Long, val faint: Long,
    val accent: Long, val accentInk: Long, val warn: Long, val danger: Long, val success: Long, val demo: Long,
)

// Calm automotive palette: near-black neutrals, one cool-blue accent, colour only where it means something.
private val DarkP = Palette(
    bg = 0xFF0A0A0B, surface = 0xFF121214, surface2 = 0xFF1C1C1E, surface3 = 0xFF26262A, line = 0xFF2A2A2E,
    text = 0xFFF5F5F7, muted = 0xFFA1A1AA, faint = 0xFF6B6B73,
    accent = 0xFF3B82F6, accentInk = 0xFFFFFFFF, warn = 0xFFF59E0B, danger = 0xFFEF4444, success = 0xFF22C55E, demo = 0xFFA78BFA,
)
private val LightP = Palette(
    bg = 0xFFF5F5F7, surface = 0xFFFFFFFF, surface2 = 0xFFEDEDF0, surface3 = 0xFFE2E2E7, line = 0xFFDCDCE1,
    text = 0xFF0B0B0C, muted = 0xFF5E5E66, faint = 0xFF8E8E96,
    accent = 0xFF2563EB, accentInk = 0xFFFFFFFF, warn = 0xFFD97706, danger = 0xFFDC2626, success = 0xFF16A34A, demo = 0xFF7C3AED,
)

/**
 * Design tokens. Dark theme by default (the app lives in a car), light as an option. Layered surfaces
 * instead of borders; the blue accent is reserved for the primary action and selection.
 */
object C {
    private val p get() = if (ThemeState.light) LightP else DarkP
    val Bg get() = Color(p.bg)
    /** Cards and panels. */
    val Surface get() = Color(p.surface)
    /** Inputs, list rows, secondary buttons. */
    val Surface2 get() = Color(p.surface2)
    /** Pressed / selected rows, tracks. */
    val Surface3 get() = Color(p.surface3)
    val Line get() = Color(p.line)
    val Text get() = Color(p.text)
    val Muted get() = Color(p.muted)
    val Faint get() = Color(p.faint)
    val Accent get() = Color(p.accent)
    val AccentInk get() = Color(p.accentInk)
    val AccentSoft get() = Color(p.accent).copy(alpha = if (ThemeState.light) 0.10f else 0.16f)
    /** Kept for older call sites: same as the accent. */
    val Blue get() = Color(p.accent)
    val Warn get() = Color(p.warn)
    val Danger get() = Color(p.danger)
    val DangerSoft get() = Color(p.danger).copy(alpha = 0.14f)
    val Success get() = Color(p.success)
    val Demo get() = Color(p.demo)

    fun score(v: Int?): Color = when {
        v == null -> Muted
        v >= 90 -> Success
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

@Composable
private fun scheme(): ColorScheme {
    val base = if (ThemeState.light) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = C.Accent, onPrimary = C.AccentInk, primaryContainer = C.AccentSoft, onPrimaryContainer = C.Accent,
        secondary = C.Accent, background = C.Bg, onBackground = C.Text,
        surface = C.Surface, onSurface = C.Text, surfaceVariant = C.Surface2, onSurfaceVariant = C.Muted,
        surfaceContainer = C.Surface, surfaceContainerHigh = C.Surface2, surfaceContainerHighest = C.Surface3,
        surfaceContainerLow = C.Surface, surfaceContainerLowest = C.Bg,
        error = C.Danger, outline = C.Line, outlineVariant = C.Line,
    )
}

// Roboto (system font) has tabular digits by default, so live numbers do not jitter.
private val base = TextStyle(fontFamily = FontFamily.Default)

private val typography = Typography(
    displayLarge = base.copy(fontWeight = FontWeight.Medium, fontSize = 56.sp, lineHeight = 60.sp, letterSpacing = (-1).sp),
    displayMedium = base.copy(fontWeight = FontWeight.Medium, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-0.5).sp),
    headlineLarge = base.copy(fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.3).sp),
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
fun TelemetryTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme(), typography = typography, shapes = shapes) {
    CompositionLocalProvider(LocalContentColor provides C.Text, content = content)
}
