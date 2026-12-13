package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import lv.macibu.telemetry.core.auth.AccessPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.live.LiveEvent
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.core.model.TripReport
import lv.macibu.telemetry.data.db.LessonEntity
import lv.macibu.telemetry.ui.components.BigButton
import lv.macibu.telemetry.ui.components.Card
import lv.macibu.telemetry.ui.components.DemoBadge
import lv.macibu.telemetry.ui.components.SecondaryButton
import lv.macibu.telemetry.ui.components.parkedMinutes
import lv.macibu.telemetry.ui.components.fmtDuration
import lv.macibu.telemetry.ui.theme.C
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ACCEL = setOf(EventType.HARSH_ACCELERATION)
private val BRAKE = setOf(EventType.HARSH_BRAKING, EventType.EMERGENCY_BRAKING)

private sealed interface SummaryState {
    data object Loading : SummaryState
    data class Ready(val lesson: LessonEntity, val report: TripReport?, val studentName: String? = null, val canChangeStudent: Boolean = false) : SummaryState
    data class Failed(val msg: String) : SummaryState
}

/**
 * Shown right after the long-press Finish: a calm one-screen recap (duration, distance, harsh
 * accelerations and brakings, the strongest of each with its time, and when they happened). The full
 * analysis with the map is one tap away ("Detailed analytics"). Reads only the stored report, so it
 * opens instantly even after a long lesson.
 */
@Composable
fun TripSummaryScreen(container: AppContainer?, lessonId: String, onDetails: () -> Unit, onNewTrip: () -> Unit) {
    var reload by remember { mutableIntStateOf(0) }
    var changing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val state by produceState<SummaryState>(SummaryState.Loading, lessonId, reload) {
        value = try {
            container?.lessons?.summary(lessonId)?.let { (l, r) ->
                val s = container.sessions.current()
                SummaryState.Ready(l, r, container.users.byId(l.studentId)?.displayName, AccessPolicy.canEditLesson(s.role, s.userId, l.instructorId))
            } ?: SummaryState.Failed("Lesson not found")
        } catch (e: SecurityException) {
            SummaryState.Failed(e.message ?: "No access")
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(C.Bg)) {
        val wide = maxWidth >= 840.dp
        val compact = maxHeight < 640.dp
        val screenH = maxHeight
        when (val s = state) {
            SummaryState.Loading -> Unit // stored report only: loads in milliseconds, a spinner would just flicker
            is SummaryState.Failed -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(s.msg, color = C.Muted, fontSize = 18.sp)
                BigButton("New trip", icon = Icons.Outlined.Add, onClick = onNewTrip)
            }
            is SummaryState.Ready -> {
                // Landscape head units: one screen, no scrolling; cards stretch to fill the height.
                val fill = maxHeight >= 420.dp
                Column(
                    Modifier.fillMaxSize().then(if (fill) Modifier else Modifier.verticalScroll(rememberScrollState()))
                        .padding(horizontal = if (compact) 28.dp else 40.dp, vertical = if (compact) 20.dp else 32.dp),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 20.dp),
                ) {
                    Header(s.lesson, s.report, compact)
                    // Cards take the free height, capped so a tall screen doesn't stretch them into empty boxes.
                    val free = screenH - (if (compact) 210.dp else 270.dp)
                    val body = Modifier.fillMaxWidth().height(
                        if (!fill) (if (wide) 220.dp else 440.dp) else if (wide) free.coerceIn(200.dp, 320.dp) else free.coerceIn(320.dp, 560.dp),
                    )
                    if (s.report == null) {
                        Card(body) {
                            Text("Not enough data for the analysis", fontSize = 18.sp, fontWeight = FontWeight.Medium)
                            Text("The drive was too short or no sensor data was recorded.", color = C.Muted, fontSize = 15.sp)
                        }
                    } else Body(s.report, wide, body)
                    if (fill) Spacer(Modifier.weight(1f))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        // Who the lesson was recorded for; the instructor fixes a wrong pick right here.
                        if (s.studentName != null) {
                            if (s.canChangeStudent && container != null) {
                                SecondaryButton("${s.studentName}  ·  Change", icon = Icons.Outlined.SwapHoriz, modifier = Modifier.height(60.dp).widthIn(max = 320.dp)) { changing = true }
                            } else Text(s.studentName, fontSize = 18.sp, color = C.Muted, maxLines = 1)
                        }
                        Spacer(Modifier.weight(1f))
                        SecondaryButton("New trip", icon = Icons.Outlined.Add, modifier = Modifier.height(60.dp), onClick = onNewTrip)
                        BigButton("Detailed analytics", icon = Icons.AutoMirrored.Outlined.ArrowForward, enabled = s.report != null, onClick = onDetails)
                    }
                }
            }
        }
    }
    val ready = state as? SummaryState.Ready
    if (changing && container != null && ready != null) {
        ChangeStudentDialog(container, ready.lesson.studentId, onClose = { changing = false }, onPicked = { sid ->
            changing = false
            scope.launch { runCatching { container.lessons.changeStudent(lessonId, sid) }; container.requestSync(); reload++ }
        })
    }
}

@Composable
private fun Header(l: LessonEntity, r: TripReport?, compact: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CheckCircle, null, tint = C.Success, modifier = Modifier.size(22.dp))
                Text("  Trip complete", fontSize = 15.sp, color = C.Muted)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                // A lesson left running through a long stop: the headline is the time actually driven.
                val parked = r?.stats?.let { parkedMinutes(it.durationS, it.movingTimeS) }
                Text(
                    fmtDuration(if (parked != null) r.stats.movingTimeS else r?.stats?.durationS ?: 0),
                    fontSize = if (compact) 44.sp else 56.sp, fontWeight = FontWeight.Medium,
                )
                Text(
                    r?.let { "   %.1f km".format(Locale.US, it.stats.distanceM / 1000) } ?: "",
                    fontSize = if (compact) 24.sp else 30.sp, color = C.Muted, modifier = Modifier.padding(bottom = if (compact) 6.dp else 9.dp),
                )
                if (parked != null) Text(
                    "   driving · parked $parked min of ${fmtDuration(r.stats.durationS)}",
                    fontSize = if (compact) 14.sp else 16.sp, color = C.Warn, modifier = Modifier.padding(bottom = if (compact) 9.dp else 13.dp),
                )
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (l.isDemo) DemoBadge()
            Text(SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(l.startMs)), color = C.Faint, fontSize = 14.sp)
        }
    }
}

private fun DrivingEvent.g() = peakValue / LiveEvent.G

@Composable
private fun Body(r: TripReport, wide: Boolean, modifier: Modifier) {
    val accel = r.events.filter { it.type in ACCEL }
    val brake = r.events.filter { it.type in BRAKE }
    val start = r.stats.startMs
    val tiles: @Composable (Modifier) -> Unit = { m ->
        Row(m, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ManeuverTile("Harsh accelerations", accel, start, r.stats.maxLongAccMps2, Modifier.weight(1f).fillMaxHeight())
            ManeuverTile("Harsh brakings", brake, start, r.stats.maxBrakeMps2, Modifier.weight(1f).fillMaxHeight())
        }
    }
    if (wide) Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles(Modifier.weight(1f).fillMaxHeight())
        Timeline(accel, brake, r.stats.startMs, r.stats.endMs, Modifier.weight(1.15f).fillMaxHeight())
    } else Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles(Modifier.fillMaxWidth().weight(1f))
        Timeline(accel, brake, r.stats.startMs, r.stats.endMs, Modifier.fillMaxWidth().weight(1f))
    }
}

/** Count, then the strongest event with its time. With no events, the trip's peak (no time) for context. */
@Composable
private fun ManeuverTile(title: String, events: List<DrivingEvent>, startMs: Long, peakMps2: Float?, modifier: Modifier) {
    Card(modifier) {
        Text(title, color = C.Muted, fontSize = 14.sp, maxLines = 1)
        Text("${events.size}", fontSize = 56.sp, lineHeight = 60.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        val top = events.maxByOrNull { it.peakValue }
        if (top != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(if (top.severity >= Severity.HIGH) C.Danger else C.Warn, CircleShape))
                Text("  max %.2f g".format(Locale.US, top.g()), fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
            Text("at ${fmtDuration(((top.startMs - startMs) / 1000).coerceAtLeast(0))} into the trip", fontSize = 14.sp, color = C.Muted, maxLines = 1)
        } else {
            Text(peakMps2?.let { "peak %.2f g · within norm".format(Locale.US, it / LiveEvent.G) } ?: "none", fontSize = 15.sp, color = C.Muted)
        }
    }
}

/** When the maneuvers happened: accelerations up, brakings down, height = g, along the trip time. */
@Composable
private fun Timeline(accel: List<DrivingEvent>, brake: List<DrivingEvent>, startMs: Long, endMs: Long, modifier: Modifier) {
    val line = C.Line
    val warn = C.Warn
    val danger = C.Danger
    Card(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Over the trip", color = C.Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("▲ acceleration   ▼ braking", color = C.Faint, fontSize = 12.sp)
        }
        if (accel.isEmpty() && brake.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("No harsh maneuvers", color = C.Muted, fontSize = 16.sp)
            }
            return@Card
        }
        val maxG = ((accel + brake).maxOf { it.g() }).coerceAtLeast(0.5f)
        val span = (endMs - startMs).coerceAtLeast(1)
        Canvas(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) {
            val mid = size.height / 2
            val bw = 4.dp.toPx()
            drawLine(line, Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx())
            fun bar(e: DrivingEvent, up: Boolean) {
                val x = ((e.startMs - startMs).toFloat() / span).coerceIn(0f, 1f) * (size.width - bw) + bw / 2
                val h = (e.g() / maxG) * (mid - 2.dp.toPx())
                val c = if (e.severity >= Severity.HIGH) danger else warn
                drawLine(c, Offset(x, mid), Offset(x, if (up) mid - h else mid + h), bw, cap = StrokeCap.Round)
            }
            accel.forEach { bar(it, true) }
            brake.forEach { bar(it, false) }
        }
        Row(Modifier.fillMaxWidth()) {
            Text("00:00", color = C.Faint, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text(fmtDuration(span / 1000), color = C.Faint, fontSize = 11.sp)
        }
    }
}

