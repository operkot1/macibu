package lv.macibu.telemetry.core.analysis

import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.DrivingEvent
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.core.model.TelemetrySample
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** How much driving of each kind the trip contained — used to decide whether a score is honest. */
data class Exposure(
    val accelPhases: Int,
    val brakePhases: Int,
    val turns: Int,
    val laneChanges: Int,
    val cruiseWindows: Int,
    val movingS: Long,
    val limitKnownMovingS: Long,
    val medianCruiseCv: Float?,
    val lateralJerkRms: Float?,
    val zeroTo50S: List<Float>,
    /**
     * Share of moving time (0..1) where lateral motion came from a gyroscope or a calibrated accelerometer.
     * GPS course alone (about 1 Hz) is too coarse to see lane changes.
     */
    val lateralSensorShare: Float = 0f,
)

data class DetectionResult(val events: List<DrivingEvent>, val exposure: Exposure)

class EventDetector(private val cfg: AnalysisConfig = AnalysisConfig()) {

    fun detect(samples: List<TelemetrySample>): DetectionResult {
        if (samples.size < 2) return DetectionResult(emptyList(), emptyExposure())
        val events = mutableListOf<DrivingEvent>()
        events += braking(samples)
        events += acceleration(samples)
        events += throttle(samples)
        val brakes = events.filter { it.type == EventType.HARSH_BRAKING || it.type == EventType.EMERGENCY_BRAKING }
        events += roughStops(samples).filter { r -> brakes.none { b -> r.startMs <= b.endMs + 1_500 && r.endMs >= b.startMs } }
        val (turnEvents, turnCount) = turns(samples)
        events += turnEvents
        val (laneEvents, laneCount) = laneChanges(samples)
        events += laneEvents
        events += speeding(samples)
        val (stabilityEvents, cruise) = stability(samples)
        events += stabilityEvents
        events += stopAndGo(samples)
        val accelPhases = Segments.runs(samples, cfg.maxGapMs) { (it.longAccMps2 ?: 0f) > 0.5f }
            .count { Segments.durationS(samples, it) >= 1f }
        val brakePhases = Segments.runs(samples, cfg.maxGapMs) { (it.longAccMps2 ?: 0f) < -0.5f }
            .count { Segments.durationS(samples, it) >= 1f }
        events += unevenAcceleration(samples)

        val exposure = Exposure(
            accelPhases = accelPhases,
            brakePhases = brakePhases,
            turns = turnCount,
            laneChanges = laneCount,
            cruiseWindows = cruise.size,
            movingS = movingSeconds(samples) { true },
            limitKnownMovingS = movingSeconds(samples) { it.speedLimitKmh != null },
            medianCruiseCv = cruise.sorted().let { if (it.isEmpty()) null else it[it.size / 2] },
            lateralJerkRms = lateralJerkRms(samples),
            zeroTo50S = zeroTo50(samples),
            lateralSensorShare = lateralSensorShare(samples),
        )
        return DetectionResult(events.sortedBy { it.startMs }, exposure)
    }

    private fun lateralSensorShare(samples: List<TelemetrySample>): Float {
        val moving = samples.filter { (it.speedMps ?: 0f) > 3f }
        if (moving.isEmpty()) return 0f
        return moving.count { it.latAccMps2 != null && (it.yawRateRadS != null || it.accelSource == AccelSource.IMU_CALIBRATED) } / moving.size.toFloat()
    }

    private fun emptyExposure() = Exposure(0, 0, 0, 0, 0, 0, 0, null, null, emptyList())

    private fun event(
        type: EventType,
        severity: Severity,
        samples: List<TelemetrySample>,
        seg: Segment,
        peakIdx: Int,
        peak: Float,
        unit: String,
        description: String,
    ): DrivingEvent {
        val p = samples[peakIdx]
        val start = samples[seg.from].tMs
        return DrivingEvent(
            id = "${type.name}-$start",
            type = type,
            severity = severity,
            startMs = start,
            endMs = samples[seg.to].tMs,
            peakValue = peak,
            unit = unit,
            lat = p.lat ?: samples.subList(seg.from, seg.to + 1).firstNotNullOfOrNull { it.lat },
            lon = p.lon ?: samples.subList(seg.from, seg.to + 1).firstNotNullOfOrNull { it.lon },
            speedKmh = samples[seg.from].speedMps?.times(3.6f),
            description = description,
        )
    }

    private fun peakIndex(samples: List<TelemetrySample>, seg: Segment, value: (TelemetrySample) -> Float?): Int {
        var best = seg.from
        var bestV = Float.NEGATIVE_INFINITY
        for (i in seg.from..seg.to) {
            val v = value(samples[i]) ?: continue
            if (v > bestV) { bestV = v; best = i }
        }
        return best
    }

    private fun fmt(v: Float) = String.format(java.util.Locale.US, "%.1f", v)

    /**
     * A single wrong GPS speed reading (10, 10, 13.6, 10 m/s) differentiates into +3.6 then −3.6 m/s²: a "harsh
     * acceleration" immediately followed by a "harsh braking" that never happened. For speed-derived values, an
     * excursion with an opposite one of similar size right next to it (within 1.5 s) is such a glitch, not driving.
     */
    private fun isSpeedGlitch(samples: List<TelemetrySample>, seg: Segment): Boolean {
        if (samples[seg.from].accelSource != AccelSource.SPEED_DERIVED) return false
        val peak = (seg.from..seg.to).mapNotNull { samples[it].longAccMps2 }.maxByOrNull { abs(it) } ?: return false
        fun opposite(i: Int) = samples[i].longAccMps2?.let { it * peak < 0 && abs(it) >= 0.7f * abs(peak) } == true
        var i = seg.from - 1
        while (i >= 0 && samples[seg.from].tMs - samples[i].tMs <= 1_500) { if (opposite(i)) return true; i-- }
        i = seg.to + 1
        while (i <= samples.lastIndex && samples[i].tMs - samples[seg.to].tMs <= 1_500) { if (opposite(i)) return true; i++ }
        return false
    }

    private fun braking(samples: List<TelemetrySample>): List<DrivingEvent> =
        Segments.runs(samples, cfg.maxGapMs) { (it.longAccMps2 ?: 0f) <= -cfg.harshBrakeMps2 }
            .filter { Segments.durationS(samples, it) >= cfg.minLongEventS || samples[it.from].accelSource == AccelSource.SPEED_DERIVED }
            .filterNot { isSpeedGlitch(samples, it) }
            .map { seg ->
                val pi = peakIndex(samples, seg) { s -> s.longAccMps2?.let { -it } }
                val peak = -(samples[pi].longAccMps2 ?: 0f)
                // Speeds where the slowing started and ended, not only the harsh part (that read as "5→5 km/h").
                var a = seg.from; while (a > 0 && (samples[a - 1].longAccMps2 ?: 0f) < -0.5f && samples[seg.from].tMs - samples[a - 1].tMs <= 5_000) a--
                var b = seg.to; while (b < samples.lastIndex && (samples[b + 1].longAccMps2 ?: 0f) < -0.5f && samples[b + 1].tMs - samples[seg.to].tMs <= 5_000) b++
                val v0 = (a..seg.from).mapNotNull { samples[it].speedMps }.maxOrNull()?.times(3.6f)
                val v1 = (seg.to..b).mapNotNull { samples[it].speedMps }.minOrNull()?.times(3.6f)
                val speedPart = if (v0 != null && v1 != null) " (${v0.toInt()}→${v1.toInt()} km/h)" else ""
                val anticipated = anticipated(samples, seg.from)
                when {
                    peak >= cfg.emergencyBrakeMps2 -> event(
                        EventType.EMERGENCY_BRAKING, Severity.CRITICAL, samples, seg, pi, peak, "m/s²",
                        "Deceleration ${fmt(peak)} m/s²$speedPart. May have been caused by the traffic situation — " +
                            "not counted as a mistake until the instructor reviews it.",
                    )
                    else -> event(
                        EventType.HARSH_BRAKING,
                        if (peak >= cfg.highBrakeMps2) Severity.HIGH else Severity.MODERATE,
                        samples, seg, pi, peak, "m/s²",
                        "Deceleration ${fmt(peak)} m/s²$speedPart." +
                            if (!anticipated) " No gradual slowing before braking — possibly a late reaction." else "",
                    )
                }
            }

    /** Was speed already being reduced gently during the 3 s before [idx]? */
    private fun anticipated(samples: List<TelemetrySample>, idx: Int): Boolean {
        val t0 = samples[idx].tMs - 3_000
        var i = idx - 1
        while (i >= 0 && samples[i].tMs >= t0) {
            val a = samples[i].longAccMps2
            if (a != null && a < -0.8f && a > -cfg.harshBrakeMps2) return true
            i--
        }
        return false
    }

    private fun acceleration(samples: List<TelemetrySample>): List<DrivingEvent> =
        Segments.runs(samples, cfg.maxGapMs) { (it.longAccMps2 ?: 0f) >= cfg.harshAccelMps2 }
            .filter { Segments.durationS(samples, it) >= cfg.minLongEventS || samples[it.from].accelSource == AccelSource.SPEED_DERIVED }
            .filterNot { isSpeedGlitch(samples, it) }
            .map { seg ->
                val pi = peakIndex(samples, seg) { it.longAccMps2 }
                val peak = samples[pi].longAccMps2 ?: 0f
                event(
                    EventType.HARSH_ACCELERATION,
                    if (peak >= cfg.highAccelMps2) Severity.HIGH else Severity.MODERATE,
                    samples, seg, pi, peak, "m/s²",
                    "Acceleration ${fmt(peak)} m/s². Accelerate more smoothly, pressing the throttle gradually.",
                )
            }

    /** Throttle opened by ≥ [AnalysisConfig.throttleJumpPct] percentage points within 1 s (OBD2 only). */
    private fun throttle(samples: List<TelemetrySample>): List<DrivingEvent> {
        val rise = FloatArray(samples.size)
        var j = 0
        for (i in samples.indices) {
            val ti = samples[i].throttlePct ?: continue
            while (samples[i].tMs - samples[j].tMs > 1_000) j++
            var minPrev = ti
            for (k in j until i) samples[k].throttlePct?.let { if (it < minPrev) minPrev = it }
            rise[i] = ti - minPrev
        }
        return Segments.runsIndexed(samples, cfg.maxGapMs) { i -> rise[i] >= cfg.throttleJumpPct }
            .map { seg ->
                var pi = seg.from
                for (i in seg.from..seg.to) if (rise[i] > rise[pi]) pi = i
                event(
                    EventType.HARSH_THROTTLE, Severity.MODERATE, samples, seg, pi, rise[pi], "%/s",
                    "Throttle pressed ${rise[pi].toInt()}% of travel in under a second (OBD2 data). Press the throttle smoothly.",
                )
            }
    }

    private fun roughStops(samples: List<TelemetrySample>): List<DrivingEvent> {
        val out = mutableListOf<DrivingEvent>()
        for (i in 1 until samples.size) {
            val prev = samples[i - 1].speedMps ?: continue
            val cur = samples[i].speedMps ?: continue
            if (!(prev >= 0.5f && cur < 0.5f)) continue
            val tStop = samples[i].tMs
            // Only meaningful with a calibrated accelerometer: 1 Hz GPS cannot resolve the final jerk.
            var j = i
            var peakIdx = -1
            var peak = 0f
            while (j >= 0 && samples[j].tMs >= tStop - 1_200) {
                val s = samples[j]
                if (s.accelSource == AccelSource.IMU_CALIBRATED) {
                    val d = -(s.longAccMps2 ?: 0f)
                    if (d > peak) { peak = d; peakIdx = j }
                }
                j--
            }
            if (peakIdx >= 0 && peak >= cfg.roughStopMps2) {
                out += event(
                    EventType.ROUGH_STOP, Severity.LOW, samples, Segment(max(j, 0), i), peakIdx, peak, "m/s²",
                    "Deceleration ${fmt(peak)} m/s² in the last seconds before stopping. " +
                        "Ease off the brake just before a full stop.",
                )
            }
        }
        return out
    }

    private fun yawOf(s: TelemetrySample): Float? {
        s.yawRateRadS?.let { return it }
        val v = s.speedMps ?: return null
        val lat = s.latAccMps2 ?: return null
        return if (v > 2f) lat / v else null
    }

    private fun turns(samples: List<TelemetrySample>): Pair<List<DrivingEvent>, Int> {
        val out = mutableListOf<DrivingEvent>()
        val raw = Segments.runs(samples, cfg.maxGapMs) { s ->
            val y = yawOf(s)
            y != null && abs(y) >= cfg.turnYawRadS && (s.speedMps ?: 0f) > 2f
        }
        var turns = 0
        for (seg in mergeSameSign(samples, raw)) {
            var heading = 0.0
            for (i in seg.from + 1..seg.to) {
                val y = yawOf(samples[i]) ?: continue
                heading += y * (samples[i].tMs - samples[i - 1].tMs) / 1000.0
            }
            val headingDeg = Math.toDegrees(abs(heading))
            if (headingDeg < cfg.minTurnHeadingDeg) continue
            turns++
            val dir = if (heading > 0) "left" else "right"
            val vIn = samples[seg.from].speedMps?.times(3.6f)?.toInt()
            // Without a gyroscope or a calibrated accelerometer the lateral value is speed × GPS bearing rate at 1 Hz:
            // a 2–3 s junction turn shows up as one bearing jump, i.e. one spike 1.5–2.5× the real value (seen in real
            // lessons: "critical" 0.85 g turns at 14–18 km/h). Such turns are judged by the average over ±1.5 s, and
            // the data is too coarse for "critical".
            val gpsOnly = isGpsBearingLateral(samples, seg)
            val (pi, peak) = if (gpsOnly) windowedLateralPeak(samples, seg) else
                peakIndex(samples, seg) { it.latAccMps2?.let { a -> abs(a) } }.let { it to abs(samples[it].latAccMps2 ?: 0f) }
            val sev = when {
                peak >= cfg.criticalTurnMps2 && !gpsOnly -> Severity.CRITICAL
                peak >= cfg.highTurnMps2 -> Severity.HIGH
                peak >= cfg.sharpTurnMps2 -> Severity.MODERATE
                else -> null
            }
            if (sev != null) {
                val advice = if ((vIn ?: 99) <= 20) "Turn more smoothly: steer gradually and do not speed up until the car is straight."
                    else "Slow down before entering the turn."
                out += event(
                    EventType.SHARP_TURN, sev, samples, seg, pi, peak, "m/s²",
                    "Turn $dir by ${headingDeg.toInt()}°, lateral acceleration ${fmt(peak)} m/s²" +
                        (if (gpsOnly) " (estimated from GPS)" else "") +
                        (vIn?.let { ", entry speed $it km/h" } ?: "") + ". " + advice,
                )
            }
            val corrections = steeringCorrections(samples, seg)
            if (corrections >= 3) {
                out += event(
                    EventType.JERKY_STEERING, Severity.LOW, samples, seg, pi, corrections.toFloat(), "corrections",
                    "$corrections abrupt steering corrections in the $dir turn. Steer smoothly, without extra corrections.",
                )
            }
        }
        return Pair(out, turns)
    }

    /** Lateral values in [seg] come from GPS bearing (no gyroscope yaw rate, no calibrated accelerometer). */
    private fun isGpsBearingLateral(samples: List<TelemetrySample>, seg: Segment): Boolean =
        (seg.from..seg.to).none { samples[it].yawRateRadS != null || samples[it].accelSource == AccelSource.IMU_CALIBRATED }

    /**
     * Peak of speed × (heading change over ±1.5 s ÷ window length) inside [seg]: the lateral acceleration of a turn
     * as GPS can actually resolve it. Heading change is integrated over the whole window, including samples just
     * outside the turn segment, so a single 1 s bearing jump is spread over the time the turn really took.
     */
    private fun windowedLateralPeak(samples: List<TelemetrySample>, seg: Segment): Pair<Int, Float> {
        var best = seg.from to 0f
        for (i in seg.from..seg.to) {
            val v = samples[i].speedMps ?: continue
            val t = samples[i].tMs
            var lo = i; while (lo > 0 && samples[lo - 1].tMs >= t - WINDOW_HALF_MS) lo--
            var hi = i; while (hi < samples.lastIndex && samples[hi + 1].tMs <= t + WINDOW_HALF_MS) hi++
            var heading = 0.0
            for (k in lo + 1..hi) {
                val y = yawOf(samples[k]) ?: continue
                heading += y * (samples[k].tMs - samples[k - 1].tMs) / 1000.0
            }
            val spanS = (samples[hi].tMs - samples[lo].tMs) / 1000.0
            if (spanS < 1.0) continue
            val a = (v * abs(heading) / spanS).toFloat()
            if (a > best.second) best = i to a
        }
        return best
    }

    /** Merges runs of the same yaw sign separated by short (< 1 s) dips below the threshold. */
    private fun mergeSameSign(samples: List<TelemetrySample>, runs: List<Segment>): List<Segment> {
        if (runs.isEmpty()) return runs
        val out = mutableListOf(runs.first())
        for (r in runs.drop(1)) {
            val last = out.last()
            val gapMs = samples[r.from].tMs - samples[last.to].tMs
            val sameSign = (yawOf(samples[r.from]) ?: 0f) * (yawOf(samples[last.to]) ?: 0f) > 0
            if (gapMs <= 1_000 && sameSign) out[out.lastIndex] = Segment(last.from, r.to) else out += r
        }
        return out
    }

    private fun steeringCorrections(samples: List<TelemetrySample>, seg: Segment): Int {
        // Count local extrema of yaw rate with prominence > 0.08 rad/s.
        val ys = (seg.from..seg.to).mapNotNull { yawOf(samples[it]) }
        if (ys.size < 5) return 0
        var count = 0
        var lastExtreme = ys[0]
        var rising = ys[1] > ys[0]
        for (k in 1 until ys.size) {
            val goingUp = ys[k] > ys[k - 1]
            if (goingUp != rising) {
                val extreme = ys[k - 1]
                if (abs(extreme - lastExtreme) > 0.08f) count++
                lastExtreme = extreme
                rising = goingUp
            }
        }
        return (count - 1).coerceAtLeast(0) / 2
    }

    private fun laneChanges(samples: List<TelemetrySample>): Pair<List<DrivingEvent>, Int> {
        val excursions = Segments.runs(samples, cfg.maxGapMs) { s ->
            abs(s.latAccMps2 ?: 0f) >= cfg.laneChangeMinMps2 && (s.speedMps ?: 0f) >= cfg.laneChangeMinSpeedMps
        }.filter { Segments.durationS(samples, it) in 0.2f..2.5f }
        val out = mutableListOf<DrivingEvent>()
        var count = 0
        var k = 0
        while (k < excursions.size - 1) {
            val a = excursions[k]
            val b = excursions[k + 1]
            val signA = samples[a.from].latAccMps2 ?: 0f
            val signB = samples[b.from].latAccMps2 ?: 0f
            val span = (samples[b.to].tMs - samples[a.from].tMs) / 1000f
            // Without a gyroscope or accelerometer one GPS bearing outlier looks exactly like a lane change
            // (left then right, no net heading change): such data cannot show lane changes at all.
            if (signA * signB < 0 && span <= cfg.laneChangeMaxDurationS && !isGpsBearingLateral(samples, Segment(a.from, b.to))) {
                val seg = Segment(a.from, b.to)
                var heading = 0.0
                for (i in seg.from + 1..seg.to) {
                    val y = yawOf(samples[i]) ?: continue
                    heading += y * (samples[i].tMs - samples[i - 1].tMs) / 1000.0
                }
                if (Math.toDegrees(abs(heading)) <= cfg.laneChangeMaxHeadingDeg) {
                    count++
                    val pi = peakIndex(samples, seg) { it.latAccMps2?.let { v -> abs(v) } }
                    val peak = abs(samples[pi].latAccMps2 ?: 0f)
                    if (peak >= cfg.abruptLaneChangeMps2) {
                        val dir = if (signA > 0) "left" else "right"
                        out += event(
                            EventType.ABRUPT_LANE_CHANGE,
                            if (peak >= 3.0f) Severity.HIGH else Severity.MODERATE,
                            samples, seg, pi, peak, "m/s²",
                            "Lane change to the $dir in ${fmt(span)} s with lateral acceleration ${fmt(peak)} m/s². " +
                                "Change lanes more smoothly and signal in advance.",
                        )
                    }
                    k += 2
                    continue
                }
            }
            k++
        }
        return Pair(out, count)
    }

    private fun speeding(samples: List<TelemetrySample>): List<DrivingEvent> =
        Segments.runs(samples, cfg.maxGapMs) { s ->
            val lim = s.speedLimitKmh
            val v = s.speedMps
            lim != null && v != null && v * 3.6f > lim + max(cfg.speedingToleranceKmh, lim * 0.05f)
        }.filter { Segments.durationS(samples, it) >= cfg.speedingMinDurationS }
            .map { seg ->
                val pi = peakIndex(samples, seg) { s -> s.speedMps?.let { it * 3.6f - (s.speedLimitKmh ?: 0) } }
                val p = samples[pi]
                val excess = (p.speedMps ?: 0f) * 3.6f - (p.speedLimitKmh ?: 0)
                event(
                    EventType.SPEEDING,
                    when {
                        excess > 20 -> Severity.CRITICAL
                        excess > 10 -> Severity.HIGH
                        else -> Severity.MODERATE
                    },
                    samples, seg, pi, excess, "km/h",
                    "Speed ${((p.speedMps ?: 0f) * 3.6f).toInt()} km/h with a ${p.speedLimitKmh} km/h limit " +
                        "for ${Segments.durationS(samples, seg).toInt()} s.",
                )
            }

    private fun stability(samples: List<TelemetrySample>): Pair<List<DrivingEvent>, List<Float>> {
        val out = mutableListOf<DrivingEvent>()
        val cvs = mutableListOf<Float>()
        val windowMs = cfg.cruiseWindowS * 1000L
        var i = 0
        while (i < samples.size) {
            val t0 = samples[i].tMs
            var j = i
            var ok = true
            while (j < samples.size && samples[j].tMs - t0 < windowMs) {
                val v = samples[j].speedMps
                if (v == null || v < cfg.cruiseMinSpeedMps || (j > i && samples[j].tMs - samples[j - 1].tMs > cfg.maxGapMs)) { ok = false; break }
                j++
            }
            if (ok && j < samples.size && j - i > 10) {
                val st = lv.macibu.telemetry.core.signal.RunningStats()
                for (k in i until j) st.add(samples[k].speedMps!!.toDouble())
                val cv = (st.std / st.avg).toFloat()
                cvs += cv
                if (cv > cfg.speedCvThreshold) {
                    val seg = Segment(i, j - 1)
                    out += event(
                        EventType.SPEED_INSTABILITY,
                        if (cv > cfg.speedCvThreshold * 1.7f) Severity.MODERATE else Severity.LOW,
                        samples, seg, i, cv * 100, "%",
                        "Over ${cfg.cruiseWindowS} s the speed varied by ${(cv * 100).toInt()}% of the average " +
                            "(${(st.avg * 3.6).toInt()} km/h). Keep a steady speed when traffic allows.",
                    )
                }
                i = j
            } else {
                i = if (ok) j else j + 1
            }
        }
        return Pair(out, cvs)
    }

    private fun stopAndGo(samples: List<TelemetrySample>): List<DrivingEvent> {
        val out = mutableListOf<DrivingEvent>()
        val windowMs = cfg.stopAndGoWindowS * 1000L
        var i = 0
        while (i < samples.size) {
            val t0 = samples[i].tMs
            var j = i
            var cycles = 0
            var state = 0 // +1 accelerating, -1 braking
            while (j < samples.size && samples[j].tMs - t0 < windowMs) {
                val a = samples[j].longAccMps2 ?: 0f
                val ns = when { a > 1.0f -> 1; a < -1.0f -> -1; else -> state }
                if (state == 1 && ns == -1) cycles++
                state = ns
                j++
            }
            if (cycles >= cfg.stopAndGoMinCycles && j > i + 1) {
                out += event(
                    EventType.STOP_AND_GO, Severity.LOW, samples, Segment(i, j - 1), i, cycles.toFloat(), "cycles",
                    "$cycles accelerate–brake cycles within ${cfg.stopAndGoWindowS} s. May be caused by " +
                        "heavy traffic; otherwise keep a larger gap and coast more.",
                )
            }
            i = j.coerceAtLeast(i + 1)
        }
        return out
    }

    private fun unevenAcceleration(samples: List<TelemetrySample>): List<DrivingEvent> =
        Segments.runs(samples, cfg.maxGapMs) { (it.longAccMps2 ?: 0f) > 0.3f && it.accelSource == AccelSource.IMU_CALIBRATED }
            .filter { Segments.durationS(samples, it) >= 3f }
            .mapNotNull { seg ->
                val st = lv.macibu.telemetry.core.signal.RunningStats()
                for (i in seg.from + 1..seg.to) {
                    val a0 = samples[i - 1].longAccMps2 ?: continue
                    val a1 = samples[i].longAccMps2 ?: continue
                    val dt = (samples[i].tMs - samples[i - 1].tMs) / 1000.0
                    if (dt > 0) st.add((a1 - a0) / dt)
                }
                val jerk = sqrt(st.variance + st.avg * st.avg).toFloat()
                if (jerk > 2.5f) event(
                    EventType.UNEVEN_ACCELERATION, Severity.LOW, samples, seg, seg.from, jerk, "m/s³",
                    "Jerky acceleration (jerk ${fmt(jerk)} m/s³). Use the pedals more smoothly, especially when shifting gears.",
                ) else null
            }

    private fun movingSeconds(samples: List<TelemetrySample>, extra: (TelemetrySample) -> Boolean): Long {
        var ms = 0L
        for (i in 1 until samples.size) {
            val dt = samples[i].tMs - samples[i - 1].tMs
            if (dt > cfg.maxGapMs) continue
            val v = samples[i].speedMps ?: continue
            if (v >= cfg.movingSpeedMps && extra(samples[i])) ms += dt
        }
        return ms / 1000
    }

    private fun lateralJerkRms(samples: List<TelemetrySample>): Float? {
        var sum = 0.0
        var n = 0
        for (i in 1 until samples.size) {
            val a0 = samples[i - 1].latAccMps2 ?: continue
            val a1 = samples[i].latAccMps2 ?: continue
            // Jerk needs a real sensor: lateral values stepped from 1 Hz GPS bearing are all "jerk".
            if (samples[i].yawRateRadS == null && samples[i].accelSource != AccelSource.IMU_CALIBRATED) continue
            if ((samples[i].speedMps ?: 0f) < cfg.movingSpeedMps) continue
            val dt = (samples[i].tMs - samples[i - 1].tMs) / 1000.0
            if (dt <= 0 || dt * 1000 > cfg.maxGapMs) continue
            val j = (a1 - a0) / dt
            sum += j * j; n++
        }
        return if (n < 50) null else sqrt(sum / n).toFloat()
    }

    /** Durations of standing starts to 50 km/h — informational, never rewarded for being short. */
    private fun zeroTo50(samples: List<TelemetrySample>): List<Float> {
        val out = mutableListOf<Float>()
        var startT: Long? = null
        for (s in samples) {
            val v = s.speedMps ?: continue
            if (v < 0.5f) startT = s.tMs
            else if (v * 3.6f >= 50f && startT != null) {
                out += (s.tMs - startT) / 1000f
                startT = null
            }
        }
        return out
    }
}

/** Half-width of the window over which GPS-derived turn rates are averaged. */
private const val WINDOW_HALF_MS = 1_500L
