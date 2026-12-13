package lv.macibu.telemetry.core

import lv.macibu.telemetry.core.model.GpsFix
import lv.macibu.telemetry.core.model.ObdReading
import lv.macibu.telemetry.core.signal.TelemetryFusion
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Derived accelerations must not outlive the readings they came from. A held value turns into
 * minute-long "turns" or "braking" (seen on a real head unit without IMU, speed from an OBD adapter).
 */
class StaleDerivativesTest {
    private fun fusion() = TelemetryFusion(null, hasAccelerometer = false, hasGyroscope = false)

    /** Speed keeps coming from OBD; the turn rate comes from GPS bearing. */
    private fun turnThenGps(f: TelemetryFusion, after: (Int) -> GpsFix?) {
        for (i in 0..5) {
            f.onObd(ObdReading(i * 1000L, rpm = 1500, speedKmh = 36))
            f.onGps(GpsFix(i * 1000L, 56.9, 24.1, 10f, i * 10f, 5f))
        }
        assertNotNull(f.tick(5_200).latAccMps2, "turning: lateral acceleration expected")
        for (i in 6..60) {
            f.onObd(ObdReading(i * 1000L, rpm = 1500, speedKmh = 36))
            after(i)?.let(f::onGps)
            val lat = f.tick(i * 1000L + 200).latAccMps2
            if (i > 9) assertTrue(lat == null || abs(lat) < 0.2f, "t=${i}s: old turn rate held, lateral=$lat")
        }
    }

    @Test fun lateralStopsWhenGpsFixesStop() = turnThenGps(fusion()) { null }

    @Test fun lateralStopsWhenGpsFixesAreInaccurate() = turnThenGps(fusion()) { i -> GpsFix(i * 1000L, 56.9, 24.1, 10f, 50f, 80f) }

    @Test fun longitudinalFromObdNotHeldWhenSpeedReadingsAreSparse() {
        val f = fusion()
        // Braking 4 km/h per 0.5 s ≈ 2.2 m/s².
        for (i in 0..6) f.onObd(ObdReading(i * 500L, rpm = 1500, speedKmh = 50 - i * 4))
        assertNotNull(f.tick(3_100).longAccMps2, "braking: longitudinal acceleration expected")
        // Then a steady 26 km/h, but the speed PID only answers every 4 s (other polls: NO DATA).
        for (i in 7..200) {
            val t = i * 500L
            f.onObd(ObdReading(t, rpm = 1500, speedKmh = if (i % 8 == 0) 26 else null))
            val a = f.tick(t + 100).longAccMps2
            if (i > 16) assertTrue(a == null || abs(a) < 0.2f, "t=${t}ms: old deceleration held, long=$a")
        }
    }
}
