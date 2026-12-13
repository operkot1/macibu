package lv.macibu.telemetry.core.signal

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Vec3(x * k, y * k, z * k)
    operator fun div(k: Double) = Vec3(x / k, y / k, z / k)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val norm: Double get() = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 = norm.let { if (it < 1e-9) this else this / it }

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
    }
}

/** First-order low-pass filter with time constant [tauS], robust to irregular sample intervals. */
class LowPass(private val tauS: Double) {
    private var value: Double? = null
    private var lastT: Long? = null

    fun update(tMs: Long, x: Double): Double {
        val prev = value
        val pt = lastT
        lastT = tMs
        if (prev == null || pt == null) {
            value = x
            return x
        }
        val dt = ((tMs - pt).coerceAtLeast(0)) / 1000.0
        val alpha = dt / (tauS + dt)
        val v = prev + alpha * (x - prev)
        value = v
        return v
    }

    fun reset() {
        value = null
        lastT = null
    }
}

/** Running mean / variance (Welford). */
class RunningStats {
    var n = 0; private set
    private var mean = 0.0
    private var m2 = 0.0
    fun add(x: Double) {
        n++
        val d = x - mean
        mean += d / n
        m2 += d * (x - mean)
    }
    val avg get() = mean
    val variance get() = if (n > 1) m2 / (n - 1) else 0.0
    val std get() = sqrt(variance)
}
