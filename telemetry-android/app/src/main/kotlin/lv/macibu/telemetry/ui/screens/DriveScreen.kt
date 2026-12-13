package lv.macibu.telemetry.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingDown
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.GpsNotFixed
import androidx.compose.material.icons.outlined.GpsOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.live.LiveEvent
import lv.macibu.telemetry.core.live.LiveEventKind
import lv.macibu.telemetry.core.live.LiveLevel
import lv.macibu.telemetry.recording.LiveBus
import lv.macibu.telemetry.recording.LiveState
import lv.macibu.telemetry.recording.RecStatus
import lv.macibu.telemetry.recording.RecordingService
import lv.macibu.telemetry.ui.components.fmtDuration
import lv.macibu.telemetry.ui.components.fmtKm
import lv.macibu.telemetry.ui.theme.C
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val LIMITS = listOf<Int?>(null, 30, 50, 70, 90, 110)

/**
 * Live mode: what the student sees during the drive, readable with peripheral vision: a thin status
 * bar, the speed, a small G bubble, the last harsh acceleration / braking, and a small long-press
 * Finish. History and the speed-limit setting are one tap away in a bottom sheet; the full analysis
 * comes after the drive (Trip summary → report).
 *
 * Every number comes from the recording pipeline ([LiveBus]); nothing is substituted when a sensor
 * is missing. Demo lessons are marked DEMO.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriveScreen(@Suppress("UNUSED_PARAMETER") container: AppContainer?, onFinished: (String) -> Unit) {
    val s by LiveBus.readOnly.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(s.status) {
        if (s.status == RecStatus.FINISHED) s.lessonId?.let { id ->
            LiveBus.state.value = LiveState()
            onFinished(id)
        }
    }
    var sheet by remember { mutableStateOf(false) }
    val events = s.live.events
    val flash = rememberEdgeFlash(events)

    BoxWithConstraints(Modifier.fillMaxSize().background(C.Bg).edgeGlow(flash)) {
        val compact = maxHeight < 560.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            StatusBar(s)
            Row(
                Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val big = if (compact) 112.sp else 144.sp
                    Text(
                        s.speedKmh?.let { "%.0f".format(Locale.US, it) } ?: "—",
                        fontSize = big, lineHeight = big, fontWeight = FontWeight.Normal, color = C.Text, letterSpacing = (-2).sp,
                    )
                    Text("km/h", fontSize = if (compact) 16.sp else 18.sp, color = C.Muted)
                    // Lessons get left running through a break (seen: 53 min parked in a 69 min lesson). A calm line
                    // for the instructor, no pop-up: nothing here should startle the student.
                    if (s.parkedS >= PARKED_HINT_S) Text(
                        "Parked ${s.parkedS / 60} min · hold Finish to end the lesson",
                        fontSize = if (compact) 15.sp else 17.sp, color = C.Warn, modifier = Modifier.padding(top = 10.dp),
                    )
                }
                Spacer(Modifier.width(if (compact) 40.dp else 64.dp))
                GBubble(s.longAcc, s.latAcc, if (compact) 96.dp else 120.dp)
            }
            Row(
                Modifier.fillMaxWidth().height(if (compact) 104.dp else 124.dp).padding(bottom = if (compact) 12.dp else 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom,
            ) {
                EventLanes(events, s.startedAtMs, compact, Modifier.weight(1f).fillMaxHeight()) { sheet = true }
                HoldToFinish(compact) { RecordingService.command(ctx, RecordingService.ACTION_STOP) }
            }
        }
        if (s.status == RecStatus.FINISHING) SavingOverlay()
    }

    if (sheet) {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { sheet = false }, sheetState = state, containerColor = C.Surface, contentColor = C.Text) {
            TripSheet(s) { limit ->
                RecordingService.command(ctx, RecordingService.ACTION_LIMIT) { putExtra(RecordingService.EXTRA_LIMIT, limit ?: -1) }
            }
        }
    }
}

// ---------- Status bar ----------

@Composable
private fun StatusBar(s: LiveState) {
    // Re-read the wall clock when the lesson timer ticks (every second from the service): no extra loop.
    val clock = remember(s.elapsedS / 5) { System.currentTimeMillis() }
    Box(Modifier.fillMaxWidth().height(32.dp)) {
        val fixAge = s.gpsFixAgeS
        val (icon, label, color) = when {
            s.isDemo -> Triple(Icons.Outlined.GpsFixed, "GPS · demo", C.Muted)
            fixAge == null -> Triple(Icons.Outlined.GpsNotFixed, "Searching GPS", C.Warn)
            fixAge > 3 -> Triple(Icons.Outlined.GpsOff, "No GPS", C.Danger)
            (s.gpsAccuracyM ?: 99f) > 20f -> Triple(Icons.Outlined.GpsNotFixed, "GPS weak", C.Warn)
            else -> Triple(Icons.Outlined.GpsFixed, "GPS", C.Success)
        }
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
            Text(label, fontSize = 13.sp, color = if (color == C.Success) C.Muted else color)
        }
        Text(
            SimpleDateFormat("HH:mm", Locale.US).format(Date(clock)),
            fontSize = 14.sp, color = C.Muted, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.Center),
        )
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.isDemo) Text("DEMO", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = C.Demo, letterSpacing = 1.sp)
            Box(Modifier.size(7.dp).background(if (s.status == RecStatus.RECORDING) C.Danger else C.Warn, CircleShape))
            Text(fmtDuration(s.elapsedS), fontSize = 14.sp, color = C.Muted, fontWeight = FontWeight.Medium)
        }
    }
    s.error?.let { Text(it, fontSize = 13.sp, color = C.Danger, maxLines = 1) }
}

// ---------- G bubble ----------

/**
 * Minimal G indicator: a dot in a calm rounded square that drifts with acceleration (up), braking
 * (down) and turns (sideways). Full scale = 0.5 g. No rings, no numbers.
 */
@Composable
private fun GBubble(longAcc: Float?, latAcc: Float?, size: Dp) {
    val full = 0.5f * LiveEvent.G
    val ease = tween<Float>(250, easing = FastOutSlowInEasing)
    val x by animateFloatAsState(((latAcc ?: 0f) / full).coerceIn(-1f, 1f), ease, label = "gx")
    val y by animateFloatAsState(-((longAcc ?: 0f) / full).coerceIn(-1f, 1f), ease, label = "gy")
    val mag = kotlin.math.hypot(longAcc ?: 0f, latAcc ?: 0f)
    val dot = when {
        longAcc == null -> C.Faint
        mag >= 4.0f -> C.Danger
        mag >= 2.5f -> C.Warn
        else -> C.Text
    }
    val line = C.Line
    val face = C.Surface
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2
        drawRoundRect(face, cornerRadius = CornerRadius(r * 0.45f))
        drawLine(line, Offset(r, r * 0.3f), Offset(r, r * 1.7f), 1.dp.toPx())
        drawLine(line, Offset(r * 0.3f, r), Offset(r * 1.7f, r), 1.dp.toPx())
        drawCircle(dot, radius = 7.dp.toPx(), center = Offset(r + x * r * 0.7f, r + y * r * 0.7f))
    }
}

// ---------- Events ----------

@Composable
private fun EventLanes(events: List<LiveEvent>, startedAtMs: Long, compact: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    Box(modifier.clickable(onClick = onOpen)) {
        AnimatedContent(events.isEmpty(), transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(200)) }, label = "lanes") { empty ->
            if (empty) {
                Row(
                    Modifier.fillMaxSize().background(C.Surface, RoundedCornerShape(20.dp)).padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Outlined.CheckCircle, null, tint = C.Success, modifier = Modifier.size(22.dp))
                    Text("No harsh maneuvers", fontSize = if (compact) 17.sp else 19.sp, color = C.Muted)
                }
            } else {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Lane("Acceleration", events.lastOrNull { it.kind == LiveEventKind.ACCELERATION }, startedAtMs, compact, Modifier.weight(1f).fillMaxHeight())
                    Lane("Braking", events.lastOrNull { it.kind == LiveEventKind.BRAKING }, startedAtMs, compact, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun levelColor(l: LiveLevel): Color = when (l) {
    LiveLevel.MODERATE -> C.Warn
    LiveLevel.HIGH, LiveLevel.CRITICAL -> C.Danger
}

private fun sinceStart(tMs: Long, startedAtMs: Long) = fmtDuration(((tMs - startedAtMs) / 1000).coerceAtLeast(0))

@Composable
private fun Lane(title: String, e: LiveEvent?, startedAtMs: Long, compact: Boolean, modifier: Modifier) {
    Row(
        modifier.background(C.Surface, RoundedCornerShape(20.dp)).padding(horizontal = 20.dp, vertical = if (compact) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 13.sp, color = C.Muted, maxLines = 1)
            AnimatedContent(e, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(200)) }, label = title) { ev ->
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        ev?.let { "%.2f g".format(Locale.US, it.peakG) } ?: "—",
                        fontSize = if (compact) 26.sp else 30.sp, fontWeight = FontWeight.Medium,
                        color = if (ev == null) C.Faint else C.Text, maxLines = 1,
                    )
                    if (ev != null) Text(sinceStart(ev.tMs, startedAtMs), fontSize = 14.sp, color = C.Muted, modifier = Modifier.padding(bottom = 4.dp), maxLines = 1)
                }
            }
        }
        LevelMeter(e?.level)
    }
}

/** A short scale green → amber → red, lit up to the event's level. */
@Composable
private fun LevelMeter(level: LiveLevel?) {
    val lit = when (level) { null -> 0; LiveLevel.MODERATE -> 2; LiveLevel.HIGH, LiveLevel.CRITICAL -> 3 }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(C.Success to 1, C.Warn to 2, C.Danger to 3).forEach { (c, n) ->
            Box(Modifier.width(18.dp).height(6.dp).background(if (lit >= n) c else C.Surface3, RoundedCornerShape(3.dp)))
        }
    }
}

// ---------- Edge flash ----------

private class EdgeFlash {
    val alpha = Animatable(0f)
    var color by mutableStateOf(Color.Transparent)
}

/** Soft flash along the screen edges when a new event appears (amber: moderate, red: high). */
@Composable
private fun rememberEdgeFlash(events: List<LiveEvent>): EdgeFlash {
    val f = remember { EdgeFlash() }
    var seen by remember { mutableIntStateOf(events.size) }
    val warn = C.Warn
    val danger = C.Danger
    LaunchedEffect(events.size) {
        if (events.size > seen) {
            f.color = if (events.last().level == LiveLevel.MODERATE) warn else danger
            f.alpha.animateTo(0.5f, tween(250, easing = FastOutSlowInEasing))
            f.alpha.animateTo(0f, tween(900, easing = FastOutSlowInEasing))
        }
        seen = events.size
    }
    return f
}

private fun Modifier.edgeGlow(f: EdgeFlash): Modifier = drawWithContent {
    drawContent()
    val a = f.alpha.value
    if (a <= 0.01f) return@drawWithContent
    val w = 28.dp.toPx()
    val c = f.color.copy(alpha = a)
    val t = Color.Transparent
    drawRect(Brush.verticalGradient(listOf(c, t), 0f, w), size = Size(size.width, w))
    drawRect(Brush.verticalGradient(listOf(t, c), size.height - w, size.height), Offset(0f, size.height - w), Size(size.width, w))
    drawRect(Brush.horizontalGradient(listOf(c, t), 0f, w), size = Size(w, size.height))
    drawRect(Brush.horizontalGradient(listOf(t, c), size.width - w, size.width), Offset(size.width - w, 0f), Size(w, size.height))
}

// ---------- Finish ----------

/** Small, bottom-right, hold 1.5 s; a thin progress line runs around the button while held. */
@Composable
private fun HoldToFinish(compact: Boolean, onFinish: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    var holding by remember { mutableStateOf(false) }
    LaunchedEffect(holding) {
        if (holding) {
            val start = System.currentTimeMillis()
            while (true) {
                progress = ((System.currentTimeMillis() - start) / 1500f).coerceAtMost(1f)
                if (progress >= 1f) { onFinish(); break }
                delay(16)
            }
            holding = false
        }
        progress = 0f
    }
    val danger = C.Danger
    val corner = 18.dp
    Box(
        Modifier.width(if (compact) 152.dp else 176.dp).fillMaxHeight()
            .background(C.Surface, RoundedCornerShape(corner))
            .drawWithContent {
                drawContent()
                if (progress > 0f) {
                    val sw = 2.5.dp.toPx()
                    val path = Path().apply {
                        addRoundRect(RoundRect(sw / 2, sw / 2, size.width - sw / 2, size.height - sw / 2, CornerRadius(corner.toPx() - sw / 2)))
                    }
                    val pm = PathMeasure().apply { setPath(path, false) }
                    val seg = Path()
                    pm.getSegment(0f, pm.length * progress, seg, true)
                    drawPath(seg, danger, style = Stroke(sw, cap = StrokeCap.Round))
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    holding = true
                    tryAwaitRelease()
                    holding = false
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (progress > 0f) "Keep holding" else "Finish",
                fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = if (progress > 0f) danger else C.Text, maxLines = 1,
            )
            Text("hold 1.5 s", fontSize = 12.sp, color = C.Muted, maxLines = 1)
        }
    }
}

@Composable
private fun SavingOverlay() {
    Box(Modifier.fillMaxSize().background(C.Bg.copy(alpha = 0.85f)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(color = C.Accent, strokeWidth = 2.dp, modifier = Modifier.size(36.dp))
            Text("Saving the drive…", fontSize = 18.sp, color = C.Muted)
        }
    }
}

// ---------- Bottom sheet: this drive ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripSheet(s: LiveState, onLimit: (Int?) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("This drive", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            SheetStat("Time", fmtDuration(s.elapsedS))
            SheetStat("Distance", fmtKm(s.distanceM))
            SheetStat("Harsh maneuvers", "${s.live.events.size}")
        }
        val events = s.live.events.asReversed()
        if (events.isEmpty()) Text("No harsh maneuvers yet.", color = C.Muted, fontSize = 16.sp)
        else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
            items(events, key = { it.tMs }) { e ->
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(sinceStart(e.tMs, s.startedAtMs), color = C.Muted, fontSize = 15.sp, modifier = Modifier.width(64.dp))
                    Icon(
                        if (e.kind == LiveEventKind.BRAKING) Icons.AutoMirrored.Outlined.TrendingDown else Icons.AutoMirrored.Outlined.TrendingUp,
                        null, tint = levelColor(e.level), modifier = Modifier.size(20.dp),
                    )
                    Text(if (e.kind == LiveEventKind.BRAKING) "Braking" else "Acceleration", fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("%.2f g".format(Locale.US, e.peakG), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        // Instructor setting, kept off the live screen: the limit used for the "Speed compliance" score.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Speed limit for scoring", fontSize = 13.sp, color = C.Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LIMITS.forEach { l ->
                    val sel = s.speedLimitKmh == l
                    Box(
                        Modifier.height(48.dp).background(if (sel) C.AccentSoft else C.Surface2, RoundedCornerShape(14.dp))
                            .clickable { onLimit(l) }.padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(l?.toString() ?: "Off", fontSize = 16.sp, color = if (sel) C.Accent else C.Text, fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}

@Composable
private fun SheetStat(label: String, value: String) {
    Column {
        Text(label, fontSize = 13.sp, color = C.Muted)
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    }
}

/** Standing this long shows the "parked" hint on the drive screen. */
private const val PARKED_HINT_S = 600L
