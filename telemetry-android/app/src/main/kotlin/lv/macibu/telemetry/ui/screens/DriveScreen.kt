package lv.macibu.telemetry.ui.screens

import androidx.compose.foundation.background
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
import lv.macibu.telemetry.ui.components.CenterBar
import lv.macibu.telemetry.ui.components.DemoBadge
import lv.macibu.telemetry.ui.components.GCircle
import lv.macibu.telemetry.ui.components.StatusChip
import lv.macibu.telemetry.ui.components.fmtDuration
import lv.macibu.telemetry.ui.components.fmtKm
import lv.macibu.telemetry.ui.theme.C
import lv.macibu.telemetry.ui.theme.Digits

private val LIMITS = listOf<Int?>(null, 30, 50, 70, 90, 110)

/**
 * The live dashboard. Designed to be glanced at, not operated: no pop-ups, no event alerts for the
 * driver, numbers big enough for 1–2 m viewing distance. The only controls are for the instructor:
 * speed-limit zone and a long-press "finish" button (no accidental stops).
 */
@Composable
fun DriveScreen(@Suppress("UNUSED_PARAMETER") container: AppContainer?, onFinished: (String) -> Unit) {
    val s by LiveBus.readOnly.collectAsState()
    val ctx = LocalContext.current
    LaunchedEffect(s.status) {
        if (s.status == RecStatus.FINISHED) s.lessonId?.let { id ->
            LiveBus.state.value = LiveState()
            onFinished(id)
        }
    }
    Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        // Left: speed.
        Column(Modifier.weight(1.2f).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            if (s.isDemo) DemoBadge()
            Text(
                s.speedKmh?.let { "%.0f".format(it) } ?: "—",
                fontSize = 150.sp, fontWeight = FontWeight.Bold, fontFamily = Digits,
                color = overLimitColor(s), lineHeight = 150.sp,
            )
            Text("км/ч", fontSize = 26.sp, color = C.Muted)
            Spacer(Modifier.height(12.dp))
            if (s.rpm != null) Text("${s.rpm} об/мин", fontSize = 34.sp, fontFamily = Digits, color = C.Text)
            else if (s.obdConfigured) Text("обороты: нет данных OBD2", fontSize = 18.sp, color = C.Muted)
        }
        // Middle: acceleration.
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
            GCircle(s.longAcc, s.latAcc, Modifier.fillMaxWidth().weight(1f, fill = false))
            Text("Продольное (торможение ← → разгон)", color = C.Muted, fontSize = 15.sp)
            CenterBar(s.longAcc, 6f, Modifier.fillMaxWidth().height(34.dp))
            Text("Боковое (вправо ← → влево)", color = C.Muted, fontSize = 15.sp)
            CenterBar(s.latAcc?.let { -it }, 6f, Modifier.fillMaxWidth().height(34.dp))
        }
        // Right: status and instructor controls.
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusChip(if (s.status == RecStatus.FINISHING) "Анализ…" else "ЗАПИСЬ", if (s.status == RecStatus.RECORDING) C.Danger else C.Warn)
                Spacer(Modifier.width(10.dp))
                Text(fmtDuration(s.elapsedS), fontSize = 34.sp, fontFamily = Digits)
            }
            Text(fmtKm(s.distanceM), fontSize = 30.sp, fontFamily = Digits)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusChip(gpsLabel(s), gpsColor(s))
                StatusChip(obdLabel(s), obdColor(s))
            }
            CalibrationLine(s)
            s.recoveredGapS?.let { Text("Запись восстановлена после перерыва ${it} с", color = C.Warn, fontSize = 15.sp) }
            Spacer(Modifier.weight(1f))
            val idx = LIMITS.indexOf(s.speedLimitKmh).coerceAtLeast(0)
            Box(
                Modifier.fillMaxWidth().heightIn(min = 76.dp).background(C.Surface2, RoundedCornerShape(16.dp))
                    .pointerInput(s.speedLimitKmh) {
                        detectTapGestures {
                            val next = LIMITS[(idx + 1) % LIMITS.size]
                            RecordingService.command(ctx, RecordingService.ACTION_LIMIT) { putExtra(RecordingService.EXTRA_LIMIT, next ?: -1) }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    s.speedLimitKmh?.let { "Ограничение: $it км/ч" } ?: "Ограничение: не задано",
                    fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                )
            }
            HoldToStop { RecordingService.command(ctx, RecordingService.ACTION_STOP) }
        }
    }
}

@Composable
private fun CalibrationLine(s: LiveState) {
    val (text, color) = when (s.calibration) {
        CalibrationPhase.COMPLETE -> "Датчики откалиброваны" to C.Accent
        CalibrationPhase.LEARNING_FORWARD -> "Калибровка направления: ${s.forwardSamples}/30 (продолжайте движение)" to C.Warn
        CalibrationPhase.MEASURING_GRAVITY -> "Калибровка наклона: ${(s.gravityProgress * 100).toInt()}% — не двигайтесь" to C.Warn
        CalibrationPhase.WAITING_FOR_STOP -> "Калибровка начнётся при остановке" to C.Warn
        CalibrationPhase.NO_ACCELEROMETER -> "Нет акселерометра: ускорения по GPS" to C.Muted
    }
    Text(text, color = color, fontSize = 16.sp)
}

@Composable
private fun HoldToStop(onStop: () -> Unit) {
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
        Modifier.fillMaxWidth().height(84.dp).background(C.Danger.copy(alpha = 0.25f + 0.75f * progress), RoundedCornerShape(16.dp))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    holding = System.nanoTime().toFloat()
                    tryAwaitRelease()
                    holding = 0f
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(if (progress > 0f) "Удерживайте…" else "Удерживайте, чтобы завершить", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

private fun overLimitColor(s: LiveState): Color {
    val v = s.speedKmh ?: return C.Text
    val lim = s.speedLimitKmh ?: return C.Text
    return if (v > lim + 3) C.Danger else C.Text
}

private fun gpsLabel(s: LiveState) = when {
    s.gpsFixAgeS == null -> "GPS: поиск"
    s.gpsFixAgeS > 3 -> "GPS: потерян"
    else -> "GPS ±${s.gpsAccuracyM?.toInt() ?: "?"} м" + (s.satellitesUsed?.let { " ($it)" } ?: "")
}
private fun gpsColor(s: LiveState) = when {
    s.gpsFixAgeS == null || s.gpsFixAgeS > 3 -> C.Danger
    (s.gpsAccuracyM ?: 99f) > 20f -> C.Warn
    else -> C.Accent
}
private fun obdLabel(s: LiveState) = when {
    s.isDemo -> "OBD2: демо"
    !s.obdConfigured -> "OBD2: нет"
    else -> when (s.obd) {
        ObdState.READY -> "OBD2"
        ObdState.CONNECTING, ObdState.INITIALIZING -> "OBD2: подключение"
        ObdState.NO_ECU -> "OBD2: нет ЭБУ"
        else -> "OBD2: ошибка"
    }
}
private fun obdColor(s: LiveState) = when {
    s.isDemo -> C.Demo
    !s.obdConfigured -> C.Muted
    s.obd == ObdState.READY -> C.Accent
    s.obd == ObdState.CONNECTING || s.obd == ObdState.INITIALIZING -> C.Warn
    else -> C.Danger
}
