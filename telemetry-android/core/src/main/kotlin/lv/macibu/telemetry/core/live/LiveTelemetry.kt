package lv.macibu.telemetry.core.live

import lv.macibu.telemetry.core.analysis.AnalysisConfig
import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.geo.Geo
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.CategoryScore
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.core.model.TelemetrySample
import kotlin.math.max

/** One point of the recent acceleration history (vehicle frame: long + = acceleration, lat + = to the left). */
data class GPoint(val tMs: Long, val long: Float?, val lat: Float?)

data class RoutePoint(val lat: Double, val lon: Double)

/** Where the lateral acceleration value comes from, best first. */
enum class LateralSource { GYRO, IMU, GPS_COURSE, NONE }

enum class QualityLevel { GOOD, LIMITED, POOR, NONE }

/** Honest description of how good the current measurements are. Nothing here is estimated or invented. */
data class DataQuality(
    val speedSource: SpeedSource,
    val gpsAccuracyM: Float?,
    /** Measured GPS fix rate over the last few seconds; null before the first fixes. */
    val gpsHz: Float?,
    val accelSource: AccelSource,
    val lateralSource: LateralSource,
    /** Share of samples in the lesson that have a longitudinal acceleration value, 0..100. */
    val accelCoveragePct: Int?,
) {
    val speedQuality: QualityLevel get() = when {
        speedSource == SpeedSource.OBD -> QualityLevel.GOOD
        speedSource == SpeedSource.NONE -> QualityLevel.NONE
        (gpsAccuracyM ?: 99f) <= 10f -> QualityLevel.GOOD
        (gpsAccuracyM ?: 99f) <= 25f -> QualityLevel.LIMITED
        else -> QualityLevel.POOR
    }
    val accelQuality: QualityLevel get() = when (accelSource) {
        AccelSource.IMU_CALIBRATED -> QualityLevel.GOOD
        // Derivative of speed: smoothed and late by ~1 s with a 1 Hz GPS, better with OBD speed.
        AccelSource.SPEED_DERIVED -> if (speedSource == SpeedSource.OBD || (gpsHz ?: 0f) >= 4f) QualityLevel.LIMITED else QualityLevel.POOR
        AccelSource.NONE -> QualityLevel.NONE
    }
    val lateralQuality: QualityLevel get() = when (lateralSource) {
        LateralSource.GYRO -> QualityLevel.GOOD
        LateralSource.IMU -> QualityLevel.LIMITED
        LateralSource.GPS_COURSE -> QualityLevel.POOR
        LateralSource.NONE -> QualityLevel.NONE
    }
}

data class LiveSnapshot(
    val distanceM: Double = 0.0,
    val avgMovingKmh: Float? = null,
    val maxKmh: Float? = null,
    /** Peaks as positive magnitudes, m/s²; null = not measured yet. */
    val peakAccel: Float? = null,
    val peakBrake: Float? = null,
    val peakLeft: Float? = null,
    val peakRight: Float? = null,
    /** Most recent acceleration points (oldest → newest), only as many as the dashboard draws. */
    val history: List<GPoint> = emptyList(),
    /** Harsh accelerations / brakings detected so far, oldest → newest (same thresholds as the report). */
    val events: List<LiveEvent> = emptyList(),
    val quality: DataQuality = DataQuality(SpeedSource.NONE, null, null, AccelSource.NONE, LateralSource.NONE, null),
)

enum class LiveEventKind { ACCELERATION, BRAKING }

/** Level of a live event: drives the colour (amber → red) on the dashboard. */
enum class LiveLevel { MODERATE, HIGH, CRITICAL }

/**
 * A harsh acceleration or braking seen live. [peakMps2] is a positive magnitude; [tMs] is the moment
 * of the peak. Preliminary: the report after the lesson is authoritative (e.g. emergency braking is
 * reviewed by the instructor there).
 */
data class LiveEvent(val kind: LiveEventKind, val peakMps2: Float, val tMs: Long, val level: LiveLevel) {
    val peakG: Float get() = peakMps2 / G
    companion object { const val G = 9.80665f }
}

/**
 * Preliminary analysis of the lesson so far, made by the same [TripAnalyzer] as the final report.
 * Preliminary: events may still change at the end (e.g. a manoeuvre in progress) and the instructor
 * reviews events after the lesson.
 */
data class LivePreview(
    val computedAtMs: Long,
    val overallScore: Int?,
    val categories: List<CategoryScore>,
    val events: List<DrivingEvent>,
) {
    fun category(c: ScoreCategory) = categories.firstOrNull { it.category == c }
}

/**
 * Accumulates the live lesson for the dashboard: distance, speeds, acceleration peaks, a short
 * history for the G-force trail, a decimated route (on request, [route]) and data quality.
 * Not thread-safe: fed from the recording pipeline thread only.
 *
 * [snapshot] runs at 5 Hz, so it copies only what the screen draws: the last [snapshotHistoryPoints]
 * history points and no route.
 */
class LiveTelemetry(
    private val cfg: AnalysisConfig = AnalysisConfig(),
    private val historyMs: Long = 30_000,
    private val snapshotHistoryPoints: Int = 25,
    private val routeMinStepM: Double = 8.0,
    private val gpsWindowMs: Long = 10_000,
) {
    private val all = ArrayList<TelemetrySample>()
    private val history = ArrayDeque<GPoint>()
    private val route = ArrayList<RoutePoint>()
    private val fixTimes = ArrayDeque<Long>()
    private var last: TelemetrySample? = null
    private var distanceM = 0.0
    private var movingS = 0.0
    private var movingDistM = 0.0
    private var maxMps: Float? = null
    private var peakAccel: Float? = null
    private var peakBrake: Float? = null
    private var peakLeft: Float? = null
    private var peakRight: Float? = null
    private var withAccel = 0
    // Source of the most recent sample that HAD a value: when stopped, GPS course gives no lateral value,
    // but the dashboard should still say which source is in use, not flicker to "none".
    private var lastLateral = LateralSource.NONE
    private var lastAccelSource = AccelSource.NONE
    private val events = ArrayList<LiveEvent>()
    // Current above-threshold episode (same rule as EventDetector: threshold held ≥ minLongEventS,
    // or any length for speed-derived acceleration, which is already smoothed).
    private var epKind: LiveEventKind? = null
    private var epStartMs = 0L
    private var epLastMs = 0L
    private var epPeak = 0f
    private var epPeakMs = 0L
    private var epSmoothed = false

    val sampleCount: Int get() = all.size

    /** Restores state after a crash/restart from samples already stored for this lesson. */
    fun seed(samples: List<TelemetrySample>) = samples.sortedBy { it.tMs }.forEach { add(it) }

    /** Called for every real GPS fix (not for repeated values in samples) to measure the fix rate. */
    fun onGpsFix(tMs: Long) {
        fixTimes.addLast(tMs)
        while (fixTimes.isNotEmpty() && tMs - fixTimes.first() > gpsWindowMs) fixTimes.removeFirst()
    }

    fun add(s: TelemetrySample) {
        all += s
        val p = last
        val v0 = p?.speedMps
        val v1 = s.speedMps
        if (p != null && v0 != null && v1 != null && s.tMs - p.tMs in 1..2_000) {
            val dt = (s.tMs - p.tMs) / 1000.0
            val d = (v0 + v1) / 2.0 * dt
            distanceM += d
            if ((v0 + v1) / 2 > MOVING_MPS) { movingS += dt; movingDistM += d }
        }
        v1?.let { v -> maxMps = max(maxMps ?: 0f, v) }
        s.latAccMps2?.let {
            lastLateral = when {
                s.yawRateRadS != null -> LateralSource.GYRO
                s.accelSource == AccelSource.IMU_CALIBRATED -> LateralSource.IMU
                else -> LateralSource.GPS_COURSE
            }
        }
        if (s.accelSource != AccelSource.NONE) lastAccelSource = s.accelSource
        s.longAccMps2?.let { a ->
            withAccel++
            if (a > 0) peakAccel = max(peakAccel ?: 0f, a) else peakBrake = max(peakBrake ?: 0f, -a)
        }
        trackEpisode(s)
        s.latAccMps2?.let { a -> if (a > 0) peakLeft = max(peakLeft ?: 0f, a) else peakRight = max(peakRight ?: 0f, -a) }
        history.addLast(GPoint(s.tMs, s.longAccMps2, s.latAccMps2))
        while (history.isNotEmpty() && s.tMs - history.first().tMs > historyMs) history.removeFirst()
        if (s.lat != null && s.lon != null) {
            val lp = route.lastOrNull()
            if (lp == null || Geo.distanceM(lp.lat, lp.lon, s.lat, s.lon) >= routeMinStepM) route += RoutePoint(s.lat, s.lon)
        }
        last = s
    }

    private fun trackEpisode(s: TelemetrySample) {
        val a = s.longAccMps2
        val kind = when {
            a == null -> null
            a >= cfg.harshAccelMps2 -> LiveEventKind.ACCELERATION
            a <= -cfg.harshBrakeMps2 -> LiveEventKind.BRAKING
            else -> null
        }
        val gap = epKind != null && s.tMs - epLastMs > cfg.maxGapMs
        if (epKind != null && (kind != epKind || gap)) closeEpisode()
        if (kind == null) return
        val mag = kotlin.math.abs(a!!)
        if (epKind == null) {
            epKind = kind; epStartMs = s.tMs; epPeak = mag; epPeakMs = s.tMs; epSmoothed = s.accelSource == AccelSource.SPEED_DERIVED
        } else if (mag > epPeak) { epPeak = mag; epPeakMs = s.tMs }
        epLastMs = s.tMs
    }

    private fun closeEpisode() {
        val k = epKind ?: return
        epKind = null
        if ((epLastMs - epStartMs) / 1000f < cfg.minLongEventS && !epSmoothed) return
        val level = when (k) {
            LiveEventKind.ACCELERATION -> if (epPeak >= cfg.highAccelMps2) LiveLevel.HIGH else LiveLevel.MODERATE
            LiveEventKind.BRAKING -> when {
                epPeak >= cfg.emergencyBrakeMps2 -> LiveLevel.CRITICAL
                epPeak >= cfg.highBrakeMps2 -> LiveLevel.HIGH
                else -> LiveLevel.MODERATE
            }
        }
        events += LiveEvent(k, epPeak, epPeakMs, level)
    }

    fun snapshot(): LiveSnapshot {
        val s = last
        val gpsHz = if (fixTimes.size >= 2) {
            val span = (fixTimes.last() - fixTimes.first()) / 1000f
            if (span > 0f) (fixTimes.size - 1) / span else null
        } else null
        return LiveSnapshot(
            distanceM = distanceM,
            avgMovingKmh = if (movingS >= 10) (movingDistM / movingS * 3.6).toFloat() else null,
            maxKmh = maxMps?.times(3.6f),
            peakAccel = peakAccel, peakBrake = peakBrake, peakLeft = peakLeft, peakRight = peakRight,
            history = historyTail(),
            events = if (events.isEmpty()) emptyList() else ArrayList(events),
            quality = DataQuality(
                speedSource = s?.speedSource ?: SpeedSource.NONE,
                gpsAccuracyM = s?.gpsAccuracyM,
                gpsHz = gpsHz,
                accelSource = lastAccelSource,
                lateralSource = lastLateral,
                accelCoveragePct = if (all.isEmpty()) null else withAccel * 100 / all.size,
            ),
        )
    }

    private fun historyTail(): List<GPoint> {
        val from = (history.size - snapshotHistoryPoints).coerceAtLeast(0)
        return ArrayList<GPoint>(history.size - from).also { out -> for (i in from until history.size) out += history[i] }
    }

    /** Decimated route so far (a copy). Not part of [snapshot] to keep the 5 Hz path cheap. */
    fun route(): List<RoutePoint> = ArrayList(route)

    /** Runs the full analysis on the lesson so far. Call off the UI/pipeline thread with a [copySamples] result. */
    fun copySamples(): List<TelemetrySample> = ArrayList(all)

    companion object {
        private const val MOVING_MPS = 1.0

        fun preview(samples: List<TelemetrySample>, nowMs: Long, analyzer: TripAnalyzer = TripAnalyzer()): LivePreview? {
            if (samples.size < 2) return null
            val r = analyzer.analyze(samples)
            return LivePreview(nowMs, r.overallScore, r.categories, r.events)
        }
    }
}
