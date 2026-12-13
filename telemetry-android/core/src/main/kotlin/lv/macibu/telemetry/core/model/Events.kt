package lv.macibu.telemetry.core.model

import kotlinx.serialization.Serializable

enum class ScoreCategory(val titleRu: String) {
    ACCELERATION("Плавность разгона"),
    BRAKING("Качество торможения"),
    CORNERING("Прохождение поворотов"),
    STABILITY("Стабильность движения"),
    MANEUVERS("Плавность манёвров"),
    SPEED_COMPLIANCE("Скоростной режим"),
}

enum class EventType(val titleRu: String, val category: ScoreCategory) {
    HARSH_ACCELERATION("Резкий разгон", ScoreCategory.ACCELERATION),
    HARSH_THROTTLE("Резкое нажатие на газ", ScoreCategory.ACCELERATION),
    UNEVEN_ACCELERATION("Неравномерный разгон", ScoreCategory.ACCELERATION),
    HARSH_BRAKING("Резкое торможение", ScoreCategory.BRAKING),
    /** Very strong deceleration. Never penalised automatically: may have been necessary. */
    EMERGENCY_BRAKING("Экстренное торможение", ScoreCategory.BRAKING),
    ROUGH_STOP("Остановка с рывком", ScoreCategory.BRAKING),
    SHARP_TURN("Резкий поворот", ScoreCategory.CORNERING),
    JERKY_STEERING("Рваное руление в повороте", ScoreCategory.CORNERING),
    ABRUPT_LANE_CHANGE("Резкое перестроение", ScoreCategory.MANEUVERS),
    SPEED_INSTABILITY("Нестабильная скорость", ScoreCategory.STABILITY),
    STOP_AND_GO("Частые разгоны и торможения", ScoreCategory.STABILITY),
    SPEEDING("Превышение скорости", ScoreCategory.SPEED_COMPLIANCE),
}

enum class Severity(val titleRu: String) { LOW("низкая"), MODERATE("средняя"), HIGH("высокая"), CRITICAL("критическая") }

/** Instructor decision on an event. */
enum class ReviewStatus {
    /** Default: auto-detected, penalty applies (except EMERGENCY_BRAKING, which waits for review). */
    AUTO,
    /** Instructor confirmed it was a driver's mistake. */
    CONFIRMED,
    /** Instructor marked the manoeuvre as justified by the traffic situation — no penalty. */
    JUSTIFIED,
}

@Serializable
data class DrivingEvent(
    val id: String,
    val type: EventType,
    val severity: Severity,
    val startMs: Long,
    val endMs: Long,
    /** Peak value of the measured quantity, in [unit]. */
    val peakValue: Float,
    val unit: String,
    val lat: Double?,
    val lon: Double?,
    val speedKmh: Float?,
    val description: String,
    val review: ReviewStatus = ReviewStatus.AUTO,
) {
    val needsReview: Boolean get() = type == EventType.EMERGENCY_BRAKING && review == ReviewStatus.AUTO
}
