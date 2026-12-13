package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.ui.components.BigValue
import lv.macibu.telemetry.ui.components.Caption
import lv.macibu.telemetry.ui.components.GForceIndicator
import lv.macibu.telemetry.ui.components.IntensityScale
import lv.macibu.telemetry.ui.components.Panel
import lv.macibu.telemetry.ui.components.Peaks
import lv.macibu.telemetry.ui.components.qualityColor
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import lv.macibu.telemetry.AppContainer
import lv.macibu.telemetry.core.obd.ObdState
import lv.macibu.telemetry.recording.LiveBus
import lv.macibu.telemetry.recording.LiveState
import lv.macibu.telemetry.recording.RecStatus
import lv.macibu.telemetry.recording.RecordingService
import lv.macibu.telemetry.ui.components.DemoBadge
import lv.macibu.telemetry.ui.components.fmtDuration
import lv.macibu.telemetry.ui.theme.C
import lv.macibu.telemetry.ui.theme.Digits

private val LIMITS = listOf<Int?>(null, 30, 50, 70, 90, 110)

/**
 * The live dashboard for a landscape head unit. Main values (speed, limit, G-force, time) are readable
 * from the driver's seat without touching anything; there are no pop-ups and no event alerts for the
 * driver. The screen is kept deliberately sparse: the map, events, scores and charts appear only in the
 * report after the lesson. The only controls are for the instructor: speed-limit zone and a long-press
 * "finish" button (no accidental stops).
 *
 * Every number comes from the recording pipeline ([LiveBus]); missing sensors show "none"/"—", never a
 * substituted value. Demo lessons are marked DEMO.
 */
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
    BoxWithConstraints(Modifier.fillMaxSize().background(C.Bg).padding(10.dp)) {
        // Small or narrow head-unit screens (853×480, 1024×600 dp) get tighter type and short labels.
        val compact = maxHeight < 560.dp || maxWidth < 1100.dp
        val gap = if (compact) 8.dp else 10.dp
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            // LEFT: current speed only. Average/max/rpm were removed: extra numbers distract the student.
            Column(Modifier.weight(0.28f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Panel(Modifier.fillMaxWidth().weight(1f)) {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
                        if (s.isDemo) DemoBadge()
                        // No road signs and no red "over the limit" colour here: the student watches the road,
                        // not prompts on the screen. The limit is an instructor setting (bottom right).
                        BigValue(s.speedKmh?.let { "%.0f".format(it) } ?: "—", if (compact) 120.sp else 150.sp)
                        Caption("km/h", size = if (compact) 18.sp else 22.sp)
                    }
                }
            }
            // CENTER: G-force and the four scales.
            Panel(Modifier.weight(0.42f).fillMaxHeight()) {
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
            // RIGHT: the bare minimum, so nothing here pulls the eyes off the road: recording + time,
            // GPS/OBD2 health as coloured dots (text only when something is wrong), limit and finish.
            // Everything else (map, events, scores, charts) is shown in the report after "Finish".
            Column(Modifier.weight(0.30f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Panel(Modifier.fillMaxWidth().weight(1f)) {
                    Column(
                        Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp, Alignment.CenterVertically),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val recColor = if (s.status == RecStatus.RECORDING) C.Danger else C.Warn
                            Box(Modifier.size(16.dp).background(recColor, CircleShape))
                            BigValue(fmtDuration(s.elapsedS), if (compact) 40.sp else 52.sp)
                        }
                        if (s.status == RecStatus.FINISHING) Caption("Analyzing…", color = C.Warn, size = 18.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            StatusDot("GPS", gpsColor(s))
                            if (s.isDemo || s.obdConfigured) StatusDot("OBD2", obdColor(s))
                        }
                        gpsProblem(s)?.let { Caption(it, color = C.Danger, size = 16.sp) }
                    }
                }
                val buttonH = if (compact) 64.dp else 84.dp
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    ZoneButton(s.speedLimitKmh, buttonH, Modifier.weight(0.38f)) {
                        val idx = LIMITS.indexOf(s.speedLimitKmh).coerceAtLeast(0)
                        val next = LIMITS[(idx + 1) % LIMITS.size]
                        RecordingService.command(ctx, RecordingService.ACTION_LIMIT) { putExtra(RecordingService.EXTRA_LIMIT, next ?: -1) }
                    }
                    Box(Modifier.weight(0.62f)) {
                        HoldToStop(buttonH, compact) { RecordingService.command(ctx, RecordingService.ACTION_STOP) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(14.dp).background(color, CircleShape))
        Caption(label, size = 16.sp)
    }
}

/** Text only when the instructor needs to know: no GPS means no route and no speed data. */
private fun gpsProblem(s: LiveState): String? = when {
    s.isDemo -> null
    s.gpsFixAgeS == null -> "Searching for GPS…"
    s.gpsFixAgeS > 3 -> "GPS lost ${s.gpsFixAgeS} s"
    else -> null
}

private fun accelSourceText(s: LiveState): String = when (s.live.quality.accelSource) {
    AccelSource.IMU_CALIBRATED -> "sensors"
    AccelSource.SPEED_DERIVED -> if (s.live.quality.speedSource == SpeedSource.OBD) "from OBD2 speed" else "from GPS speed"
    AccelSource.NONE -> "no data"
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

private fun gpsColor(s: LiveState) = when {
    s.gpsFixAgeS == null || s.gpsFixAgeS > 3 -> C.Danger
    (s.gpsAccuracyM ?: 99f) > 20f -> C.Warn
    else -> C.Accent
}
private fun obdColor(s: LiveState) = when {
    s.isDemo -> C.Demo
    !s.obdConfigured -> C.Muted
    s.obd == ObdState.READY -> C.Accent
    s.obd == ObdState.CONNECTING || s.obd == ObdState.INITIALIZING -> C.Warn
    else -> C.Danger
}
