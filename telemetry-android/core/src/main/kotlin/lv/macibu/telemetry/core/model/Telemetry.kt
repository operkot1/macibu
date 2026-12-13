package lv.macibu.telemetry.core.model

import kotlinx.serialization.Serializable

/** Raw reading from the Android accelerometer or gyroscope, in DEVICE coordinates. */
@Serializable
data class ImuReading(
    val tMs: Long,
    val type: ImuType,
    val x: Float,
    val y: Float,
    val z: Float,
)

enum class ImuType { ACCELEROMETER, GYROSCOPE }

/** A single fix from the Android Location API (FusedLocation or LocationManager GPS provider). */
@Serializable
data class GpsFix(
    val tMs: Long,
    val lat: Double,
    val lon: Double,
    /** Doppler speed reported by the receiver, m/s; null if the provider does not report it. */
    val speedMps: Float?,
    val bearingDeg: Float?,
    val accuracyM: Float,
    val altitudeM: Double? = null,
)

/** One polling round of an OBD2 adapter. Every field is nullable: cars report different PID sets. */
@Serializable
data class ObdReading(
    val tMs: Long,
    val rpm: Int? = null,
    val speedKmh: Int? = null,
    val throttlePct: Float? = null,
    val coolantC: Int? = null,
    val engineLoadPct: Float? = null,
)

enum class SpeedSource { OBD, GPS, NONE }

/** Where the longitudinal acceleration value came from. */
enum class AccelSource {
    /** Accelerometer, rotated into the vehicle frame with a full mount calibration, gravity removed. */
    IMU_CALIBRATED,
    /** Derivative of GPS/OBD speed — no sensors calibrated yet or no accelerometer. */
    SPEED_DERIVED,
    NONE,
}

/**
 * Fused telemetry sample in the VEHICLE frame (x forward, y left, z up). Produced at a fixed rate
 * (default 5 Hz) by [lv.macibu.telemetry.core.signal.TelemetryFusion] and stored in the database.
 */
@Serializable
data class TelemetrySample(
    val tMs: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val gpsAccuracyM: Float? = null,
    val speedMps: Float? = null,
    val speedSource: SpeedSource = SpeedSource.NONE,
    /** + forward (acceleration), − braking. m/s². */
    val longAccMps2: Float? = null,
    val accelSource: AccelSource = AccelSource.NONE,
    /** + towards the left side of the car. m/s². */
    val latAccMps2: Float? = null,
    /** + counter-clockwise seen from above (left turn). rad/s. */
    val yawRateRadS: Float? = null,
    val rpm: Int? = null,
    val throttlePct: Float? = null,
    val coolantC: Int? = null,
    /** Speed limit the instructor set for the current zone; null = unknown (never guessed). */
    val speedLimitKmh: Int? = null,
)
