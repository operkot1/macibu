package lv.macibu.telemetry.core

import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.analysis.TripStatsCalculator
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.EventType
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.core.model.TelemetrySample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A head unit with GPS only (no gyroscope/accelerometer, no OBD), parked for long stretches, sometimes with a bad
 * fix: nothing may be invented from that. Found by an independent review after two real lessons (T-130).
 */
class GpsOnlyRobustnessTest {
    private val t0 = 1_000_000L

    /** 5 Hz GPS-only samples for [seconds]; [f] fills in each one from its time in seconds. */
    private fun trip(seconds: Int, f: (Double, TelemetrySample) -> TelemetrySample): List<TelemetrySample> =
        (0 until seconds * 5).map { i -> f(i / 5.0, TelemetrySample(tMs = t0 + i * 200L, speedSource = SpeedSource.GPS, accelSource = AccelSource.SPEED_DERIVED)) }

    private fun driving(t: Double, s: TelemetrySample, kmh: Double = 36.0, long: Float = 0f, lat: Float = 0f) = s.copy(
        lat = 56.9 + t * kmh / 3.6 / 111_320.0, lon = 24.1, gpsAccuracyM = 3f, speedMps = (kmh / 3.6).toFloat(), longAccMps2 = long, latAccMps2 = lat,
    )

    @Test fun parkedWithJumpingInaccurateFixesDrivesNowhere() {
        // An hour under a roof: accuracy 80 m, the position jumps ~20 m every second, no usable speed.
        val samples = trip(3600) { t, s ->
            val jump = if (t.toInt() % 2 == 0) 0.0 else 0.00018
            s.copy(lat = 56.9 + jump, lon = 24.1, gpsAccuracyM = 80f, speedMps = null, speedSource = SpeedSource.NONE, accelSource = AccelSource.NONE)
        }
        val st = TripStatsCalculator.compute(samples)
        assertTrue(st.distanceM < 1.0, "a parked car drove ${st.distanceM} m")
        assertEquals(0, st.movingTimeS)
    }

    @Test fun parkedTimeWithoutFixDoesNotCountAsMissingAccelerationData() {
        // 10 min of driving with full data, then 20 min parked in a garage with no fix at all.
        val garage = trip(1800) { t, s -> if (t < 598) driving(t, s) else if (t < 600) driving(t, s, kmh = 0.0) else s.copy(speedSource = SpeedSource.NONE, accelSource = AccelSource.NONE) }
        assertTrue(TripStatsCalculator.compute(garage).accelCoverage > 0.95f, "parked time counted as missing data")
        // Losing the fix while driving (a tunnel) is still missing data.
        val tunnel = trip(1800) { t, s -> if (t < 600) driving(t, s) else s.copy(speedSource = SpeedSource.NONE, accelSource = AccelSource.NONE) }
        assertTrue(TripStatsCalculator.compute(tunnel).accelCoverage < 0.5f)
    }

    @Test fun singleGpsSpeedGlitchIsNotHarshDriving() {
        // One wrong speed fix: +3.6 m/s² for a second, then −3.6 m/s².
        val glitch = trip(600) { t, s -> driving(t, s, long = if (t in 300.0..300.99) 3.6f else if (t in 301.0..301.99) -3.6f else 0f) }
        val ev = TripAnalyzer().analyze(glitch).events.filter { it.type in setOf(EventType.HARSH_ACCELERATION, EventType.HARSH_BRAKING, EventType.EMERGENCY_BRAKING) }
        assertTrue(ev.isEmpty(), "events from a GPS glitch: $ev")
        // Real firm braking (slowing before and after the peak, nothing opposite next to it) is still reported.
        val real = trip(600) { t, s -> driving(t, s, long = if (t in 299.0..299.99) -1.8f else if (t in 300.0..300.99) -3.3f else if (t in 301.0..301.99) -1.5f else 0f) }
        assertEquals(1, TripAnalyzer().analyze(real).events.count { it.type == EventType.HARSH_BRAKING })
    }

    @Test fun gpsBearingOutlierIsNotALaneChange() {
        // One 6° bearing outlier at 90 km/h: lateral −2.6 then +2.6 m/s², no net heading change.
        val samples = trip(600) { t, s -> driving(t, s, kmh = 90.0, lat = if (t in 300.0..300.99) -2.6f else if (t in 301.0..301.99) 2.6f else 0f) }
        val r = TripAnalyzer().analyze(samples)
        assertTrue(r.events.none { it.type == EventType.ABRUPT_LANE_CHANGE }, "lane change from GPS bearing: ${r.events}")
        assertTrue(r.categories.all { c -> c.deductions.none { "jerk" in it.reason } }, "jerk deduction from GPS bearing: ${r.categories}")
    }
}
