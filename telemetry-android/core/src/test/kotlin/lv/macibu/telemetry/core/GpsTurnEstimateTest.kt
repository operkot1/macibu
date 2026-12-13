package lv.macibu.telemetry.core

import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.GpsFix
import lv.macibu.telemetry.core.model.Severity
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.core.signal.TelemetryFusion
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Head unit without gyroscope/accelerometer: lateral acceleration = speed × GPS bearing rate at 1 Hz. A real lesson
 * (pulling away at junctions, 14–18 km/h) got five "critical" 0.6–0.85 g turns and Cornering 0 from this.
 */
class GpsTurnEstimateTest {
    @Test fun pullingAwayFromStopIsNotATurn() {
        val f = TelemetryFusion(null, hasAccelerometer = false, hasGyroscope = false)
        // Standing, then creeping: the receiver reports a random bearing at walking pace.
        val creep = listOf(0f to 200f, 1.0f to 310f, 1.8f to 20f, 2.6f to 140f)
        creep.forEachIndexed { i, (v, b) -> f.onGps(GpsFix(i * 1000L, 56.9, 24.1, v, b, 3f)) }
        // Then driving off straight north at a real speed.
        var maxLat = 0f
        for (i in 4..10) {
            f.onGps(GpsFix(i * 1000L, 56.9 + i * 1e-5, 24.1, 5f + i * 0.3f, 0f, 3f))
            for (k in 0..4) f.tick(i * 1000L + k * 200L).latAccMps2?.let { maxLat = maxOf(maxLat, abs(it)) }
        }
        assertTrue(maxLat < 0.5f, "a straight drive-off produced lateral $maxLat m/s²")
    }

    /** 5 Hz samples, GPS-only; [lat] gives the stored lateral value at second t. */
    private fun gpsOnlyTrip(speedKmh: (Double) -> Double, lat: (Double) -> Float?): List<TelemetrySample> =
        (0 until 360 * 5).map { i ->
            val t = i / 5.0
            TelemetrySample(
                tMs = 1_000_000L + i * 200L, lat = 56.9 + t * speedKmh(t) / 3.6 / 111_320.0, lon = 24.1, gpsAccuracyM = 3f,
                speedMps = (speedKmh(t) / 3.6).toFloat(), speedSource = SpeedSource.GPS,
                longAccMps2 = 0f, accelSource = AccelSource.SPEED_DERIVED, latAccMps2 = lat(t),
            )
        }

    @Test fun oneSecondBearingJumpAtLowSpeedIsNotCritical() {
        // The pattern stored by the fusion: a 90° junction turn at 15 km/h compressed into one 1 s bearing step.
        val v = 15.0
        val spike = (Math.PI / 2 * v / 3.6).toFloat() // ω = 90°/1 s → a = v·ω ≈ 6.5 m/s²
        val samples = gpsOnlyTrip({ v }) { t -> if (t >= 20.0 && t < 21.0) -spike else 0f }
        val r = TripAnalyzer().analyze(samples)
        val turns = r.events.filter { it.type == EventType.SHARP_TURN }
        // Spread over ±1.5 s the turn is ≈2.2 m/s²: an ordinary junction turn, not a "sharp" one.
        assertTrue(turns.isEmpty(), "turn judged by its 1 s spike: $turns")
        assertTrue(r.events.none { it.severity == Severity.CRITICAL }, "critical from coarse GPS: ${r.events}")
    }

    @Test fun genuinelyFastTurnIsStillCaught() {
        // 90° over 3 s at 40 km/h: ω ≈ 0.52 rad/s, a ≈ 5.8 m/s² for the whole turn — a real problem.
        val v = 40.0
        val a = (Math.PI / 2 / 3.0 * v / 3.6).toFloat()
        val samples = gpsOnlyTrip({ v }) { t -> if (t >= 20.0 && t < 23.0) a else 0f }
        val turns = TripAnalyzer().analyze(samples).events.filter { it.type == EventType.SHARP_TURN }
        assertEquals(1, turns.size, "$turns")
        assertEquals(Severity.HIGH, turns.single().severity, "GPS-only is capped at HIGH")
        assertTrue(turns.single().peakValue > 4.5f)
    }
}
