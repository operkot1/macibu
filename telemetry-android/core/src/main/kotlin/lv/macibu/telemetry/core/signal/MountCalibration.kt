package lv.macibu.telemetry.core.signal

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.acos

/**
 * Orientation of the head unit relative to the car.
 *
 * The head unit is mounted at an arbitrary tilt, so raw accelerometer axes are NOT the car axes and
 * the raw readings contain gravity. Calibration happens in two steps:
 *
 * 1. [GravityCalibrator] — the car stands still: the mean accelerometer vector is gravity, which
 *    gives the "up" axis in device coordinates. This alone is enough to compute the yaw rate
 *    (gyro projected on "up") and, together with speed, the lateral acceleration (v·ω).
 * 2. [ForwardAxisEstimator] — while driving, horizontal accelerometer readings are regressed against
 *    the longitudinal acceleration derived from GPS/OBD speed. The regression direction is the
 *    "forward" axis. Until it is known, longitudinal acceleration comes from the speed derivative.
 */
@Serializable
data class MountCalibration(
    /** Gravity as measured by the accelerometer at rest, device coordinates, m/s² (points up). */
    val gravityDevice: Vec3,
    /** Unit forward axis in device coordinates, orthogonal to up. Null until estimated. */
    val forwardDevice: Vec3? = null,
    val forwardQualityR2: Double? = null,
    val createdAtMs: Long = 0,
) {
    val up: Vec3 get() = gravityDevice.normalized()

    val hasForward: Boolean get() = forwardDevice != null

    /** Component of device-frame [v] along "up". */
    fun vertical(v: Vec3): Double = v dot up

    /** Device-frame vector projected onto the horizontal plane. */
    fun horizontal(v: Vec3): Vec3 = v - up * (v dot up)

    /** Remove gravity from a raw accelerometer reading. */
    fun linear(accDevice: Vec3): Vec3 = accDevice - gravityDevice

    /** Returns (forward, left, up) components; requires [forwardDevice]. */
    fun toVehicle(v: Vec3): Vec3? {
        val f = forwardDevice ?: return null
        val u = up
        val left = u cross f
        return Vec3(v dot f, v dot left, v dot u)
    }

    /** Angle between this and another gravity estimate, degrees — detects a moved/re-tilted unit. */
    fun tiltChangeDeg(otherGravity: Vec3): Double {
        val c = (up dot otherGravity.normalized()).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(c))
    }
}

/** Collects accelerometer readings while the car is stationary and estimates gravity. */
class GravityCalibrator(
    private val minDurationMs: Long = 2_000,
    private val maxStdMps2: Double = 0.25,
) {
    private var statsX = RunningStats()
    private var statsY = RunningStats()
    private var statsZ = RunningStats()
    private var firstT: Long? = null
    private var lastT: Long = 0

    fun reset() {
        firstT = null
        lastT = 0
        statsX = RunningStats(); statsY = RunningStats(); statsZ = RunningStats()
    }

    fun add(tMs: Long, acc: Vec3) {
        if (firstT == null) firstT = tMs
        lastT = tMs
        statsX.add(acc.x); statsY.add(acc.y); statsZ.add(acc.z)
    }

    val durationMs: Long get() = firstT?.let { lastT - it } ?: 0

    val maxStd: Double get() = maxOf(statsX.std, statsY.std, statsZ.std)

    /** Status for the UI: progress 0..1 and whether the unit is shaking too much. */
    fun progress(): Float = (durationMs.toFloat() / minDurationMs).coerceIn(0f, 1f)

    fun isTooNoisy(): Boolean = statsX.n > 20 && maxStd > maxStdMps2

    /** Returns gravity if enough quiet data was collected and its magnitude is plausible. */
    fun result(): Vec3? {
        if (durationMs < minDurationMs || statsX.n < 20) return null
        if (maxStd > maxStdMps2) return null
        val g = Vec3(statsX.avg, statsY.avg, statsZ.avg)
        if (abs(g.norm - GRAVITY) > 0.8) return null
        return g
    }

    companion object {
        const val GRAVITY = 9.80665
    }
}

/**
 * Estimates the forward axis as the direction in which horizontal accelerometer readings follow the reference longitudinal acceleration (derivative of GPS/OBD speed).
 */
class ForwardAxisEstimator(
    private val gravityDevice: Vec3,
    private val minSamples: Int = 30,
    private val minAbsRefAcc: Double = 0.6,
    private val minR2: Double = 0.5,
) {
    private val up = gravityDevice.normalized()
    // Orthonormal basis of the horizontal plane.
    private val e1: Vec3
    private val e2: Vec3

    init {
        val seed = if (abs(up.x) < 0.9) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)
        e1 = (seed - up * (seed dot up)).normalized()
        e2 = up cross e1
    }

    private var s11 = 0.0; private var s12 = 0.0; private var s22 = 0.0
    private var s1y = 0.0; private var s2y = 0.0; private var syy = 0.0
    var count = 0; private set

    /** [linearAccDevice] is gravity-free, averaged over the same window as [refLongAcc]. */
    fun add(linearAccDevice: Vec3, refLongAcc: Double) {
        if (abs(refLongAcc) < minAbsRefAcc) return
        val h1 = linearAccDevice dot e1
        val h2 = linearAccDevice dot e2
        s11 += h1 * h1; s12 += h1 * h2; s22 += h2 * h2
        s1y += h1 * refLongAcc; s2y += h2 * refLongAcc; syy += refLongAcc * refLongAcc
        count++
    }

    data class Result(val forwardDevice: Vec3, val r2: Double)

    fun result(): Result? {
        if (count < minSamples) return null
        // The axis is the direction in which the readings follow the reference: Σ h·a. Solving "a from h" instead
        // looks equivalent but is not: on a straight road every reading lies on one line, the sideways weight is then
        // decided by noise alone, and the result can be 40° off with a perfect fit.
        val norm2 = s1y * s1y + s2y * s2y
        val energy = syy * (s11 + s22)
        if (norm2 < 1e-12 || energy < 1e-12) return null
        val r2 = norm2 / energy
        if (r2 < minR2) return null
        val f = (e1 * s1y + e2 * s2y).normalized()
        return Result(f, r2)
    }
}
