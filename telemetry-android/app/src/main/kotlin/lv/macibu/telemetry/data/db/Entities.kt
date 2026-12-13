package lv.macibu.telemetry.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import lv.macibu.telemetry.core.model.AccelSource
import lv.macibu.telemetry.core.model.SpeedSource
import lv.macibu.telemetry.core.model.TelemetrySample

@Entity(tableName = "users", indices = [Index(value = ["login"], unique = true)])
data class UserEntity(
    @PrimaryKey val id: String,
    val login: String,
    val displayName: String,
    val role: String,
    val passwordHash: String,
    /** For students: the instructor they are assigned to. */
    val instructorId: String? = null,
    val phone: String? = null,
    val active: Boolean = true,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val dirty: Boolean = true,
)

@Entity(tableName = "cars")
data class CarEntity(
    @PrimaryKey val id: String,
    val plate: String,
    val model: String,
    val transmission: String,
    val active: Boolean = true,
    val updatedAtMs: Long,
    val dirty: Boolean = true,
)

object LessonStatus {
    const val RECORDING = "RECORDING"
    const val FINISHED = "FINISHED"
}

@Entity(tableName = "lessons", indices = [Index("studentId"), Index("instructorId"), Index("startMs")])
data class LessonEntity(
    @PrimaryKey val id: String,
    val studentId: String,
    val instructorId: String,
    val carId: String?,
    val startMs: Long,
    val endMs: Long? = null,
    val status: String = LessonStatus.RECORDING,
    val isDemo: Boolean = false,
    val overallScore: Int? = null,
    val distanceM: Double = 0.0,
    val durationS: Long = 0,
    val totalEvents: Int = 0,
    /** JSON TripReport, regenerated after each instructor review. */
    val reportJson: String? = null,
    /** JSON LessonSummary for progress charts. */
    val summaryJson: String? = null,
    val instructorGrade: Int? = null,
    val instructorComment: String? = null,
    /** Number of times recording was resumed after a crash/kill/reboot. */
    val recoveries: Int = 0,
    val updatedAtMs: Long,
    val dirty: Boolean = true,
)

@Entity(tableName = "samples", indices = [Index(value = ["lessonId", "tMs"])])
data class SampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val lessonId: String,
    val tMs: Long,
    val lat: Double?,
    val lon: Double?,
    val gpsAccuracyM: Float?,
    val speedMps: Float?,
    val speedSource: String,
    val longAccMps2: Float?,
    val accelSource: String,
    val latAccMps2: Float?,
    val yawRateRadS: Float?,
    val rpm: Int?,
    val throttlePct: Float?,
    val coolantC: Int?,
    val speedLimitKmh: Int?,
    val synced: Boolean = false,
) {
    fun toModel() = TelemetrySample(
        tMs, lat, lon, gpsAccuracyM, speedMps, SpeedSource.valueOf(speedSource), longAccMps2,
        AccelSource.valueOf(accelSource), latAccMps2, yawRateRadS, rpm, throttlePct, coolantC, speedLimitKmh,
    )

    companion object {
        fun from(lessonId: String, s: TelemetrySample) = SampleEntity(
            lessonId = lessonId, tMs = s.tMs, lat = s.lat, lon = s.lon, gpsAccuracyM = s.gpsAccuracyM,
            speedMps = s.speedMps, speedSource = s.speedSource.name, longAccMps2 = s.longAccMps2,
            accelSource = s.accelSource.name, latAccMps2 = s.latAccMps2, yawRateRadS = s.yawRateRadS,
            rpm = s.rpm, throttlePct = s.throttlePct, coolantC = s.coolantC, speedLimitKmh = s.speedLimitKmh,
        )
    }
}

@Entity(tableName = "event_reviews", primaryKeys = ["lessonId", "eventId"])
data class EventReviewEntity(val lessonId: String, val eventId: String, val status: String, val updatedAtMs: Long)

/** Mount calibration per car (the head unit is fixed in a given car). */
@Entity(tableName = "calibrations")
data class CalibrationEntity(@PrimaryKey val carKey: String, val json: String, val updatedAtMs: Long)
