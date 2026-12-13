package lv.macibu.telemetry.core.signal

import lv.macibu.telemetry.core.geo.Geo
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.GpsFix
import lv.macibu.telemetry.core.model.ImuReading
import lv.macibu.telemetry.core.model.ImuType
import lv.macibu.telemetry.core.model.ObdReading
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.core.model.TelemetrySample
import kotlin.math.abs

enum class CalibrationPhase {
    /** No accelerometer on this head unit: speed-derived acceleration only. */
    NO_ACCELEROMETER,
    /** Waiting for the car to stand still to measure gravity. */
    WAITING_FOR_STOP,
    /** Collecting gravity. */
    MEASURING_GRAVITY,
    /** Gravity known; forward axis is being learned while driving. */
    LEARNING_FORWARD,
    COMPLETE,
}

data class FusionConfig(
    val gpsStaleMs: Long = 3_000,
    val obdStaleMs: Long = 2_000,
    val maxGpsAccuracyM: Float = 50f,
    val stationarySpeedMps: Float = 0.3f,
    val accelTauS: Double = 0.15,
    val yawTauS: Double = 0.15,
)

/**
 * Turns asynchronous raw sensor streams (IMU ~50 Hz, GPS 1 Hz, OBD 1–5 Hz) into fixed-rate fused
 * [TelemetrySample]s in the vehicle frame. Pure logic: Android code feeds it, the demo generator
 * feeds it, unit tests feed it — the same code path everywhere.
 *
 * Not thread-safe: call from one thread/coroutine.
 */
class TelemetryFusion(
    initialCalibration: MountCalibration?,
    private val hasAccelerometer: Boolean,
    private val hasGyroscope: Boolean,
    private val config: FusionConfig = FusionConfig(),
    private val onCalibrationChanged: (MountCalibration) -> Unit = {},
) {
    var calibration: MountCalibration? = initialCalibration
        private set

    private val gravityCal = GravityCalibrator()
    private var manualGravityRequested = false
    private var forwardEstimator: ForwardAxisEstimator? =
        initialCalibration?.takeIf { !it.hasForward }?.let { ForwardAxisEstimator(it.gravityDevice) }

    // Per-tick accumulators.
    private var accSum = Vec3.ZERO
    private var accN = 0
    private var gyroSum = Vec3.ZERO
    private var gyroN = 0

    // Accumulator between GPS fixes, for forward axis regression.
    private var accSinceFixSum = Vec3.ZERO
    private var accSinceFixN = 0

    private var lastFix: GpsFix? = null
    private var prevFixForDerivative: GpsFix? = null
    private var refLongAcc: Double? = null
    private var refLongAccT: Long = 0
    private var prevBearingFix: GpsFix? = null
    private var bearingRateRadS: Double? = null
    private var bearingRateT = 0L

    private var lastObd: ObdReading? = null
    private var prevObdSpeed: ObdReading? = null
    private var obdLongAcc: Double? = null
    private var obdLongAccT = 0L

    private var speedLimitKmh: Int? = null

    private val longLp = LowPass(config.accelTauS)
    private val latLp = LowPass(config.accelTauS)
    private val yawLp = LowPass(config.yawTauS)
    private val gyroBias = RunningStats()
    private var gyroBiasValue = 0.0

    val phase: CalibrationPhase
        get() = when {
            !hasAccelerometer -> CalibrationPhase.NO_ACCELEROMETER
            calibration == null && gravityCal.durationMs > 0 -> CalibrationPhase.MEASURING_GRAVITY
            calibration == null -> CalibrationPhase.WAITING_FOR_STOP
            calibration?.hasForward == false -> CalibrationPhase.LEARNING_FORWARD
            else -> CalibrationPhase.COMPLETE
        }

    val gravityProgress: Float get() = gravityCal.progress()
    val gravityTooNoisy: Boolean get() = gravityCal.isTooNoisy()
    val forwardSamples: Int get() = forwardEstimator?.count ?: 0

    fun setSpeedLimit(kmh: Int?) {
        speedLimitKmh = kmh
    }

    /** Instructor confirms the car is standing still: calibrate gravity even without a GPS fix. */
    fun requestManualGravityCalibration() {
        manualGravityRequested = true
        gravityCal.reset()
    }

    /** Throw away the stored calibration (unit was moved/re-tilted). */
    fun resetCalibration() {
        calibration = null
        forwardEstimator = null
        gravityCal.reset()
    }

    fun onImu(r: ImuReading) {
        val v = Vec3(r.x.toDouble(), r.y.toDouble(), r.z.toDouble())
        when (r.type) {
            ImuType.ACCELEROMETER -> {
                accSum += v; accN++
                handleGravityCalibration(r.tMs, v)
                calibration?.let { accSinceFixSum += it.linear(v); accSinceFixN++ }
            }
            ImuType.GYROSCOPE -> {
                gyroSum += v; gyroN++
            }
        }
    }

    private fun currentSpeed(nowMs: Long): Pair<Float?, SpeedSource> {
        val obd = lastObd
        if (obd?.speedKmh != null && nowMs - obd.tMs <= config.obdStaleMs) {
            return Pair(obd.speedKmh / 3.6f, SpeedSource.OBD)
        }
        val fix = lastFix
        if (fix?.speedMps != null && nowMs - fix.tMs <= config.gpsStaleMs && fix.accuracyM <= config.maxGpsAccuracyM) {
            return Pair(fix.speedMps, SpeedSource.GPS)
        }
        return Pair(null, SpeedSource.NONE)
    }

    private fun isStationary(nowMs: Long): Boolean {
        val (s, _) = currentSpeed(nowMs)
        return s != null && s <= config.stationarySpeedMps
    }

    private fun handleGravityCalibration(tMs: Long, acc: Vec3) {
        if (calibration != null) {
            return
        }
        if (manualGravityRequested || isStationary(tMs)) {
            gravityCal.add(tMs, acc)
            if (gravityCal.isTooNoisy()) gravityCal.reset()
            gravityCal.result()?.let { g ->
                val c = MountCalibration(gravityDevice = g, createdAtMs = tMs)
                calibration = c
                manualGravityRequested = false
                forwardEstimator = ForwardAxisEstimator(g)
                onCalibrationChanged(c)
            }
        } else if (gravityCal.durationMs > 0) {
            gravityCal.reset() // car moved before calibration finished
        }
    }

    fun onGps(fix: GpsFix) {
        if (fix.accuracyM > config.maxGpsAccuracyM) {
            lastFix = fix // keep position for map, but don't use it for derivatives
            // An inaccurate fix breaks the chain: the next turn rate must come from two good fixes.
            bearingRateRadS = null; prevBearingFix = null
            return
        }
        val prev = prevFixForDerivative
        if (prev?.speedMps != null && fix.speedMps != null) {
            val dt = (fix.tMs - prev.tMs) / 1000.0
            if (dt in 0.4..3.0) {
                val a = (fix.speedMps - prev.speedMps) / dt
                refLongAcc = a
                refLongAccT = fix.tMs
                feedForwardEstimator(a)
            }
        }
        accSinceFixSum = Vec3.ZERO; accSinceFixN = 0
        prevFixForDerivative = fix

        val pb = prevBearingFix
        // Both fixes must be at driving speed: at walking pace the GPS bearing is noise, and pulling away from a stop
        // would turn the jump from that noise to the real heading into a "turn" of 0.5–0.9 g (seen in real lessons).
        if (pb?.bearingDeg != null && fix.bearingDeg != null && (fix.speedMps ?: 0f) > MIN_BEARING_SPEED && (pb.speedMps ?: 0f) > MIN_BEARING_SPEED) {
            val dt = (fix.tMs - pb.tMs) / 1000.0
            if (dt in 0.4..3.0) {
                bearingRateRadS = Math.toRadians(Geo.angleDiffDeg(pb.bearingDeg.toDouble(), fix.bearingDeg.toDouble())) / dt
                bearingRateT = fix.tMs
            } else bearingRateRadS = null
        } else {
            bearingRateRadS = null
        }
        prevBearingFix = fix
        lastFix = fix
    }

    private fun feedForwardEstimator(refAcc: Double) {
        val est = forwardEstimator ?: return
        val cal = calibration ?: return
        if (cal.hasForward || accSinceFixN < 5) return
        val meanLinear = accSinceFixSum / accSinceFixN.toDouble()
        est.add(cal.horizontal(meanLinear), refAcc)
        est.result()?.let { r ->
            val c = cal.copy(forwardDevice = r.forwardDevice, forwardQualityR2 = r.r2)
            calibration = c
            forwardEstimator = null
            onCalibrationChanged(c)
        }
    }

    fun onObd(o: ObdReading) {
        val prev = prevObdSpeed
        if (o.speedKmh != null) {
            if (prev?.speedKmh != null) {
                val dt = (o.tMs - prev.tMs) / 1000.0
                if (dt in 0.2..3.0) { obdLongAcc = (o.speedKmh - prev.speedKmh) / 3.6 / dt; obdLongAccT = o.tMs }
                else obdLongAcc = null
            }
            prevObdSpeed = o
        }
        lastObd = o
    }

    /** Emit one fused sample covering the period since the previous tick. */
    fun tick(nowMs: Long): TelemetrySample {
        val cal = calibration
        val (speed, speedSource) = currentSpeed(nowMs)

        val accMean = if (accN > 0) accSum / accN.toDouble() else null
        val gyroMean = if (gyroN > 0) gyroSum / gyroN.toDouble() else null
        accSum = Vec3.ZERO; accN = 0; gyroSum = Vec3.ZERO; gyroN = 0

        // Yaw rate: gyro projected on "up" (needs gravity only), with stationary bias removal.
        var yaw: Double? = null
        var yawRaw: Double? = null
        if (cal != null && gyroMean != null && hasGyroscope) {
            val raw = cal.vertical(gyroMean)
            if (isStationary(nowMs)) {
                gyroBias.add(raw)
                if (gyroBias.n >= 25) gyroBiasValue = gyroBias.avg
            }
            yawRaw = raw - gyroBiasValue
            yaw = yawLp.update(nowMs, yawRaw)
        }

        // Longitudinal acceleration.
        var longAcc: Double? = null
        var accelSource = AccelSource.NONE
        val vehicleAcc = if (cal?.hasForward == true && accMean != null) cal.toVehicle(cal.linear(accMean)) else null
        if (vehicleAcc != null) {
            longAcc = longLp.update(nowMs, vehicleAcc.x)
            accelSource = AccelSource.IMU_CALIBRATED
        } else {
            // A derivative is only as fresh as the two readings it came from: never hold an old value.
            val ref = if (speedSource == SpeedSource.OBD) obdLongAcc?.takeIf { nowMs - obdLongAccT <= config.obdStaleMs + 1_000 }
            else refLongAcc?.takeIf { nowMs - refLongAccT <= config.gpsStaleMs }
            if (ref != null) {
                longAcc = longLp.update(nowMs, ref)
                accelSource = AccelSource.SPEED_DERIVED
            }
        }

        // Lateral acceleration: v·ω is robust to mount errors; fall back to IMU, then GPS bearing rate.
        var latAcc: Double? = null
        if (speed != null && yawRaw != null) {
            latAcc = latLp.update(nowMs, speed * yawRaw)
        } else if (vehicleAcc != null) {
            latAcc = latLp.update(nowMs, vehicleAcc.y)
        } else if (speed != null && bearingRateRadS != null && nowMs - bearingRateT <= config.gpsStaleMs) {
            // Bearing grows clockwise; vehicle "left" is counter-clockwise, hence the minus sign.
            latAcc = latLp.update(nowMs, -speed * bearingRateRadS!!)
        }

        val fix = lastFix?.takeIf { nowMs - it.tMs <= config.gpsStaleMs }
        val obd = lastObd?.takeIf { nowMs - it.tMs <= config.obdStaleMs }
        return TelemetrySample(
            tMs = nowMs,
            lat = fix?.lat,
            lon = fix?.lon,
            gpsAccuracyM = fix?.accuracyM,
            speedMps = speed,
            speedSource = speedSource,
            longAccMps2 = longAcc?.toFloat()?.takeIf { abs(it) < 30f },
            accelSource = if (longAcc == null) AccelSource.NONE else accelSource,
            latAccMps2 = latAcc?.toFloat()?.takeIf { abs(it) < 30f },
            yawRateRadS = yaw?.toFloat(),
            rpm = obd?.rpm,
            throttlePct = obd?.throttlePct,
            coolantC = obd?.coolantC,
            speedLimitKmh = speedLimitKmh,
        )
    }
}

/** GPS bearing below this speed (m/s, ≈11 km/h) is not used for turn rates. */
private const val MIN_BEARING_SPEED = 3f
