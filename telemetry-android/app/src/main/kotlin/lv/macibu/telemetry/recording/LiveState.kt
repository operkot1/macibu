package lv.macibu.telemetry.recording

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import lv.macibu.telemetry.core.live.LivePreview
import lv.macibu.telemetry.core.live.LiveSnapshot
import lv.macibu.telemetry.core.obd.ObdState
import lv.macibu.telemetry.core.signal.CalibrationPhase

enum class RecStatus { IDLE, RECORDING, FINISHING, FINISHED }

/** What the dashboard shows. Updated by RecordingService ~5 times per second. */
data class LiveState(
    val status: RecStatus = RecStatus.IDLE,
    val lessonId: String? = null,
    val isDemo: Boolean = false,
    val startedAtMs: Long = 0,
    val elapsedS: Long = 0,
    val distanceM: Double = 0.0,
    val speedKmh: Float? = null,
    val rpm: Int? = null,
    val longAcc: Float? = null,
    val latAcc: Float? = null,
    val gpsFixAgeS: Long? = null,
    val gpsAccuracyM: Float? = null,
    val satellitesUsed: Int? = null,
    val obd: ObdState = ObdState.DISCONNECTED,
    val obdConfigured: Boolean = false,
    val calibration: CalibrationPhase = CalibrationPhase.WAITING_FOR_STOP,
    val gravityProgress: Float = 0f,
    val forwardSamples: Int = 0,
    val speedLimitKmh: Int? = null,
    val recoveredGapS: Long? = null,
    val samplesWritten: Long = 0,
    val error: String? = null,
    /** Aggregates for the dashboard (peaks, history, route, data quality). */
    val live: LiveSnapshot = LiveSnapshot(),
    /** Preliminary analysis of the lesson so far (same analyzer as the report), refreshed every ~15 s. */
    val preview: LivePreview? = null,
    val studentName: String? = null,
    val instructorName: String? = null,
    val carPlate: String? = null,
    /** Sensors this head unit really has (demo: simulated, marked as demo). */
    val hasAccelerometer: Boolean = false,
    val hasGyroscope: Boolean = false,
)

object LiveBus {
    val state = MutableStateFlow(LiveState())
    val readOnly: StateFlow<LiveState> get() = state
}
