package lv.macibu.telemetry.core

import lv.macibu.telemetry.core.demo.DemoPipeline
import lv.macibu.telemetry.core.demo.DemoTripGenerator
import lv.macibu.telemetry.core.demo.Mount
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.signal.GravityCalibrator
import lv.macibu.telemetry.core.signal.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalibrationTest {
    @Test
    fun gravityCalibratorRejectsShakingAndAcceptsStillness() {
        val c = GravityCalibrator()
        for (i in 0..200) c.add(i * 10L, Vec3(0.0, if (i % 2 == 0) 3.0 else -3.0, 9.8))
        assertNull(c.result(), "shaking must not calibrate")
        c.reset()
        for (i in 0..300) c.add(i * 10L, Vec3(0.0, 6.9, 6.9))
        assertNotNull(c.result())
    }

    @Test
    fun tiltedMountIsCalibratedAndForwardAxisRecovered() {
        val mount = Mount(yawDeg = 12.0, pitchDeg = 65.0, rollDeg = -8.0)
        val trip = DemoTripGenerator(mount = mount).generate()
        val r = DemoPipeline.run(trip)
        val cal = assertNotNull(r.calibration, "calibration must complete")
        val (trueF, _, trueU) = mount.vehicleAxesInDevice
        assertTrue(cal.tiltChangeDeg(trueU) < 2.0, "up axis error ${cal.tiltChangeDeg(trueU)}°")
        val f = assertNotNull(cal.forwardDevice, "forward axis must be learned while driving")
        val angle = Math.toDegrees(kotlin.math.acos((f dot trueF).coerceIn(-1.0, 1.0)))
        assertTrue(angle < 8.0, "forward axis error $angle°")
        // After calibration the analysis must be based on the accelerometer, not on GPS derivative.
        val imuShare = r.samples.count { it.accelSource == AccelSource.IMU_CALIBRATED }.toFloat() / r.samples.size
        assertTrue(imuShare > 0.5f, "imu share $imuShare")
    }

    @Test
    fun gravityIsRemovedFromLongitudinalAcceleration() {
        val r = DemoPipeline.run(DemoTripGenerator().generate())
        // Samples standing still for at least 2 s (10 ticks), so filter tails after braking are excluded.
        val stillLong = r.samples.indices.filter { i ->
            i >= 10 && (i - 10..i).all { k -> (r.samples[k].speedMps ?: 1f) < 0.1f } &&
                r.samples[i].accelSource == AccelSource.IMU_CALIBRATED
        }.mapNotNull { r.samples[it].longAccMps2 }
        assertTrue(stillLong.isNotEmpty())
        assertTrue(stillLong.all { abs(it) < 0.5f }, "at rest longitudinal acc must be ~0, max ${stillLong.maxOf { abs(it) }}")
    }
}
