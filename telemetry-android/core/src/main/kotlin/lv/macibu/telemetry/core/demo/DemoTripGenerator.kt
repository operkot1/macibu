package lv.macibu.telemetry.core.demo

import lv.macibu.telemetry.core.geo.Geo
import lv.macibu.telemetry.core.model.GpsFix
import lv.macibu.telemetry.core.model.ImuReading
import lv.macibu.telemetry.core.model.ImuType
import lv.macibu.telemetry.core.model.ObdReading
import lv.macibu.telemetry.core.signal.GravityCalibrator
import lv.macibu.telemetry.core.signal.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin


/**
 * DEMONSTRATION DATA. Generates raw sensor streams (accelerometer + gyroscope in a tilted DEVICE
 * frame with gravity, 1 Hz GPS, optional OBD2) from a scripted kinematic drive, so the full
 * calibration → fusion → analysis pipeline can be tested without a car.
 *
 * Every trip built from this data is flagged `isDemo = true` and labelled «ДЕМО» in the UI.
 * The script deliberately contains known mistakes, so tests can assert they are found.
 */
sealed interface Step {
    data class Stop(val seconds: Double) : Step
    data class Accelerate(val toKmh: Double, val accel: Double) : Step
    data class Brake(val toKmh: Double, val decel: Double) : Step
    data class Cruise(val seconds: Double, val wobbleKmh: Double = 0.0, val wobblePeriodS: Double = 8.0) : Step
    /** [angleDeg] > 0 = left turn. */
    data class Turn(val angleDeg: Double, val radiusM: Double) : Step
    /** [peakLatMps2] > 0 = to the left. */
    data class LaneChange(val peakLatMps2: Double, val seconds: Double) : Step
    data class SetLimit(val kmh: Int?) : Step
}

sealed interface RawEvent { val tMs: Long }
data class RawImu(val r: ImuReading) : RawEvent { override val tMs get() = r.tMs }
data class RawGps(val f: GpsFix) : RawEvent { override val tMs get() = f.tMs }
data class RawObd(val o: ObdReading) : RawEvent { override val tMs get() = o.tMs }
data class RawLimit(override val tMs: Long, val kmh: Int?) : RawEvent

data class DemoTrip(val startMs: Long, val endMs: Long, val events: List<RawEvent>, val mount: Mount)

/** Orientation of the simulated head unit: yaw/pitch/roll of the device relative to the car, degrees. */
data class Mount(val yawDeg: Double = 0.0, val pitchDeg: Double = 70.0, val rollDeg: Double = 5.0) {
    /** Rows = vehicle axes (forward, left, up) expressed in device coordinates. */
    val vehicleAxesInDevice: Triple<Vec3, Vec3, Vec3> by lazy {
        // Start with device == vehicle, then rotate the device: yaw about up, pitch about left, roll about forward.
        fun rot(axis: Vec3, deg: Double, v: Vec3): Vec3 {
            val a = Math.toRadians(deg); val k = axis.normalized()
            return v * cos(a) + (k cross v) * sin(a) + k * ((k dot v) * (1 - cos(a)))
        }
        var dx = Vec3(1.0, 0.0, 0.0); var dy = Vec3(0.0, 1.0, 0.0); var dz = Vec3(0.0, 0.0, 1.0)
        for ((axis, deg) in listOf(Vec3(0.0, 0.0, 1.0) to yawDeg, Vec3(0.0, 1.0, 0.0) to pitchDeg, Vec3(1.0, 0.0, 0.0) to rollDeg)) {
            dx = rot(axis, deg, dx); dy = rot(axis, deg, dy); dz = rot(axis, deg, dz)
        }
        // dx,dy,dz = device axes in vehicle coords. Vehicle axis i in device coords = (dx_i, dy_i, dz_i).
        Triple(Vec3(dx.x, dy.x, dz.x), Vec3(dx.y, dy.y, dz.y), Vec3(dx.z, dy.z, dz.z))
    }

    fun toDevice(vehicle: Vec3): Vec3 {
        val (f, l, u) = vehicleAxesInDevice
        return f * vehicle.x + l * vehicle.y + u * vehicle.z
    }
}

class DemoTripGenerator(
    private val startMs: Long = 1_765_000_000_000L,
    private val originLat: Double = 56.9496,
    private val originLon: Double = 24.1052,
    private val withObd: Boolean = true,
    private val withGyro: Boolean = true,
    private val mount: Mount = Mount(),
    seed: Long = 42,
) {
    private var rng = seed xor 0x5DEECE66DL

    /** Deterministic xorshift noise in [-1, 1]. Reproducible: same script → same data. */
    private fun noise(): Double {
        rng = rng xor (rng shl 13); rng = rng xor (rng ushr 7); rng = rng xor (rng shl 17)
        return ((rng ushr 11).toDouble() / (1L shl 53).toDouble()) * 2 - 1
    }

    // Vehicle state.
    private var t = 0.0
    private var x = 0.0
    private var y = 0.0
    private var psi = PI / 2 // math heading, CCW from east → initially north
    private var v = 0.0
    private var limit: Int? = null
    private val out = mutableListOf<RawEvent>()
    private var nextImu = 0.0
    private var nextGps = 0.0
    private var nextObd = 0.0
    private var throttle = 0.0
    private val dt = 0.01

    private fun step(a: Double, omega: Double) {
        v = (v + a * dt).coerceAtLeast(0.0)
        psi += omega * dt
        x += v * cos(psi) * dt
        y += v * sin(psi) * dt
        t += dt
        emit(a, omega)
    }

    private fun ms(): Long = startMs + (t * 1000).toLong()

    private fun emit(a: Double, omega: Double) {
        if (t >= nextImu) {
            nextImu += 0.02 // 50 Hz
            val engineVib = 0.08
            val roadVib = 0.05 + 0.02 * v
            val fVehicle = Vec3(
                a + roadVib * noise(),
                v * omega + roadVib * noise(),
                GravityCalibrator.GRAVITY + (roadVib + engineVib) * noise(),
            )
            val acc = mount.toDevice(fVehicle)
            out += RawImu(ImuReading(ms(), ImuType.ACCELEROMETER, acc.x.toFloat(), acc.y.toFloat(), acc.z.toFloat()))
            if (withGyro) {
                val g = mount.toDevice(Vec3(0.002 * noise(), 0.002 * noise(), omega + 0.004 * noise() + 0.003 /* bias */))
                out += RawImu(ImuReading(ms(), ImuType.GYROSCOPE, g.x.toFloat(), g.y.toFloat(), g.z.toFloat()))
            }
        }
        if (t >= nextGps) {
            nextGps += 1.0
            val (lat, lon) = Geo.offset(originLat, originLon, y + 1.5 * noise(), x + 1.5 * noise())
            val bearing = ((90 - Math.toDegrees(psi)) % 360 + 360) % 360
            out += RawGps(
                GpsFix(ms(), lat, lon, (v + 0.1 * noise()).coerceAtLeast(0.0).toFloat(), if (v > 0.5) bearing.toFloat() else null, 4f + abs(noise()).toFloat()),
            )
        }
        if (withObd && t >= nextObd) {
            nextObd += 0.5
            val kmh = v * 3.6
            val gear = when { kmh < 15 -> 1; kmh < 30 -> 2; kmh < 45 -> 3; kmh < 60 -> 4; else -> 5 }
            val ratio = doubleArrayOf(0.0, 120.0, 70.0, 48.0, 37.0, 30.0)[gear]
            val rpm = if (kmh < 1) 800.0 else (800.0 + kmh * ratio).coerceAtMost(6000.0)
            val target = when { a > 0.1 -> (15 + a * 18).coerceAtMost(95.0); v > 1 -> 12.0; else -> 0.0 }
            throttle += (target - throttle) * 0.5 // pedal moves over ~1 s, not instantly
            out += RawObd(ObdReading(ms(), rpm = rpm.toInt(), speedKmh = kmh.toInt(), throttlePct = throttle.toFloat(), coolantC = 88, engineLoadPct = (20 + a * 15).coerceIn(0.0, 100.0).toFloat()))
        }
    }

    private fun run(s: Step) {
        when (s) {
            is Step.Stop -> { val end = t + s.seconds; while (t < end) step(0.0, 0.0) }
            is Step.Accelerate -> {
                val target = s.toKmh / 3.6
                // Smooth jerk-limited ramp: real drivers do not reach peak acceleration instantly.
                var a = 0.0
                while (v < target) {
                    val remaining = target - v
                    a = if (remaining < s.accel * 0.8) (a - 3 * dt).coerceAtLeast(0.3) else (a + 4 * dt).coerceAtMost(s.accel)
                    step(a, 0.0)
                }
                v = target
            }
            is Step.Brake -> {
                val target = s.toKmh / 3.6
                var a = 0.0
                while (v > target + 0.01) {
                    val remaining = v - target
                    a = if (remaining < s.decel * 0.5 && s.decel < 4) (a + 3 * dt).coerceAtMost(-0.4) else (a - 8 * dt).coerceAtLeast(-s.decel)
                    step(a, 0.0)
                }
                v = target
            }
            is Step.Cruise -> {
                val v0 = v
                val start = t
                val end = t + s.seconds
                while (t < end) {
                    val w = 2 * PI / s.wobblePeriodS
                    val a = if (s.wobbleKmh > 0) s.wobbleKmh / 3.6 * w * cos(w * (t - start)) else (v0 - v) * 0.5
                    step(a, 0.0)
                }
            }
            is Step.Turn -> {
                val omegaMax = (if (v > 0.5) v / s.radiusM else 0.3) * (if (s.angleDeg > 0) 1 else -1)
                val ramp = 1.0
                val total = abs(Math.toRadians(s.angleDeg) / omegaMax) + ramp
                val start = t
                while (t - start < total) {
                    val tt = t - start
                    val k = when { tt < ramp -> tt / ramp; tt > total - ramp -> (total - tt) / ramp; else -> 1.0 }
                    step((v.coerceAtLeast(0.0) - v) * 0.0, omegaMax * k)
                }
            }
            is Step.LaneChange -> {
                val amp = if (v > 1) s.peakLatMps2 / v else 0.0
                val start = t
                while (t - start < s.seconds) step(0.0, amp * sin(2 * PI * (t - start) / s.seconds))
            }
            is Step.SetLimit -> { limit = s.kmh; out += RawLimit(ms(), s.kmh) }
        }
    }

    fun generate(script: List<Step> = standardLesson()): DemoTrip {
        script.forEach(::run)
        return DemoTrip(startMs, ms(), out.sortedBy { it.tMs }, mount)
    }

    companion object {
        /**
         * ~8 minute urban lesson with deliberately injected mistakes:
         * 1 harsh braking, 1 harsh acceleration, 1 sharp (fast) turn, 1 abrupt lane change,
         * 1 speeding stretch, 1 unstable-speed stretch, 1 emergency braking (needs review).
         */
        fun standardLesson(): List<Step> = listOf(
            Step.Stop(6.0),
            Step.SetLimit(50),
            Step.Accelerate(40.0, 1.5), Step.Cruise(20.0),
            Step.Brake(20.0, 1.8), Step.Turn(-90.0, 12.0),
            Step.Accelerate(50.0, 1.6), Step.Cruise(30.0),
            Step.Brake(25.0, 1.6), Step.Turn(90.0, 18.0),
            Step.Accelerate(45.0, 1.5), Step.Cruise(15.0),
            Step.Brake(0.0, 4.4),                       // MISTAKE: harsh braking without anticipation
            Step.Stop(8.0),
            Step.Accelerate(50.0, 3.4),                 // MISTAKE: harsh acceleration
            Step.Cruise(20.0),
            Step.LaneChange(2.7, 2.2),                  // MISTAKE: abrupt lane change
            Step.Cruise(20.0),
            Step.Brake(34.0, 1.5), Step.Turn(-90.0, 20.0), // MISTAKE: 34 km/h on R=20 m → ~4.5 m/s²
            Step.Accelerate(59.0, 1.6), Step.Cruise(25.0), // MISTAKE: 59 km/h in a 50 zone
            Step.Brake(45.0, 1.5),
            Step.Cruise(40.0, wobbleKmh = 6.0),           // MISTAKE: unstable speed
            Step.Brake(0.0, 6.5),                         // emergency braking — instructor decides
            Step.Stop(5.0),
            Step.Accelerate(50.0, 1.4), Step.Cruise(30.0),
            Step.LaneChange(-1.4, 4.0),                   // smooth lane change — must NOT be flagged
            Step.Cruise(30.0),
            Step.Brake(28.0, 1.6), Step.Turn(90.0, 25.0),
            Step.Accelerate(50.0, 1.5), Step.Cruise(40.0),
            Step.Brake(25.0, 1.5), Step.Turn(-90.0, 15.0),
            Step.Accelerate(40.0, 1.4), Step.Cruise(20.0),
            Step.Brake(0.0, 1.8),
            Step.Stop(5.0),
        )
    }
}

/** Feeds a [DemoTrip] through any consumer at a fixed tick — the same way the Android service does. */
object DemoReplayer {
    fun replay(
        trip: DemoTrip,
        tickMs: Long = 200,
        onImu: (ImuReading) -> Unit,
        onGps: (GpsFix) -> Unit,
        onObd: (ObdReading) -> Unit,
        onLimit: (Int?) -> Unit,
        onTick: (Long) -> Unit,
    ) {
        var nextTick = trip.startMs + tickMs
        for (e in trip.events) {
            while (e.tMs >= nextTick) { onTick(nextTick); nextTick += tickMs }
            when (e) {
                is RawImu -> onImu(e.r)
                is RawGps -> onGps(e.f)
                is RawObd -> onObd(e.o)
                is RawLimit -> onLimit(e.kmh)
            }
        }
        while (nextTick <= trip.endMs) { onTick(nextTick); nextTick += tickMs }
    }
}

