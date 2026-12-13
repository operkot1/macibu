package lv.macibu.telemetry.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lv.macibu.telemetry.ui.theme.C
import java.util.Locale
import kotlin.math.abs

// ---------- Buttons ----------

/** Primary action (one per screen). Accent fill, optional leading icon. */
@Composable
fun BigButton(
    text: String, modifier: Modifier = Modifier, color: Color = C.Accent, enabled: Boolean = true,
    icon: ImageVector? = null, onClick: () -> Unit,
) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 60.dp),
        shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = color, contentColor = if (color == C.Danger) Color.White else C.AccentInk,
            disabledContainerColor = C.Surface2, disabledContentColor = C.Faint,
        ),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(24.dp)); Spacer(Modifier.width(10.dp)) }
        Text(text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

/** Secondary action: tonal surface, no outline. */
@Composable
fun SecondaryButton(
    text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null,
    tint: Color = C.Text, onClick: () -> Unit,
) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = C.Surface2, contentColor = tint, disabledContainerColor = C.Surface2.copy(alpha = 0.5f), disabledContentColor = C.Faint,
        ),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------- Containers ----------

/** Panel on the background. Layered colour instead of a border. */
@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.background(C.Surface, RoundedCornerShape(20.dp)).padding(padding), content = content)
}

/** Title of a block with an optional trailing action (e.g. "See all"). */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null, action: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = C.Muted)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = action)
    }
}

/** Screen title row. On tablets the navigation lives in the side rail, so this is just title + actions. */
@Composable
fun ScreenHeader(title: String, onBack: (() -> Unit)? = null, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = if (onBack != null) 8.dp else 24.dp, end = 16.dp, top = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.size(52.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.Text, modifier = Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f).padding(start = if (onBack != null) 4.dp else 0.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Centered illustration + text for empty lists. */
@Composable
fun EmptyState(icon: ImageVector, title: String, text: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(64.dp).background(C.Surface2, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, tint = C.Muted, modifier = Modifier.size(30.dp)) }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = C.Muted, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
        action?.invoke()
    }
}

// ---------- Lists ----------

/** Initials in a circle with a stable colour per name. */
@Composable
fun Avatar(name: String, size: Dp = 44.dp) {
    val hues = listOf(Color(0xFF3B82F6), Color(0xFF14B8A6), Color(0xFFF59E0B), Color(0xFFEC4899), Color(0xFF8B5CF6), Color(0xFF22C55E), Color(0xFFEF4444))
    val c = hues[abs(name.hashCode()) % hues.size]
    val initials = name.split(' ', '-').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "?" }
    Box(Modifier.size(size).background(c.copy(alpha = 0.22f), CircleShape), contentAlignment = Alignment.Center) {
        Text(initials, color = c, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.36f).sp)
    }
}

/** Tappable row: leading slot, title/subtitle, trailing slot. Selected = accent tint + outline. */
@Composable
fun ListRow(
    title: String, modifier: Modifier = Modifier, subtitle: String? = null, selected: Boolean = false,
    leading: (@Composable () -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null, onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp)
            .background(if (selected) C.AccentSoft else C.Surface2, shape)
            .then(if (selected) Modifier.border(1.5.dp, C.Accent, shape) else Modifier)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = trailing)
    }
}

// ---------- Values ----------

/** Small coloured label (role, status). */
@Composable
fun Pill(text: String, color: Color = C.Muted, modifier: Modifier = Modifier) {
    Text(
        text, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = modifier.background(color.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
fun DemoBadge(modifier: Modifier = Modifier) {
    Text(
        "DEMO DATA", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp,
        modifier = modifier.background(C.Demo, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Score as a compact coloured badge for list rows. */
@Composable
fun ScoreBadge(score: Int?, modifier: Modifier = Modifier) {
    val c = C.score(score)
    Box(modifier.widthIn(min = 52.dp).background(c.copy(alpha = 0.15f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(score?.toString() ?: "—", color = c, fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
    }
}

/** Score as a progress ring (0–100). Null = grey ring with a dash ("not enough data"). */
@Composable
fun ScoreCircle(score: Int?, size: Dp = 96.dp, label: String? = null) {
    val c = C.score(score)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(size)) {
                val w = (this.size.minDimension * 0.09f).coerceAtLeast(4f)
                val arc = Size(this.size.width - w, this.size.height - w)
                val tl = Offset(w / 2, w / 2)
                drawArc(C.Surface3, 135f, 270f, false, tl, arc, style = Stroke(w, cap = StrokeCap.Round))
                if (score != null) drawArc(c, 135f, 270f * score.coerceIn(0, 100) / 100f, false, tl, arc, style = Stroke(w, cap = StrokeCap.Round))
            }
            Text(score?.toString() ?: "—", fontSize = (size.value / 2.8).sp, fontWeight = FontWeight.SemiBold, color = c)
        }
        if (label != null) Text(label, color = C.Muted, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.width(size + 28.dp))
    }
}

/** Label above a value. */
@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = C.Muted, fontSize = 13.sp)
        Text(value, color = C.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** KPI tile: label, big value, optional unit and hint. */
@Composable
fun KpiTile(label: String, value: String, modifier: Modifier = Modifier, unit: String? = null, hint: String? = null, valueColor: Color = C.Text, icon: ImageVector? = null) {
    Column(modifier.background(C.Surface, RoundedCornerShape(18.dp)).padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Icon(icon, null, tint = C.Muted, modifier = Modifier.size(16.dp))
            Text(label, color = C.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(value, color = valueColor, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (unit != null) Text(unit, color = C.Muted, fontSize = 15.sp, modifier = Modifier.padding(bottom = 3.dp))
        }
        if (hint != null) Text(hint, color = C.Faint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

fun fmtDuration(s: Long): String = if (s >= 3600) "%d:%02d:%02d".format(Locale.US, s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(Locale.US, s / 60, s % 60)
fun fmtKm(m: Double): String = "%.1f km".format(Locale.US, m / 1000)

/** "1 event", "3 events". */
fun plural(n: Int, one: String, many: String = one + "s"): String = "$n " + if (n == 1) one else many

/**
 * Minutes the car stood during a lesson when that is worth telling (5+ min and at least a quarter of the lesson):
 * instructors leave a lesson running through a break, and "69 min" for 16 min of driving misleads.
 */
fun parkedMinutes(durationS: Long, movingTimeS: Long): Long? =
    (durationS - movingTimeS).takeIf { it >= 300 && it * 4 >= durationS }?.let { it / 60 }
