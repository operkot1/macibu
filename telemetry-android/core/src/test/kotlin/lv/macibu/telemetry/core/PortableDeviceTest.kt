package lv.macibu.telemetry.core

import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.GpsFix
import lv.macibu.telemetry.core.model.ImuReading
import lv.macibu.telemetry.core.model.ImuType
import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.core.signal.MountCalibration
import lv.macibu.telemetry.core.signal.TelemetryFusion
import lv.macibu.telemetry.core.signal.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A tablet is not bolted to the car: it lies in the glovebox differently each lesson, gets picked up, gets turned.
 * A calibration remembered from another position silently turns gravity into "harsh braking".
 */
class PortableDeviceTest {
    /** How the device lies: the car's forward and up axes in device coordinates. */
    private class Pose(val f: Vec3, val u: Vec3)

    private val flat = Pose(Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0))
    /** Leaning back by 30°, as in a holder. */
    private val leaning = Pose(Vec3(0.0, cos(rad(30.0)), -sin(rad(30.0))), Vec3(0.0, sin(rad(30.0)), cos(rad(30.0))))
    /** Still flat, but turned a quarter around: gravity is the same, "forward" is not. */
    private val flatTurned = Pose(Vec3(1.0, 0.0, 0.0), Vec3(0.0, 0.0, 1.0))

    private fun rad(d: Double) = Math.toRadians(d)
    private fun cal(p: Pose) = MountCalibration(gravityDevice = p.u * G, forwardDevice = p.f, forwardQualityR2 = 0.9)

    /** 40 s of city driving, repeated: stand 5 s, pull away at 2 m/s² to 50 km/h, cruise, brake at 3 m/s², stand. */
    private fun accelAt(tS: Double): Double = when (tS % CYCLE_S) {
        in 5.0..<12.0 -> 2.0
        in 20.0..<24.0 + 2.0 / 3 -> -3.0
        else -> 0.0
    }

    private class Run(val samples: List<TelemetrySample>, val trueAcc: List<Double>, val fusion: TelemetryFusion, val saved: List<MountCalibration>)

    private fun drive(
        stored: MountCalibration?,
        seconds: Int,
        gyro: Boolean = true,
        slopeDegAt: (Double) -> Double = { 0.0 },
        gyroAt: (Double) -> Vec3 = { Vec3.ZERO },
        poseAt: (Double) -> Pose,
    ): Run {
        val saved = ArrayList<MountCalibration>()
        val f = TelemetryFusion(stored, hasAccelerometer = true, hasGyroscope = gyro) { saved += it }
        val out = ArrayList<TelemetrySample>()
        val truth = ArrayList<Double>()
        var v = 0.0
        for (i in 0 until seconds * 50) {
            val t = i * 20L
            val tS = t / 1000.0
            val a = accelAt(tS)
            v = (v + a * 0.02).coerceAtLeast(0.0)
            val p = poseAt(tS)
            val slope = rad(slopeDegAt(tS))
            val acc = p.f * (a + G * sin(slope)) + p.u * (G * cos(slope))
            f.onImu(ImuReading(t, ImuType.ACCELEROMETER, acc.x.toFloat(), acc.y.toFloat(), acc.z.toFloat()))
            if (gyro) gyroAt(tS).let { f.onImu(ImuReading(t, ImuType.GYROSCOPE, it.x.toFloat(), it.y.toFloat(), it.z.toFloat())) }
            if (i % 50 == 0) f.onGps(GpsFix(t, 56.95, 24.1, v.toFloat(), 90f, 5f))
            if (i % 10 == 9) { out += f.tick(t); truth += a }
        }
        return Run(out, truth, f, saved)
    }

    /** Worst error of the accelerometer-based longitudinal acceleration over the last [lastS] seconds, away from the edges of a manoeuvre. */
    private fun Run.worstImuError(lastS: Int): Double {
        val from = samples.size - lastS * 5
        return (from until samples.size).filter { i ->
            samples[i].accelSource == AccelSource.IMU_CALIBRATED && (i - 5..i).all { trueAcc[it] == trueAcc[i] }
        }.maxOf { abs(samples[it].longAccMps2!! - trueAcc[it]) }
    }

    private fun Run.imuShare(lastS: Int) = samples.takeLast(lastS * 5).count { it.accelSource == AccelSource.IMU_CALIBRATED }.toDouble() / (lastS * 5)

    @Test
    fun deviceLyingDifferentlyThanLastLessonIsRecalibratedAtTheFirstStop() {
        val r = drive(stored = cal(flat), seconds = 400) { leaning }
        // The lesson starts standing still: gravity is measured again within seconds, before the car has moved at all.
        assertTrue(r.samples.take(5 * 5).none { it.accelSource == AccelSource.IMU_CALIBRATED && abs(it.longAccMps2 ?: 0f) > 1f },
            "a stale calibration must not turn 30° of tilt into 5 m/s² of 'braking' while parked")
        assertTrue(r.fusion.mountChanges >= 1)
        assertTrue(r.fusion.calibration!!.tiltChangeDeg(leaning.u) < 1.0)
        assertTrue(r.imuShare(80) > 0.9, "the accelerometer is used again once forward is relearned: ${r.imuShare(80)}")
        assertTrue(r.worstImuError(80) < 0.5, "error ${r.worstImuError(80)}")
        assertTrue(r.saved.last().hasForward, "the new calibration is stored for the next lesson")
    }

    @Test
    fun deviceTurnedWhileLyingFlatGetsItsForwardAxisBack() {
        val r = drive(stored = cal(flat), seconds = 400, gyro = false) { flatTurned }
        assertTrue(r.fusion.mountChanges >= 1, "gravity did not change, only relearning 'forward' can show the turn")
        val fwd = r.fusion.calibration!!.forwardDevice!!
        assertTrue(fwd dot flatTurned.f > 0.97, "forward $fwd")
        assertTrue(r.worstImuError(80) < 0.5, "error ${r.worstImuError(80)}")
    }

    @Test
    fun deviceTakenOutAndPutBackDifferentlyStopsUsingTheOldCalibrationAtOnce() {
        // At 130 s (cruising) the tablet is taken out and laid back leaning: half a second of turning it over.
        val r = drive(
            stored = cal(flat), seconds = 480,
            gyroAt = { if (it in 130.0..<130.5) Vec3(rad(60.0), 0.0, 0.0) else Vec3.ZERO },
        ) { if (it < 130.25) flat else leaning }
        val after = r.samples.subList(131 * 5, 160 * 5)
        assertTrue(after.none { it.accelSource == AccelSource.IMU_CALIBRATED }, "no accelerometer values until calibrated again")
        // The braking at 140 s is still reported, from speed, and is not a tilt-made 8 m/s².
        val braking = r.samples.subList(142 * 5, 144 * 5).mapNotNull { it.longAccMps2 }
        assertTrue(braking.isNotEmpty() && braking.all { it in -3.6f..-2.4f }, "braking $braking")
        assertTrue(r.imuShare(80) > 0.9)
        assertTrue(r.worstImuError(80) < 0.5, "error ${r.worstImuError(80)}")
    }

    @Test
    fun boltedUnitOnBumpsAndHillsKeepsItsCalibration() {
        val stored = cal(leaning)
        val r = drive(
            stored = stored, seconds = 400,
            // Every stop is on a 5° (9 %) hill; the body pitches at up to 0.4 rad/s over speed bumps at 2.5 Hz.
            slopeDegAt = { 5.0 },
            gyroAt = { Vec3(0.4 * sin(2 * Math.PI * 2.5 * it), 0.0, 0.0) },
        ) { leaning }
        assertEquals(0, r.fusion.mountChanges)
        assertEquals(stored, r.fusion.calibration)
        assertTrue(r.saved.isEmpty(), "nothing to store: the unit has not moved")
        assertTrue(r.imuShare(400) > 0.99)
    }

    private companion object {
        const val G = 9.80665
        const val CYCLE_S = 40.0
    }
}
