package lv.macibu.telemetry.core.sync

import kotlinx.serialization.Serializable
import lv.macibu.telemetry.core.model.ReviewStatus
import lv.macibu.telemetry.core.model.TelemetrySample

/**
 * Wire format between the head unit and the backend (`server` module).
 * All ids are client-generated UUIDs, so pushes are idempotent (upsert by id) and work offline.
 */
@Serializable
data class LoginRequest(val login: String, val password: String, val deviceId: String)

@Serializable
data class LoginResponse(val token: String, val userId: String, val role: String, val schoolId: String, val expiresAtMs: Long)

@Serializable
data class UserDto(
    val id: String, val schoolId: String, val role: String, val login: String, val displayName: String,
    val instructorId: String? = null, val active: Boolean = true, val updatedAtMs: Long,
)

@Serializable
data class CarDto(val id: String, val schoolId: String, val plate: String, val model: String, val transmission: String, val updatedAtMs: Long)

@Serializable
data class LessonDto(
    val id: String,
    val schoolId: String,
    val studentId: String,
    val instructorId: String,
    val carId: String?,
    val startMs: Long,
    val endMs: Long?,
    val isDemo: Boolean,
    val overallScore: Int?,
    val instructorGrade: Int?,
    val instructorComment: String?,
    /** JSON-encoded TripReport (kept as text so server and client can evolve independently). */
    val reportJson: String?,
    val reviews: Map<String, ReviewStatus>,
    val updatedAtMs: Long,
)

@Serializable
data class SampleBatchDto(val lessonId: String, val seq: Int, val samples: List<TelemetrySample>)

@Serializable
data class PushRequest(val lessons: List<LessonDto>, val sampleBatches: List<SampleBatchDto>, val users: List<UserDto> = emptyList(), val cars: List<CarDto> = emptyList())

@Serializable
data class PushResponse(val acceptedLessonIds: List<String>, val acceptedBatches: Int, val serverTimeMs: Long)

/**
 * One page of changes. [cursor] is a server change number: send it back as `?cursor=` for the next page and
 * keep it for the next sync. [hasMore] = another page is available right now.
 */
@Serializable
data class PullResponse(
    val lessons: List<LessonDto>,
    val users: List<UserDto>,
    val cars: List<CarDto>,
    val serverTimeMs: Long,
    val cursor: Long = 0,
    val hasMore: Boolean = false,
)
