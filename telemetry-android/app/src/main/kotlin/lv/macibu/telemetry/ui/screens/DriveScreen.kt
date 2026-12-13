package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.ui.components.BigValue
import lv.macibu.telemetry.ui.components.Caption
import lv.macibu.telemetry.ui.components.DashTab
import lv.macibu.telemetry.ui.components.GForceIndicator
import lv.macibu.telemetry.ui.components.IntensityScale
import lv.macibu.telemetry.ui.components.LiveAccelChart
import lv.macibu.telemetry.ui.components.LiveMap
import lv.macibu.telemetry.ui.components.Panel
import lv.macibu.telemetry.ui.components.Peaks
import lv.macibu.telemetry.ui.components.ScoreBar
import lv.macibu.telemetry.ui.components.StatusRow
import lv.macibu.telemetry.ui.components.eventKindColor
import lv.macibu.telemetry.ui.components.qualityColor
import lv.macibu.telemetry.ui.components.qualityWord
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.obd.ObdState
import lv.macibu.telemetry.core.signal.CalibrationPhase
import lv.macibu.telemetry.recording.LiveBus
import lv.macibu.telemetry.recording.LiveState
import lv.macibu.telemetry.recording.RecStatus
import lv.macibu.telemetry.recording.RecordingService
import lv.macibu.telemetry.ui.components.DemoBadge
import lv.macibu.telemetry.ui.components.StatusChip
import lv.macibu.telemetry.ui.components.fmtDuration
import lv.macibu.telemetry.ui.components.fmtKm
import lv.macibu.telemetry.ui.theme.C
import lv.macibu.telemetry.ui.theme.Digits

private val LIMITS = listOf<Int?>(null, 30, 50, 70, 90, 110)

private enum class Panel2(val title: String) { MAP("Map"), CHART("Chart"), SCORE("Score"), EVENTS("Events") }

/**
 * The live dashboard for a landscape head unit. Main values (speed, limit, G-force, time) are readable
 * from the driver's seat without touching anything; there are no pop-ups and no event alerts for the
 * driver. The only controls are for the instructor: speed-limit zone, the secondary panel tabs and a
 * long-press "finish" button (no accidental stops).
 *
 * Every number comes from the recording pipeline ([LiveBus]); missing sensors show "none"/"—", never a
 * substituted value. Demo lessons are marked DEMO.
 */
@Composable
fun DriveScreen(@Suppress("UNUSED_PARAMETER") container: AppContainer?, showMap: Boolean = true, onFinished: (String) -> Unit) {
    val s by LiveBus.readOnly.collectAsState()
    val ctx = LocalContext.current
    LaunchedEffect(s.status) {
        if (s.status == RecStatus.FINISHED) s.lessonId?.let { id ->
            LiveBus.state.value = LiveState()
            onFinished(id)
        }
    }
    var panel by rememberSaveable { mutableStateOf(Panel2.MAP) }
    BoxWithConstraints(Modifier.fillMaxSize().background(C.Bg).padding(10.dp)) {
        // Small or narrow head-unit screens (853×480, 1024×600 dp) get tighter type and short labels.
        val compact = maxHeight < 560.dp || maxWidth < 1100.dp
        val gap = if (compact) 8.dp else 10.dp
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            // LEFT: speed, limit, average, maximum.
            Column(Modifier.weight(0.27f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Panel(Modifier.fillMaxWidth().weight(1f)) {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                        if (s.isDemo) DemoBadge()
                        // No road signs and no red "over the limit" colour here: the student watches the road,
                        // not prompts on the screen. The limit is an instructor setting (bottom right).
                        BigValue(s.speedKmh?.let { "%.0f".format(it) } ?: "—", if (compact) 120.sp else 150.sp)
                        Caption("km/h", size = if (compact) 18.sp else 22.sp)
                    }
                }
                Panel(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Caption("avg")
                            BigValue(s.live.avgMovingKmh?.let { "%.0f".format(it) } ?: "—", if (compact) 28.sp else 34.sp)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Caption("max")
                            BigValue(s.live.maxKmh?.let { "%.0f".format(it) } ?: "—", if (compact) 28.sp else 34.sp)
                        }
                        if (s.rpm != null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Caption("rpm")
                            BigValue("${s.rpm}", if (compact) 28.sp else 34.sp)
                        }
                    }
                }
            }
            // CENTER: G-force and the four scales.
            Panel(Modifier.weight(0.39f).fillMaxHeight()) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Caption("G-forces, m/s²", size = 15.sp)
                        Caption(accelSourceText(s), color = qualityColor(s.live.quality.accelQuality), size = 14.sp)
                    }
                    val l = s.live
                    GForceIndicator(s.longAcc, s.latAcc, l.history, Peaks(l.peakAccel, l.peakBrake, l.peakLeft, l.peakRight),
                        Modifier.weight(1f, fill = true))
                    IntensityScale(if (compact) "Accel" else "Acceleration", s.longAcc?.coerceAtLeast(0f).takeIf { s.longAcc != null }, l.peakAccel, Modifier.fillMaxWidth(), compact = compact)
                    IntensityScale("Braking", s.longAcc?.let { (-it).coerceAtLeast(0f) }, l.peakBrake, Modifier.fillMaxWidth(), compact = compact)
                    IntensityScale("Left", s.latAcc?.coerceAtLeast(0f), l.peakLeft, Modifier.fillMaxWidth(), compact = compact)
                    IntensityScale("Right", s.latAcc?.let { (-it).coerceAtLeast(0f) }, l.peakRight, Modifier.fillMaxWidth(), compact = compact)
                }
            }
            // RIGHT: lesson, statuses, people, secondary panel, finish.
            Column(Modifier.weight(0.34f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Panel(Modifier.fillMaxWidth(), padding = 10.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)) {
                            val recColor = if (s.status == RecStatus.RECORDING) C.Danger else C.Warn
                            if (compact || s.status != RecStatus.RECORDING) Box(Modifier.size(16.dp).background(recColor, CircleShape))
                            else StatusChip("REC", recColor)
                            if (s.status == RecStatus.FINISHING) Caption("Analyzing…", color = C.Warn)
                            BigValue(fmtDuration(s.elapsedS), if (compact) 28.sp else 36.sp)
                            Spacer(Modifier.weight(1f))
                            BigValue(fmtKm(s.distanceM), if (compact) 20.sp else 26.sp, weight = FontWeight.SemiBold)
                        }
                        val vs = if (compact) 16.sp else 18.sp
                        val lw = if (compact) 64.dp else 74.dp
                        StatusRow("GPS", gpsLabel(s), gpsColor(s), vs, lw)
                        StatusRow("OBD2", obdLabel(s), obdColor(s), vs, lw)
                        StatusRow("Sensors", sensorsLabel(s), sensorsColor(s), vs, lw)
                        QualityLine(s)
                        Caption(peopleLine(s), color = C.Text, size = if (compact) 14.sp else 15.sp)
                        if (!(compact && s.calibration == CalibrationPhase.COMPLETE)) CalibrationLine(s)
                        s.recoveredGapS?.let { Caption("Recording resumed after a $it s gap", color = C.Warn) }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Panel2.entries.forEach { p -> DashTab(p.title, panel == p, Modifier.weight(1f), compact) { panel = p } }
                }
                Panel(Modifier.fillMaxWidth().weight(1f), padding = 8.dp) {
                    when (panel) {
                        Panel2.MAP -> MapPanel(s, showMap)
                        Panel2.CHART -> Column {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Caption("— longitudinal", color = C.Accent); Caption("— lateral", color = C.Warn); Caption("30 s")
                            }
                            LiveAccelChart(s.live.history, 30_000, Modifier.fillMaxWidth().weight(1f))
                        }
                        Panel2.SCORE -> ScorePanel(s, compact)
                        Panel2.EVENTS -> EventsPanel(s)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    ZoneButton(s.speedLimitKmh, if (compact) 54.dp else 72.dp, Modifier.weight(0.36f)) {
                        val idx = LIMITS.indexOf(s.speedLimitKmh).coerceAtLeast(0)
                        val next = LIMITS[(idx + 1) % LIMITS.size]
                        RecordingService.command(ctx, RecordingService.ACTION_LIMIT) { putExtra(RecordingService.EXTRA_LIMIT, next ?: -1) }
                    }
                    Box(Modifier.weight(0.64f)) {
                        HoldToStop(if (compact) 54.dp else 72.dp, compact) { RecordingService.command(ctx, RecordingService.ACTION_STOP) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MapPanel(s: LiveState, showMap: Boolean) {
    val route = s.live.route
    if (route.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Caption("The route appears after the first GPS fix", size = 15.sp) }
        return
    }
    Column {
        if (showMap) LiveMap(route, route.last(), s.preview?.events ?: emptyList(), Modifier.fillMaxWidth().weight(1f))
        else Box(Modifier.fillMaxWidth().weight(1f).background(C.Surface2))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
            Caption("● braking", color = C.Danger, size = 13.sp)
            Caption("● acceleration", color = C.Warn, size = 13.sp)
            Caption("● maneuver", color = C.Blue, size = 13.sp)
            Caption("● review", color = C.Demo, size = 13.sp)
        }
    }
}

/** Category, full title, short title for small screens (header then says "smoothness"). */
private val SCORE_ROWS = listOf(
    Triple(ScoreCategory.ACCELERATION, "Acceleration smoothness", "Accel"),
    Triple(ScoreCategory.BRAKING, "Braking smoothness", "Braking"),
    Triple(ScoreCategory.CORNERING, "Cornering smoothness", "Corners"),
    Triple(ScoreCategory.STABILITY, "Speed stability", "Speed"),
    Triple(ScoreCategory.MANEUVERS, "Maneuver smoothness", "Maneuvers"),
)

@Composable
private fun ScorePanel(s: LiveState, compact: Boolean) {
    val p = s.preview
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Caption(if (compact) "Smoothness · prelim." else "Preliminary", size = 14.sp)
            Spacer(Modifier.weight(1f))
            Caption("overall")
            BigValue(p?.overallScore?.toString() ?: "—", if (compact) 22.sp else 26.sp, C.score(p?.overallScore))
        }
        if (p == null) { Caption("Score appears after ~15 s of recording", size = 15.sp); return@Column }
        SCORE_ROWS.forEach { (cat, title, short) ->
            val c = p.category(cat)
            ScoreBar(if (compact) short else title, c?.score, c?.insufficientDataReason, compact)
        }
    }
}

@Composable
private fun EventsPanel(s: LiveState) {
    val events = s.preview?.events?.asReversed() ?: emptyList()
    if (s.preview == null) { Caption("Events appear after ~15 s of recording", size = 15.sp); return }
    if (events.isEmpty()) { Caption("No events yet", size = 16.sp); return }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(events, key = { it.id }) { e ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(fmtDuration(((e.startMs - s.startedAtMs) / 1000).coerceAtLeast(0)), fontFamily = Digits, fontSize = 17.sp, color = C.Muted)
                Box(Modifier.size(12.dp).background(eventKindColor(e), CircleShape))
                Text(e.type.title, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                // Strong braking is never called an error automatically: the instructor decides after the lesson.
                if (e.needsReview) Caption("review", color = C.Demo)
                else Caption(e.severity.title, color = if (e.severity >= Severity.HIGH) C.Danger else C.Warn)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun QualityLine(s: LiveState) {
    val q = s.live.quality
    // Wraps to a second line on narrow screens instead of cutting words off.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Caption("speed: ${qualityWord(q.speedQuality)}", color = qualityColor(q.speedQuality))
        Caption("accel: ${qualityWord(q.accelQuality)}", color = qualityColor(q.accelQuality))
        Caption("turns: ${qualityWord(q.lateralQuality)}", color = qualityColor(q.lateralQuality))
    }
}

private fun peopleLine(s: LiveState): String =
    listOfNotNull(s.studentName?.let { "Student: $it" }, s.instructorName?.let { "instr. $it" }).joinToString(" · ").ifBlank { "—" }

private fun accelSourceText(s: LiveState): String = when (s.live.quality.accelSource) {
    AccelSource.IMU_CALIBRATED -> "sensors"
    AccelSource.SPEED_DERIVED -> if (s.live.quality.speedSource == SpeedSource.OBD) "from OBD2 speed" else "from GPS speed"
    AccelSource.NONE -> "no data"
}

private fun sensorsLabel(s: LiveState): String = when {
    s.isDemo -> "demo (simulated)"
    s.hasAccelerometer && s.hasGyroscope -> "accelerometer, gyroscope"
    s.hasAccelerometer -> "accelerometer · no gyro"
    else -> "none · GPS only"
}

private fun sensorsColor(s: LiveState) = when {
    s.isDemo -> C.Demo
    s.hasAccelerometer && s.hasGyroscope -> C.Accent
    s.hasAccelerometer -> C.Warn
    else -> C.Danger
}

@Composable
private fun CalibrationLine(s: LiveState) {
    val (text, color) = when (s.calibration) {
        CalibrationPhase.COMPLETE -> "Sensors calibrated" to C.Accent
        CalibrationPhase.LEARNING_FORWARD -> "Direction calibration: ${s.forwardSamples}/30 (keep driving)" to C.Warn
        CalibrationPhase.MEASURING_GRAVITY -> "Tilt calibration: ${(s.gravityProgress * 100).toInt()}% — stay still" to C.Warn
        CalibrationPhase.WAITING_FOR_STOP -> "Calibration starts at the next stop" to C.Warn
        CalibrationPhase.NO_ACCELEROMETER -> return // already shown in the "Sensors" line
    }
    Caption(text, color = color)
}

@Composable
private fun HoldToStop(height: androidx.compose.ui.unit.Dp, compact: Boolean, onStop: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    var holding by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(holding) {
        if (holding > 0f) {
            val start = System.currentTimeMillis()
            while (holding > 0f) {
                progress = ((System.currentTimeMillis() - start) / 1500f).coerceAtMost(1f)
                if (progress >= 1f) { onStop(); holding = 0f; break }
                delay(30)
            }
        }
        progress = 0f
    }
    Box(
        Modifier.fillMaxWidth().height(height).background(C.Danger.copy(alpha = 0.25f + 0.75f * progress), RoundedCornerShape(16.dp))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    holding = System.nanoTime().toFloat()
                    tryAwaitRelease()
                    holding = 0f
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (progress > 0f) "Hold…" else "Finish", fontSize = if (compact) 20.sp else 22.sp, maxLines = 1, fontWeight = FontWeight.Bold, color = Color.White)
            if (progress == 0f) Text("hold 1.5 s", fontSize = 13.sp, color = Color.White.copy(alpha = 0.75f), maxLines = 1)
        }
    }
}

/**
 * Instructor control: the speed-limit zone used for the "Speed compliance" score. Deliberately plain
 * (no road-sign look) and placed next to the finish button, away from the student's line of sight.
 */
@Composable
private fun ZoneButton(limit: Int?, height: androidx.compose.ui.unit.Dp, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.height(height).background(C.Surface, RoundedCornerShape(16.dp)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Caption("Limit", size = 13.sp)
        Text(limit?.let { "$it" } ?: "—", fontSize = 22.sp, fontFamily = Digits, fontWeight = FontWeight.SemiBold, color = C.Muted, maxLines = 1)
    }
}

private fun gpsLabel(s: LiveState) = when {
    s.gpsFixAgeS == null -> "searching satellites"
    s.gpsFixAgeS > 3 -> "signal lost ${s.gpsFixAgeS} s"
    else -> "±${s.gpsAccuracyM?.toInt() ?: "?"} m" +
        (s.live.quality.gpsHz?.let { " · %.0f Hz".format(it) } ?: "") + (s.satellitesUsed?.let { " · $it sats" } ?: "")
}
private fun gpsColor(s: LiveState) = when {
    s.gpsFixAgeS == null || s.gpsFixAgeS > 3 -> C.Danger
    (s.gpsAccuracyM ?: 99f) > 20f -> C.Warn
    else -> C.Accent
}
private fun obdLabel(s: LiveState) = when {
    s.isDemo -> "demo"
    !s.obdConfigured -> "not connected"
    else -> when (s.obd) {
        ObdState.READY -> "connected"
        ObdState.CONNECTING, ObdState.INITIALIZING -> "connecting…"
        ObdState.NO_ECU -> "no ECU response"
        else -> "error, reconnecting"
    }
}
private fun obdColor(s: LiveState) = when {
    s.isDemo -> C.Demo
    !s.obdConfigured -> C.Muted
    s.obd == ObdState.READY -> C.Accent
    s.obd == ObdState.CONNECTING || s.obd == ObdState.INITIALIZING -> C.Warn
    else -> C.Danger
}
